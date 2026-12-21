package com.projecthivemind.build;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * The dehydrators of a hive, kept on its Heart and saved with it. One starts as a spot the player picked in the Blocks tab, which a worker
 * nearby comes to put the block on; once it stands there it works only while the collector assigned to it channels it (see Dehydrators).
 */
public final class DehydratorSites {
    /** The most dehydrators a hive can have at once. */
    public static final int MAX = 6;

    public static final class Entry {
        public final ResourceKey<Level> dimension;
        /** Where the dehydrator block is (or is to go). */
        public final BlockPos pos;
        /** The block it is put against, which becomes the first dehydrated creep. */
        public final BlockPos against;
        public boolean placed;
        /** The worker coming to put it down, until it has been. */
        @Nullable
        public UUID placer;
        /** How long (in checks) the worker has been on its way. */
        public int waited;
        @Nullable
        public UUID collector;

        public Entry(ResourceKey<Level> dimension, BlockPos pos, BlockPos against) {
            this.dimension = dimension;
            this.pos = pos.immutable();
            this.against = against.immutable();
        }
    }

    private final List<Entry> list = new ArrayList<>();

    public List<Entry> all() {
        return list;
    }

    @Nullable
    public Entry at(ResourceKey<Level> dimension, BlockPos pos) {
        for (Entry entry : list) {
            if (entry.dimension.equals(dimension) && entry.pos.equals(pos)) {
                return entry;
            }
        }
        return null;
    }

    /** The entry for a dehydrator block that stands here, made if there is none (one from before dehydrators were kept here). */
    public Entry ensure(ResourceKey<Level> dimension, BlockPos pos) {
        Entry entry = at(dimension, pos);
        if (entry == null) {
            entry = new Entry(dimension, pos, pos);
            entry.placed = true;
            list.add(entry);
        }
        return entry;
    }

    /** Take this collector off the dehydrator it was on. */
    public void unassign(UUID collector) {
        for (Entry entry : list) {
            if (collector.equals(entry.collector)) {
                entry.collector = null;
            }
        }
    }

    public ListTag save() {
        ListTag tag = new ListTag();
        for (Entry entry : list) {
            CompoundTag compound = new CompoundTag();
            compound.putString("Dimension", entry.dimension.location().toString());
            compound.put("Pos", NbtUtils.writeBlockPos(entry.pos));
            compound.put("Against", NbtUtils.writeBlockPos(entry.against));
            compound.putBoolean("Placed", entry.placed);
            if (entry.placer != null) {
                compound.putUUID("Placer", entry.placer);
            }
            if (entry.collector != null) {
                compound.putUUID("Collector", entry.collector);
            }
            tag.add(compound);
        }
        return tag;
    }

    public void load(ListTag tag) {
        list.clear();
        for (Tag raw : tag) {
            CompoundTag compound = (CompoundTag) raw;
            ResourceLocation id = ResourceLocation.tryParse(compound.getString("Dimension"));
            BlockPos pos = NbtUtils.readBlockPos(compound, "Pos").orElse(null);
            BlockPos against = NbtUtils.readBlockPos(compound, "Against").orElse(pos);
            if (id == null || pos == null) {
                continue;
            }
            Entry entry = new Entry(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, id), pos, against);
            entry.placed = compound.getBoolean("Placed");
            entry.placer = compound.hasUUID("Placer") ? compound.getUUID("Placer") : null;
            entry.collector = compound.hasUUID("Collector") ? compound.getUUID("Collector") : null;
            list.add(entry);
        }
    }
}
