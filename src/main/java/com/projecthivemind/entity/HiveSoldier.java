package com.projecthivemind.entity;

import java.util.Optional;
import java.util.UUID;

import javax.annotation.Nullable;

import com.projecthivemind.HiveEquipment;
import com.projecthivemind.HiveFood;
import com.projecthivemind.SoldierBehavior;
import com.projecthivemind.UnitAction;
import com.projecthivemind.UnitKind;
import com.projecthivemind.client.ClientSelection;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.Level;

/**
 * Soldier unit. Looks like a zombie but is a passive unit that only does what its owner commands:
 * no sunburn, no drowned conversion, no reinforcements, no targeting on its own, never despawns.
 */
public class HiveSoldier extends Zombie implements HiveUnit {
    /** Synced so the owner's client knows which units are theirs and should be outlined. */
    private static final EntityDataAccessor<Optional<UUID>> DATA_OWNER =
            SynchedEntityData.defineId(HiveSoldier.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final String HEART_TAG = "HiveHeartId";

    @Nullable
    private UUID heartId;
    private static final String GEAR_VERSION_TAG = "GearVersion";

    @Nullable
    private UnitAction action;
    /** The job this unit is on or has set aside (see HiveUnit#job). Not saved. */
    @Nullable
    private UnitAction job;
    private boolean resumeJob = true;
    /** This unit's own settings, edited from the hive menu's page for its kind. */
    private SoldierBehavior behavior = SoldierBehavior.DEFAULT;
    private int gearVersion;
    private final GearMirror gearMirror = new GearMirror();

    public HiveSoldier(EntityType<? extends HiveSoldier> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder createHiveAttributes() {
        return Zombie.createAttributes().add(Attributes.SPAWN_REINFORCEMENTS_CHANCE, 0.0D);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_OWNER, Optional.empty());
    }

    @Override
    protected void registerGoals() {
        // Deliberately not calling super: zombie goals hunt players, villagers and turtle eggs.
        // Soldiers walk where told and fight what they are told to attack. Digging and interacting is worker-only.
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new LeavePortalGoal(this));

        // Above everything else: a unit told to stay inside the hive border does.
        this.goalSelector.addGoal(0, new StayInsideGoal(this, () -> behavior.stayInside() && !inTeam()));
        // The last thing a unit does: when idle and set to, walk about inside the border.
        this.goalSelector.addGoal(5, new WanderInsideGoal(this, () -> behavior.wander()));
        // After that, when idle inside the border and not wandering: stand in the Heart.
        this.goalSelector.addGoal(6, new GatherAtHeartGoal(this, () -> behavior.stayAtHeart() && !behavior.wander()));
        // A team member stays inside the team's area around its scout: before everything but floating.
        this.goalSelector.addGoal(0, new TeamFollowGoal(this));
        this.goalSelector.addGoal(1, new SoldierAttackGoal(this));
        this.goalSelector.addGoal(1, new SoldierGuardGoal(this));
        this.goalSelector.addGoal(1, new SoldierSiteGuardGoal(this));
        // With no orders and not selected, the hive's behaviour settings decide what a soldier goes after.
        this.goalSelector.addGoal(2, new SoldierDefaultAttackGoal(this));
    }

    /** True while this unit follows a team scout: it then goes where the scout goes and need not stay inside the border. (A team with no scout alive leaves its members to the hive's ordinary rules.) */
    private boolean inTeam() {
        HiveHeart heart = findHeart();
        return heart != null && heart.teamLeader(this) != null;
    }

    /** The hive's gear changed: put on what the hive has now, right away, and take off what it no longer has. */
    @Override
    public void onGearChanged(HiveHeart heart, int changed) {
        gearMirror.reset();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR || slot == EquipmentSlot.MAINHAND) {
                this.setItemSlot(slot, ItemStack.EMPTY);
            }
        }
        HiveEquipment.equipSoldier(this, heart);
    }

    /** Carries a walk order a long way, past what one path can reach. */
    private final WalkProgress walkProgress = new WalkProgress();

    public void setHeartId(@Nullable UUID heartId) {
        this.heartId = heartId;
    }

    // ---- fighting, shared by ordered attacks and the hive's default behaviour ----

    private static final double CHASE_SPEED = 1.15D;
    /** How far past its own body a soldier reaches to hit, in blocks sideways: at least a block (the game's own is a little under that). */
    private static final double ATTACK_REACH = 1.0D;
    /** A soldier's walking speed (the zombie's own), and the faster one it moves at while it is after something: the same value as a scout's, but its own number. */
    private static final double NORMAL_SPEED = 0.23D;
    private static final double AGGRESSION_SPEED = HiveScout.MOVEMENT_SPEED;
    private static final int REPATH_INTERVAL = 6;
    /** Never swing faster than this many ticks apart, whatever the weapon says. */
    private static final int MIN_ATTACK_INTERVAL = 5;

    private int repathCooldown;
    private int attackCooldown;

    /** Start a fresh fight: no leftover cooldowns from the last one. */
    public void resetCombat() {
        repathCooldown = 0;
        attackCooldown = 0;
    }

    /** True if the target is within a block of this soldier's body, sideways: its reach for hitting. */
    private boolean inAttackReach(LivingEntity target) {
        return this.getBoundingBox().inflate(ATTACK_REACH, 0.0D, ATTACK_REACH).intersects(target.getBoundingBox())
                || this.isWithinMeleeAttackRange(target);
    }

    /** True if this soldier is set to fight at range and holds a bow. */
    public boolean isArcher() {
        return behavior.ranged() && HiveEquipment.isBow(this.getMainHandItem());
    }

    /** Arrows leave a full draw at this speed (blocks per tick), as from a player's bow. */
    private static final double ARROW_SPEED = 3.0D;
    /** An archer shoots from as far as this, and walks closer when further away (or when it has no clear line to the target). */
    private static final double SHOOT_RANGE = 26.0D;
    /** The same for the Ender Dragon, which circles far out and is a big target: about as far as an arrow still reaches with the aim worked out. */
    private static final double DRAGON_SHOOT_RANGE = 80.0D;
    /** Ticks between shots: the draw of a bow, plus a little at random so that a row of archers does not loose in step. */
    private static final int DRAW_TICKS = 20;
    private final Ballistics.Tracker aimTracker = new Ballistics.Tracker();

    /** Where on the target to aim: the middle of it, but for the Ender Dragon its body in flight and its head when it sits (the head takes full damage). */
    private static Vec3 aimPoint(LivingEntity target) {
        if (target instanceof EnderDragon dragon) {
            return dragon.getPhaseManager().getCurrentPhase().isSitting() ? dragon.head.getBoundingBox().getCenter() : dragon.getBoundingBox().getCenter();
        }
        return target.getBoundingBox().getCenter();
    }

    /** The first arrow in the hive's storage, taken out (one of it), or empty if there are none. */
    private static ItemStack takeArrow(HiveHeart heart) {
        for (int i = 0; i < heart.getStorage().getContainerSize(); i++) {
            if (heart.getStorage().getItem(i).getItem() instanceof ArrowItem) {
                return heart.getStorage().removeItem(i, 1);
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * Fight at range: walk into range and into sight, then loose an arrow every time the bow is drawn, aimed to where the target will be.
     * Returns false if there is nothing to shoot, so that the soldier fights in melee instead.
     */
    private boolean shoot(LivingEntity target, HiveHeart heart) {
        Vec3 point = aimPoint(target);
        aimTracker.track(target.getId(), point, this.tickCount);
        this.getLookControl().setLookAt(point.x, point.y, point.z, 30.0F, 30.0F);

        Vec3 eye = this.getEyePosition().subtract(0.0D, 0.1D, 0.0D);
        if (eye.distanceTo(point) > (target instanceof EnderDragon ? DRAGON_SHOOT_RANGE : SHOOT_RANGE) || !this.hasLineOfSight(target)) {
            if (--repathCooldown <= 0) {
                // Something in the air cannot be walked to: go to the ground below it.
                if (target.onGround() || target.isInWater()) {
                    this.getNavigation().moveTo(target, CHASE_SPEED);
                } else {
                    this.getNavigation().moveTo(target.getX(), this.getY(), target.getZ(), CHASE_SPEED);
                }
                repathCooldown = REPATH_INTERVAL;
            }
            return true;
        }
        this.getNavigation().stop();
        if (--attackCooldown > 0) {
            return true;
        }

        ItemStack bow = this.getMainHandItem();
        ItemStack ammo = takeArrow(heart);
        if (ammo.isEmpty()) {
            return false;
        }
        Holder<Enchantment> infinity = this.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.INFINITY);
        if (ammo.is(Items.ARROW) && bow.getEnchantments().getLevel(infinity) > 0) {
            // An Infinity bow does not use the arrow up: put it back.
            heart.getStorage().addItem(ammo.copy());
        }

        Vec3 velocity = aimTracker.velocity();
        Vec3 direction = Ballistics.aim(eye, point, velocity, ARROW_SPEED);
        // Not a perfect shot: the further away and the faster the target, the wider the miss.
        float inaccuracy = (float) Math.min(12.0D, 1.0D + eye.distanceTo(point) * (target instanceof EnderDragon ? 0.04D : 0.1D) + velocity.length() * 3.0D);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(this, ammo, 1.0F, bow);
        arrow.shoot(direction.x, direction.y, direction.z, (float) ARROW_SPEED, inaccuracy);
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
        this.level().addFreshEntity(arrow);
        this.playSound(SoundEvents.SKELETON_SHOOT, 1.0F, 1.0F / (this.getRandom().nextFloat() * 0.4F + 0.8F));
        this.swing(InteractionHand.MAIN_HAND);
        heart.food().exhaust(HiveFood.ATTACK);
        bow.hurtAndBreak(1, this, EquipmentSlot.MAINHAND);
        attackCooldown = DRAW_TICKS + this.getRandom().nextInt(8);
        return true;
    }

    /** Run down a target and hit it whenever it is in reach, or for an archer shoot it. Call every tick while fighting. */
    public void pursue(LivingEntity target) {
        if (isArcher() && !this.level().isClientSide) {
            HiveHeart heart = findHeart();
            if (heart != null && shoot(target, heart)) {
                return;
            }
        }
        this.getLookControl().setLookAt(target, 30.0F, 30.0F);
        if (--repathCooldown <= 0) {
            this.getNavigation().moveTo(target, CHASE_SPEED);
            repathCooldown = REPATH_INTERVAL;
        }
        if (--attackCooldown <= 0 && this.inAttackReach(target) && this.hasLineOfSight(target)) {
            strike(target);
        }
    }

    private void strike(LivingEntity target) {
        ItemStack weapon = this.getMainHandItem();
        this.swing(InteractionHand.MAIN_HAND);
        boolean hit = this.doHurtTarget(target);
        HiveHeart hive = findHeart();
        if (hive != null) {
            hive.food().exhaust(HiveFood.ATTACK);
        }
        if (hit && !weapon.isEmpty()) {
            // Mobs do not wear their weapons in vanilla, but a player does: a hit costs the weapon durability. The gear
            // mirror then charges the same to the original in the hive.
            weapon.getItem().postHurtEnemy(weapon, target, this);
        }
        // Swing as often as the weapon allows: attacks per second is its attack speed.
        attackCooldown = Math.max(MIN_ATTACK_INTERVAL, (int) Math.round(20.0D / HiveEquipment.attackSpeed(weapon)));
    }

    @Nullable
    @Override
    public HiveHeart findHeart() {
        return HiveHeart.find(this.level(), heartId);
    }
    /** Take a set-aside job up again once the unit has nothing to do and the player has let go of it. */
    private void resumeJobIfFree(@Nullable HiveHeart heart) {
        if (action == null && job != null && resumeJob && heart != null && !heart.isUnitSelected(this.getId())) {
            setAction(job);
        }
    }


    /** The pathfinder does not know the Heart's body is solid, so a unit would press against it and never get past: units walk through it. */
    @Override
    public boolean canCollideWith(net.minecraft.world.entity.Entity other) {
        return !(other instanceof HiveHeart) && super.canCollideWith(other);
    }

    /** Short, so a unit can use a portal again soon after coming through one (an order into it works at once). */
    @Override
    public int getDimensionChangingDelay() {
        return 40;
    }

    @Override
    public void tick() {
        super.tick();
        if (!this.level().isClientSide) {
            HiveHeart heart = findHeart();
            if (heart != null) {
                // The gear on this soldier is a copy of pieces in the hive: wear on it is charged to the original.
                gearMirror.tick(this, heart);
            }
            // While it is after something it runs at the scout's pace; the rest of the time at its own walking speed.
            net.minecraft.world.entity.ai.attributes.AttributeInstance speed = this.getAttribute(Attributes.MOVEMENT_SPEED);
            // (With the rabbit's foot task done, the pace while it is after something is 25% more.)
            boolean swift = heart != null && com.projecthivemind.EvolveTask.RABBIT_FOOT.doneIn(heart.evolveMask());
            double wanted = this.isAggressive() ? AGGRESSION_SPEED * (swift ? 1.25D : 1.0D) : NORMAL_SPEED;
            if (speed != null && speed.getBaseValue() != wanted) {
                speed.setBaseValue(wanted);
            }
            speedProbe.tick(this);
            resumeJobIfFree(heart);
            if (action != null && action.kind() == UnitAction.Kind.WALK && this.getNavigation().isDone() && !walkProgress.keepWalking(this, action)) {
                action = null;
            }
        }
    }

    // TEMPORARY: logs real walking speed, to compare against the scout. Remove once speeds are settled.
    private final SpeedProbe speedProbe = new SpeedProbe("soldier");

    /**
     * Mobs never wear their armor down in the game, only players do. Soldiers do: their armor is a copy of the hive's, and
     * what the copy loses is charged to the original in the Heart (see GearMirror), whichever unit took the hit.
     */
    @Override
    protected void hurtArmor(DamageSource source, float damage) {
        this.doHurtEquipment(source, damage, HiveEquipment.ARMOR_SLOTS);
    }

    /** Soldiers never drop their gear: it is a copy, and the original stays in the hive. */
    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
    }

    @Override
    protected boolean isSunSensitive() {
        return false;
    }

    @Override
    protected boolean isSunBurnTick() {
        return false;
    }

    @Override
    protected boolean convertsInWater() {
        return false;
    }

    @Override
    protected boolean shouldDespawnInPeaceful() {
        return false;
    }

    /** Units give no experience when they die. */
    @Override
    protected void dropExperience(@Nullable Entity killer) {
    }

    // ---- outline: white, yellow when selected, visible through walls, for the owner only ----

    @Override
    public boolean isCurrentlyGlowing() {
        return this.level().isClientSide ? ClientSelection.shouldGlow(ownerId()) : super.isCurrentlyGlowing();
    }

    @Override
    public int getTeamColor() {
        return this.level().isClientSide ? ClientSelection.outlineColor(this.getId()) : super.getTeamColor();
    }

    @Override
    public UnitKind kind() {
        return UnitKind.SOLDIER;
    }

    @Nullable
    @Override
    public UUID ownerId() {
        return this.entityData.get(DATA_OWNER).orElse(null);
    }

    @Override
    public void setOwnerId(@Nullable UUID ownerId) {
        this.entityData.set(DATA_OWNER, Optional.ofNullable(ownerId));
    }

    public SoldierBehavior behavior() {
        return behavior;
    }

    @Override
    public int behaviorFlags() {
        return behavior.flags();
    }

    @Override
    public int[] behaviorRadii() {
        int[] radii = new int[4];
        System.arraycopy(behavior.radii(), 0, radii, 0, behavior.radii().length);
        return radii;
    }

    @Override
    public void setBehavior(int flags, int[] radii) {
        boolean wasRanged = behavior.ranged();
        this.behavior = SoldierBehavior.from(flags, radii);
        HiveHeart heart = this.level().isClientSide ? null : findHeart();
        if (heart != null && wasRanged != behavior.ranged()) {
            // Swapping between a bow and a melee weapon: take up the one the setting asks for now.
            onGearChanged(heart, 0);
        }
    }

    @Nullable
    @Override
    public UnitAction action() {
        return action;
    }

    @Override
    public void setAction(@Nullable UnitAction next) {
        // A job ending, or being cancelled, ends the job. Giving the unit another order does not: it is set aside, and
        // comes back when the unit is released. Giving it a new job replaces the old one.
        if (next == null && action != null && action.equals(job)) {
            job = null;
        }
        if (next != null && next.kind().isJob()) {
            job = next;
        }
        this.action = next;
    }

    @Nullable
    @Override
    public UnitAction job() {
        return job;
    }

    @Override
    public boolean resumeJob() {
        return resumeJob;
    }

    @Override
    public void cancelJob() {
        UnitAction ended = job;
        job = null;
        if (ended != null && ended.equals(action)) {
            action = null;
            this.getNavigation().stop();
        }
    }

    @Override
    public void setResumeJob(boolean resume) {
        this.resumeJob = resume;
    }

    @Override
    public int gearVersion() {
        return gearVersion;
    }

    @Override
    public void setGearVersion(int version) {
        this.gearVersion = version;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        saveOwner(tag);
        tag.put("Behavior", behavior.save());
        // The job, and whether the unit was on it, so that it carries on after the game has been closed.
        if (job != null) {
            tag.put("Job", job.save());
            tag.putBoolean("JobActive", job.equals(action));
        }
        tag.putBoolean("ResumeJob", resumeJob);
        if (heartId != null) {
            tag.putUUID(HEART_TAG, heartId);
        }
        tag.putInt(GEAR_VERSION_TAG, gearVersion);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        loadOwner(tag);
        job = tag.contains("Job") ? UnitAction.load(tag.getCompound("Job")) : null;
        resumeJob = !tag.contains("ResumeJob") || tag.getBoolean("ResumeJob");
        if (job != null && tag.getBoolean("JobActive")) {
            action = job;
        }
        if (tag.contains("Behavior")) {
            behavior = SoldierBehavior.load(tag.getCompound("Behavior"));
        }
        if (tag.hasUUID(HEART_TAG)) {
            heartId = tag.getUUID(HEART_TAG);
        }
        gearVersion = tag.getInt(GEAR_VERSION_TAG);
    }

    /** The hive's units make none of the noises of the mob they are built on: no groaning, no hurt or death sounds. */
    @javax.annotation.Nullable
    @Override
    protected net.minecraft.sounds.SoundEvent getAmbientSound() {
        return null;
    }

    @javax.annotation.Nullable
    @Override
    protected net.minecraft.sounds.SoundEvent getHurtSound(net.minecraft.world.damagesource.DamageSource source) {
        return null;
    }

    @javax.annotation.Nullable
    @Override
    protected net.minecraft.sounds.SoundEvent getDeathSound() {
        return null;
    }
}
