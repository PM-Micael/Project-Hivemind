package com.projecthivemind.client;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/** What a construction that has not been set up is to build: each kind leads to its order screen. */
final class ConstructionSiteScreen {
    private ConstructionSiteScreen() {
    }

    /** What the construction at this spot is to build: the order screen of that kind opens, with no workers yet. */
    static void choose(String kind, BlockPos spot) {
        Minecraft minecraft = Minecraft.getInstance();
        // The screens take the ground block under the spot: what a click on the ground would have given them.
        BlockPos ground = spot.below();
        switch (kind) {
            case "staircase" -> minecraft.setScreen(new DigStaircaseScreen(List.of(), ground));
            case "tower" -> minecraft.setScreen(new BuildTowerScreen(List.of(), ground));
            case "tunnel" -> minecraft.setScreen(new BuildTunnelScreen(List.of(), ground));
            default -> ConstructionPicker.start(Component.translatable("message.projecthivemind.construction_pick_bridge"),
                    hit -> Minecraft.getInstance().setScreen(new BuildBridgeScreen(List.of(), hit.getBlockPos()).forSite(spot)));
        }
    }
}
