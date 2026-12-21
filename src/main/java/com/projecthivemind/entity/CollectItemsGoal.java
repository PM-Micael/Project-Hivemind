package com.projecthivemind.entity;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.projecthivemind.HiveArea;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Pick up a dropped item near the Hive Heart, carry it back, and put it in the hive's inventory.
 * Only items the hive has room for are fetched, so a full hive makes collectors idle.
 */
public class CollectItemsGoal extends Goal {
    private static final double SPEED = 1.1D;
    private static final double PICKUP_DISTANCE_SQR = 1.5D * 1.5D;
    private static final double DELIVER_DISTANCE_SQR = 2.5D * 2.5D;
    /** Ticks between scans for items while idle. */
    private static final int SEARCH_INTERVAL = 20;
    /** Ticks between re-plans of the walking path. */
    private static final int REPATH_INTERVAL = 10;

    // The failsafe. A collector that stops making progress, or spends too long on one trip, resets what it is doing.
    /** How often progress is checked, in ticks. */
    private static final int PROGRESS_INTERVAL = 20;
    /** It must have moved at least this far (squared) between checks to count as making progress: half a block. */
    private static final double MIN_PROGRESS_SQR = 0.5D * 0.5D;
    /** This many checks in a row without progress (3 seconds) and it is stuck. */
    private static final int STUCK_CHECKS = 3;
    /** No single trip should take longer than this (30 seconds), however it is going. */
    private static final int MAX_TRIP_TICKS = 600;
    /** How long an item is ignored after the collector gave up on it (20 seconds). */
    private static final int IGNORE_TICKS = 400;

    private final HiveCollector collector;
    @Nullable
    private ItemEntity target;
    private int repathCooldown;
    /** The earliest tick (by the collector's tickCount) the next scan for items may happen. */
    private int nextSearchTick;

    private int tripTicks;
    private int stuckChecks;
    private Vec3 checkpoint = Vec3.ZERO;
    private int checkpointTick;
    /** Items the collector gave up on, by entity id, and the tick each stops being ignored. Not saved. */
    private final Map<Integer, Integer> ignored = new HashMap<>();

    /**
     * The dropped items collectors are on their way to, by the item's id: which collector has it (its id), and the game time its claim runs out. Only one collector
     * goes for an item, and the claim is renewed every tick it keeps walking, so it lapses by itself if that collector dies, is stopped or gives up.
     */
    private static final Map<java.util.UUID, long[]> CLAIMS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int CLAIM_TICKS = 30;
    private static final java.util.Map<java.util.UUID, java.util.UUID> CLAIMERS = new java.util.concurrent.ConcurrentHashMap<>();

    /** True if another collector is already on its way to this item. */
    private boolean claimedByOther(ItemEntity item) {
        long[] until = CLAIMS.get(item.getUUID());
        if (until == null) {
            return false;
        }
        if (until[0] <= collector.level().getGameTime()) {
            CLAIMS.remove(item.getUUID());
            CLAIMERS.remove(item.getUUID());
            return false;
        }
        return !collector.getUUID().equals(CLAIMERS.get(item.getUUID()));
    }

    private void claim(ItemEntity item) {
        CLAIMS.put(item.getUUID(), new long[] {collector.level().getGameTime() + CLAIM_TICKS});
        CLAIMERS.put(item.getUUID(), collector.getUUID());
    }

    private void release(@Nullable ItemEntity item) {
        if (item != null && collector.getUUID().equals(CLAIMERS.get(item.getUUID()))) {
            CLAIMS.remove(item.getUUID());
            CLAIMERS.remove(item.getUUID());
        }
    }

    public CollectItemsGoal(HiveCollector collector) {
        this.collector = collector;
        this.setFlags(EnumSet.of(Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        HiveHeart heart = collector.findLocalHeart();
        if (heart == null) {
            return false;
        }
        if (!collector.carried().isEmpty()) {
            return true;
        }
        // Switched off: no new items (one already being carried is still taken to the Heart, above).
        if (!collector.pickUpItems()) {
            return false;
        }
        // Do not gate on tickCount % N: the game only evaluates goals on ticks where tickCount + entityId is even, and
        // entity ids change every time a world loads, so a modulo check can silently never line up for some entities.
        if (collector.tickCount < nextSearchTick) {
            return false;
        }
        nextSearchTick = collector.tickCount + SEARCH_INTERVAL;
        target = findItem(heart);
        if (target != null) {
            // Claimed at once, so a collector that looks a moment later goes for another item.
            claim(target);
        }
        return target != null;
    }

    @Override
    public boolean canContinueToUse() {
        if (collector.findLocalHeart() == null) {
            return false;
        }
        // Switched off mid-trip: an item not yet picked up is dropped at once, one being carried is still delivered.
        return !collector.carried().isEmpty() || (collector.pickUpItems() && target != null && target.isAlive());
    }

    @Override
    public void start() {
        tripTicks = 0;
        stuckChecks = 0;
        checkpoint = collector.position();
        checkpointTick = collector.tickCount;
    }

    @Override
    public void tick() {
        HiveHeart heart = collector.findLocalHeart();
        if (heart == null) {
            return;
        }
        if (repathCooldown > 0) {
            repathCooldown--;
        }

        // The failsafe: reset if it has gone nowhere for a while, or this trip has simply taken too long.
        if (++tripTicks > MAX_TRIP_TICKS || notMakingProgress()) {
            giveUp();
            return;
        }

        if (!collector.carried().isEmpty()) {
            deliverTo(heart);
        } else if (target != null) {
            claim(target);
            fetch(heart, target);
        }
    }

    @Override
    public void stop() {
        collector.getNavigation().stop();
        release(target);
        target = null;
        repathCooldown = 0;
    }

    /**
     * True once the collector has barely moved for several checks in a row. Every goal tick is spent travelling
     * (picking up and delivering end the trip at once), so standing still means it is wedged or its path is blocked.
     */
    private boolean notMakingProgress() {
        if (collector.tickCount - checkpointTick < PROGRESS_INTERVAL) {
            return false;
        }
        boolean moved = collector.position().distanceToSqr(checkpoint) >= MIN_PROGRESS_SQR;
        checkpoint = collector.position();
        checkpointTick = collector.tickCount;
        stuckChecks = moved ? 0 : stuckChecks + 1;
        return stuckChecks >= STUCK_CHECKS;
    }

    /**
     * Reset the current action. The item it was after is ignored for a while so it does not go straight back to it. An
     * item it was carrying and could not deliver is put down, also ignored for a while, instead of being held forever.
     */
    private void giveUp() {
        collector.getNavigation().stop();
        if (!collector.carried().isEmpty()) {
            ItemEntity dropped = collector.spawnAtLocation(collector.carried());
            collector.setCarried(ItemStack.EMPTY);
            if (dropped != null) {
                ignore(dropped);
            }
        } else if (target != null) {
            ignore(target);
        }
        release(target);
        target = null;
    }

    private void ignore(ItemEntity item) {
        ignored.put(item.getId(), collector.tickCount + IGNORE_TICKS);
    }

    private boolean isIgnored(ItemEntity item) {
        Integer until = ignored.get(item.getId());
        return until != null && collector.tickCount < until;
    }

    private void fetch(HiveHeart heart, ItemEntity item) {
        if (collector.distanceToSqr(item) <= PICKUP_DISTANCE_SQR) {
            ItemStack stack = item.getItem();
            if (heart.getStorage().canAddItem(stack)) {
                collector.setCarried(stack.copy());
                item.discard();
            }
            release(item);
            target = null;
        } else if (repathCooldown == 0) {
            collector.getNavigation().moveTo(item, SPEED);
            repathCooldown = REPATH_INTERVAL;
        }
    }

    private void deliverTo(HiveHeart heart) {
        if (collector.distanceToSqr(heart) <= DELIVER_DISTANCE_SQR) {
            ItemStack leftover = heart.getStorage().addItem(collector.carried());
            collector.setCarried(ItemStack.EMPTY);
            if (!leftover.isEmpty()) {
                // The hive filled up while we were walking; do not lose the items.
                collector.spawnAtLocation(leftover);
            }
        } else if (repathCooldown == 0) {
            collector.getNavigation().moveTo(heart.getX(), heart.getY(), heart.getZ(), SPEED);
            repathCooldown = REPATH_INTERVAL;
        }
    }

    @Nullable
    private ItemEntity findItem(HiveHeart heart) {
        // The collector's job is the hive area, and only the hive area: it never goes past the border.
        ignored.values().removeIf(until -> until <= collector.tickCount);
        List<ItemEntity> items = collector.level().getEntitiesOfClass(ItemEntity.class,
                HiveArea.areaBox((ServerLevel) collector.level(), heart),
                item -> item.isAlive() && !item.getItem().isEmpty() && !isIgnored(item) && !claimedByOther(item)
                        && heart.getStorage().canAddItem(item.getItem()));
        return items.stream()
                .sorted(Comparator.comparingDouble(collector::distanceToSqr))
                .filter(item -> collector.getNavigation().createPath(item, 0) != null)
                .findFirst()
                .orElse(null);
    }
}
