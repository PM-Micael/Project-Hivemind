package com.projecthivemind;

import com.projecthivemind.block.DehydratorBlockEntity;
import com.projecthivemind.entity.HiveHeart;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import com.projecthivemind.build.DehydratorSites;
import com.projecthivemind.entity.HiveCollector;
import com.projecthivemind.entity.HiveWorker;
import com.projecthivemind.network.SyncDehydratorsPayload;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Dehydrators of a hive. The player picks the spot in the Blocks tab and a worker nearby comes and puts the block down; afterwards it only works
 * while the collector assigned to it channels it (which teleports to it, when it is outside the hive's border, and stands by it). See
 * DehydratorBlockEntity for what it does then.
 */
public final class Dehydrators {
    private Dehydrators() {
    }

    /** Why a dehydrator cannot go on this face of this block, as a message key; null if it can. */
    public static String problem(ServerLevel level, HiveHeart heart, BlockPos clicked, Direction face) {
        if (!heart.dehydratorsAllowed()) {
            return "message.projecthivemind.dehydrator_locked";
        }
        BlockPos target = clicked.relative(face);
        // The dehydrator goes in the space against the clicked face: air, a plant, or a fluid it takes the place of.
        if (!level.getBlockState(target).canBeReplaced()) {
            return "message.projecthivemind.dehydrator_no_room";
        }
        if (!DehydratorBlockEntity.convertible(level, clicked)) {
            return "message.projecthivemind.dehydrator_not_solid";
        }
        if (!DehydratorBlockEntity.touchesFluid(level, clicked)) {
            return "message.projecthivemind.dehydrator_no_fluid";
        }
        return null;
    }

    /** A scout has come to place a dehydrator against this face of this block. Returns false if it cannot go there. */
    public static boolean place(ServerLevel level, HiveHeart heart, BlockPos clicked, Direction face) {
        if (problem(level, heart, clicked, face) != null) {
            return false;
        }
        BlockPos target = clicked.relative(face);
        level.setBlock(target, ModBlocks.DEHYDRATOR.get().defaultBlockState(), 3);
        if (DehydratorBlockEntity.at(level, target) != null) {
            DehydratorBlockEntity.at(level, target).begin(level, clicked);
        }
        level.playSound(null, target, SoundEvents.SPONGE_ABSORB, SoundSource.BLOCKS, 1.0F, 0.8F);
        return true;
    }

    /** How far from the spot a worker has to be to be sent to put the dehydrator down. */
    private static final double WORKER_RANGE = 16.0D;
    /** How close the worker has to come to put it down. */
    private static final double PLACE_REACH = 4.5D;
    /** After this many checks (a second each) of a worker not getting there, the order is given up. */
    private static final int GIVE_UP = 60;
    /** The collector channels from within this far of the dehydrator. */
    public static final double CHANNEL_RANGE = 6.0D;

    /** The player picked this spot: a worker near it is sent to put the dehydrator there. Returns null when it is done, otherwise the key of what was wrong. */
    @Nullable
    public static String request(ServerLevel level, HiveHeart heart, BlockPos clicked, Direction face) {
        String problem = problem(level, heart, clicked, face);
        if (problem != null) {
            return problem;
        }
        BlockPos target = clicked.relative(face);
        if (heart.dehydratorSites().at(level.dimension(), target) != null) {
            return "message.projecthivemind.dehydrator_no_room";
        }
        if (heart.dehydratorSites().all().size() >= DehydratorSites.MAX) {
            return "message.projecthivemind.dehydrator_limit";
        }
        HiveWorker worker = nearestWorker(level, heart, target);
        if (worker == null) {
            return "message.projecthivemind.dehydrator_no_worker";
        }
        DehydratorSites.Entry entry = new DehydratorSites.Entry(level.dimension(), target, clicked);
        entry.placer = worker.getUUID();
        heart.dehydratorSites().all().add(entry);
        return null;
    }

    @Nullable
    private static HiveWorker nearestWorker(ServerLevel level, HiveHeart heart, BlockPos target) {
        HiveWorker best = null;
        double bestDistance = Double.MAX_VALUE;
        for (HiveWorker worker : level.getEntitiesOfClass(HiveWorker.class, new net.minecraft.world.phys.AABB(target).inflate(WORKER_RANGE),
                candidate -> candidate.isAlive() && heart.ownerId() != null && heart.ownerId().equals(candidate.ownerId()))) {
            double distance = worker.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D, target.getZ() + 0.5D);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = worker;
            }
        }
        return best;
    }

    @Nullable
    private static net.minecraft.world.entity.Entity find(HiveHeart heart, UUID id) {
        if (heart.getServer() == null) {
            return null;
        }
        for (ServerLevel level : heart.getServer().getAllLevels()) {
            net.minecraft.world.entity.Entity entity = level.getEntity(id);
            if (entity != null && entity.isAlive()) {
                return entity;
            }
        }
        return null;
    }

    /** True while the collector assigned to this dehydrator is by it (the dehydrator only works then). */
    public static boolean channelled(ServerLevel level, HiveHeart heart, DehydratorSites.Entry entry) {
        if (entry.collector == null || !(find(heart, entry.collector) instanceof HiveCollector collector) || collector.level() != level) {
            return false;
        }
        return collector.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(entry.pos)) <= CHANNEL_RANGE;
    }

    /** Every second: workers are sent to put dehydrators down, and collectors are sent to the ones they are assigned to. */
    public static void tick(HiveHeart heart) {
        if (heart.tickCount % 20 != 0 || heart.getServer() == null) {
            return;
        }
        boolean changed = false;
        for (DehydratorSites.Entry entry : new ArrayList<>(heart.dehydratorSites().all())) {
            ServerLevel level = heart.getServer().getLevel(entry.dimension);
            if (level == null) {
                continue;
            }
            if (!entry.placed) {
                changed |= tickPlacing(level, heart, entry);
            } else if (level.isLoaded(entry.pos) && !level.getBlockState(entry.pos).is(ModBlocks.DEHYDRATOR.get())) {
                // It has gone (it finished, or was broken): so has its entry.
                heart.dehydratorSites().all().remove(entry);
                changed = true;
            } else {
                tickCollector(level, heart, entry);
            }
        }
        sync(heart);
    }

    private static boolean tickPlacing(ServerLevel level, HiveHeart heart, DehydratorSites.Entry entry) {
        net.minecraft.world.entity.Entity found = entry.placer == null ? null : find(heart, entry.placer);
        if (!(found instanceof HiveWorker worker) || ++entry.waited > GIVE_UP) {
            // The worker is gone, or cannot get there: another one nearby is tried, and if there is none the order is given up.
            HiveWorker other = entry.waited > GIVE_UP ? null : nearestWorker(level, heart, entry.pos);
            if (other == null) {
                heart.dehydratorSites().all().remove(entry);
                tell(heart, "message.projecthivemind.dehydrator_no_worker");
                return true;
            }
            entry.placer = other.getUUID();
            return false;
        }
        double distance = worker.distanceToSqr(entry.pos.getX() + 0.5D, entry.pos.getY() + 0.5D, entry.pos.getZ() + 0.5D);
        if (worker.level() == level && distance <= PLACE_REACH * PLACE_REACH) {
            net.minecraft.core.Direction face = null;
            for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.values()) {
                if (entry.pos.relative(direction.getOpposite()).equals(entry.against) && entry.pos.relative(direction.getOpposite()).equals(entry.against)) {
                    face = direction;
                }
            }
            face = face == null ? net.minecraft.core.Direction.UP : face;
            String problem = problem(level, heart, entry.against, face);
            worker.getNavigation().stop();
            worker.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            if (problem != null || !place(level, heart, entry.against, face)) {
                heart.dehydratorSites().all().remove(entry);
                tell(heart, problem != null ? problem : "message.projecthivemind.dehydrator_no_room");
            } else {
                entry.placed = true;
                entry.placer = null;
                worker.setAction(null);
            }
            return true;
        }
        // On its way: it goes to the spot unless something else has been ordered.
        if (worker.action() == null && worker.level() == level) {
            worker.getNavigation().moveTo(entry.pos.getX() + 0.5D, entry.pos.getY(), entry.pos.getZ() + 0.5D, 1.0D);
        }
        return false;
    }

    private static void tickCollector(ServerLevel level, HiveHeart heart, DehydratorSites.Entry entry) {
        if (entry.collector == null || !(find(heart, entry.collector) instanceof HiveCollector collector)) {
            return;
        }
        if (collector.level() != level) {
            return;
        }
        collector.channel(entry.pos);
        boolean inside = HiveArea.containsXZ(heart, entry.pos.getX() + 0.5D, entry.pos.getZ() + 0.5D);
        double distance = collector.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(entry.pos));
        // Outside the hive's border it does not walk there: it is taken to the dehydrator. Inside, it walks (and is taken the rest of the way if it is far).
        if (distance > CHANNEL_RANGE && (!inside || distance > 48.0D)) {
            BlockPos stand = standNear(level, entry.pos);
            collector.getNavigation().stop();
            collector.teleportTo(stand.getX() + 0.5D, stand.getY(), stand.getZ() + 0.5D);
        }
    }

    private static BlockPos standNear(ServerLevel level, BlockPos pos) {
        for (int radius = 1; radius <= 3; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    for (int dy = 1; dy >= -2; dy--) {
                        BlockPos at = pos.offset(dx, dy, dz);
                        if (level.isLoaded(at) && level.getBlockState(at).getCollisionShape(level, at).isEmpty()
                                && level.getBlockState(at.above()).getCollisionShape(level, at.above()).isEmpty()
                                && level.getFluidState(at).isEmpty()
                                && level.getBlockState(at.below()).isFaceSturdy(level, at.below(), net.minecraft.core.Direction.UP)) {
                            return at;
                        }
                    }
                }
            }
        }
        return pos.above();
    }

    /** Take a dehydrator down (the dehydrated creep it made becomes plain creep), or call off one not yet put down. */
    public static void remove(ServerLevel level, HiveHeart heart, DehydratorSites.Entry entry) {
        if (entry.placed) {
            DehydratorBlockEntity block = DehydratorBlockEntity.at(level, entry.pos);
            if (block != null) {
                block.abort(level);
                return; // its entry goes when the block does
            }
        }
        heart.dehydratorSites().all().remove(entry);
    }

    private static void tell(HiveHeart heart, String key) {
        if (heart.getServer() != null && heart.ownerId() != null) {
            ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
            if (owner != null) {
                owner.displayClientMessage(Component.translatable(key).withStyle(net.minecraft.ChatFormatting.RED), true);
            }
        }
    }

    /** Tell the owner's client about the dehydrators. */
    public static void sync(HiveHeart heart) {
        if (heart.getServer() == null || heart.ownerId() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null) {
            return;
        }
        List<SyncDehydratorsPayload.Info> infos = new ArrayList<>();
        for (DehydratorSites.Entry entry : heart.dehydratorSites().all()) {
            if (infos.size() >= SyncDehydratorsPayload.MAX_ENTRIES) {
                break;
            }
            ServerLevel level = heart.getServer().getLevel(entry.dimension);
            net.minecraft.world.entity.Entity collector = entry.collector == null ? null : find(heart, entry.collector);
            int state = !entry.placed ? 0 : collector == null ? 1 : level != null && channelled(level, heart, entry) ? 2 : 3;
            infos.add(new SyncDehydratorsPayload.Info(entry.dimension.location().toString(), entry.pos, state, collector == null ? -1 : collector.getId()));
        }
        PacketDistributor.sendToPlayer(owner, new SyncDehydratorsPayload(infos));
    }
}
