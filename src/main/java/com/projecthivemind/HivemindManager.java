
package com.projecthivemind;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.projecthivemind.client.ClientState;
import com.projecthivemind.entity.HiveCollector;
import com.projecthivemind.entity.HiveFeeder;
import com.projecthivemind.entity.HiveHeart;
import com.projecthivemind.entity.HiveTeams;
import com.projecthivemind.entity.SlotConfigs;
import com.projecthivemind.entity.HiveScout;
import com.projecthivemind.entity.HiveSoldier;
import com.projecthivemind.entity.HiveUnit;
import com.projecthivemind.entity.HiveWorker;
import com.projecthivemind.entity.WorkerAutoJobs;
import com.projecthivemind.menu.HiveMenu;
import com.projecthivemind.network.SyncEyesPayload;
import com.projecthivemind.network.SyncHeartHealthPayload;
import com.projecthivemind.network.SyncHivemindPayload;
import com.projecthivemind.network.SyncUnitsPayload;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-side rules for the Hivemind progression. All state changes go through here. */
public final class HivemindManager {
    /** Larva is 30% of normal player size (hitbox and eye height). */
    private static final double LARVA_SCALE_MODIFIER = -0.7D;
    private static final ResourceLocation LARVA_SCALE_ID = ProjectHivemind.id("larva_scale");
    private static final double START_CAMERA_HEIGHT = 10.0D;
    private static final float START_CAMERA_PITCH = 25.0F;
    /** Chunks kept loaded around the Heart in each direction, so the hive keeps running while the camera roams. */
    private static final int FORCED_CHUNK_RADIUS = 1;

    /** True while this class is changing a player's game mode itself, so it does not treat that as the player's choice. */
    private static boolean applyingMode;

    private HivemindManager() {
    }

    static void forceMode(ServerPlayer player, GameType mode) {
        applyingMode = true;
        try {
            player.setGameMode(mode);
        } finally {
            applyingMode = false;
        }
    }

    /**
     * Someone (the player, or a command) is changing the game mode of a player in the hive. In the hive the game mode
     * is managed by the mod (spectator for the camera), so instead of applying it, remember it as the player's real
     * mode. That decides whether the creative-inventory swap is offered: only while the real mode is creative.
     *
     * @return true if the change was taken over and the vanilla change should be cancelled
     */
    public static boolean interceptGameModeChange(ServerPlayer player, GameType requested) {
        HivemindData data = get(player);
        if (applyingMode || data.stage() != HivemindStage.HIVE) {
            return false;
        }
        HivemindData updated = data.withPreviousMode(requested);
        if (requested != GameType.CREATIVE) {
            updated = updated.withNormalInventory(false);
        }
        set(player, updated);
        player.displayClientMessage(Component.translatable("message.projecthivemind.mode_remembered", requested.getLongDisplayName()), true);
        refresh(player);
        return true;
    }

    public static HivemindData get(Player player) {
        return player.getData(ModAttachments.HIVEMIND);
    }

    private static void set(ServerPlayer player, HivemindData data) {
        player.setData(ModAttachments.HIVEMIND, data);
    }

    /** Stage of a player, readable from either side. On the client only the local player's stage is known. */
    @Nullable
    public static HivemindStage stageOf(Player player) {
        if (player.level().isClientSide) {
            return ClientState.stage();
        }
        return get(player).stage();
    }

    public static void sync(ServerPlayer player) {
        HivemindData data = get(player);
        PacketDistributor.sendToPlayer(player, new SyncHivemindPayload(data.stage(), data.normalInventory(), data.canSwapInventory()));
    }

    /** Make the player's attributes and game mode match their saved stage, then tell their client. Safe to call repeatedly. */
    public static void refresh(ServerPlayer player) {
        HivemindData data = get(player);
        setLarvaScale(player, data.stage() == HivemindStage.LARVA);
        if (data.stage() == HivemindStage.HIVE) {
            // While the player plays a scout their body walks the world as an adventurer (it must be solid); otherwise it is the camera.
            GameType wanted = data.normalInventory() ? GameType.CREATIVE : ScoutControl.isControlling(player) ? GameType.ADVENTURE : GameType.SPECTATOR;
            if (player.gameMode.getGameModeForPlayer() != wanted) {
                forceMode(player, wanted);
            }
            setRespawnAtHeart(player);
        }
        sync(player);
    }

    /**
     * Creative players only: swap between the hive and the normal creative inventory, so items can still be spawned
     * in. The server only accepts creative item spawns from a player who really is in creative mode, so this switches
     * the game mode: creative for the normal inventory, spectator for the hive.
     */
    public static void toggleInventoryMode(ServerPlayer player) {
        HivemindData data = get(player);
        if (!data.canSwapInventory()) {
            return;
        }
        set(player, data.withNormalInventory(!data.normalInventory()));
        refresh(player);
    }

    /** How far from a unit the camera stands when the player jumps to it, in blocks. */
    private static final double FOCUS_DISTANCE = 3.0D;

    /**
     * Put the camera 3 blocks from one of the player's units, at its eye height and looking straight at it, keeping the
     * direction the camera was already facing (so the view does not spin round). The tilt is the camera's lowest.
     */
    public static void focusUnit(ServerPlayer player, int unitId) {
        if (get(player).stage() != HivemindStage.HIVE) {
            return;
        }
        if (HivemindManager.findById(player, unitId) instanceof Mob mob && mob.isAlive() && mob instanceof HiveUnit unit
                && player.getUUID().equals(unit.ownerId())) {
            float yaw = player.getYRot();
            double x = mob.getX() + Mth.sin(yaw * Mth.DEG_TO_RAD) * FOCUS_DISTANCE;
            double z = mob.getZ() - Mth.cos(yaw * Mth.DEG_TO_RAD) * FOCUS_DISTANCE;
            // The hive and the unit are held loaded before the camera leaves, or they would stop ticking.
            HiveHeart home = findHeart(player);
            if (home != null) {
                holdHiveChunks(home, true);
                holdUnits(player, home);
            }
            player.teleportTo((ServerLevel) mob.level(), x, mob.getEyeY(), z, yaw, 5.0F);
        }
    }

    /**
     * A team hotkey was pressed: the camera goes to the team's scout, one block above it, or to the next unit in the team's order if the
     * team has no scout. The player's own view angle is kept.
     */
    public static void focusTeam(ServerPlayer player, int team) {
        HiveHeart heart = findHeart(player);
        if (heart == null || get(player).stage() != HivemindStage.HIVE || team < 0 || team >= heart.teamCount()) {
            return;
        }
        Mob first = null;
        Mob scout = null;
        for (UUID id : heart.teams().members(team)) {
            if (findUnit(player, id) instanceof Mob mob && mob instanceof HiveUnit unit && player.getUUID().equals(unit.ownerId())) {
                if (first == null) {
                    first = mob;
                }
                if (unit.kind() == UnitKind.SCOUT) {
                    scout = mob;
                    break;
                }
            }
        }
        Mob target = scout != null ? scout : first;
        if (target == null) {
            return;
        }
        // The hive and the unit are held loaded before the camera leaves, or they would stop ticking.
        holdHiveChunks(heart, true);
        holdUnits(player, heart);
        player.teleportTo((ServerLevel) target.level(), target.getX(), target.getY() + 1.0D, target.getZ(), player.getYRot(), player.getXRot());
    }

    /** Move the camera back above the Hive Heart, keeping the player's own view angle. Hive stage only. */
    public static void returnToHeart(ServerPlayer player) {
        if (get(player).stage() != HivemindStage.HIVE) {
            return;
        }
        HiveHeart heart = findHeart(player);
        if (heart == null || !(heart.level() instanceof ServerLevel level)) {
            player.displayClientMessage(Component.translatable("message.projecthivemind.no_heart"), true);
            return;
        }
        float pitch = Mth.clamp(player.getXRot(), 5.0F, 88.0F);
        double behind = START_CAMERA_HEIGHT / Math.tan(Math.toRadians(pitch));
        float yaw = player.getYRot();
        player.teleportTo(level, heart.getX() + Mth.sin(yaw * Mth.DEG_TO_RAD) * behind, heart.getY() + START_CAMERA_HEIGHT,
                heart.getZ() - Mth.cos(yaw * Mth.DEG_TO_RAD) * behind, yaw, pitch);
    }

    /** Put the camera at this exact place, keeping the player's own view angle. */
    public static void cameraAbove(ServerPlayer player, ServerLevel level, double x, double y, double z) {
        player.teleportTo(level, x, y, z, player.getYRot(), player.getXRot());
    }

    /** Put the camera above and behind a block (a portal), looking down at it, keeping the player's own view angle. */
    public static void snapCamera(ServerPlayer player, ServerLevel level, BlockPos pos) {
        float pitch = Mth.clamp(player.getXRot(), 5.0F, 88.0F);
        double behind = START_CAMERA_HEIGHT / Math.tan(Math.toRadians(pitch));
        float yaw = player.getYRot();
        player.teleportTo(level, pos.getX() + 0.5D + Mth.sin(yaw * Mth.DEG_TO_RAD) * behind, pos.getY() + START_CAMERA_HEIGHT,
                pos.getZ() + 0.5D - Mth.cos(yaw * Mth.DEG_TO_RAD) * behind, yaw, pitch);
    }

    public static void choose(ServerPlayer player, boolean hivemind) {
        if (get(player).stage() != HivemindStage.UNCHOSEN) {
            return;
        }
        if (hivemind) {
            set(player, get(player).withStage(HivemindStage.LARVA));
            player.displayClientMessage(Component.translatable("message.projecthivemind.larva_hint"), true);
        } else {
            set(player, get(player).withStage(HivemindStage.STEVE));
        }
        refresh(player);
    }

    // ---- the Hive Heart ----

    /** The player's Hive Heart entity, or null if they have none or it is not loaded. */
    @Nullable
    public static HiveHeart findHeart(ServerPlayer player) {
        HivemindData data = get(player);
        if (data.heart().isEmpty() || data.heartId().isEmpty()) {
            return null;
        }
        ServerLevel level = player.server.getLevel(data.heart().get().dimension());
        if (level != null && level.getEntity(data.heartId().get()) instanceof HiveHeart heart && heart.isAlive()) {
            return heart;
        }
        return null;
    }

    /** Larva right-clicked a block: plant the Hive Heart next to it and turn the player into the bodyless hivemind. */
    public static void tryPlaceHeart(ServerPlayer player, BlockPos clicked, @Nullable Direction face) {
        HivemindData data = get(player);
        if (data.stage() != HivemindStage.LARVA) {
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos target = clicked.relative(face == null ? Direction.UP : face);
        BlockState existing = level.getBlockState(target);
        if (!existing.canBeReplaced() || !existing.getFluidState().isEmpty()) {
            player.displayClientMessage(Component.translatable("message.projecthivemind.no_room"), true);
            return;
        }

        HiveLevel hiveLevel = HiveLevels.get(1);
        HiveHeart heart = ModEntities.HIVE_HEART.get().create(level);
        if (heart == null) {
            return;
        }
        heart.moveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 0.0F, 0.0F);
        heart.setOwnerId(player.getUUID());
        if (data.savedHive().isPresent()) {
            // A hive that was destroyed comes back as it was: same level, same storage, gear and everything else.
            heart.restoreFromRebirth(data.savedHive().get());
            heart.setOwnerId(player.getUUID());
        } else {
            heart.setHiveLevel(hiveLevel.level());
        }
        heart.setPersistenceRequired();

        setHeartChunksForced(level, target, true);
        level.addFreshEntity(heart);
        level.playSound(null, target, SoundEvents.SCULK_CATALYST_BLOOM, SoundSource.BLOCKS, 1.0F, 0.8F);

        data = data.withSavedHive(Optional.empty());
        set(player, data.withStage(HivemindStage.HIVE)
                .withHeart(GlobalPos.of(level.dimension(), target), heart.getUUID())
                .withPreviousMode(player.gameMode.getGameModeForPlayer()));
        setLarvaScale(player, false);

        // The player entity doubles as the camera: spectator gives free, collision-less flight and
        // makes it invisible. It is not a body any more, so put it above and behind the heart, looking
        // down at it, so the heart starts in the middle of the view. (The player can re-angle it later.)
        forceMode(player, GameType.SPECTATOR);
        float yaw = player.getYRot();
        double behind = START_CAMERA_HEIGHT / Math.tan(Math.toRadians(START_CAMERA_PITCH));
        double cameraX = target.getX() + 0.5D + Mth.sin(yaw * Mth.DEG_TO_RAD) * behind;
        double cameraZ = target.getZ() + 0.5D - Mth.cos(yaw * Mth.DEG_TO_RAD) * behind;
        player.teleportTo(level, cameraX, target.getY() + START_CAMERA_HEIGHT, cameraZ, yaw, START_CAMERA_PITCH);
        setRespawnAtHeart(player);
        player.displayClientMessage(Component.translatable("message.projecthivemind.heart_placed"), true);
        sync(player);
    }

    /**
     * The Heart died: units die and the owner dies with it and comes back as the silverfish larva, but the hive itself (storage, gear,
     * level, quests, settings...) is kept with the player, and the next Heart they plant is that hive again.
     */
    public static void onHeartDestroyed(ServerLevel level, HiveHeart heart) {
        BlockPos center = heart.blockPosition();
        CompoundTag saved = heart.snapshotForRebirth();
        setHeartChunksForced(level, center, false);

        UUID ownerId = heart.ownerId();
        ServerPlayer owner = ownerId == null ? null : level.getServer().getPlayerList().getPlayer(ownerId);
        if (owner == null) {
            return;
        }
        HivemindData data = get(owner);
        for (UUID unitId : data.allUnits()) {
            for (ServerLevel unitLevel : level.getServer().getAllLevels()) {
                Entity unit = unitLevel.getEntity(unitId);
                if (unit != null) {
                    unit.discard();
                }
            }
        }
        releaseUnitTickets(owner);
        set(owner, data.withSavedHive(Optional.of(saved)).collapsed());
        forceMode(owner, data.previousMode().orElse(level.getServer().getDefaultGameType()));
        owner.displayClientMessage(Component.translatable("message.projecthivemind.heart_destroyed"), false);
        refresh(owner);
        // The hivemind dies with its Heart and respawns as the larva, as at the very start.
        owner.kill();
    }

    private static void setHeartChunksForced(ServerLevel level, BlockPos heart, boolean forced) {
        ChunkPos center = new ChunkPos(heart);
        for (int dx = -FORCED_CHUNK_RADIUS; dx <= FORCED_CHUNK_RADIUS; dx++) {
            for (int dz = -FORCED_CHUNK_RADIUS; dz <= FORCED_CHUNK_RADIUS; dz++) {
                level.setChunkForced(center.x + dx, center.z + dz, forced);
            }
        }
    }

    // ---- the hive menu ----

    /** What a job is, in words, for the unit's page of the hive menu. Empty if there is none to speak of. */
    /** "Worker 2": the unit's kind and its place in the list of that kind, as the menus name it. */
    private static Component unitName(ServerLevel level, HiveHeart heart, UnitKind kind, UUID id) {
        Component kindName = Component.translatable("unit." + ProjectHivemind.MODID + "." + kind.name().toLowerCase(java.util.Locale.ROOT));
        ServerPlayer owner = heart.ownerId() == null || level.getServer() == null ? null : level.getServer().getPlayerList().getPlayer(heart.ownerId());
        int number = owner == null ? 0 : slotNumber(owner, kind, id) + 1;
        return number <= 0 ? kindName : Component.translatable("screen.projecthivemind.unit.numbered", kindName, number);
    }

    private static net.minecraft.network.chat.Component describeJob(ServerLevel level, HiveHeart heart, UnitAction job) {
        switch (job.kind()) {
            case DIG:
                if (job.pos() != null && WorkerAutoJobs.isHarvestable(level.getBlockState(job.pos()))) {
                    return Component.translatable("job.projecthivemind.harvest", level.getBlockState(job.pos()).getBlock().getName());
                }
                if (job.pos() != null) {
                    return Component.translatable("job.projecthivemind.mine", level.getBlockState(job.pos()).getBlock().getName());
                }
                break;
            case ATTACK:
                if (job.target() != null) {
                    net.minecraft.world.entity.Entity target = level.getEntity(job.target());
                    return Component.translatable("job.projecthivemind.attack", target == null ? Component.translatable("job.projecthivemind.a_mob") : target.getName());
                }
                break;
            case GUARD:
                if (job.target() != null) {
                    net.minecraft.world.entity.Entity ward = level.getEntity(job.target());
                    Component wardName = ward instanceof HiveUnit wardUnit ? unitName(level, heart, wardUnit.kind(), ward.getUUID()) : Component.translatable("job.projecthivemind.a_unit");
                    return Component.translatable("job.projecthivemind.guard", wardName);
                }
                break;
            case TRAVEL:
                if (job.pos() != null) {
                    return Component.translatable("job.projecthivemind.travel", job.pos().getX(), job.pos().getZ());
                }
                break;
            case BUILD:
                com.projecthivemind.build.Construction building = job.pos() == null ? null : heart.constructions().at(level.dimension(), job.pos());
                return Component.translatable(building != null && building.tower() != null && building.tower().plan().direction() == com.projecthivemind.build.TowerDirection.DOWN
                        ? "job.projecthivemind.build_shaft" : "job.projecthivemind.build_tower");
            default:
                break;
        }
        return Component.empty();
    }

    /** The player confirmed Kill unit on a unit's page: the unit dies (and is replaced by the hive in its next spawning interval, if below the cap). */
    /**
     * The player confirmed killing all their units: every unit that is loaded is killed (their deaths cost the Heart nothing), and the Heart makes new
     * ones as usual. Units in chunks that are not loaded cannot be reached; the player is told how many.
     */
    public static void killAllUnits(ServerPlayer player) {
        if (get(player).stage() != HivemindStage.HIVE) {
            return;
        }
        int killed = 0;
        int missing = 0;
        for (UUID id : List.copyOf(get(player).allUnits())) {
            if (findUnit(player, id) instanceof Mob mob && mob.isAlive()) {
                HivePortals.markFree(id);
                mob.kill();
                killed++;
            } else {
                missing++;
            }
        }
        player.displayClientMessage(Component.translatable(missing > 0 ? "message.projecthivemind.kill_all_missing" : "message.projecthivemind.kill_all", killed, missing), true);
    }

    public static void killUnit(ServerPlayer player, int unitId) {
        if (get(player).stage() == HivemindStage.HIVE && findById(player, unitId) instanceof Mob mob && mob.isAlive()
                && mob instanceof HiveUnit unit && player.getUUID().equals(unit.ownerId())) {
            mob.kill();
        }
    }

    /** The player confirmed cancelling a unit's job (from its page, or its right-click menu). Only for the player's own units. */
    public static void cancelUnitJob(ServerPlayer player, int unitId) {
        if (HivemindManager.findById(player, unitId) instanceof Mob mob && mob.isAlive() && mob instanceof HiveUnit unit
                && player.getUUID().equals(unit.ownerId())) {
            unit.cancelJob();
            HiveHeart heart = findHeart(player);
            if (heart != null && mob instanceof HiveSoldier) {
                // A soldier on a construction as a guard is taken off it.
                heart.constructions().unassignGuard(mob.getUUID());
            }
            if (heart != null) {
                HiveActions.syncActions(player, heart);
            }
        }
    }

    /** The player ticked or unticked "go back to this job" on a unit's page. Only valid with the hive menu open. */
    public static void setJobResume(ServerPlayer player, int unitId, boolean resume) {
        if (!(player.containerMenu instanceof HiveMenu)) {
            return;
        }
        if (HivemindManager.findById(player, unitId) instanceof Mob mob && mob.isAlive() && mob instanceof HiveUnit unit
                && player.getUUID().equals(unit.ownerId())) {
            unit.setResumeJob(resume);
        }
    }

    /** The player told one of their workers to build the wall round the hive out of this block (empty for none). */
    public static void setWorkerWall(ServerPlayer player, int unitId, String item) {
        if (!(HivemindManager.findById(player, unitId) instanceof HiveWorker worker) || !worker.isAlive()
                || !player.getUUID().equals(worker.ownerId())) {
            return;
        }
        ResourceLocation id = item.isEmpty() ? null : ResourceLocation.tryParse(item);
        worker.setWallItem(id == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElse(null));
        if (worker.wallItem() != null) {
            player.displayClientMessage(Component.translatable("message.projecthivemind.wall_started"), true);
        }
    }

    /** The player chose the item one of their workers puts in composters (empty for none). */
    public static void setWorkerCompost(ServerPlayer player, int unitId, String item) {
        if (!(HivemindManager.findById(player, unitId) instanceof HiveFeeder feeder) || !feeder.isAlive()
                || !player.getUUID().equals(feeder.ownerId())) {
            return;
        }
        ResourceLocation id = item.isEmpty() ? null : ResourceLocation.tryParse(item);
        feeder.setCompostItem(id == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElse(null));
        rememberConfig(player, feeder);
        sendUnits(player);
    }

    /** The player chose the block one of their workers fills gaps in the ground with (empty for none). */
    public static void setWorkerFill(ServerPlayer player, int unitId, String item) {
        if (!(HivemindManager.findById(player, unitId) instanceof HiveWorker worker) || !worker.isAlive()
                || !player.getUUID().equals(worker.ownerId())) {
            return;
        }
        ResourceLocation id = item.isEmpty() ? null : ResourceLocation.tryParse(item);
        worker.setFillItem(id == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElse(null));
        rememberConfig(player, worker);
        sendUnits(player);
    }

    /** A collector's planting tasks, for the unit pages; everything else has none. */
    private static SyncUnitsPayload.Task taskOf(Mob mob) {
        if (mob instanceof HiveCollector collector) {
            return new SyncUnitsPayload.Task(itemName(collector.task(HiveCollector.PlantKind.CROP).item()),
                    List.copyOf(collector.task(HiveCollector.PlantKind.CROP).spots()),
                    itemName(collector.task(HiveCollector.PlantKind.SAPLING).item()),
                    List.copyOf(collector.task(HiveCollector.PlantKind.SAPLING).spots()));
        }
        if (mob instanceof HiveWorker worker) {
            // A worker has one thing of the kind: the block it fills gaps with, carried where a collector's seed goes.
            return new SyncUnitsPayload.Task(itemName(worker.fillItem()), List.of(), "", List.of());
        }
        if (mob instanceof HiveFeeder feeder) {
            // A feeder has one thing of the kind: the item it puts in composters, carried where a collector's sapling goes.
            return new SyncUnitsPayload.Task("", List.of(), itemName(feeder.compostItem()), List.of());
        }
        if (mob instanceof HiveScout scout && scout.job() != null && scout.job().kind() == UnitAction.Kind.TRAVEL && scout.job().pos() != null) {
            // A scout sent to a location: the spot it is travelling to, carried where a collector's spots go (the Locations part tells which place it is).
            return new SyncUnitsPayload.Task("", List.of(scout.job().pos()), "", List.of());
        }
        return SyncUnitsPayload.Task.NONE;
    }

    private static String itemName(@Nullable net.minecraft.world.item.Item item) {
        return item == null ? "" : net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
    }

    /**
     * The player set up one of a collector's planting tasks. {@code op} is 0 to choose the item (an item name, empty for
     * none), 1 to add a soil block to plant on, 2 to clear all the blocks, 3 to remove one; add 10 for saplings instead of
     * crops. Only for the player's own collectors, and a block only inside the hive area.
     */
    public static void setCollectorTask(ServerPlayer player, int unitId, int op, String item, BlockPos pos) {
        if (!(HivemindManager.findById(player, unitId) instanceof HiveCollector collector) || !collector.isAlive()
                || !player.getUUID().equals(collector.ownerId())) {
            return;
        }
        HiveHeart heart = findHeart(player);
        HiveCollector.PlantKind kind = op >= 10 ? HiveCollector.PlantKind.SAPLING : HiveCollector.PlantKind.CROP;
        switch (op % 10) {
            case 0 -> {
                net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(item);
                collector.setPlantItem(kind, id == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElse(null));
            }
            case 1 -> {
                if (heart == null || !player.serverLevel().isLoaded(pos) || !HiveArea.containsXZ(heart, pos.getX() + 0.5D, pos.getZ() + 0.5D)) {
                    player.displayClientMessage(Component.translatable("message.projecthivemind.plant_outside"), true);
                } else {
                    collector.addPlantSpot(kind, pos);
                }
            }
            case 2 -> collector.clearPlantSpots(kind);
            case 3 -> collector.removePlantSpot(kind, pos);
            default -> {
            }
        }
        sendUnits(player);
    }

    /** The player set how far around its scout a team keeps together. */
    public static void setTeamRadius(ServerPlayer player, int team, int radius, boolean attack) {
        HiveHeart heart = findHeart(player);
        if (heart != null) {
            if (attack) {
                heart.teams().setAttackRadius(team, radius);
            } else {
                heart.teams().setRadius(team, radius);
            }
            sendUnits(player);
        }
    }

    // ---- unit settings, kept by number ----

    public static SlotConfigs.Config captureConfig(HiveUnit unit) {
        String fill = "";
        String compost = "";
        if (unit instanceof HiveWorker worker) {
            fill = itemName(worker.fillItem());
        } else if (unit instanceof HiveFeeder feeder) {
            compost = itemName(feeder.compostItem());
        }
        return new SlotConfigs.Config(unit.behaviorFlags(), unit.behaviorRadii(), fill, compost);
    }

    private static void applyConfig(HiveUnit unit, SlotConfigs.Config config) {
        unit.setBehavior(config.flags(), config.radii());
        if (unit instanceof HiveWorker worker) {
            worker.setFillItem(itemOf(config.fill()));
        } else if (unit instanceof HiveFeeder feeder) {
            feeder.setCompostItem(itemOf(config.compost()));
        }
    }

    @Nullable
    private static net.minecraft.world.item.Item itemOf(String name) {
        ResourceLocation id = name.isEmpty() ? null : ResourceLocation.tryParse(name);
        return id == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElse(null);
    }

    /** The unit's settings changed: remember them for the number it has in the list of its kind. */
    private static void rememberConfig(ServerPlayer owner, Mob mob) {
        HiveHeart heart = findHeart(owner);
        if (heart == null || !(mob instanceof HiveUnit unit)) {
            return;
        }
        int index = slotNumber(owner, unit.kind(), mob.getUUID());
        if (index >= 0) {
            heart.slotConfigs().put(unit.kind(), index, captureConfig(unit));
        }
    }

    /**
     * Give every unit of the owner that has no number yet one (units from before the numbers were kept get theirs from their place in the
     * list), and forget the numbers of units that are gone.
     */
    private static void ensureNumbers(ServerPlayer owner, HiveHeart heart) {
        HivemindData data = get(owner);
        heart.slotConfigs().keepOnly(data.allUnits());
        for (UnitKind kind : UnitKind.values()) {
            List<UUID> list = data.units().getOrDefault(kind, List.of());
            for (UUID id : list) {
                if (heart.slotConfigs().numberOf(id) < 0) {
                    heart.slotConfigs().setNumber(id, heart.slotConfigs().lowestFree(list, id));
                }
            }
        }
    }

    /**
     * The number (from 0) a unit has among its kind, or -1 if it is not one of the owner's units. It keeps that number for as long as it lives:
     * when another unit dies nobody moves up, and the unit that replaces it takes its number.
     */
    public static int slotNumber(ServerPlayer owner, UnitKind kind, UUID id) {
        HiveHeart heart = findHeart(owner);
        List<UUID> list = get(owner).units().getOrDefault(kind, List.of());
        if (heart == null) {
            return list.indexOf(id);
        }
        ensureNumbers(owner, heart);
        return list.contains(id) ? heart.slotConfigs().numberOf(id) : -1;
    }

    /** The player moved one of their units into a team, or out of all of them (team -1). Only teams the hive's level has, and not the units that work alone. */
    public static void setUnitTeam(ServerPlayer player, int unitId, int team) {
        HiveHeart heart = findHeart(player);
        if (heart == null || !(HivemindManager.findById(player, unitId) instanceof Mob mob) || !mob.isAlive()
                || !(mob instanceof HiveUnit unit) || !player.getUUID().equals(unit.ownerId()) || unit.kind().passive()
                || team < -1 || team >= heart.teamCount()) {
            return;
        }
        if (team < 0) {
            heart.teams().leave(mob.getUUID());
        } else {
            heart.teams().join(mob.getUUID(), team);
        }
        sendUnits(player);
    }

    /** Tell the owner who their units are, for the unit pages of the hive menu. */
    public static void sendUnits(ServerPlayer owner) {
        ServerLevel camera = owner.serverLevel();
        List<SyncUnitsPayload.Entry> entries = new ArrayList<>();
        for (UnitKind kind : UnitKind.values()) {
            List<UUID> ordered = new ArrayList<>(get(owner).units().getOrDefault(kind, List.of()));
            ordered.sort(java.util.Comparator.comparingInt(unitId -> slotNumber(owner, kind, unitId)));
            for (UUID id : ordered) {
                if (findUnit(owner, id) instanceof Mob mob && entries.size() < SyncUnitsPayload.MAX_ENTRIES) {
                    ServerLevel level = (ServerLevel) mob.level();
                    HiveUnit unit = mob instanceof HiveUnit found ? found : null;
                    UnitAction job = unit == null ? null : unit.job();
                    HiveHeart heart = findHeart(owner);
                    Component task = job == null && mob instanceof HiveWorker taskWorker ? taskWorker.taskText() : null;
                    Component text = task != null ? task : job == null || heart == null ? Component.empty() : describeJob(level, heart, job);
                    boolean paused = job != null && !job.equals(unit.action());
                    entries.add(new SyncUnitsPayload.Entry(mob.getId(), kind.ordinal(), text,
                            SyncUnitsPayload.Entry.flags(paused, unit == null || unit.resumeJob(), heart == null ? -1 : heart.teams().teamOf(mob.getUUID())) | (level != camera ? SyncUnitsPayload.Entry.AWAY : 0)
                                    | ((slotNumber(owner, kind, id) + 1) << SyncUnitsPayload.Entry.NUMBER_SHIFT),
                            new SyncUnitsPayload.Vitals(mob.getHealth(), mob.getMaxHealth()), taskOf(mob)));
                }
            }
        }
        // The slots of units that died: a number below the highest one the hive has used, that no living unit has. They stay where they were.
        List<Integer> dead = new ArrayList<>();
        HiveHeart numberHeart = findHeart(owner);
        if (numberHeart != null) {
            for (UnitKind kind : UnitKind.values()) {
                java.util.Set<Integer> alive = new java.util.HashSet<>();
                int highest = -1;
                for (UUID id : get(owner).units().getOrDefault(kind, List.of())) {
                    int number = slotNumber(owner, kind, id);
                    alive.add(number);
                    highest = Math.max(highest, number);
                }
                for (int index : numberHeart.slotConfigs().indices(kind)) {
                    highest = Math.max(highest, index);
                }
                for (int number = 0; number <= highest && dead.size() < 256; number++) {
                    if (!alive.contains(number)) {
                        dead.add(SyncUnitsPayload.deadCode(kind.ordinal(), number + 1));
                    }
                }
            }
        }
        PacketDistributor.sendToPlayer(owner, new SyncUnitsPayload(entries, dead));
        HiveHeart teamHeart = findHeart(owner);
        if (teamHeart != null) {
            List<Integer> radii = new ArrayList<>();
            List<Integer> attackRadii = new ArrayList<>();
            for (int team = 0; team < teamHeart.teamCount(); team++) {
                radii.add(teamHeart.teams().radius(team));
                attackRadii.add(teamHeart.teams().attackRadius(team));
            }
            PacketDistributor.sendToPlayer(owner, new com.projecthivemind.network.SyncTeamPayload(radii, attackRadii));
        }
    }

    /** Tell the owner which enchantments the hive has made available, and which it could learn now (for the enchanting station and the Evolve tab). */
    public static void sendEnchants(ServerPlayer owner, HiveHeart heart) {
        PacketDistributor.sendToPlayer(owner, new com.projecthivemind.network.SyncEnchantsPayload(List.copyOf(heart.unlockedEnchants()),
                com.projecthivemind.HiveEnchanting.readyKeys(heart.getStorage(), heart.unlockedEnchants(), owner.level().registryAccess())));
    }

    public static void openMenu(ServerPlayer player) {
        if (get(player).stage() != HivemindStage.HIVE) {
            return;
        }
        HiveHeart heart = findHeart(player);
        if (heart == null) {
            player.displayClientMessage(Component.translatable("message.projecthivemind.no_heart"), true);
            return;
        }
        player.openMenu(new SimpleMenuProvider(
                (containerId, inventory, ignored) -> HiveMenu.create(containerId, inventory, heart, player),
                Component.translatable("screen.projecthivemind.hive.title")), buf -> {
            buf.writeVarInt(heart.getStorage().getContainerSize());
        });
        sendUnits(player);
        HivePortals.sync(player, heart);
        HiveLocationActions.sync(player, heart);
        sendEnchants(player, heart);
    }

    // ---- units ----

    /**
     * Every interval, from the Heart: make the units the hive is owed. For each kind below its cap, one new unit.
     * For a kind at its cap, if its oldest unit was made before the gear last changed, replace it with a fresh one
     * that has the current gear: so after a swap the hive turns its units over, one per interval, oldest first.
     * Collectors use no gear and are only ever topped up.
     */
    public static void tickUnitSpawning(HiveHeart heart) {
        if (heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null) {
            return;
        }
        HivemindData data = get(owner);
        boolean theirHeart = data.heartId().isPresent() && data.heartId().get().equals(heart.getUUID());
        if (data.stage() != HivemindStage.HIVE || !theirHeart) {
            return;
        }

        for (UnitKind kind : UnitKind.values()) {
            spawnOrRefresh(owner, heart, kind);
        }
    }

    /** Make a unit of this kind if the hive has room for one. */
    private static void spawnOrRefresh(ServerPlayer owner, HiveHeart heart, UnitKind kind) {
        int cap = HiveLevels.get(heart.hiveLevel()).cap(kind);
        if (cap > 0 && get(owner).count(kind) + heart.portals().queued(kind) < cap) {
            createUnit(owner, heart, kind);
        }
    }
    private static final ResourceLocation TURTLE_SHELL_DEFENCE = ProjectHivemind.id("turtle_shell_defence");

    /**
     * Once the hive has consumed a turtle shell (an evolution task) the Heart and every unit have 2 more base armor. Called once a second from
     * the Heart; a unit made after that gets it within the second.
     */
    public static void tickDefence(HiveHeart heart) {
        double on = com.projecthivemind.EvolveTask.defenceBonus(heart.evolveMask());
        applyDefence(heart, on);
        if (heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null) {
            return;
        }
        for (UUID id : get(owner).allUnits()) {
            if (findUnit(owner, id) instanceof Mob unit) {
                applyDefence(unit, on);
            }
        }
    }

    private static void applyDefence(Mob mob, double bonus) {
        AttributeInstance armor = mob.getAttribute(Attributes.ARMOR);
        if (armor == null) {
            return;
        }
        net.minecraft.world.entity.ai.attributes.AttributeModifier current = armor.getModifier(TURTLE_SHELL_DEFENCE);
        if (current != null && current.amount() != bonus) {
            armor.removeModifier(TURTLE_SHELL_DEFENCE);
            current = null;
        }
        if (bonus > 0.0D && current == null) {
            armor.addPermanentModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(TURTLE_SHELL_DEFENCE, bonus,
                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
        }
    }


    /**
     * When the hive's armor or tool slots change, every unit that carries something from them is brought up to date at once (see
     * {@link HiveUnit#onGearChanged}): soldiers put on the new armor and take up the best weapon, workers and scouts pick their tools
     * afresh. No unit is lost for it. Called a few times a second from the Heart.
     */
    public static void tickGearSync(HiveHeart heart) {
        int changed = heart.refreshGearVersions();
        if (changed == 0 || heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null) {
            return;
        }
        for (UUID id : get(owner).allUnits()) {
            Mob unit = findUnit(owner, id);
            if (unit instanceof HiveUnit hiveUnit) {
                hiveUnit.onGearChanged(heart, changed);
            }
        }
    }

    /** What the next interval will do for this kind of unit, for the hive menu to show: spawning below the cap, otherwise idle. */
    public static int spawnStatus(ServerPlayer owner, HiveHeart heart, UnitKind kind) {
        return get(owner).count(kind) + heart.portals().queued(kind) < HiveLevels.get(heart.hiveLevel()).cap(kind) ? HiveMenu.STATUS_SPAWNING : HiveMenu.STATUS_IDLE;
    }

    /** An entity by id in whichever dimension it is in (ids are unique across the whole server). */
    @Nullable
    public static net.minecraft.world.entity.Entity findById(ServerPlayer player, int id) {
        for (ServerLevel level : player.server.getAllLevels()) {
            net.minecraft.world.entity.Entity found = level.getEntity(id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Nullable
    public static Mob findUnit(ServerPlayer owner, UUID id) {
        for (ServerLevel level : owner.server.getAllLevels()) {
            if (level.getEntity(id) instanceof Mob unit && unit.isAlive()) {
                return unit;
            }
        }
        return null;
    }

    /** Make one unit at the Heart, with no cap checks: callers have already decided it should exist. */
    private static void createUnit(ServerPlayer player, HiveHeart heart, UnitKind kind) {
        createUnitAtHeart(player, heart, kind, null);
    }

    /**
     * The settings a unit made at the Heart starts with, for those of its kind that have them: attack hostile mobs in the
     * hive area, clear grass, fell trees, pick up items inside the border, and channel on
     * crops and saplings. Scouts, workers and soldiers all stay inside the border. (Workers do not run from hostile mobs unless the player turns that on.)
     */
    public static SlotConfigs.Config heartDefaults(UnitKind kind) {
        switch (kind) {
            case SCOUT -> {
                com.projecthivemind.ScoutBehavior scout = new com.projecthivemind.ScoutBehavior(false, com.projecthivemind.ScoutBehavior.DEFAULT_RADIUS, true,
                        com.projecthivemind.ScoutBehavior.DEFAULT_RADIUS, true, false, false);
                return new SlotConfigs.Config(scout.flags(), scout.radii(), "", "");
            }
            case WORKER -> {
                com.projecthivemind.WorkerBehavior worker = new com.projecthivemind.WorkerBehavior(false, 8, false, 8, false, true, false, true, false, false, false, true, false, 16, true);
                return new SlotConfigs.Config(worker.flags(), worker.radii(), itemName(ModBlocks.CREEP_BLOCK_ITEM.get()), "");
            }
            case SOLDIER -> {
                com.projecthivemind.SoldierBehavior soldier = new com.projecthivemind.SoldierBehavior(false, true, true, false, true, false);
                return new SlotConfigs.Config(soldier.flags(), soldier.radii(), "", "");
            }
            case COLLECTOR -> {
                return new SlotConfigs.Config(1, new int[4], "", "");
            }
            default -> {
                com.projecthivemind.FeederBehavior feeder = new com.projecthivemind.FeederBehavior(true, false, true, false, true);
                return new SlotConfigs.Config(feeder.flags(), feeder.radii(), "", "");
            }
        }
    }

    /** Make one unit beside the Heart, each kind on its own side. */
    public static void createUnitAtHeart(ServerPlayer player, HiveHeart heart, UnitKind kind, @Nullable SlotConfigs.Config config) {
        createUnitAtHeart(player, heart, kind, config, -1);
    }

    /** The same for a unit that is to have this number (from 0), or -1 for the lowest free one. */
    public static void createUnitAtHeart(ServerPlayer player, HiveHeart heart, UnitKind kind, @Nullable SlotConfigs.Config config, int slot) {
        // Stand each kind on a different side of the heart, just outside its body (which grows with the level).
        double reach = HiveHeart.widthAt(heart.visualLevel()) / 2.0D + 1.0D;
        double x = heart.getX() + (kind == UnitKind.WORKER || kind == UnitKind.FEEDER ? reach : kind == UnitKind.SOLDIER ? -reach : 0.0D);
        double z = heart.getZ() + (kind == UnitKind.COLLECTOR || kind == UnitKind.FEEDER ? reach : kind == UnitKind.SCOUT ? -reach : 0.0D);
        // Made at the Heart a unit has the settings of its number (those of the unit it replaces), or its own if it was given some, or the hive's defaults.
        createUnitAt(player, heart, kind, (ServerLevel) heart.level(), x, heart.getY(), z, config, -1, slot);
    }

    /** Make one unit at this place (in any dimension), with no cap checks: callers have already decided it should exist. */
    public static void createUnitAt(ServerPlayer player, HiveHeart heart, UnitKind kind, ServerLevel level, double x, double y, double z,
            @Nullable SlotConfigs.Config config, int team) {
        createUnitAt(player, heart, kind, level, x, y, z, config, team, -1);
    }

    /** The same for a unit that is to have this number (from 0), or -1 for the lowest free one. */
    public static void createUnitAt(ServerPlayer player, HiveHeart heart, UnitKind kind, ServerLevel level, double x, double y, double z,
            @Nullable SlotConfigs.Config config, int team, int slot) {

        Mob unit = switch (kind) {
            case SCOUT -> ModEntities.HIVE_SCOUT.get().create(level);
            case WORKER -> ModEntities.HIVE_WORKER.get().create(level);
            case SOLDIER -> ModEntities.HIVE_SOLDIER.get().create(level);
            case COLLECTOR -> ModEntities.HIVE_COLLECTOR.get().create(level);
            case FEEDER -> ModEntities.HIVE_FEEDER.get().create(level);
        };
        if (unit == null) {
            return;
        }
        ((HiveUnit) unit).setOwnerId(player.getUUID());
        ((HiveUnit) unit).setGearVersion(heart.gearVersionFor(kind));
        if (unit instanceof HiveCollector collector) {
            collector.setHeartId(heart.getUUID());
        } else if (unit instanceof HiveFeeder feeder) {
            feeder.setHeartId(heart.getUUID());
        } else if (unit instanceof HiveSoldier soldier) {
            // Soldiers spawn wearing and wielding copies of whatever is in the hive's gear slots right now.
            soldier.setHeartId(heart.getUUID());
            HiveEquipment.equipSoldier(soldier, heart);
        } else if (unit instanceof HiveWorker worker) {
            // Workers pick a tool from the hive's slots when they have a job to do.
            worker.setHeartId(heart.getUUID());
        } else if (unit instanceof HiveScout scout) {
            scout.setHeartId(heart.getUUID());
        }
        unit.moveTo(x, y, z, player.getYRot(), 0.0F);
        unit.setPersistenceRequired();
        level.addFreshEntity(unit);

        // Summoning a unit costs the hive 2 saturation (a saturation point is 4 exhaustion, as in the game's own food).
        heart.food().payForUnit();
        ensureNumbers(player, heart);
        set(player, get(player).withUnit(kind, unit.getUUID()));
        // The unit takes the number it was made for (a unit coming back through a portal), or else the lowest number that is free: that of the
        // unit it replaces. Nobody else changes number.
        List<UUID> ofKind = get(player).units().getOrDefault(kind, List.of());
        int number = slot >= 0 && !heart.slotConfigs().isTaken(ofKind, unit.getUUID(), slot) ? slot : heart.slotConfigs().lowestFree(ofKind, unit.getUUID());
        heart.slotConfigs().setNumber(unit.getUUID(), number);
        // And the settings that number had: those the lost unit left, or those it came back with, or the hive's defaults for a number that is new.
        SlotConfigs.Config settings = config != null ? config : heart.slotConfigs().get(kind, number);
        if (settings == null) {
            settings = heartDefaults(kind);
        }
        heart.slotConfigs().put(kind, number, settings);
        // A unit that is not made to work alone starts in the team of the place it came from: the Heart's, or the portal's.
        if (team >= 0 && !kind.passive()) {
            heart.teams().join(unit.getUUID(), Math.min(team, heart.teamCount() - 1));
        }
        applyConfig((HiveUnit) unit, settings);
        sync(player);
    }

    /** Once a second, from the Heart: keep the owner's client told which blocks have units working on them. */
    public static void tickActionSync(HiveHeart heart) {
        if (heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner != null && get(owner).stage() == HivemindStage.HIVE) {
            HiveActions.syncActions(owner, heart);
            // The names of the units (Soldier 1, Soldier 2...) are shown over them in the world, so the list is kept up to date.
            sendUnits(owner);
        }
    }

    /**
     * Several times a second, from the Heart: work out what the hive can see, keep the eyes for the workers' job
     * scans, and tell the owner's client which mobs are in sight so it can hide the rest.
     */
    public static void tickSight(HiveHeart heart) {
        if (heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null || get(owner).stage() != HivemindStage.HIVE) {
            return;
        }
        ServerLevel heartLevel = (ServerLevel) heart.level();
        heart.setSightEyes(HiveSight.eyes(heartLevel, owner, heart));
        // What the owner sees is what is in the camera's dimension, which may not be the Heart's.
        ServerLevel level = owner.serverLevel();
        List<HiveSight.Eye> eyes = level == heartLevel ? heart.sightEyes() : HiveSight.eyes(level, owner, heart);
        // The client fogs terrain by these, so it needs them whenever a unit has moved.
        if (!eyes.equals(heart.syncedEyes())) {
            List<SyncEyesPayload.EyePoint> points = new ArrayList<>();
            for (HiveSight.Eye eye : eyes) {
                points.add(new SyncEyesPayload.EyePoint(eye.position().x, eye.position().y, eye.position().z, (float) eye.radius()));
            }
            PacketDistributor.sendToPlayer(owner, new SyncEyesPayload(points));
        }
        heart.setSyncedEyes(eyes);
    }

    // ---- finding the hive again, and respawning at it ----

    /** A short-lived ticket that loads the Heart's chunks when its owner is in the hive but the Heart is not loaded (just after joining). */
    private static final net.minecraft.server.level.TicketType<ChunkPos> HEART_TICKET =
            net.minecraft.server.level.TicketType.create("projecthivemind_heart", java.util.Comparator.comparingLong(ChunkPos::toLong), 200);

    /**
     * From the player's tick: a hivemind whose Heart is not loaded (the camera is far from it, for instance right after joining) gets
     * the Heart's chunks loaded, so the hive can be controlled from anywhere. Once the Heart ticks it holds its own chunks for good.
     */
    public static void ensureHeartLoaded(ServerPlayer player) {
        HivemindData data = get(player);
        if (data.stage() != HivemindStage.HIVE || data.heart().isEmpty() || findHeart(player) != null) {
            return;
        }
        GlobalPos where = data.heart().get();
        ServerLevel level = player.server.getLevel(where.dimension());
        if (level != null) {
            ChunkPos chunk = new ChunkPos(where.pos());
            level.getChunkSource().addRegionTicket(HEART_TICKET, chunk, 3, chunk);
        }
    }

    /** The place beside the Heart where the player comes back after dying: on the ground a few blocks out, clear of the Heart's body. */
    private static BlockPos respawnSpot(ServerLevel level, BlockPos heart) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            for (int dy = 3; dy >= -3; dy--) {
                BlockPos spot = heart.relative(side, 6).above(dy);
                if (level.hasChunkAt(spot) && level.noCollision(new net.minecraft.world.phys.AABB(spot).inflate(-0.1D).expandTowards(0.0D, 1.0D, 0.0D))
                        && !level.getBlockState(spot.below()).isAir()) {
                    return spot;
                }
            }
        }
        return heart.above(HiveHeart.heightAt(HiveHeart.MAX_VISUAL_LEVEL));
    }

    /** While the player is the hive, dying (or /kill) brings them back beside the Heart, with no bed needed. */
    public static void setRespawnAtHeart(ServerPlayer player) {
        HivemindData data = get(player);
        if (data.stage() != HivemindStage.HIVE || data.heart().isEmpty()) {
            return;
        }
        GlobalPos where = data.heart().get();
        ServerLevel level = player.server.getLevel(where.dimension());
        if (level != null) {
            player.setRespawnPosition(where.dimension(), respawnSpot(level, where.pos()), 0.0F, true, false);
        }
    }

    // ---- keeping the hive running while the camera is in another dimension ----

    /**
     * Force-load the chunks of the hive area (or let them go again). A hive only ticks while its chunks are loaded, and chunks
     * load around the camera, so without this the hive would freeze while the camera follows a unit into the Nether.
     */
    public static void holdHiveChunks(HiveHeart heart, boolean hold) {
        if (!(heart.level() instanceof ServerLevel level)) {
            return;
        }
        net.minecraft.world.phys.AABB box = HiveArea.areaBox(level, heart);
        for (int cx = Mth.floor(box.minX) >> 4; cx <= Mth.floor(box.maxX) >> 4; cx++) {
            for (int cz = Mth.floor(box.minZ) >> 4; cz <= Mth.floor(box.maxZ) >> 4; cz++) {
                level.setChunkForced(cx, cz, hold);
            }
        }
    }

    /** A unit's place, as far as keeping it loaded goes: its dimension and its chunk. */
    public record UnitSpot(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension, ChunkPos chunk) {
    }

    /** The ticket that keeps the chunks around a unit loaded and running. Not saved: the Heart remembers where the units were and asks again. */
    private static final net.minecraft.server.level.TicketType<ChunkPos> UNIT_TICKET =
            net.minecraft.server.level.TicketType.create("projecthivemind_unit", java.util.Comparator.comparingLong(ChunkPos::toLong));
    /** How far the ticket reaches: 3 keeps the unit's chunk and the ones round it running (entity ticking reaches one chunk out). */
    private static final int UNIT_TICKET_REACH = 3;
    private static final java.util.Map<UUID, java.util.Map<UUID, UnitSpot>> HELD_UNITS = new java.util.HashMap<>();
    private static net.minecraft.server.MinecraftServer heldFor;

    private static void setUnitTicket(net.minecraft.server.MinecraftServer server, UnitSpot spot, boolean hold) {
        ServerLevel level = server.getLevel(spot.dimension());
        if (level == null) {
            return;
        }
        if (hold) {
            level.getChunkSource().addRegionTicket(UNIT_TICKET, spot.chunk(), UNIT_TICKET_REACH, spot.chunk());
        } else {
            level.getChunkSource().removeRegionTicket(UNIT_TICKET, spot.chunk(), UNIT_TICKET_REACH, spot.chunk());
        }
    }

    /**
     * Keep every unit running wherever it is: the chunks around each of the owner's units stay loaded (in any dimension, however far
     * from the camera), and move with the unit. A unit that is not loaded right now (after a restart) gets the place the Heart last
     * saw it at, so it loads and can be found again. Tickets of units that are gone are let go.
     */
    public static void holdUnits(ServerPlayer owner, HiveHeart heart) {
        // A new server (another world opened in the same game) starts with no tickets, whatever was held before.
        if (heldFor != owner.server) {
            HELD_UNITS.clear();
            heldFor = owner.server;
        }
        java.util.Map<UUID, UnitSpot> held = HELD_UNITS.computeIfAbsent(owner.getUUID(), key -> new java.util.HashMap<>());
        Set<UUID> units = new HashSet<>(get(owner).allUnits());
        for (UUID id : units) {
            UnitSpot previous = held.get(id);
            if (findUnit(owner, id) instanceof Mob unit) {
                UnitSpot now = new UnitSpot(unit.level().dimension(), unit.chunkPosition());
                if (!now.equals(previous)) {
                    if (previous != null) {
                        setUnitTicket(owner.server, previous, false);
                    }
                    setUnitTicket(owner.server, now, true);
                    held.put(id, now);
                    heart.setUnitSpot(id, now);
                }
            } else if (previous == null && heart.unitSpot(id) != null) {
                // Not loaded: put its chunks back where it was last seen.
                UnitSpot saved = heart.unitSpot(id);
                setUnitTicket(owner.server, saved, true);
                held.put(id, saved);
            }
        }
        for (java.util.Iterator<java.util.Map.Entry<UUID, UnitSpot>> it = held.entrySet().iterator(); it.hasNext();) {
            java.util.Map.Entry<UUID, UnitSpot> entry = it.next();
            if (!units.contains(entry.getKey())) {
                setUnitTicket(owner.server, entry.getValue(), false);
                heart.forgetUnitSpot(entry.getKey());
                it.remove();
            }
        }
    }

    /** Let go of the chunks held for the owner's units (the hive is gone). */
    private static void releaseUnitTickets(ServerPlayer owner) {
        java.util.Map<UUID, UnitSpot> held = HELD_UNITS.remove(owner.getUUID());
        if (held != null) {
            for (UnitSpot spot : held.values()) {
                setUnitTicket(owner.server, spot, false);
            }
        }
    }

    /** From the Heart: the hive area and every unit stay loaded, wherever the camera is, so that nothing in the hive stops working. */
    public static void tickKeepLoaded(HiveHeart heart) {
        if (heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null || get(owner).stage() != HivemindStage.HIVE) {
            return;
        }
        // The hive area is forced loaded for good (it is saved with the world, so it comes back loaded after a restart too).
        if (heart.tickCount % 100 == 0 || heart.tickCount < 10) {
            holdHiveChunks(heart, true);
        }
        if (heart.tickCount % 100 == 0) {
            setRespawnAtHeart(owner);
        }
        holdUnits(owner, heart);
    }

    // ---- natural spawning around the camera ----

    /** How far from the camera chunks take part in spawning, in blocks: vanilla's 128. */
    private static final double SPAWN_DISTANCE_SQR = 16384.0D;
    private static final int SPAWN_CHUNK_RADIUS = 8;
    /** The game scales its mob caps by this: the chunks in a 17 by 17 square. */
    private static final int SPAWN_CAP_DIVISOR = 289;

    /**
     * Natural mob spawning around the hivemind's camera. The game only spawns mobs around players that are not in
     * spectator mode, and the bodyless hivemind always is, so without this the world would go quiet: no hostile mobs
     * to fight (or to survive a night against), no animals. This runs the game's own spawning, with its own rules,
     * caps and light levels, on the chunks within 128 blocks of the camera, once a tick like the game does.
     */
    public static void tickNaturalSpawning(HiveHeart heart) {
        if (heart.ownerId() == null || heart.getServer() == null || !(heart.level() instanceof ServerLevel level)) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        // Only when the game would not: any other player mode already gets the game's own spawning around the player.
        if (owner == null || !owner.isSpectator() || get(owner).stage() != HivemindStage.HIVE || owner.serverLevel() != level
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
            return;
        }
        boolean enemies = level.getServer().isSpawningMonsters();
        boolean friendlies = level.getServer().isSpawningAnimals();
        if (!enemies && !friendlies) {
            return;
        }

        // Spawning takes place around the camera and around every unit of the hive, as the game does it around every player:
        // a unit out exploring at night meets the dark's mobs too, not just whatever is near the camera.
        List<Vec3> centers = new ArrayList<>();
        centers.add(owner.position());
        for (UUID id : get(owner).allUnits()) {
            if (level.getEntity(id) instanceof Mob unit && unit.isAlive()) {
                centers.add(unit.position());
            }
        }
        java.util.Set<Long> seen = new java.util.HashSet<>();
        List<LevelChunk> chunks = new ArrayList<>();
        for (Vec3 around : centers) {
            ChunkPos center = new ChunkPos(Mth.floor(around.x) >> 4, Mth.floor(around.z) >> 4);
            for (int dx = -SPAWN_CHUNK_RADIUS; dx <= SPAWN_CHUNK_RADIUS; dx++) {
                for (int dz = -SPAWN_CHUNK_RADIUS; dz <= SPAWN_CHUNK_RADIUS; dz++) {
                    ChunkPos pos = new ChunkPos(center.x + dx, center.z + dz);
                    double distanceX = pos.getMiddleBlockX() - around.x;
                    double distanceZ = pos.getMiddleBlockZ() - around.z;
                    if (distanceX * distanceX + distanceZ * distanceZ >= SPAWN_DISTANCE_SQR || !seen.add(pos.toLong())) {
                        continue;
                    }
                    LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
                    if (chunk != null && chunk.getFullStatus() == FullChunkStatus.ENTITY_TICKING
                            && level.isNaturalSpawningAllowed(pos) && level.getWorldBorder().isWithinBounds(pos)) {
                        chunks.add(chunk);
                    }
                }
            }
        }
        if (chunks.isEmpty()) {
            return;
        }


        // The game's own per-player mob cap says "no" when no player is close enough, which is always so for a
        // spectator. So the caps are worked out here instead: the same totals, counted over the whole world.
        // The game also removes mobs that are far from every player, so they do not pile up. With only a spectator in the
        // world it never does (it looks for players who are not spectators), so without this the caps fill up with mobs that
        // were left behind in caves and far corners, and nothing new can spawn where it matters. Same rules as the game's:
        // beyond 128 blocks from the camera and every unit a mob goes at once; beyond 32 it may go after 30 quiet seconds.
        // Only mobs within range count toward the caps, as in the game.
        Object2IntOpenHashMap<MobCategory> counts = new Object2IntOpenHashMap<>();
        // Mobs to remove are only collected here: removing one while the world's entity list is being walked corrupts the walk.
        List<Mob> toRemove = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity == null) {
                continue;
            }
            if (entity instanceof Mob mob && (mob.isPersistenceRequired() || mob.requiresCustomPersistence())) {
                continue;
            }
            if (entity instanceof Mob mob) {
                double nearest = Double.MAX_VALUE;
                for (Vec3 around : centers) {
                    nearest = Math.min(nearest, mob.position().distanceToSqr(around));
                }
                if (mob.removeWhenFarAway(nearest)) {
                    if (nearest > 128.0D * 128.0D
                            || (nearest > 32.0D * 32.0D && mob.getNoActionTime() > 600 && level.random.nextInt(800) == 0)) {
                        toRemove.add(mob);
                        continue;
                    }
                }
                if (nearest > SPAWN_DISTANCE_SQR) {
                    continue;
                }
            }
            MobCategory category = entity.getType().getCategory();
            if (category != MobCategory.MISC) {
                counts.addTo(category, 1);
            }
        }
        toRemove.forEach(Mob::discard);
        // Passive animals and the like only get their turn every 20 seconds, as in the game.
        boolean persistent = level.getGameTime() % 400L == 0L;
        Util.shuffle(chunks, level.random);
        // The game's spawning looks for the nearest player who is not a spectator, and does nothing without one. So the
        // camera passes for a normal player for the length of this loop, and is put back before anything else can
        // look. The mode is set directly: no packet goes to the client and no event fires.
        GameType realMode = owner.gameMode.gameModeForPlayer;
        owner.gameMode.gameModeForPlayer = GameType.SURVIVAL;
        try {
            for (LevelChunk chunk : chunks) {
                for (MobCategory category : MobCategory.values()) {
                    if (category == MobCategory.MISC || (category.isFriendly() && !friendlies) || (!category.isFriendly() && !enemies)
                            || (category.isPersistent() && !persistent)) {
                        continue;
                    }
                    // Hostile mobs cannot spawn inside a border: a chunk wholly inside one is not tried for them.
                    if (!category.isFriendly() && HiveSpawnGuard.enabled && chunkInsideBorder(level, chunk)) {
                        continue;
                    }
                    int cap = category.getMaxInstancesPerChunk() * chunks.size() / SPAWN_CAP_DIVISOR;
                    if (counts.getInt(category) >= cap) {
                        continue;
                    }
                    // The game's extra check against a biome's spawn budget (soul sand valleys and the like) is skipped.
                    NaturalSpawner.spawnCategoryForChunk(category, level, chunk, (type, pos, spawnChunk) -> true, (mob, spawnChunk) -> {
                        counts.addTo(category, 1);
                    });
                }
            }
        } finally {
            owner.gameMode.gameModeForPlayer = realMode;
        }
    }

    /** True if all of a chunk is inside a hive border (so nothing hostile can spawn in it). */
    private static boolean chunkInsideBorder(ServerLevel level, LevelChunk chunk) {
        ChunkPos pos = chunk.getPos();
        return HiveHeart.insideAnyBorder(level.dimension(), pos.getMinBlockX(), pos.getMinBlockZ()) && HiveHeart.insideAnyBorder(level.dimension(), pos.getMaxBlockX() + 1.0D, pos.getMinBlockZ())
                && HiveHeart.insideAnyBorder(level.dimension(), pos.getMinBlockX(), pos.getMaxBlockZ() + 1.0D) && HiveHeart.insideAnyBorder(level.dimension(), pos.getMaxBlockX() + 1.0D, pos.getMaxBlockZ() + 1.0D);
    }

    // ---- the level-up quest ----

    /**
     * Experience coming into the hive (from kills, mined blocks and the orbs scouts pick up). As with a player, it first repairs gear with Mending:
     * here the damaged Mending items in the hive's armor and tool slots, one chosen at random each time, as the game does; whatever is left goes on the
     * hivemind's experience bar.
     */
    public static void giveHiveExperience(ServerPlayer owner, @Nullable HiveHeart heart, int xp) {
        int left = xp;
        if (heart != null) {
            List<ItemStack> mending = new ArrayList<>();
            for (net.minecraft.world.SimpleContainer container : List.of(heart.getArmorGear(), heart.getToolGear())) {
                for (int i = 0; i < container.getContainerSize(); i++) {
                    ItemStack stack = container.getItem(i);
                    if (stack.isDamaged() && net.minecraft.world.item.enchantment.EnchantmentHelper.has(stack,
                            net.minecraft.world.item.enchantment.EnchantmentEffectComponents.REPAIR_WITH_XP)) {
                        mending.add(stack);
                    }
                }
            }
            while (left > 0 && !mending.isEmpty()) {
                ItemStack stack = mending.get(owner.getRandom().nextInt(mending.size()));
                int perXp = net.minecraft.world.item.enchantment.EnchantmentHelper.modifyDurabilityToRepairFromXp(owner.serverLevel(), stack, left);
                int repaired = Math.min(perXp, stack.getDamageValue());
                stack.setDamageValue(stack.getDamageValue() - repaired);
                if (perXp > 0 && repaired > 0) {
                    left -= repaired * left / perXp;
                }
                if (!stack.isDamaged() || repaired <= 0) {
                    mending.remove(stack);
                }
            }
        }
        if (left > 0) {
            owner.giveExperiencePoints(left);
        }
    }

    /**
     * A living thing died. If a hive unit killed it, and it was not one of the hive's own, the unit's hive gets the
     * kill for its quest.
     */
    /** Mobs killed by a unit of the hive, whose experience goes to the hive's bar and so is not to drop as orbs as well. */
    private static final Set<UUID> NO_XP_ORBS = new HashSet<>();

    /** True (once) for a mob that a hive unit killed: it drops no experience orbs, the hive got the experience. */
    public static boolean takeNoXpOrbs(UUID victim) {
        return NO_XP_ORBS.remove(victim);
    }

    public static void onKill(LivingEntity victim, DamageSource source) {
        Entity killer = source.getEntity();
        // The body of a player who plays a scout kills for the scout.
        if (killer instanceof ServerPlayer body && ScoutControl.controlled(body) != null) {
            killer = ScoutControl.controlled(body);
        }
        if (killer instanceof HiveUnit unit && victim instanceof Mob && !(victim instanceof HiveUnit) && !(victim instanceof HiveHeart)) {
            HiveHeart heart = unit.findHeart();
            if (heart != null) {
                heart.addKill();
            }
            // The experience the mob would have dropped for a player goes to the hivemind's experience bar (the units are not players, so it would drop nothing).
            if (victim.level() instanceof ServerLevel victimLevel && unit.ownerId() != null) {
                ServerPlayer owner = victimLevel.getServer().getPlayerList().getPlayer(unit.ownerId());
                if (owner != null && get(owner).stage() == HivemindStage.HIVE) {
                    // Some of what a mob drops it only drops for a player (blaze rods, and the like): the unit's kill counts as the owner's, as far as
                    // the loot goes. Its experience is not dropped as orbs, since it goes to the hive's bar below.
                    victim.setLastHurtByPlayer(owner);
                    NO_XP_ORBS.add(victim.getUUID());
                    int xp = ((Mob) victim).getExperienceReward(victimLevel, killer);
                    if (xp > 0) {
                        giveHiveExperience(owner, heart, xp);
                    }
                }
            }
        }
    }

    /**
     * Once a second, from the Heart: work out how far the hive is through its level-up quest, and level it up when
     * every part is done. Logs, coal and iron ingots: everything that comes into the hive's storage counts, and using it up never takes it off.
     * Exploring: every chunk a unit of the hive has stood in counts once, except the chunks of the hive area itself.
     * Kills and survival are counted as they happen (see {@link #onUnitKill} and the age added here).
     */
    public static void tickQuests(HiveHeart heart) {
        HiveLevel.Quest quest = HiveLevels.get(heart.hiveLevel()).quest();
        if (quest == null || heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null || get(owner).stage() != HivemindStage.HIVE) {
            return;
        }
        ServerLevel level = (ServerLevel) heart.level();

        // Time only passes for the quest while its owner is here to live through it.
        heart.addAge(HiveHeart.QUEST_INTERVAL_TICKS);

        int logs = 0;
        int coal = 0;
        int ironIngots = 0;
        int blaze = 0;
        for (int i = 0; i < heart.getStorage().getContainerSize(); i++) {
            ItemStack stack = heart.getStorage().getItem(i);
            if (stack.is(net.minecraft.world.item.Items.COAL)) {
                coal += stack.getCount();
            } else if (stack.is(net.minecraft.world.item.Items.IRON_INGOT)) {
                ironIngots += stack.getCount();
            } else if (stack.is(net.minecraft.world.item.Items.BLAZE_ROD)) {
                blaze += stack.getCount();
            }
            if (stack.is(ItemTags.LOGS)) {
                logs += stack.getCount();
            }
        }
        // Collected means what came into the hive, not what is in it now: melting or using it does not take it off the count.
        heart.setLogsProgress(heart.collected(0, logs, heart.logsProgress(), quest.logs()));
        heart.setCoalProgress(heart.collected(1, coal, heart.coalProgress(), quest.coal()));
        heart.setIronProgress(heart.collected(2, ironIngots, heart.ironProgress(), quest.ironIngots()));
        heart.setBlazeProgress(heart.collected(3, blaze, heart.blazeProgress(), quest.blazeRods()));
        // The Nether counts once the camera or any unit of the hive has been in it.
        if (quest.nether() && !heart.netherEntered()) {
            boolean inNether = owner.serverLevel().dimension() == net.minecraft.world.level.Level.NETHER;
            for (UUID id : get(owner).allUnits()) {
                inNether |= findUnit(owner, id) instanceof Mob unit && unit.level().dimension() == net.minecraft.world.level.Level.NETHER;
            }
            heart.setNetherEntered(inNether);
        }

        AABB area = HiveArea.areaBox(level, heart);
        int areaMinX = Mth.floor(area.minX) >> 4;
        int areaMaxX = Mth.floor(area.maxX - 1.0E-4D) >> 4;
        int areaMinZ = Mth.floor(area.minZ) >> 4;
        int areaMaxZ = Mth.floor(area.maxZ - 1.0E-4D) >> 4;
        for (UUID id : get(owner).allUnits()) {
            if (level.getEntity(id) instanceof Mob unit && unit.isAlive()) {
                heart.setLowestY(Math.min(heart.lowestY(), Mth.floor(unit.getY())));
                ChunkPos chunk = unit.chunkPosition();
                boolean inHiveArea = chunk.x >= areaMinX && chunk.x <= areaMaxX && chunk.z >= areaMinZ && chunk.z <= areaMaxZ;
                if (!inHiveArea) {
                    heart.exploredChunks().add(chunk.toLong());
                }
            }
        }

        if (heart.logsProgress() >= quest.logs() && heart.exploredChunkCount() >= quest.chunks()
                && heart.kills() >= quest.kills() && heart.ageTicks() >= quest.survivalTicks()
                && heart.coalProgress() >= quest.coal() && heart.ironProgress() >= quest.ironIngots()
                && heart.blazeProgress() >= quest.blazeRods() && (!quest.nether() || heart.netherEntered()) && (!quest.dragon() || heart.dragonDefeated())
                && (quest.evolve() == null || quest.evolve().doneIn(heart.evolveMask()))
                && (quest.reachY() == null || heart.lowestY() <= quest.reachY())) {
            levelUp(heart, owner);
        }
    }

    /**
     * The Ender Dragon died in this dimension: every hive that was there (its camera, or any of its units, in that dimension) has defeated it, for
     * the quest to level 6.
     */
    public static void dragonDefeated(ServerPlayer owner, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension) {
        HiveHeart heart = findHeart(owner);
        if (heart == null || heart.dragonDefeated() || get(owner).stage() != HivemindStage.HIVE) {
            return;
        }
        boolean there = owner.serverLevel().dimension().equals(dimension);
        for (UUID id : get(owner).allUnits()) {
            if (!there && findUnit(owner, id) instanceof Mob unit && unit.level().dimension().equals(dimension)) {
                there = true;
            }
        }
        if (there) {
            heart.setDragonDefeated(true);
            owner.displayClientMessage(Component.translatable("message.projecthivemind.dragon_defeated"), false);
        }
    }

    /** The quest is done: the hive moves up one level and gets everything the new level has. */
    private static void levelUp(HiveHeart heart, ServerPlayer owner) {
        setLevel(heart, owner, heart.hiveLevel() + 1);
        owner.sendSystemMessage(Component.translatable("message.projecthivemind.level_up", heart.hiveLevel()));
    }

    /** Put the hive at this level (up or down), with everything that goes with it: its stats, its area and its lights. */
    public static void setLevel(HiveHeart heart, ServerPlayer owner, int newLevel) {
        ServerLevel level = (ServerLevel) heart.level();
        boolean up = newLevel >= heart.hiveLevel();
        heart.setHiveLevel(newLevel);
        // A bigger body: whatever is in the space it now takes is cleared away.
        if (up) {
            heart.clearBody();
        }
        // The hive area is bigger: the lights over it are looked at again at once.
        heart.refreshGlowLights();
        // The storage is a new, bigger container now: a menu that is still open would be looking at the old one.
        if (owner.containerMenu != owner.inventoryMenu) {
            owner.closeContainer();
        }
        level.playSound(null, heart.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0F, up ? 0.8F : 0.5F);
    }

    /**
     * Tell the owner the Heart's health for the health bar: whenever it changes, and once a second regardless, so a
     * client that has just joined gets it too.
     */
    public static void tickHealthSync(HiveHeart heart) {
        if (heart.ownerId() == null || heart.getServer() == null) {
            return;
        }
        ServerPlayer owner = heart.getServer().getPlayerList().getPlayer(heart.ownerId());
        if (owner == null || get(owner).stage() != HivemindStage.HIVE) {
            return;
        }
        float health = heart.getHealth();
        int armor = heart.getArmorValue();
        int foodLevel = heart.food().foodLevel();
        float absorption = heart.getAbsorptionAmount();
        if (health != heart.syncedHealth() || absorption != heart.syncedAbsorption() || armor != heart.syncedArmor() || foodLevel != heart.syncedFood() || heart.tickCount % 20 == 0) {
            heart.setSyncedFood(foodLevel);
            heart.setSyncedArmor(armor);
            heart.setSyncedHealth(health);
            heart.setSyncedAbsorption(absorption);
            PacketDistributor.sendToPlayer(owner, new SyncHeartHealthPayload(health, heart.getMaxHealth(), armor, foodLevel,
                    // A camera in another dimension has no hive border to show (radius -1).
                    owner.serverLevel() == heart.level() ? HiveLevels.get(heart.hiveLevel()).infectionRadius() : -1, heart.blockPosition(), absorption, heart.dehydratorsAllowed()));
        }
    }




    /**
     * The player edited one unit's behaviour settings on its page of the hive menu. Only valid with the hive menu open,
     * and only for the player's own units.
     */
    public static void setUnitBehavior(ServerPlayer player, int unitId, int flags, List<Integer> radii) {
        if (!(player.containerMenu instanceof HiveMenu)) {
            return;
        }
        if (HivemindManager.findById(player, unitId) instanceof Mob mob && mob.isAlive() && mob instanceof HiveUnit unit
                && player.getUUID().equals(unit.ownerId())) {
            // Every kind's settings clamp a bad radius, so a bad client cannot set a silly one.
            int[] padded = new int[4];
            for (int i = 0; i < Math.min(4, radii.size()); i++) {
                padded[i] = radii.get(i);
            }
            unit.setBehavior(flags, padded);
            rememberConfig(player, mob);
        }
    }

    /** The client reports which units the player has selected; those follow orders only, not the hive's defaults. */
    public static void setSelection(ServerPlayer player, List<Integer> unitIds) {
        HiveHeart heart = findHeart(player);
        if (heart != null) {
            heart.setSelectedUnits(Set.copyOf(unitIds));
        }
    }


    /** When each unit's owner was last told it is being hurt (by game time), so a fight is one notice every few seconds, not a stream. */
    private static final java.util.Map<UUID, Long> LAST_HURT_NOTICE = new java.util.HashMap<>();
    private static final long HURT_NOTICE_INTERVAL = 100L;

    /**
     * A unit of the hive took damage: its owner is told, wherever the unit is (this does not depend on the unit being in view of the
     * camera). The notice names the unit, says how far it is from the camera and how many hearts it has left, and sounds a bell.
     */
    public static void onUnitHurt(Mob unit) {
        if (!(unit instanceof HiveUnit hiveUnit) || hiveUnit.ownerId() == null || unit.level().getServer() == null) {
            return;
        }
        ServerPlayer owner = unit.level().getServer().getPlayerList().getPlayer(hiveUnit.ownerId());
        if (owner == null || get(owner).stage() != HivemindStage.HIVE) {
            return;
        }
        long now = unit.level().getGameTime();
        Long last = LAST_HURT_NOTICE.get(unit.getUUID());
        if (last != null && now - last < HURT_NOTICE_INTERVAL) {
            return;
        }
        LAST_HURT_NOTICE.put(unit.getUUID(), now);
        UnitKind kind = hiveUnit.kind();
        int number = slotNumber(owner, kind, unit.getUUID()) + 1;
        Component name = Component.translatable("screen.projecthivemind.unit.numbered",
                Component.translatable("unit." + ProjectHivemind.MODID + "." + kind.name().toLowerCase(java.util.Locale.ROOT)), Math.max(1, number));
        int distance = (int) owner.position().distanceTo(unit.position());
        int hearts = (int) Math.ceil(unit.getHealth() / 2.0F);
        owner.displayClientMessage(Component.translatable("message.projecthivemind.unit_hurt", name, distance, hearts), true);
        owner.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.8F, 0.7F);
    }

    /** A unit died: free its owner's slot so they can spawn a replacement. */
    /** What it costs the Heart when one of its units dies: 4 health points, 2 hearts. */
    public static final float UNIT_DEATH_DAMAGE = 4.0F;

    public static void onUnitDied(ServerLevel level, Mob unit) {
        if (!(unit instanceof HiveUnit hiveUnit) || hiveUnit.ownerId() == null) {
            return;
        }
        LAST_HURT_NOTICE.remove(unit.getUUID());
        boolean summoned = HivePortals.consumeSummoned(unit.getUUID());
        // A unit that is gone is out of its team.
        HiveHeart teamHeart = hiveUnit.findHeart();
        int deadTeam = teamHeart == null ? -1 : teamHeart.teams().teamOf(unit.getUUID());
        if (teamHeart != null) {
            teamHeart.teams().leave(unit.getUUID());
        }
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(hiveUnit.ownerId());
        if (owner == null) {
            return;
        }
        // Losing a unit hurts the hive: the Heart loses 2 hearts. Armor and invulnerability do not count, it is exactly that.
        // (When the Heart itself was destroyed it is not alive, and its units dying with it cost it nothing.)
        HiveHeart heart = hiveUnit.findHeart();
        if (heart != null && heart.isAlive() && !summoned) {
            heart.invulnerableTime = 0;
            heart.hurt(level.damageSources().genericKill(), UNIT_DEATH_DAMAGE);
        }
        // The settings stay with the numbers: make sure each number's settings are remembered (a unit never edited has not been), then, once this
        // one is out of the list, every unit after it takes the settings of its new number.
        // The unit's number and settings are kept: whatever takes its place (the Heart's replacement, or a portal bringing it back) is that number
        // again, with those settings. Nobody else changes number.
        int number = -1;
        if (heart != null) {
            number = slotNumber(owner, hiveUnit.kind(), unit.getUUID());
            if (number >= 0) {
                heart.slotConfigs().put(hiveUnit.kind(), number, captureConfig(hiveUnit));
            }
            heart.slotConfigs().forget(unit.getUUID());
        }
        set(owner, get(owner).withoutUnit(hiveUnit.kind(), unit.getUUID()));
        // A portal set to resummon brings its own team's dead back through it, ahead of the Heart making replacements.
        if (heart != null && heart.isAlive() && !summoned && deadTeam >= 0) {
            HivePortals.resummonDeath(owner, heart, hiveUnit.kind(), deadTeam, number);
        }
        sync(owner);
    }

    private static void setLarvaScale(ServerPlayer player, boolean larva) {
        AttributeInstance scale = player.getAttribute(Attributes.SCALE);
        if (scale == null) {
            return;
        }
        if (larva && !scale.hasModifier(LARVA_SCALE_ID)) {
            scale.addPermanentModifier(new AttributeModifier(LARVA_SCALE_ID, LARVA_SCALE_MODIFIER, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        } else if (!larva) {
            scale.removeModifier(LARVA_SCALE_ID);
        }
    }
}
