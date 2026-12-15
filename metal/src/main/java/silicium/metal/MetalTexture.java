package silicium.metal;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.common.BaseGpuTexture;
import com.mojang.renderpearl.backend.common.BaseGpuTextureView;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;

class MetalTexture extends BaseGpuTexture {
	final long handle;
	/** The encoder log: the submit this texture was last bound in (cold binds: not in the last 30). */
	long encLastBind = -1000;
	/** -Dsilicium.metal.residentAnim: in the animation frames' residency set (removed before release), and its bytes. */
	boolean resident;
	long residentBytes;
	/** Created with ShaderWrite usage (a compute kernel may write it). */
	boolean shaderWrite;
	private final MetalEncoder encoder;
	private boolean closed;

	/**
	 * A clear that hasn't touched memory yet. Tile GPUs pay a full framebuffer write for a standalone clear and another
	 * read when the next pass loads it; folding the clear into the next pass's load action costs nothing.
	 */
	@Nullable Vector4fc pendingColorClear;
	double pendingDepthClear = Double.NaN;

	MetalTexture(MetalEncoder encoder, long handle, @GpuTexture.Usage int usage, String label, GpuFormat format, int width, int height, int layers, int mips) {
		super(usage, label, format, width, height, layers, mips);
		this.encoder = encoder;
		this.handle = handle;
	}

	boolean hasPendingClear() {
		return this.pendingColorClear != null || !Double.isNaN(this.pendingDepthClear);
	}

	@Override
	public boolean isClosed() {
		return this.closed;
	}

	@Override
	public void close() {
		if (!this.closed) {
			this.closed = true;
			if (this.resident) {
				Native.textureResident(this.encoder.ctx, this.handle, 0);
				MetalDevice.residentReleased(this);
			}
			this.encoder.releaseLater(this.handle);
		}
	}

	static final class View extends BaseGpuTextureView {
		final long handle;
		private final MetalEncoder encoder;
		private boolean closed;

		View(MetalEncoder encoder, MetalTexture texture, int baseMip, int mips) {
			super(texture, baseMip, mips);
			this.encoder = encoder;
			// Always a real MTLTexture view, even for the whole texture: it retains its parent, which is what keeps
			// the texture alive after vanilla closes the GpuTexture (OverlayTexture and UiLightmap both close theirs
			// right after creating the view and keep only the view). The Vulkan/GL views have the same independent
			// lifetime, so isClosed() reports this view's own state only, not the texture's.
			this.handle = Native.textureView(texture.handle, baseMip, mips);
		}

		MetalTexture metalTexture() {
			return (MetalTexture) this.texture();
		}

		@Override
		public boolean isClosed() {
			return this.closed;
		}

		@Override
		public void close() {
			if (!this.closed) {
				this.closed = true;
				this.encoder.releaseLater(this.handle);
			}
		}
	}

	static MetalTexture of(GpuTextureView view) {
		return (MetalTexture) view.texture();
	}
}
