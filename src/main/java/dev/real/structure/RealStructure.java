package dev.real.structure;

import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.chat.Component;
import java.util.Locale;

@Mod("real_structure")
public final class RealStructure {
    private static volatile boolean managed;
    public static void setManaged(boolean enabled) { managed = enabled; }
    public static void tickManaged(ServerLevel level) { StructuralSimulation.tick(level); }
    public enum Profile { REAL, BALANCED, LENIENT }
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("real_structure");
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("real_structure");
    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.EnumValue<Profile> MODE;
    static {
        var builder = new ModConfigSpec.Builder();
        MODE = builder.defineEnum("profile", Profile.REAL);
        SPEC = builder.build();
    }

    public RealStructure(IEventBus bus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, SPEC);
        for (String name : new String[]{"wood_support","stone_support","iron_support","support_beam"}) {
            var block=BLOCKS.registerSimpleBlock(name, BlockBehaviour.Properties.of().strength(2).noOcclusion());
            ITEMS.registerSimpleBlockItem(name,block);
        }
        ITEMS.registerItem("inspection_hammer", Hammer::new, new Item.Properties().stacksTo(1));
        BLOCKS.register(bus);
        ITEMS.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent event)->{
            if(event.getTabKey()==CreativeModeTabs.TOOLS_AND_UTILITIES) ITEMS.getEntries().forEach(e->event.accept(e.get()));
        });
        NeoForge.EVENT_BUS.addListener((BlockEvent.BreakEvent event)->{
            if(event.getLevel() instanceof ServerLevel level) StructuralSimulation.changed(level,event.getPos(),true);
        });
        NeoForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent event)->{
            if(event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof net.minecraft.world.entity.player.Player)
                StructuralSimulation.changed(level,event.getPos(),false);
        });
        NeoForge.EVENT_BUS.addListener((ExplosionEvent.Detonate event)->{
            if(event.getLevel() instanceof ServerLevel level)
                event.getAffectedBlocks().forEach(pos->StructuralSimulation.changed(level,pos,true));
        });
        NeoForge.EVENT_BUS.addListener((LevelTickEvent.Post event)->{
            if(!managed && event.getLevel() instanceof ServerLevel level) tickManaged(level);
        });
    }

    static Profile profile() { return SPEC.isLoaded() ? MODE.get() : Profile.REAL; }

    private static final class Hammer extends Item {
        Hammer(Properties properties) { super(properties); }

        @Override public InteractionResult useOn(UseOnContext context) {
            if(context.getLevel() instanceof ServerLevel level && context.getPlayer()!=null){
                var pos=context.getClickedPos();
                var result=StructuralSimulation.SOLVER.sample(level,pos);
                double safety=!result.supported() ? 0 : result.loadN()==0 ? Double.POSITIVE_INFINITY : result.capacityN()/result.loadN();
                context.getPlayer().displayClientMessage(Component.translatable("real_structure.inspect",
                        number(result.loadN()/9806.65),number(result.capacityN()/9806.65),number(safety),
                        StructuralSimulation.crack(level,pos)),true);
            }
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
        }
        private static String number(double value) { return String.format(Locale.ROOT,"%.2f",value); }
    }
}
