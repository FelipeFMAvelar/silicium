package silicium.metal.mixin;

import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VideoSettingsScreen.class)
abstract class GraphicsApiOptionMixin {
	@Inject(method = "displayOptions", at = @At("RETURN"), cancellable = true)
	private static void silicium$dropGraphicsApi(Options options, CallbackInfoReturnable<OptionInstance[]> cir) {
		OptionInstance<?> api = options.preferredGraphicsBackend();
		OptionInstance[] entries = cir.getReturnValue();
		for (int i = 0; i < entries.length; i++) {
			if (entries[i] != api) continue;
			OptionInstance[] filtered = new OptionInstance[entries.length - 1];
			System.arraycopy(entries, 0, filtered, 0, i);
			System.arraycopy(entries, i + 1, filtered, i, entries.length - i - 1);
			cir.setReturnValue(filtered);
			return;
		}
	}
}
