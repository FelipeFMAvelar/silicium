package silicium.metal.mixin;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the F3 overlay inside the window's safe area. macOS reports the region hidden behind the notch and the
 * rounded display corners through SDL; vanilla places the debug text at the raw window edges, so in fullscreen the
 * first columns and the bottom-right lines end up under the bezel.
 */
@Mixin(DebugScreenOverlay.class)
abstract class DebugSafeAreaMixin {
	@Unique private int silicium$left;
	@Unique private int silicium$right;
	@Unique private int silicium$top;
	@Unique private int silicium$bottom;

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void silicium$readSafeArea(GuiGraphicsExtractor extractor, CallbackInfo ci) {
		this.silicium$left = this.silicium$right = this.silicium$top = this.silicium$bottom = 0;
		Window window = Minecraft.getInstance().getWindow();
		if (window == null) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			SDL_Rect safe = SDL_Rect.malloc(stack);
			if (!SDLVideo.SDL_GetWindowSafeArea(window.handle(), safe)) return;
			float density = window.getPixelDensity();
			this.silicium$left = Math.round(Math.max(0, safe.x()) * density);
			this.silicium$top = Math.round(Math.max(0, safe.y()) * density);
			this.silicium$right = Math.round(Math.max(0, window.getScreenWidth() - safe.x() - safe.w()) * density);
			this.silicium$bottom = Math.round(Math.max(0, window.getScreenHeight() - safe.y() - safe.h()) * density);
		}
	}

	@Redirect(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getWidth()I"))
	private int silicium$safeFramebufferWidth(Window window) {
		return Math.max(1, window.getWidth() - this.silicium$left - this.silicium$right);
	}

	@Redirect(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;getHeight()I"))
	private int silicium$safeFramebufferHeight(Window window) {
		return Math.max(1, window.getHeight() - this.silicium$top - this.silicium$bottom);
	}

	@Redirect(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;guiWidth()I"))
	private int silicium$safeGuiWidth(GuiGraphicsExtractor extractor) {
		Window window = Minecraft.getInstance().getWindow();
		return Math.max(1, extractor.guiWidth() - Math.round((this.silicium$left + this.silicium$right) / (float) window.getGuiScale()));
	}

	@Redirect(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;guiHeight()I"))
	private int silicium$safeGuiHeight(GuiGraphicsExtractor extractor) {
		Window window = Minecraft.getInstance().getWindow();
		return Math.max(1, extractor.guiHeight() - Math.round((this.silicium$top + this.silicium$bottom) / (float) window.getGuiScale()));
	}

	@Inject(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/DebugScreenOverlay;extractLines(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Ljava/util/List;ZI)V", ordinal = 0))
	private void silicium$offsetDebugOverlay(GuiGraphicsExtractor extractor, CallbackInfo ci) {
		Window window = Minecraft.getInstance().getWindow();
		float units = extractor.pose().m00() * window.getGuiScale();
		if (units <= 0) units = window.getGuiScale();
		extractor.pose().translate(this.silicium$left / units, this.silicium$top / units);
	}
}
