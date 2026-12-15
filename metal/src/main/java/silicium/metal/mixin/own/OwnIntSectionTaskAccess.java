package silicium.metal.mixin.own;

import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** OwnLife: a section task's cancellation flag (a volatile boolean in 26.4). */
@Mixin(SectionRenderDispatcher.RenderSection.SectionTask.class)
public interface OwnIntSectionTaskAccess {
	@Accessor("isCancelled")
	boolean silicium$cancelled();
}
