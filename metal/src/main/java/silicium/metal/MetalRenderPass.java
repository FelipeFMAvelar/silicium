package silicium.metal;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.util.TextureViewAndSampler;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;

/**
 * Uniforms are bound lazily at the next draw, and only when the slot's content actually changed: the frontend re-sends
 * every uniform on each pipeline switch, but Metal's argument slots survive pipeline changes, so most of that is a no-op.
 */
final class MetalRenderPass implements RenderPassBackend {
	private static final int MAX_UNIFORMS = 64;  // SPIR-V bindings in 26.4; push constants keep slot 26 via their own path

	private final MetalEncoder encoder;
	private final long enc;
	private final int areaX, areaY, areaWidth, areaHeight;
	private @Nullable MetalPipeline pipeline;
	private final Object[] pending = new Object[MAX_UNIFORMS];
	private final Object[] bound = new Object[MAX_UNIFORMS];
	private int dirtyUpTo;
	/** Metal draw calls issued, multi-draws counted per element, and indices drawn (terrain multi-draws only counted while tracing); for the trace. */
	int draws;
	long indices;
	/** Texel buffers need an MTLTexture view per (buffer, range); build each once per pass. */
	private final Map<GpuBufferSlice, Long> texelViews = new HashMap<>();
	/** The frontend's index buffer and its type, restored after an outside pass split. */
	private long indexHandle;
	private int indexInt;
	/** What the frontend set in the encoder besides uniforms, restored after an outside pass split. */
	private final int[] scissor = new int[4];
	private final @Nullable GpuBufferSlice[] vertexBuffers = new GpuBufferSlice[4];

	private final boolean hasDepth;
	/** Shaderpack runtime: draws this pass's pipelines with its own (see MetalHooks); null on the backend's own path. */
	private final @Nullable PassDelegate delegate;
	/** With a delegate: the current pipeline's uniform slots (index -> slot, -1 unbound); null drops its draws. */
	private int @Nullable [] slots;

	MetalRenderPass(MetalEncoder encoder, boolean hasDepth, int x, int y, int width, int height, @Nullable PassDelegate delegate) {
		this.encoder = encoder;
		this.enc = encoder.enc;
		this.hasDepth = hasDepth;
		this.delegate = delegate;
		this.areaX = x;
		this.areaY = y;
		this.areaWidth = width;
		this.areaHeight = height;
		this.enableScissor(x, y, width, height);
	}

	@Override
	public void nextSubpass() {
	}

	@Override
	public void pushDebugGroup(Supplier<String> label) {
	}

	@Override
	public void popDebugGroup() {
	}

	@Override
	public void setPipeline(BackendRenderPipeline pipeline) {
		MetalPipeline p = (MetalPipeline) pipeline;
		if (this.delegate != null) {
			this.pipeline = p;
			this.slots = this.delegate.setPipeline(this.enc, p, p.uniforms);
			Arrays.fill(this.pending, 0, MAX_UNIFORMS, null);
			Arrays.fill(this.bound, null);
			this.dirtyUpTo = MAX_UNIFORMS;
			return;
		}
		if (MetalEncoder.TRACING && this.encoder.tracing()) this.encoder.trace("  pipeline", p.name, "after draws:", this.draws, "triangles:", this.indices / 3);
		this.pipeline = p;
		Native.pipeline(this.enc, this.hasDepth ? p.withDepth : p.withoutDepth(), this.hasDepth ? p.depthState : p.depthStateWithoutDepth(), p.cull ? 1 : 0, p.wireframe ? 1 : 0, p.depthBiasConstant, p.depthBiasSlope, p.primitive);
		Arrays.fill(this.pending, 0, MAX_UNIFORMS, null);
		this.dirtyUpTo = MAX_UNIFORMS;
	}

	/**
	 * Far terrain (silicium.metal.lod, -Dsilicium.lod) encoded its own draw into this pass and left its pipeline state behind: set the
	 * current pipeline's state again (the game's next draw may come without a setPipeline). Its own resources sit in slots no
	 * pipeline here binds, so the uniforms stay as they are.
	 */
	void reapplyPipeline() {
		MetalPipeline p = this.pipeline;
		if (p == null) return;
		if (this.delegate != null) {
			this.slots = this.delegate.setPipeline(this.enc, p, p.uniforms);
			return;
		}
		Native.pipeline(this.enc, this.hasDepth ? p.withDepth : p.withoutDepth(), this.hasDepth ? p.depthState : p.depthStateWithoutDepth(), p.cull ? 1 : 0, p.wireframe ? 1 : 0, p.depthBiasConstant, p.depthBiasSlope, p.primitive);
	}

	/** Called by the encoder when the frontend ends the pass. */
	void end() {
		if (this.delegate != null) this.delegate.end(this.enc);
	}

	/** With a delegate: false when this draw must not be encoded (pipeline not taken over, or the delegate says so). */
	private boolean delegated() {
		return this.delegate == null || this.slots != null && this.delegate.beforeDraw(this.enc);
	}

	/**
	 * Someone outside the backend split this pass (ended its render encoder and reopened it on the same attachments, as our
	 * own near terrain's occlusion does): the reopened encoder has no state, so everything the frontend set binds again
	 * (uniforms at the next draw, the rest now).
	 */
	void restoreAfterSplit() {
		Arrays.fill(this.bound, null);
		for (int i = this.pending.length - 1; i >= 0; i--) {
			if (this.pending[i] != null) {
				this.dirtyUpTo = Math.max(this.dirtyUpTo, i + 1);
				break;
			}
		}
		Native.scissor(this.enc, this.scissor[0], this.scissor[1], this.scissor[2], this.scissor[3]);
		for (int slot = 0; slot < this.vertexBuffers.length; slot++) {
			GpuBufferSlice vb = this.vertexBuffers[slot];
			if (vb != null) Native.vertexBuffer(this.enc, MetalConst.VERTEX_BUFFER_BASE + slot, this.encoder.use(vb.buffer()).handle, vb.offset());
		}
		if (this.indexHandle != 0) Native.index(this.enc, this.indexHandle, this.indexInt);
		this.reapplyPipeline();
	}

	@Override
	public void setUniform(int index, @Nullable Object value) {
		this.pending[index] = value;
		this.dirtyUpTo = Math.max(this.dirtyUpTo, index + 1);
	}

	@Override
	public void setViewport(int x, int y, int width, int height) {
		Native.viewport(this.enc, x, y, width, height);
	}

	@Override
	public void pushConstants(ByteBuffer value) {
		Native.bytes(this.enc, MetalConst.PUSH_CONSTANTS_INDEX, MemoryUtil.memAddress(value), value.remaining());
	}

	@Override
	public void enableScissor(int x, int y, int width, int height) {
		Native.scissor(this.enc, x, y, width, height);
		this.scissor[0] = x;
		this.scissor[1] = y;
		this.scissor[2] = width;
		this.scissor[3] = height;
	}

	@Override
	public void disableScissor() {
		this.enableScissor(this.areaX, this.areaY, this.areaWidth, this.areaHeight);
	}

	@Override
	public void setVertexBuffer(int slot, @Nullable GpuBufferSlice vertexBuffer) {
		if (vertexBuffer == null) return;
		if (MetalConst.VERTEX_BUFFER_BASE + slot > 30) throw new IllegalArgumentException("Metal backend supports vertex buffer slots 0-3, got " + slot);
		Native.vertexBuffer(this.enc, MetalConst.VERTEX_BUFFER_BASE + slot, this.encoder.use(vertexBuffer.buffer()).handle, vertexBuffer.offset());
		this.vertexBuffers[slot] = vertexBuffer;
	}

	@Override
	public void setIndexBuffer(GpuBuffer indexBuffer, IndexType indexType) {
		this.indexHandle = this.encoder.use(indexBuffer).handle;
		this.indexInt = indexType == IndexType.INT ? 1 : 0;
		Native.index(this.enc, this.indexHandle, this.indexInt);
	}

	private void bindUniforms(int drawCount) {
		this.draws += drawCount;
		if (this.dirtyUpTo == 0) return;
		if (MetalEncoder.LAZY_CLEARS) {
			// a texture still pending its deferred clear is about to be sampled: write the clear first (splits this pass, then everything binds again)
			for (int i = 0; i < this.dirtyUpTo; i++) {
				if (this.pending[i] instanceof TextureViewAndSampler ts && ts.view() instanceof MetalTexture.View v && v.metalTexture().hasPendingClear()) {
					this.encoder.flushClearInPass(v.metalTexture());
				}
			}
		}
		// 26.4: the frontend indexes backend uniforms by SPIR-V binding, not by list position
		// (FrontendGpuDevice's uniformIndices maps name -> binding). pending[ binding ] holds the value.
		List<com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline.CreateInfo.Uniform> uniforms = Objects.requireNonNull(this.pipeline).uniforms;
		for (var uniform : uniforms) {
			int binding = uniform.binding();
			if (binding < 0 || binding >= MAX_UNIFORMS) continue;
			Object value = this.pending[binding];
			if (value == null) throw new IllegalStateException("Missing uniform " + uniform.name());
			if (value.equals(this.bound[binding])) continue;
			this.bound[binding] = value;
			this.bindUniform(uniform, binding, value);
		}
		this.dirtyUpTo = 0;
	}

	private void warnMismatch(com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline.CreateInfo.Uniform uniform, Object value) {
		// Never hand native a handle of the wrong kind: that faults inside Metal (objc_retain on garbage).
		String detail = value == null ? "null" : value.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value));
		if (value instanceof TextureViewAndSampler ts) {
			detail += " view=" + (ts.view() == null ? "null" : ts.view().getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(ts.view()))
				+ " closed=" + ts.view().isClosed() + " texClosed=" + (ts.view().texture() == null ? "null" : ts.view().texture().isClosed())
				+ " isMetalView=" + (ts.view() instanceof MetalTexture.View))
				+ " sampler=" + (ts.sampler() == null ? "null" : ts.sampler().getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(ts.sampler())));
		} else if (value instanceof GpuTextureView v) {
			detail += " closed=" + v.isClosed() + " texClosed=" + (v.texture() == null ? "null" : v.texture().isClosed())
				+ " isMetalView=" + (v instanceof MetalTexture.View)
				+ (v instanceof MetalTexture.View mv ? " handle=0x" + Long.toHexString(mv.handle) : "");
		} else if (value instanceof com.mojang.renderpearl.api.buffers.GpuBufferSlice s) {
			detail += " buffer=" + s.buffer().getClass().getName() + " closed=" + s.buffer().isClosed();
		}
		System.out.println("silicium-metal: uniform type/value mismatch for " + uniform.name() + " (" + uniform.type()
			+ ", binding " + uniform.binding() + ", inputAttachment " + uniform.inputAttachmentIndex() + "): " + detail);
	}

	private void bindUniform(com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline.CreateInfo.Uniform uniform, int binding, Object value) {
		int i = binding;
		if (this.delegate != null) {
			// PassDelegate slots are per list entry; find this uniform's entry.
			int at = -1;
			var all = this.pipeline.uniforms;
			for (int k = 0; k < all.size(); k++) if (all.get(k) == uniform) { at = k; break; }
			if (this.slots == null || at < 0 || at >= this.slots.length || this.slots[at] < 0) return;
			i = this.slots[at];
		}
		switch (uniform.type()) {
			case UNIFORM_BUFFER -> {
				if (!(value instanceof GpuBufferSlice slice)) { warnMismatch(uniform, value); return; }
				MetalBuffer buf = this.encoder.use(slice.buffer());
				if (buf == null || buf.handle == 0) { warnMismatch(uniform, value); return; }
				Native.buffer(this.enc, i, buf.handle, slice.offset());
			}
			case COMBINED_IMAGE_SAMPLER -> {
				if (!(value instanceof TextureViewAndSampler ts)) { warnMismatch(uniform, value); return; }
				if (!(ts.view() instanceof MetalTexture.View view) || !(ts.sampler() instanceof MetalSampler sampler)) { warnMismatch(uniform, value); return; }
				if (view.handle == 0 || sampler.handle() == 0 || view.isClosed()) { warnMismatch(uniform, value); return; }
				Native.texture(this.enc, i, view.handle, sampler.handle());
				if (this.encoder.encLogOn()) this.encoder.encBind(view.metalTexture());
				if (this.delegate != null) this.delegate.texture(this.enc, i, ts.view());
			}
			case INPUT_ATTACHMENT -> {
				// 26.4: bare view, no sampler; the sampler is null in TextureViewAndSampler terms.
				GpuTextureView view = null;
				GpuSampler sampler = null;
				if (value instanceof GpuTextureView v) {
					view = v;
				} else if (value instanceof TextureViewAndSampler ts) {
					view = ts.view();
					sampler = ts.sampler();
				} else {
					warnMismatch(uniform, value);
					return;
				}
				if (!(view instanceof MetalTexture.View mv) || mv.handle == 0 || mv.isClosed()) { warnMismatch(uniform, value); return; }
				Native.texture(this.enc, i, mv.handle, sampler instanceof MetalSampler ms ? ms.handle() : 0);
				if (this.encoder.encLogOn()) this.encoder.encBind(mv.metalTexture());
				if (this.delegate != null) this.delegate.texture(this.enc, i, view);
			}
			case TEXEL_BUFFER -> {
				GpuBufferSlice slice = (GpuBufferSlice) value;
				var format = Objects.requireNonNull(uniform.gpuFormat());
				long view = TexelViews.ON && TexelViews.active ? TexelViews.get(this.encoder, slice, MetalConst.pixelFormat(format), format.blockSize()) // opt-in
					: this.texelViews.computeIfAbsent(slice, s -> {
					long handle = Native.textureBuffer(this.encoder.ctx, this.encoder.use(s.buffer()).handle, MetalConst.pixelFormat(format), s.offset(),
						s.length(), format.blockSize());
					this.encoder.releaseLater(handle);
					return handle;
				});
				Native.texture(this.enc, i, view, 0);
			}
		}
	}

	@Override
	public void drawIndexed(int indexCount, int instanceCount, int firstIndex, int vertexOffset, int firstInstance) {
		if (!this.delegated()) return;
		this.bindUniforms(1);
		this.indices += (long) indexCount * instanceCount;
		Native.drawIndexed(this.enc, indexCount, instanceCount, firstIndex, vertexOffset, firstInstance);
	}

	@Override
	public void multiDrawIndexed(IntBuffer drawParameters, int instanceCount, int firstInstance, int drawCount) {
		if (!this.delegated()) return;
		this.bindUniforms(drawCount);
		Native.multiDrawIndexed(this.enc, MemoryUtil.memAddress(drawParameters), drawCount, instanceCount, firstInstance);
	}

	@Override
	public void multiDrawIndexed(PointerBuffer firstIndexOffsets, IntBuffer indexCounts, IntBuffer vertexOffsets, int drawCount) {
		if (!this.delegated()) return;
		this.bindUniforms(drawCount);
		if (this.encoder.tracing()) for (int i = 0; i < drawCount; i++) this.indices += indexCounts.get(indexCounts.position() + i);
		Native.multiDrawIndexedSeparate(this.enc, MemoryUtil.memAddress(firstIndexOffsets), MemoryUtil.memAddress(indexCounts),
			MemoryUtil.memAddress(vertexOffsets), drawCount);
	}

	@Override
	public void drawIndexedIndirect(GpuBufferSlice commands, int drawCount) {
		if (!this.delegated()) return;
		this.bindUniforms(drawCount);
		Native.drawIndexedIndirect(this.enc, this.encoder.use(commands.buffer()).handle, commands.offset(), drawCount);
	}

	@Override
	public void draw(int vertexCount, int instanceCount, int firstVertex, int firstInstance) {
		if (!this.delegated()) return;
		this.bindUniforms(1);
		this.indices += (long) vertexCount * instanceCount;
		Native.draw(this.enc, vertexCount, instanceCount, firstVertex, firstInstance);
	}

	@Override
	public void multiDraw(IntBuffer drawParameters, int instanceCount, int firstInstance, int drawCount) {
		if (!this.delegated()) return;
		this.bindUniforms(drawCount);
		Native.multiDraw(this.enc, MemoryUtil.memAddress(drawParameters), drawCount, instanceCount, firstInstance);
	}

	@Override
	public void multiDraw(IntBuffer firstVertices, IntBuffer vertexCounts, int drawCount) {
		if (!this.delegated()) return;
		this.bindUniforms(drawCount);
		Native.multiDrawSeparate(this.enc, MemoryUtil.memAddress(firstVertices), MemoryUtil.memAddress(vertexCounts), drawCount);
	}

	@Override
	public void drawIndirect(GpuBufferSlice commands, int drawCount) {
		if (!this.delegated()) return;
		this.bindUniforms(drawCount);
		Native.drawIndirect(this.enc, this.encoder.use(commands.buffer()).handle, commands.offset(), drawCount);
	}

	@Override
	public void writeTimestamp(GpuQueryPool pool, int index) {
	}
}
