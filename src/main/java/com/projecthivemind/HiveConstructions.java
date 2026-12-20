package com.projecthivemind;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.projecthivemind.build.Construction;
import com.projecthivemind.build.Constructions;
import com.projecthivemind.entity.HiveHeart;
import com.projecthivemind.entity.HiveWorker;
import com.projecthivemind.network.SyncConstructionsPayload;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The hive's constructions at work: they are placed (a construction block where the work starts), workers are put on them and taken off, they are
 * finished, and every second the Heart sees to them (see {@link #tick}). The building itself is done by the workers, with the recipes of BridgeJob,
 * StairDig and TowerBuild: this decides which of those a worker is on.
 */
public final class HiveConstructions {
    private HiveConstructions() {
    }

    // ---- placing ----

    /** A key for a column, to keep a set of them. */
    public static long columnKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /**
     * Where the construction block goes: the free spot on the ground nearest to the wanted column, outside the columns the construction itself will
     * use (the workers must not build or dig it away), and not on another construction's block. Falls back to the wanted column's surface.
     */
    public static BlockPos findAnchor(ServerLevel level, HiveHeart heart, int wantedX, int wantedZ, Set<Long> reserved) {
        for (int radius = 0; radius <= 8; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    int x = wantedX + dx;
                    int z = wantedZ + dz;
                    if (reserved.contains(columnKey(x, z)) || !level.isLoaded(new BlockPos(x, level.getMinBuildHeight(), z))) {
                        continue;
                    }
                    BlockPos pos = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
                    BlockState here = level.getBlockState(pos);
                    BlockState under = level.getBlockState(pos.below());
                    if (here.canBeReplaced() && here.getFluidState().isEmpty() && under.getFluidState().isEmpty()
                            && under.isFaceSturdy(level, pos.below(), Direction.UP) && heart.constructions().at(level.dimension(), pos) == null) {
                        return pos;
                    }
                }
            }
        }
        return new BlockPos(wantedX, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wantedX, wantedZ), wantedZ);
    }

    /**
     * A scout puts a construction portal against this face of this block: a construction block that is not yet anything, to be configured from the
     * Constructions tab. Returns null when it is done, otherwise the translation key of what was wrong.
     */
    @Nullable
    public static String placeSite(ServerLevel level, HiveHeart heart, BlockPos clicked, Direction face) {
        BlockPos target = clicked.relative(face);
        if (!level.isInWorldBounds(target) || !level.isLoaded(target)) {
            return "message.projecthivemind.construction_site_no_room";
        }
        BlockState existing = level.getBlockState(target);
        if (!existing.canBeReplaced() || !existing.getFluidState().isEmpty() || heart.constructions().at(level.dimension(), target) != null
                || heart.constructions().siteAt(level.dimension(), target) != null) {
            return "message.projecthivemind.construction_site_no_room";
        }
        if (heart.constructions().total() >= Constructions.MAX) {
            return "message.projecthivemind.construction_site_limit";
        }
        level.setBlock(target, ModBlocks.CONSTRUCTION.get().defaultBlockState(), Block.UPDATE_ALL);
        heart.constructions().sites().add(new Constructions.Site(level.dimension(), target.immutable()));
        return null;
    }

    /** Take a construction portal that was never configured down. */
    public static void removeSite(HiveHeart heart, Constructions.Site site) {
        MinecraftServer server = heart.getServer();
        ServerLevel level = server == null ? null : server.getLevel(site.dimension());
        if (level != null && level.isLoaded(site.pos()) && level.getBlockState(site.pos()).is(ModBlocks.CONSTRUCTION.get())) {
            level.setBlock(site.pos(), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        heart.constructions().sites().remove(site);
    }

    /** Put the construction block down and add the construction to the hive's. */
    public static void place(ServerLevel level, HiveHeart heart, Construction construction) {
        level.setBlock(construction.anchor(), ModBlocks.CONSTRUCTION.get().defaultBlockState(), Block.UPDATE_ALL);
        heart.constructions().add(construction);
    }

    // ---- workers on constructions ----

    @Nullable
    private static HiveWorker findWorker(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(id) instanceof HiveWorker worker && worker.isAlive()) {
                return worker;
            }
        }
        return null;
    }

    /**
     * Put these workers on the construction, up to the most it takes; a worker that was on another construction leaves it. Returns how many
     * are on it from these.
     */
    public static int assign(ServerPlayer player, HiveHeart heart, Construction construction, List<Mob> workers) {
        int added = 0;
        for (Mob mob : workers) {
            if (!(mob instanceof HiveWorker worker) || construction.hasWorker(worker.getUUID())) {
                continue;
            }
            if (construction.workers().size() >= construction.maxWorkers()) {
                player.displayClientMessage(Component.translatable("message.projecthivemind.construction_full", construction.maxWorkers()), true);
                break;
            }
            Construction before = heart.constructions().of(worker.getUUID());
            if (before != null) {
                before.workers().remove(worker.getUUID());
            }
            worker.clearConstructionWork();
            worker.getNavigation().stop();
            construction.workers().add(worker.getUUID());
            added++;
        }
        reconcile(player, heart, construction);
        return added;
    }

    /** Take a worker off its construction (the worker's Cancel job button does this). */
    public static void leave(HiveHeart heart, UUID worker) {
        heart.constructions().unassign(worker);
    }

    /** A worker found its construction complete: it is done, and the owner is told, once. */
    public static void markDone(HiveHeart heart, UUID worker) {
        markDone(heart, worker, null);
    }

    /**
     * A worker finished the bridge or tunnel stretch it was given ({@code finished}, null if not a bridge). An endless tunnel is not done then: its next
     * stretch is added, once, whichever worker finishes first (a worker that finished a stretch that has been replaced already just carries on with the new one).
     */
    public static void markDone(HiveHeart heart, UUID worker, @Nullable com.projecthivemind.build.BridgeJob finished) {
        Construction construction = heart.constructions().of(worker);
        if (construction == null) {
            return;
        }
        if (construction.endless() && construction.kind() == Construction.Kind.BRIDGE) {
            // Another worker has already added the next stretch: this one picks it up on its own.
            if (finished != null && construction.bridge() != finished) {
                return;
            }
            if (extendTunnel(heart, construction)) {
                return;
            }
        }
        complete(heart, construction);
    }

    /** How long each stretch added to an endless tunnel is. */
    private static final int ENDLESS_STRETCH = 16;

    /**
     * An endless tunnel carries on: the next stretch starts where the last one ended, in the same direction and size, with the same block for its
     * floor. The stretch that is done stays protected from flattening. False when there is no room (the end of the world), and the tunnel is done.
     */
    private static boolean extendTunnel(HiveHeart heart, Construction construction) {
        com.projecthivemind.build.BridgeJob old = construction.bridge();
        MinecraftServer server = heart.getServer();
        ServerLevel level = server == null || old == null || !old.isTunnel() ? null : server.getLevel(construction.dimension());
        if (level == null) {
            return false;
        }
        net.minecraft.core.Direction along = old.tunnelDirection();
        BlockPos start = old.dest().relative(along);
        if (!level.isInWorldBounds(start.relative(along, ENDLESS_STRETCH - 1))) {
            return false;
        }
        heart.constructions().keep(construction);
        construction.extendTunnel(com.projecthivemind.build.BridgeJob.tunnel(start, along, ENDLESS_STRETCH, old.deck(), old.tunnelSize()));
        return true;
    }

    /** The construction is whole: its block shows green, its workers stop, and the owner is told. */
    public static void complete(HiveHeart heart, Construction construction) {
        if (construction.done()) {
            return;
        }
        construction.setDone(true);
        ServerPlayer owner = owner(heart);
        if (owner != null) {
            owner.displayClientMessage(Component.translatable("message.projecthivemind.construction_done"), false);
        }
    }

    /** The player confirmed Finish: the block goes, every worker on it is taken off, and the construction is forgotten. */
    public static void finish(HiveHeart heart, Construction construction) {
        MinecraftServer server = heart.getServer();
        if (server == null) {
            return;
        }
        for (UUID id : construction.workerList()) {
            HiveWorker worker = findWorker(server, id);
            if (worker != null) {
                worker.clearConstructionWork();
                worker.getNavigation().stop();
            }
        }
        construction.workers().clear();
        ServerLevel level = server.getLevel(construction.dimension());
        if (level != null && level.isLoaded(construction.anchor()) && level.getBlockState(construction.anchor()).is(ModBlocks.CONSTRUCTION.get())) {
            level.setBlock(construction.anchor(), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        // Its ground stays protected from flattening, so a shaft that is done is not filled in.
        heart.constructions().keep(construction);
        heart.constructions().remove(construction);
    }

    @Nullable
    private static ServerPlayer owner(HiveHeart heart) {
        return heart.getServer() == null || heart.ownerId() == null ? null : heart.getServer().getPlayerList().getPlayer(heart.ownerId());
    }

    // ---- every second ----

    /** Called every tick from the Heart. */
    public static void tick(HiveHeart heart) {
        if (heart.tickCount % 20 != 0) {
            return;
        }
        ServerPlayer owner = owner(heart);
        if (owner == null) {
            return;
        }
        // A construction portal that was broken before it was configured is forgotten.
        for (Constructions.Site site : new ArrayList<>(heart.constructions().sites())) {
            ServerLevel siteLevel = heart.getServer().getLevel(site.dimension());
            if (siteLevel != null && siteLevel.isLoaded(site.pos()) && !siteLevel.getBlockState(site.pos()).is(ModBlocks.CONSTRUCTION.get())) {
                heart.constructions().sites().remove(site);
            }
        }
        for (Construction construction : new ArrayList<>(heart.constructions().all())) {
            ServerLevel level = heart.getServer().getLevel(construction.dimension());
            if (level == null) {
                continue;
            }
            // A construction block that was broken ends the construction.
            if (level.isLoaded(construction.anchor()) && !level.getBlockState(construction.anchor()).is(ModBlocks.CONSTRUCTION.get())) {
                finish(heart, construction);
                continue;
            }
            // A tower is done when the world says so, whoever notices.
            if (construction.kind() == Construction.Kind.TOWER && !construction.done() && construction.tower() != null && towerLoaded(level, construction)
                    && construction.tower().isComplete(level)) {
                complete(heart, construction);
            }
            reconcile(owner, heart, construction);
        }
        sync(owner, heart);
    }

    /** True if the corners of the tower's site are loaded, so that looking at it does not load them. */
    private static boolean towerLoaded(ServerLevel level, Construction construction) {
        BlockPos base = construction.tower().plan().base();
        for (int dx = -3; dx <= 3; dx += 6) {
            for (int dz = -3; dz <= 3; dz += 6) {
                if (!level.isLoaded(base.offset(dx, 0, dz))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Make sure every worker on the construction is on its job (and gone from the workers that are not any more). */
    public static void reconcile(ServerPlayer owner, HiveHeart heart, Construction construction) {
        Set<UUID> units = new HashSet<>(HivemindManager.get(owner).allUnits());
        construction.workers().removeIf(id -> !units.contains(id));
        if (construction.done()) {
            for (UUID id : construction.workerList()) {
                HiveWorker worker = findWorker(heart.getServer(), id);
                if (worker != null && worker.hasConstructionTower()) {
                    worker.clearConstructionWork();
                }
            }
            return;
        }
        boolean active = construction.workers().size() >= construction.minWorkers();
        for (UUID id : construction.workerList()) {
            HiveWorker worker = findWorker(heart.getServer(), id);
            if (worker == null) {
                continue;
            }
            worker.putOnConstruction(construction, active, heart.isUnitSelected(worker.getId()));
        }
    }

    /** The entity ids of the construction's workers that are loaded. */
    private static List<Integer> workerIds(HiveHeart heart, Construction construction) {
        List<Integer> ids = new ArrayList<>();
        for (UUID id : construction.workerList()) {
            HiveWorker worker = findWorker(heart.getServer(), id);
            if (worker != null && ids.size() < 16) {
                ids.add(worker.getId());
            }
        }
        return ids;
    }

    // ---- telling the owner ----

    /** Tell the owner's client about the constructions, when they have changed (and now and then regardless, so a client that has just joined catches up). */
    private static void sync(ServerPlayer owner, HiveHeart heart) {
        Constructions constructions = heart.constructions();
        List<SyncConstructionsPayload.Info> infos = new ArrayList<>();
        for (Construction construction : constructions.all()) {
            if (infos.size() >= SyncConstructionsPayload.MAX_ENTRIES) {
                break;
            }
            CompoundTag config = construction.configTag();
            infos.add(new SyncConstructionsPayload.Info(construction.dimension().location().toString(), construction.anchor(),
                    SyncConstructionsPayload.Info.pack(construction.kind().ordinal(), construction.state(construction.workers().size()).ordinal(),
                            construction.workers().size(), construction.minWorkers(), construction.maxWorkers()), config, workerIds(heart, construction)));
        }
        // The portals not yet configured are listed too, as a kind of their own (see SyncConstructionsPayload.Info#SITE).
        for (Constructions.Site site : constructions.sites()) {
            if (infos.size() >= SyncConstructionsPayload.MAX_ENTRIES) {
                break;
            }
            infos.add(new SyncConstructionsPayload.Info(site.dimension().location().toString(), site.pos(),
                    SyncConstructionsPayload.Info.pack(SyncConstructionsPayload.Info.SITE, 0, 0, 0, 0), new CompoundTag(), List.of()));
        }
        if (!infos.equals(constructions.synced()) || heart.tickCount % 200 == 0) {
            constructions.setSynced(infos);
            PacketDistributor.sendToPlayer(owner, new SyncConstructionsPayload(infos));
        }
    }
}
