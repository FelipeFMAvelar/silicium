package silicium.metal.mixin;

import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureResources;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** -Dsilicium.metal.atlasDouble: the TextureResources (texture, view, sampler) everything samples (swapped between the atlas's two copies). */
@Mixin(TextureAtlas.class)
public interface AtlasDoubleTextureAccess {
	@Accessor("texture")
	void silicium$adSetTexture(TextureResources texture);

	@Accessor("texture")
	TextureResources silicium$adTexture();
}
