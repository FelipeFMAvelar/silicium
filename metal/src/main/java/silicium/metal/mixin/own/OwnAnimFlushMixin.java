package silicium.metal.mixin.own;

import silicium.metal.own.AnimOnePass;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** -Dsilicium.own.int.animOnePass: the tick's noted animation sprites drawn (one pass) and copied when the atlas tick ends. */
@Mixin(AtlasManager.class)
public class OwnAnimFlushMixin {
	@Inject(method = "tick", at = @At("RETURN"))
	private void silicium$animFlush(CallbackInfo ci) {
		AnimOnePass.flush();
	}
}
