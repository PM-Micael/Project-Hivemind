package com.projecthivemind.entity;

import java.util.EnumSet;

import com.projecthivemind.UnitAction;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;

/** A worker told to put down a construction portal against a face of a block: it walks up to the spot and places it, wherever that is (the border does not stop it). */
public class WorkerSiteGoal extends Goal {
    private static final double SPEED = 1.0D;
    private static final double REACH = 4.0D;
    private static final int REPATH_INTERVAL = 10;
    /** Give up if the worker cannot get there for this long (15 seconds). */
    private static final int GIVE_UP_TICKS = 300;

    private final HiveWorker worker;
    private int repathCooldown;
    private int waitedTicks;

    public WorkerSiteGoal(HiveWorker worker) {
        this.worker = worker;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean hasOrder() {
        UnitAction action = worker.action();
        return action != null && action.kind() == UnitAction.Kind.CONSTRUCTION_SITE && action.pos() != null && action.face() != null;
    }

    @Override
    public boolean canUse() {
        return hasOrder();
    }

    @Override
    public boolean canContinueToUse() {
        return hasOrder();
    }

    @Override
    public void start() {
        repathCooldown = 0;
        waitedTicks = 0;
    }

    @Override
    public void stop() {
        if (worker.action() == null) {
            worker.getNavigation().stop();
        }
    }

    @Override
    public void tick() {
        UnitAction action = worker.action();
        if (action == null || !(worker.level() instanceof ServerLevel level)) {
            return;
        }
        BlockPos pos = action.pos();
        Direction face = action.face();
        HiveHeart heart = worker.findHeart();
        ServerPlayer owner = worker.ownerId() == null || level.getServer() == null ? null
                : level.getServer().getPlayerList().getPlayer(worker.ownerId());
        if (pos == null || face == null || heart == null || owner == null) {
            worker.setAction(null);
            return;
        }
        Vec3 spot = Vec3.atCenterOf(pos.relative(face));
        if (worker.getEyePosition().distanceToSqr(spot) > REACH * REACH) {
            if (++waitedTicks > GIVE_UP_TICKS) {
                owner.displayClientMessage(Component.translatable("message.projecthivemind.worker_cannot_reach").withStyle(net.minecraft.ChatFormatting.RED), true);
                worker.setAction(null);
            } else if (--repathCooldown <= 0) {
                worker.getNavigation().moveTo(spot.x, spot.y, spot.z, SPEED);
                repathCooldown = REPATH_INTERVAL;
            }
            return;
        }
        worker.getNavigation().stop();
        worker.getLookControl().setLookAt(spot);
        worker.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        String problem = com.projecthivemind.HiveConstructions.placeSite(level, heart, pos, face);
        if (problem != null) {
            owner.displayClientMessage(Component.translatable(problem).withStyle(net.minecraft.ChatFormatting.RED), true);
        }
        worker.setAction(null);
    }
}
