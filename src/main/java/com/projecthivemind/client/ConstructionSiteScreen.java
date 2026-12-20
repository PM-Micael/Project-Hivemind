package com.projecthivemind.client;

import com.projecthivemind.network.SyncConstructionsPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/**
 * What a construction portal that has not been set up is to build: a short list of kinds, each leading to its order screen. Also the one place
 * that opens the settings of a construction block (a left click on it): the order screen of what it builds, or this list if it builds nothing yet.
 */
public class ConstructionSiteScreen extends Screen {
    private static final int WIDTH = 260;
    private static final int ROW = 28;
    private static final String[] KINDS = {"staircase", "tower", "tunnel", "bridge"};

    private final BlockPos portal;

    public ConstructionSiteScreen(BlockPos portal) {
        super(Component.translatable("screen.projecthivemind.constructions.choose"));
        this.portal = portal.immutable();
    }

    /** Open the settings of this construction block. */
    public static void configure(Minecraft minecraft, SyncConstructionsPayload.Info info) {
        BlockPos pos = info.pos();
        CompoundTag config = info.config();
        switch (info.kind()) {
            case SyncConstructionsPayload.Info.SITE -> minecraft.setScreen(new ConstructionSiteScreen(pos));
            case 0 -> {
                if (config.getInt("TunnelSize") > 0) {
                    minecraft.setScreen(new BuildTunnelScreen(pos, config));
                } else if (config.getBoolean("Portal")) {
                    minecraft.gui.setOverlayMessage(Component.translatable("message.projecthivemind.nether_portal_no_options"), false);
                } else if (config.getBoolean("Generator")) {
                    minecraft.gui.setOverlayMessage(Component.translatable("message.projecthivemind.generator_no_options"), false);
                } else {
                    minecraft.setScreen(new BuildBridgeScreen(pos, config));
                }
            }
            case 1 -> minecraft.setScreen(new DigStaircaseScreen(pos, config));
            default -> minecraft.setScreen(new BuildTowerScreen(pos, config));
        }
    }

    /** What the portal at this block is to build: the order screen of that kind opens, with no workers yet. */
    static void choose(String kind, BlockPos portal) {
        Minecraft minecraft = Minecraft.getInstance();
        // The screens take the ground block under the portal: that is what a click on the ground would have given them.
        BlockPos ground = portal.below();
        switch (kind) {
            case "staircase" -> minecraft.setScreen(new DigStaircaseScreen(java.util.List.of(), ground));
            case "tower" -> minecraft.setScreen(new BuildTowerScreen(java.util.List.of(), ground));
            case "tunnel" -> minecraft.setScreen(new BuildTunnelScreen(java.util.List.of(), ground));
            default -> ConstructionPicker.start(Component.translatable("message.projecthivemind.construction_pick_bridge"),
                    hit -> Minecraft.getInstance().setScreen(new BuildBridgeScreen(java.util.List.of(), hit.getBlockPos()).forSite(portal)));
        }
    }

    private int panelHeight() {
        return 52 + KINDS.length * ROW + 12;
    }

    @Override
    protected void init() {
        int left = (width - WIDTH) / 2;
        int top = (height - panelHeight()) / 2;
        for (int i = 0; i < KINDS.length; i++) {
            String kind = KINDS[i];
            Button button = addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.construct." + kind), pressed -> choose(kind, portal))
                    .bounds(left + 12, top + 32 + i * ROW, WIDTH - 24, 22).build());
            button.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.construct." + kind + ".about")));
        }
        addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.tower.cancel"), button -> onClose())
                .bounds(left + 12, top + 32 + KINDS.length * ROW + 2, WIDTH - 24, 20).build());
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        int left = (width - WIDTH) / 2;
        int top = (height - panelHeight()) / 2;
        HiveStyle.panel(graphics, left, top, WIDTH, panelHeight());
        graphics.drawString(font, title, left + 12, top + 12, HiveStyle.LABEL, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
