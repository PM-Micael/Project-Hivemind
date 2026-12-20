package com.projecthivemind.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.projecthivemind.ProjectHivemind;
import com.projecthivemind.build.BridgeJob;
import com.projecthivemind.build.TowerDirection;
import com.projecthivemind.build.TowerMaterial;
import com.projecthivemind.build.TowerPlan;
import com.projecthivemind.build.TowerSet;
import com.projecthivemind.build.TowerShape;
import com.projecthivemind.entity.HiveWorker;
import com.projecthivemind.network.SyncConstructionsPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * A projection of what each construction will look like when it is done, drawn in the world: the blocks it will place as see-through ghosts
 * (walls and stairs of a tower, the deck and fences of a bridge, the floor of a tunnel), and what it will dig out as an outlined box. What the
 * world already has of it is left out, so the ghost shrinks as the workers build. It is worked out from the settings the server sends (the same
 * plans the workers follow), once for each, and only what is near the camera is drawn.
 */
@EventBusSubscriber(modid = ProjectHivemind.MODID, value = Dist.CLIENT)
public final class ConstructionProjection {
    /** Ghosts further than this from the camera are not drawn. */
    private static final double RANGE = 96.0D;
    /** The most ghost blocks drawn in one frame (the nearest ones are not picked out: it is the first in the list), so a huge tower costs what a small one does. */
    private static final int MAX_BLOCKS = 2500;
    private static final float ALPHA = 0.4F;

    /** What a construction will place and dig. */
    private record Projection(List<BlockPos> positions, List<BlockState> states, List<AABB> digs) {
    }

    private record Key(String dimension, BlockPos pos, CompoundTag config) {
    }

    private static final Map<Key, Projection> CACHE = new HashMap<>();

    private ConstructionProjection() {
    }

    @SubscribeEvent
    static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || event.getPoseStack() == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || ClientConstructions.all().isEmpty()) {
            CACHE.clear();
            return;
        }
        String dimension = minecraft.level.dimension().location().toString();
        Vec3 camera = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        MultiBufferSource ghosts = type -> new Ghost(buffers.getBuffer(RenderType.translucentMovingBlock()), ALPHA);
        // The boxes are drawn after every ghost block: asking the buffers for another kind of vertices ends the one before it.
        List<AABB> boxes = new ArrayList<>();

        Set<Key> alive = new HashSet<>();
        int drawn = 0;
        double rangeSquared = RANGE * RANGE;
        for (SyncConstructionsPayload.Info info : ClientConstructions.all()) {
            if (!info.dimension().equals(dimension) || info.kind() == SyncConstructionsPayload.Info.SITE || info.state() == 2) {
                continue;
            }
            Key key = new Key(info.dimension(), info.pos(), info.config());
            alive.add(key);
            Projection projection = CACHE.computeIfAbsent(key, k -> build(info));
            if (projection == null) {
                continue;
            }
            for (int i = 0; i < projection.positions().size() && drawn < MAX_BLOCKS; i++) {
                BlockPos pos = projection.positions().get(i);
                BlockState state = projection.states().get(i);
                if (pos.distToCenterSqr(camera) > rangeSquared || minecraft.level.getBlockState(pos).is(state.getBlock())) {
                    continue;
                }
                poseStack.pushPose();
                poseStack.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
                minecraft.getBlockRenderer().renderSingleBlock(state, poseStack, ghosts, net.minecraft.client.renderer.LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                poseStack.popPose();
                drawn++;
            }
            for (AABB dig : projection.digs()) {
                if (dig.getCenter().distanceToSqr(camera) <= rangeSquared * 2.0D) {
                    boxes.add(dig.move(-camera.x, -camera.y, -camera.z));
                }
            }
        }
        CACHE.keySet().retainAll(alive);
        buffers.endBatch(RenderType.translucentMovingBlock());
        if (!boxes.isEmpty()) {
            VertexConsumer lines = buffers.getBuffer(RenderType.lines());
            for (AABB box : boxes) {
                LevelRenderer.renderLineBox(poseStack, lines, box, 1.0F, 0.55F, 0.2F, 0.9F);
            }
            RenderSystem.disableDepthTest();
            buffers.endBatch(RenderType.lines());
            RenderSystem.enableDepthTest();
        }
    }

    @SubscribeEvent
    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        CACHE.clear();
    }

    // ---- working out what a construction will be ----

    @Nullable
    private static Projection build(SyncConstructionsPayload.Info info) {
        try {
            CompoundTag config = info.config();
            return switch (info.kind()) {
                case 0 -> bridge(config);
                case 1 -> stairs(config);
                case 2 -> tower(config);
                default -> null;
            };
        } catch (RuntimeException e) {
            return null; // settings that make no sense: nothing is shown
        }
    }

    @Nullable
    private static Item item(CompoundTag config, String key) {
        ResourceLocation id = config.contains(key) ? ResourceLocation.tryParse(config.getString(key)) : null;
        return id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
    }

    @Nullable
    private static Projection tower(CompoundTag config) {
        BlockPos base = NbtUtils.readBlockPos(config, "Base").orElse(null);
        if (base == null) {
            return null;
        }
        TowerPlan plan = new TowerPlan(base, TowerShape.byIndex(config.getInt("Shape")), TowerDirection.byIndex(config.getInt("Direction")),
                config.getInt("Height"), config.getBoolean("Walls"), false);
        // The first material chosen shows what it looks like.
        int materials = config.getInt("Materials");
        TowerMaterial material = TowerMaterial.WOOD;
        for (TowerMaterial candidate : TowerMaterial.values()) {
            if (TowerSet.has(materials, candidate)) {
                material = candidate;
                break;
            }
        }
        Item customItem = com.projecthivemind.build.Construction.customItem(config.getString("CustomBlock"));
        Item customStairs = customItem == null ? null : TowerSet.stairsFor(customItem);
        if (material == TowerMaterial.CUSTOM && (customItem == null || customStairs == null)) {
            material = TowerMaterial.WOOD;
        }
        Block wall = material == TowerMaterial.CUSTOM ? HiveWorker.fillBlock(customItem) : switch (material) {
            case COBBLESTONE -> Blocks.COBBLESTONE;
            case DEEPSLATE -> Blocks.COBBLED_DEEPSLATE;
            default -> Blocks.OAK_PLANKS;
        };
        Block stairs = material == TowerMaterial.CUSTOM ? ((net.minecraft.world.item.BlockItem) customStairs).getBlock() : switch (material) {
            case COBBLESTONE -> Blocks.COBBLESTONE_STAIRS;
            case DEEPSLATE -> Blocks.COBBLED_DEEPSLATE_STAIRS;
            default -> Blocks.OAK_STAIRS;
        };
        List<BlockPos> positions = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        AABB dig = null;
        for (TowerPlan.Placement placement : plan.placements()) {
            switch (placement.kind()) {
                case BLOCK -> {
                    positions.add(placement.pos());
                    states.add(wall.defaultBlockState());
                }
                case STAIR -> {
                    BlockState state = stairs.defaultBlockState();
                    if (placement.facing() != null && placement.facing().getAxis().isHorizontal()) {
                        state = state.setValue(StairBlock.FACING, placement.facing());
                    }
                    positions.add(placement.pos());
                    states.add(state);
                }
                case DIG -> dig = dig == null ? new AABB(placement.pos()) : dig.minmax(new AABB(placement.pos()));
                default -> {
                }
            }
        }
        return new Projection(positions, states, dig == null ? List.of() : List.of(dig));
    }

    @Nullable
    private static Projection bridge(CompoundTag config) {
        BlockPos start = NbtUtils.readBlockPos(config, "Start").orElse(null);
        Item deck = item(config, "Deck");
        if (start == null || deck == null || config.getBoolean("Generator") || config.getBoolean("Portal")) {
            return null;
        }
        BridgeJob job;
        if (config.getInt("TunnelSize") > 0) {
            job = BridgeJob.tunnel(start, Direction.from2DDataValue(config.getInt("Direction") & 3), config.getInt("Length"), deck, config.getInt("TunnelSize"));
        } else {
            BlockPos dest = NbtUtils.readBlockPos(config, "Dest").orElse(null);
            if (dest == null) {
                return null;
            }
            job = new BridgeJob(start, dest, deck, item(config, "Fence"), config.getBoolean("Torches"), config.getInt("Width"));
        }
        Block deckBlock = HiveWorker.fillBlock(deck);
        Item fenceItem = item(config, "Fence");
        Block fenceBlock = fenceItem == null ? null : HiveWorker.fenceBlock(fenceItem);
        List<BlockPos> positions = new ArrayList<>();
        List<BlockState> states = new ArrayList<>();
        AABB dig = null;
        for (BridgeJob.Placement placement : job.placements()) {
            switch (placement.kind()) {
                case DECK -> {
                    if (deckBlock != null) {
                        positions.add(placement.pos());
                        states.add(deckBlock.defaultBlockState());
                    }
                }
                case FENCE -> {
                    if (fenceBlock != null) {
                        positions.add(placement.pos());
                        states.add(fenceBlock.defaultBlockState());
                    }
                }
                case DIG -> dig = dig == null ? new AABB(placement.pos()) : dig.minmax(new AABB(placement.pos()));
                default -> {
                }
            }
        }
        return new Projection(positions, states, dig == null ? List.of() : List.of(dig));
    }

    /** A staircase has nothing to place: it is the passage it digs, three blocks high, one box for each step. */
    @Nullable
    private static Projection stairs(CompoundTag config) {
        BlockPos start = NbtUtils.readBlockPos(config, "Start").orElse(null);
        if (start == null) {
            return null;
        }
        Direction along = Direction.from2DDataValue(config.getInt("Direction") & 3);
        int stopY = config.getInt("StopY");
        List<AABB> digs = new ArrayList<>();
        for (int step = 0; step < 256; step++) {
            BlockPos floor = start.relative(along, step).below(step);
            if (floor.getY() < stopY) {
                break;
            }
            digs.add(new AABB(floor.getX(), floor.getY(), floor.getZ(), floor.getX() + 1, floor.getY() + 3, floor.getZ() + 1));
        }
        return new Projection(List.of(), List.of(), digs);
    }

    /** Draws a block's quads see-through: every colour it is given has its alpha scaled down. */
    private static final class Ghost implements VertexConsumer {
        private final VertexConsumer target;
        private final float alpha;

        Ghost(VertexConsumer target, float alpha) {
            this.target = target;
            this.alpha = alpha;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            target.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            target.setColor(red, green, blue, (int) (alpha * this.alpha));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            target.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            target.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            target.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            target.setNormal(x, y, z);
            return this;
        }
    }
}
