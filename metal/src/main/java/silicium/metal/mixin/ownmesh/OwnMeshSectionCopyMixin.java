package silicium.metal.mixin.ownmesh;

import silicium.metal.own.OwnRegionAccess;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** -Dsilicium.own.mesh.prefill: a section copy's states and debug flag, for OwnRegion's unpack. */
@Mixin(SectionCopy.class)
abstract class OwnMeshSectionCopyMixin implements OwnRegionAccess.Copy {
	@Shadow
	@Final
	private @Nullable PalettedContainer<BlockState> section;

	@Override
	public @Nullable PalettedContainer<BlockState> silicium$section() {
		return this.section;
	}

	@Override
	public boolean silicium$debug() {
		// 26.4: SectionCopy has no debug flag any more (no debug copies to skip in prefill)
		return false;
	}
}
