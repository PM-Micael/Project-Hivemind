package com.projecthivemind.entity;

import java.util.EnumSet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;

/** A collector assigned to a dehydrator stands by it and channels it: it looks at it, swings its arm and sends sparkles to it. Over everything else it does. */
public class CollectorChannelGoal extends Goal {
    private static final double STAY = 3.5D;
    private final HiveCollector collector;
    private int repath;

    public CollectorChannelGoal(HiveCollector collector) {
        this.collector = collector;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        return collector.channelPost() != null;
    }

    @Override
    public boolean canContinueToUse() {
        return collector.channelPost() != null;
    }

    @Override
    public void tick() {
        BlockPos post = collector.channelPost();
        if (post == null) {
            return;
        }
        Vec3 target = Vec3.atCenterOf(post);
        collector.getLookControl().setLookAt(target);
        if (collector.position().distanceTo(target) > STAY) {
            if (--repath <= 0) {
                collector.getNavigation().moveTo(target.x, target.y, target.z, 1.0D);
                repath = 20;
            }
            return;
        }
        collector.getNavigation().stop();
        if (collector.tickCount % 10 == 0 && collector.level() instanceof ServerLevel level) {
            collector.swing(InteractionHand.MAIN_HAND);
            Vec3 from = collector.position().add(0.0D, 0.4D, 0.0D);
            for (int i = 1; i <= 4; i++) {
                Vec3 at = from.lerp(target, i / 5.0D);
                level.sendParticles(ParticleTypes.ENCHANT, at.x, at.y + 0.3D, at.z, 2, 0.1D, 0.1D, 0.1D, 0.2D);
            }
        }
    }

    @Override
    public void stop() {
        collector.getNavigation().stop();
    }
}
