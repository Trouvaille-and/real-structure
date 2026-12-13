package dev.real.structure;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

class StructureData extends SavedData {
    static final int CAP = 100_000;
    static final Factory<StructureData> FACTORY = new Factory<>(StructureData::new, StructureData::load, null);
    final Map<Long, Damage> damage = new LinkedHashMap<>();
    boolean readOnly;

    record Damage(String block, double value) {}

    static StructureData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "real_structure");
    }

    private static StructureData load(CompoundTag tag, HolderLookup.Provider registries) {
        if(tag.getInt("data_version") > 1) {
            var unavailable = new StructureData() {
                @Override public CompoundTag save(CompoundTag ignored, HolderLookup.Provider access) { return tag.copy(); }
            };
            unavailable.readOnly = true;
            com.mojang.logging.LogUtils.getLogger().warn("REAL Structure data version {} is newer than supported",
                    tag.getInt("data_version"));
            return unavailable;
        }
        var state=new StructureData();
        var list=tag.getList("damage", Tag.TAG_COMPOUND);
        for(int i=0;i<Math.min(list.size(), CAP);i++){
            var entry=list.getCompound(i);
            double value=entry.getDouble("value");
            if(Double.isFinite(value) && value>0) state.damage.put(entry.getLong("pos"),
                    new Damage(entry.getString("block"),Math.min(1,value)));
        }
        return state;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("data_version",1);
        var entries=new ListTag();
        damage.forEach((key,damage)->{
            var row=new CompoundTag();
            row.putLong("pos",key);
            row.putString("block",damage.block());
            row.putDouble("value",damage.value());
            entries.add(row);
        });
        tag.put("damage",entries);
        return tag;
    }
}
