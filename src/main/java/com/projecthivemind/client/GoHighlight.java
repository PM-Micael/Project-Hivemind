package com.projecthivemind.client;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** The block the camera was just sent to by a Go button: outlined in green for two seconds, so it is easy to find. */
public final class GoHighlight {
    private static final long DURATION_MS = 2000L;
    private static String dimension = "";
    @Nullable
    private static BlockPos pos;
    private static long until;

    private GoHighlight() {
    }

    public static void show(String dimensionName, BlockPos block) {
        dimension = dimensionName;
        pos = block.immutable();
        until = System.currentTimeMillis() + DURATION_MS;
    }

    /** The block to outline now (it is in the camera's dimension and the two seconds are not over), or null. */
    @Nullable
    public static BlockPos active() {
        Minecraft minecraft = Minecraft.getInstance();
        if (pos == null || System.currentTimeMillis() > until || minecraft.level == null
                || !minecraft.level.dimension().location().toString().equals(dimension)) {
            return null;
        }
        return pos;
    }
}
