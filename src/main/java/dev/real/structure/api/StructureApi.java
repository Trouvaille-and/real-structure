package dev.real.structure.api;

import dev.real.structure.StructuralSimulation;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

public final class StructureApi {
    private StructureApi() {}
    public static double loadN(Level level, BlockPos pos) { return solver().sample(level,pos).loadN(); }
    public static double capacityN(Level level, BlockPos pos) { return solver().sample(level,pos).capacityN(); }
    public static double damage(Level level, BlockPos pos) { return StructuralSimulation.damage(level,pos); }
    public static int crackStage(Level level, BlockPos pos) { return StructuralSimulation.crack(level,pos); }
    public static double safetyFactor(Level level, BlockPos pos) {
        var result=solver().sample(level,pos);
        return !result.supported() ? 0 : result.loadN()==0 ? Double.POSITIVE_INFINITY : result.capacityN()/result.loadN();
    }
    public static boolean isSupported(Level level, BlockPos pos) { return solver().sample(level,pos).supported(); }
    public static void applyExternalLoad(ServerLevel level, BlockPos pos, double newtons, String source) {
        StructuralSimulation.apply(level,pos,newtons,source);
    }
    public static void registerMaterial(MaterialStructural material) { StructuralSimulation.register(material); }
    public static void registerEnvironment(ResourceLocation id,int priority,StructureEnvironment environment) {
        StructuralSimulation.registerEnvironment(id,priority,environment);
    }
    public static StructureSolver solver() { return StructuralSimulation.SOLVER; }
}
