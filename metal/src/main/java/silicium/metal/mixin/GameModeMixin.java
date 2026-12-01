package silicium.metal.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import silicium.metal.GameMode;

@Mixin(Minecraft.class)
public class GameModeMixin {
	@Inject(method = "tick", at = @At("HEAD"))
	private void silicium$gamemode(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		var window = mc.getWindow();
		GameMode.update(window != null && !window.isIconified());
	}
}
