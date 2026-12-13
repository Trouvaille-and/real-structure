package dev.real.structure.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Optional environment supplied by the future integration layer. */
public interface StructureEnvironment {
    default boolean appliesTo(Level level) { return true; }
    default double temperatureK(Level level, BlockPos pos) { return 293.15; }
    default double waterSaturation01(Level level, BlockPos pos) { return 0; }
}
