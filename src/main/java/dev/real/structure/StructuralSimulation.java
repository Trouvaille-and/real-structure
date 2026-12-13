package dev.real.structure;

import dev.real.structure.api.MaterialStructural;
import dev.real.structure.api.StructureSolver;
import dev.real.structure.api.StructureEnvironment;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class StructuralSimulation {
    private static final int BUDGET = 128;
    private static final int PERIOD = 100;
    private static final int MAX_HEIGHT = 32;
    private static final double GRAVITY = 9.80665;
    private static final Map<ResourceLocation,MaterialStructural> MATERIALS = new ConcurrentHashMap<>();
    private record EnvironmentEntry(ResourceLocation id,int priority,StructureEnvironment provider) {}
    private static volatile List<EnvironmentEntry> environments=List.of();
    private static final Map<ServerLevel,Context> CONTEXT = new WeakHashMap<>();
    public static final StructureSolver SOLVER = StructuralSimulation::sample;

    private static final class Context {
        final Map<Long,Boolean> queue = new LinkedHashMap<>();
        final Map<Long,Map<String,Double>> loads = new java.util.HashMap<>();
        boolean initialized;
        boolean warning;
    }

    private StructuralSimulation() {}
    public static void register(MaterialStructural material) { MATERIALS.put(material.block(),material); }

    public static synchronized void registerEnvironment(ResourceLocation id,int priority,StructureEnvironment environment) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(environment);
        var entries=new ArrayList<>(environments);
        entries.removeIf(entry->entry.id.equals(id));
        entries.add(new EnvironmentEntry(id,priority,environment));
        entries.sort(Comparator.comparingInt(EnvironmentEntry::priority).reversed().thenComparing(EnvironmentEntry::id));
        environments=List.copyOf(entries);
    }

    static void changed(ServerLevel level, BlockPos pos, boolean removed) {
        if (RealStructure.profile()==RealStructure.Profile.LENIENT) return;
        Context ctx=CONTEXT.computeIfAbsent(level,key->new Context());
        boolean severe=removed && severeRemoval(level,pos);
        offer(ctx,pos,severe);
        for (int dy=0;dy<=MAX_HEIGHT;dy++) {
            offer(ctx,pos.above(dy),severe);
            for(Direction side:Direction.Plane.HORIZONTAL) {
                for(int distance=1;distance<=Math.min(8,dy<4?8:1);distance++) {
                    offer(ctx,pos.above(dy).relative(side,distance),severe && dy<5 && distance<=4);
                }
            }
        }
        offer(ctx,pos.below(),false);
    }

    private static boolean severeRemoval(ServerLevel level,BlockPos pos){
        if(!loaded(level,pos)) return false;
        var id=BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
        if(id.getNamespace().equals("real_structure")) return true;
        for (BlockPos neighbor : BlockPos.betweenClosed(pos.offset(-2,0,-2),pos.offset(2,3,2))) {
            if(damage(level,neighbor)>=0.3) return true;
        }
        return false;
    }

    private static void offer(Context ctx,BlockPos pos,boolean urgent){
        if(ctx.queue.size() < StructureData.CAP) ctx.queue.merge(pos.asLong(),urgent,Boolean::logicalOr);
        else if(!ctx.warning){
            ctx.warning=true;
            com.mojang.logging.LogUtils.getLogger().warn("REAL Structure degraded: structural update limit reached");
        }
    }

    static void tick(ServerLevel level) {
        Context ctx=CONTEXT.computeIfAbsent(level,key->new Context());
        var data=StructureData.get(level);
        if(data.readOnly) return;
        if(!ctx.initialized || level.getGameTime()%PERIOD==0){
            ctx.initialized=true;
            data.damage.keySet().stream().limit(StructureData.CAP).forEach(key->offer(ctx,BlockPos.of(key),false));
        }
        if (RealStructure.profile()==RealStructure.Profile.LENIENT) {
            if(level.getGameTime()%PERIOD==0) data.damage.keySet().forEach(key->overlay(level,BlockPos.of(key),0));
            ctx.queue.clear();
            return;
        }
        Map<Long,Integer> falling = new java.util.HashMap<>();
        for(int i=0;i<BUDGET && !ctx.queue.isEmpty();i++) {
            var iterator=ctx.queue.entrySet().iterator();
            var entry=iterator.next();
            BlockPos pos=BlockPos.of(entry.getKey());
            boolean urgent=entry.getValue();
            iterator.remove();
            if (loaded(level,pos) && nearPlayer(level,pos)) step(level,ctx,data,pos,urgent,falling);
        }
    }

    private static boolean nearPlayer(ServerLevel level, BlockPos pos) {
        return level.players().stream().anyMatch(player->
                Math.abs(player.blockPosition().getX()-pos.getX()) <= 64
                && Math.abs(player.blockPosition().getZ()-pos.getZ()) <= 64);
    }

    private static void step(ServerLevel level,Context ctx,StructureData data,BlockPos pos,boolean urgent,
                             Map<Long,Integer> falling){
        BlockState state=level.getBlockState(pos);
        long key=pos.asLong();
        String block=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        var saved=data.damage.get(key);
        if(saved!=null && !saved.block().equals(block)){
            data.damage.remove(key); data.setDirty(); overlay(level,pos,0);
            saved=null;
        }
        if(material(state)==null) return;
        var result=sample(level,pos);
        double old=saved==null?0:saved.value();
        if(result.supported() && result.loadN()<=result.capacityN()){
            if(saved!=null) overlay(level,pos,StructureModel.crack(old));
            return;
        }
        // New stress surveys sample once; damaged blocks advance at the periodic cadence.
        double seconds=old==0?1:PERIOD/20.0;
        double next=StructureModel.damage(old,result.loadN(),result.capacityN(),seconds,result.supported());
        if(!result.supported() && !urgent) next=old>=0.9 ? 1 : Math.min(1,old+0.0026*seconds);
        if(!result.supported() && urgent) next=Math.max(next, old >= 0.3 ? 1 : 0.9);
        if(next>=1 && RealStructure.profile()==RealStructure.Profile.REAL){
            long chunk=new ChunkPos(pos).toLong();
            if(falling.getOrDefault(chunk,0)>=64){offer(ctx,pos,true);return;}
            if(!bearer(level,pos.below())){
                data.damage.remove(key); data.setDirty(); overlay(level,pos,0);
                var debris=FallingBlockEntity.fall(level,pos,state);
                debris.setHurtsEntities((float)Math.max(1,material(state).density()),20);
                falling.merge(chunk,1,Integer::sum);
                changed(level,pos,true);
                return;
            }
            // A compressed block fails even when its own fall is blocked by a solid footing.
            data.damage.remove(key); data.setDirty(); overlay(level,pos,0);
            level.destroyBlock(pos,true);
            falling.merge(chunk,1,Integer::sum);
            changed(level,pos,true);
            return;
        }
        if(saved==null && data.damage.size()>=StructureData.CAP) {
            if(!ctx.warning){
                ctx.warning=true;
                com.mojang.logging.LogUtils.getLogger().warn("REAL Structure degraded: damage record limit reached");
            }
            return;
        }
        data.damage.put(key,new StructureData.Damage(block,next));
        data.setDirty();
        int crack=StructureModel.crack(next);
        overlay(level,pos,crack);
        if(crack!=0 && (saved==null || StructureModel.crack(old)!=crack))
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,state),pos.getX()+0.5,pos.getY()+0.1,
                    pos.getZ()+0.5,6,0.25,0.06,0.25,0.05);
    }

    private static void overlay(ServerLevel level,BlockPos pos,int crack) {
        int id=(int)(pos.asLong()^(pos.asLong()>>>32)) | Integer.MIN_VALUE;
        level.destroyBlockProgress(id,pos,crack==0?-1:crack*2);
    }

    public static double damage(Level level,BlockPos pos) {
        if(!(level instanceof ServerLevel server)) return 0;
        var value=StructureData.get(server).damage.get(pos.asLong());
        return value!=null && loaded(level,pos) && value.block().equals(
                BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString()) ? value.value():0;
    }
    public static int crack(Level level,BlockPos pos) { return StructureModel.crack(damage(level,pos)); }

    public static void apply(ServerLevel level,BlockPos pos,double newtons,String source) {
        if(!Double.isFinite(newtons)||newtons<0) throw new IllegalArgumentException("Invalid load in newtons");
        Context ctx=CONTEXT.computeIfAbsent(level,key->new Context());
        var loads=ctx.loads.computeIfAbsent(pos.asLong(),key->new LinkedHashMap<>());
        if(newtons==0) loads.remove(source); else loads.put(java.util.Objects.requireNonNull(source),newtons);
        if(loads.isEmpty()) ctx.loads.remove(pos.asLong());
        changed(level,pos,false);
    }

    private static StructureSolver.Result sample(Level level,BlockPos pos) {
        if(!loaded(level,pos)) return new StructureSolver.Result(0,0,false);
        BlockState state=level.getBlockState(pos);
        var material=material(state);
        if(material==null) return new StructureSolver.Result(0,0,false);
        double load=0;
        Context ctx=level instanceof ServerLevel server ? CONTEXT.get(server):null;
        for(int h=0;h<=MAX_HEIGHT;h++){
            BlockPos at=pos.above(h);
            if(!loaded(level,at)) break;
            var above=material(level.getBlockState(at));
            if(above==null) break;
            load+=above.density()*1000*GRAVITY;
            if(ctx!=null && ctx.loads.containsKey(at.asLong()))
                load+=ctx.loads.get(at.asLong()).values().stream().mapToDouble(Double::doubleValue).sum();
        }
        double capacity=capacity(state,material)*environmentStrength(level,pos,state);
        boolean supported=bearer(level,pos.below());
        if(!supported){
            for(Direction side:Direction.Plane.HORIZONTAL) {
                if(anchored(level,pos,side,material.span())){
                    supported=true;
                    break;
                }
            }
        }
        return new StructureSolver.Result(load,capacity,supported);
    }

    private static boolean anchored(Level level,BlockPos pos,Direction side,int span){
        for(int d=1;d<=Math.max(span,4);d++){
            BlockPos at=pos.relative(side,d);
            if(!loaded(level,at)) return false;
            BlockState state=level.getBlockState(at);
            boolean beam=BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(ResourceLocation.fromNamespaceAndPath("real_structure","support_beam"));
            if(d>span && !beam) return false;
            if(material(state)==null) return false;
            if(bearer(level,at.below())) return true;
        }
        return false;
    }

    private static boolean loaded(Level level,BlockPos pos) {
        return !level.isOutsideBuildHeight(pos)&&level.hasChunkAt(pos);
    }

    private static boolean bearer(Level level,BlockPos pos) {
        return loaded(level,pos) && level.getBlockState(pos).isFaceSturdy(level,pos,Direction.UP);
    }

    private static double capacity(BlockState state,MaterialStructural material) {
        if(material.block().getNamespace().equals("real_structure")){
            return switch(material.block().getPath()){
                case "wood_support" -> 25*9806.65;
                case "stone_support" -> 60*9806.65;
                case "iron_support" -> 300*9806.65;
                default -> 20*9806.65;
            };
        }
        // Granular soil distributes load over a wide contact; stone cracks through a narrow effective section.
        double effectiveSection=state.is(BlockTags.DIRT)?0.25:0.0062;
        return material.compression()*1_000_000*effectiveSection;
    }

    private static double environmentStrength(Level level,BlockPos pos,BlockState state) {
        for(EnvironmentEntry entry:environments){
            var environment=entry.provider;
            if(!environment.appliesTo(level)) continue;
            if(state.is(BlockTags.DIRT)){
                double wet=environment.waterSaturation01(level,pos);
                return Double.isFinite(wet)?1-0.5*Math.clamp(wet,0,1):1;
            }
            var id=BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if((state.is(Blocks.STONE)||state.is(Blocks.COBBLESTONE)||state.is(Blocks.DEEPSLATE)
                    ||state.is(Blocks.STONE_BRICKS)||id.getPath().equals("stone_support"))
                    && environment.temperatureK(level,pos)>673.15) return 0.5;
            return 1;
        }
        return 1;
    }

    private static MaterialStructural material(BlockState state) {
        var id=BuiltInRegistries.BLOCK.getKey(state.getBlock());
        var assigned=MATERIALS.get(id);
        if(assigned!=null) return assigned;
        if(id.getNamespace().equals("real_structure")){
            return switch(id.getPath()){
                case "wood_support","support_beam" -> new MaterialStructural(id,0.7,25,20,4);
                case "stone_support" -> new MaterialStructural(id,2.4,60,6,1);
                case "iron_support" -> new MaterialStructural(id,7.8,300,300,2);
                default -> null;
            };
        }
        if(state.is(BlockTags.DIRT)) return new MaterialStructural(id,1.4,0.2,0.02,0);
        if(state.is(Blocks.STONE_BRICKS)) return new MaterialStructural(id,2.4,60,6,1);
        if(state.is(Blocks.STONE)||state.is(Blocks.COBBLESTONE)||state.is(Blocks.DEEPSLATE))
            return new MaterialStructural(id,2.4,40,4,1);
        if(state.is(BlockTags.LOGS)) return new MaterialStructural(id,0.7,25,20,2);
        if(state.is(BlockTags.PLANKS)) return new MaterialStructural(id,0.6,8,12,2);
        if(state.is(Blocks.IRON_BLOCK)) return new MaterialStructural(id,7.8,300,300,2);
        return null;
    }
}
