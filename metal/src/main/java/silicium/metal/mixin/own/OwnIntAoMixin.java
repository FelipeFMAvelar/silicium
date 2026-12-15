package silicium.metal.mixin.own;

import com.mojang.blaze3d.vertex.QuadInstance;
import silicium.metal.own.OwnMaterials;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Native shading on our near terrain (OwnMaterials.ON), section compiles only: the G-buffer wants ambient occlusion apart from the
 * albedo (the lighting applies it to the ambient term, not to direct sun). Vanilla's lighter leaves each corner's occlusion as a
 * per-vertex brightness (26.4), which the tint colour then multiplies; here the brightness is taken out before the tint (the
 * corners start at full brightness, so they get the tint exactly) and put back afterwards. gbuffer.metal reads the alpha so.
 */
@Mixin(ModelBlockRenderer.class)
abstract class OwnIntAoMixin {
	@Shadow
	@Final
	private QuadInstance quadInstance;
	@Unique
	private final int[] silicium$ao = new int[4];
	@Unique
	private boolean silicium$split;

	@Inject(method = "putQuadWithTint", at = @At("HEAD"))
	private void silicium$aoOut(CallbackInfo ci) {
		this.silicium$split = OwnMaterials.ON && OwnMaterials.compiling();
		if (!this.silicium$split) return;
		for (int v = 0; v < 4; v++) {
			this.silicium$ao[v] = this.quadInstance.getBrightness(v) & 0xFF;
			this.quadInstance.setBrightness(v, (short) 255);
		}
	}

	@Inject(method = "putQuadWithTint", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/block/BlockQuadOutput;put(FFFLnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V"))
	private void silicium$aoIn(CallbackInfo ci) {
		if (!this.silicium$split) return;
		for (int v = 0; v < 4; v++) this.quadInstance.setBrightness(v, (short) this.silicium$ao[v]);
	}
}
