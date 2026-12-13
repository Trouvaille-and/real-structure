package dev.real.structure.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

@FunctionalInterface
public interface StructureSolver {
    Result sample(Level level, BlockPos pos);
    record Result(double loadN, double capacityN, boolean supported) {}
}
