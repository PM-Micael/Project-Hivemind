package com.projecthivemind.client;

import java.util.function.Consumer;

import javax.annotation.Nullable;

import com.projecthivemind.ProjectHivemind;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Picking a block in the world with the strategy view's cursor, for something the menu asked for (where to put a construction portal, where a
 * bridge ends). The menu is closed, a hint is shown, the block under the cursor is outlined, and the next left click picks it; a right click, or
 * any screen opening, calls it off.
 */
@EventBusSubscriber(modid = ProjectHivemind.MODID, value = Dist.CLIENT)
public final class ConstructionPicker {
    @Nullable
    private static Component hint;
    @Nullable
    private static Consumer<BlockHitResult> callback;
    @Nullable
    private static BlockHitResult hovered;

    private ConstructionPicker() {
    }

    /** Close the menu and start picking: {@code onPick} gets the block and face that were clicked. */
    public static void start(Component prompt, Consumer<BlockHitResult> onPick) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.closeContainer();
        }
        hint = prompt;
        callback = onPick;
        hovered = null;
    }

    public static boolean active() {
        return callback != null;
    }

    /** The block the cursor is over while picking, for the outline. */
    @Nullable
    public static BlockHitResult hovered() {
        return hovered;
    }

    private static void cancel() {
        hint = null;
        callback = null;
        hovered = null;
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        if (!active()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null || !ClientState.hiveMode()) {
            cancel();
            return;
        }
        hovered = HiveSelection.blockUnderCursor(minecraft);
        minecraft.gui.setOverlayMessage(hint, false);
    }

    /** Before the strategy view's own click handling (which would otherwise select or command with it). */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void onMouseButton(InputEvent.MouseButton.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!active() || minecraft.screen != null || event.getAction() != GLFW.GLFW_PRESS || HiveCamera.isRotateMouse(event.getButton())) {
            return;
        }
        event.setCanceled(true);
        if (event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            BlockHitResult hit = HiveSelection.blockUnderCursor(minecraft);
            if (hit != null) {
                Consumer<BlockHitResult> picked = callback;
                cancel();
                picked.accept(hit);
            }
        } else if (event.getButton() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            cancel();
        }
    }

    @SubscribeEvent
    static void onLoggingOut(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        cancel();
    }
}
