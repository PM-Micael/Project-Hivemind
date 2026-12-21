package com.projecthivemind.entity;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

import javax.annotation.Nullable;

import com.projecthivemind.HiveConstructions;
import com.projecthivemind.build.Construction;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * A soldier put on a construction as a guard does not build: it stays by the work, and goes for any hostile mob that comes near it or that is after one of
 * the hive's units there. It does not chase far from the site, and goes back to it afterwards. An order from the player (or being selected) ends it.
 */
public class SoldierSiteGuardGoal extends Goal {
    private static final double FOLLOW_SPEED = 1.2D;
    /** How far from the site a hostile mob has to be to be fought, and how far from it the soldier will go after one. */
    private static final double THREAT_RADIUS = 14.0D;
    private static final double LEASH = 26.0D;
    /** The soldier stays within this many blocks of the site (and walks back from beyond the other). */
    private static final double STAY_DISTANCE = 4.0D;
    private static final double RETURN_DISTANCE = 8.0D;
    private static final int SCAN_INTERVAL = 10;
    private static final int REPATH_INTERVAL = 20;

    private final HiveSoldier soldier;
    @Nullable
    private Mob threat;
    private int nextScan;
    private int repathCooldown;

    public SoldierSiteGuardGoal(HiveSoldier soldier) {
        this.soldier = soldier;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    /** The site this soldier guards, as a spot to stay by, or null: not a guard, the site is in another dimension, or it is not loaded. */
    @Nullable
    private Vec3 site() {
        HiveHeart heart = soldier.findHeart();
        if (heart == null || soldier.action() != null || heart.isUnitSelected(soldier.getId()) || !(soldier.level() instanceof ServerLevel level)) {
            return null;
        }
        Construction construction = heart.constructions().guardOf(soldier.getUUID());
        if (construction == null || construction.done() || !construction.dimension().equals(level.dimension())) {
            return null;
        }
        net.minecraft.core.BlockPos start = HiveConstructions.workStart(construction);
        return level.isLoaded(start) ? Vec3.atBottomCenterOf(start.above()) : null;
    }

    @Override
    public boolean canUse() {
        return site() != null;
    }

    @Override
    public boolean canContinueToUse() {
        return site() != null;
    }

    @Override
    public void start() {
        soldier.resetCombat();
        repathCooldown = 0;
        threat = null;
    }

    @Override
    public void stop() {
        soldier.setAggressive(false);
        threat = null;
        if (soldier.action() == null) {
            soldier.getNavigation().stop();
        }
    }

    @Override
    public void tick() {
        Vec3 site = site();
        if (site == null) {
            return;
        }
        if (threat != null && (!threat.isAlive() || threat.position().distanceToSqr(site) > LEASH * LEASH)) {
            threat = null;
        }
        if (soldier.tickCount >= nextScan) {
            nextScan = soldier.tickCount + SCAN_INTERVAL;
            if (threat == null) {
                threat = findThreat(site);
            }
        }
        if (threat != null) {
            soldier.setAggressive(true);
            soldier.pursue(threat);
            return;
        }
        soldier.setAggressive(false);
        double distance = soldier.position().distanceTo(site);
        if (distance > RETURN_DISTANCE || (distance > STAY_DISTANCE && !soldier.getNavigation().isDone())) {
            if (--repathCooldown <= 0) {
                soldier.getNavigation().moveTo(site.x, site.y, site.z, FOLLOW_SPEED);
                repathCooldown = REPATH_INTERVAL;
            }
        } else {
            soldier.getNavigation().stop();
        }
    }

    /** The hostile mob nearest the site (that is not the hive's), within reach of it. */
    @Nullable
    private Mob findThreat(Vec3 site) {
        List<Mob> mobs = soldier.level().getEntitiesOfClass(Mob.class, new AABB(site, site).inflate(THREAT_RADIUS),
                mob -> mob.isAlive() && mob instanceof Enemy && !(mob instanceof HiveUnit) && !(mob instanceof HiveHeart));
        // Also those further out that are after one of the hive's units here.
        List<Mob> hunters = soldier.level().getEntitiesOfClass(Mob.class, new AABB(site, site).inflate(THREAT_RADIUS + 10.0D),
                mob -> mob.isAlive() && mob instanceof Enemy && mob.getTarget() instanceof HiveUnit && mob.position().distanceToSqr(site) <= LEASH * LEASH);
        java.util.Set<Mob> all = new java.util.LinkedHashSet<>(mobs);
        all.addAll(hunters);
        return all.stream().min(Comparator.comparingDouble(mob -> mob.position().distanceToSqr(site))).orElse(null);
    }
}
