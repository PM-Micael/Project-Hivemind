package com.projecthivemind.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.projecthivemind.entity.HiveCollector;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Picking what a collector plants: every seed or crop (or, for the saplings task, every sapling) that can be planted, as a grid of icons. Click one to choose it;
 * the buttons under the grid clear the choice, or cancel. Shown over the hive menu, which comes back afterwards.
 */
public class SeedPickerScreen extends Screen {
    private static final int CELL = 22;
    private static final int COLUMNS = 8;
    private static final int PADDING = 12;
    /** How many rows of the grid show at once; a longer list scrolls with the mouse wheel. */
    private static final int MAX_ROWS = 7;
    private int scrollRow;

    private final Screen parent;
    private final Consumer<Item> onPick;
    /** What the list can hold, and the part of it that matches what is typed in the search box. */
    private final List<Item> all = new ArrayList<>();
    private final List<Item> seeds = new ArrayList<>();
    private EditBox search;
    /** Where the grid starts under the panel's top: the title, then the search box. */
    private static final int GRID_TOP = 48;

    /** @param onPick called with the chosen seed, or null to clear it */
    public SeedPickerScreen(Screen parent, HiveCollector.PlantKind kind, Consumer<Item> onPick) {
        this(parent, Component.translatable(kind == HiveCollector.PlantKind.SAPLING ? "screen.projecthivemind.sapling.title" : "screen.projecthivemind.seed.title"),
                item -> HiveCollector.plantBlock(kind, item) != null, onPick);
    }

    /** A picker for anything: the title, which items are in the list, and what to do with the choice. */
    public SeedPickerScreen(Screen parent, Component title, Predicate<Item> filter, Consumer<Item> onPick) {
        super(title);
        this.parent = parent;
        this.onPick = onPick;
        for (Item item : BuiltInRegistries.ITEM) {
            if (filter.test(item)) {
                all.add(item);
            }
        }
        seeds.addAll(all);
    }

    /** Keep the items whose name, or registry name, has what was typed in it. */
    private void applySearch(String text) {
        String needle = text.trim().toLowerCase(java.util.Locale.ROOT);
        seeds.clear();
        for (Item item : all) {
            if (needle.isEmpty() || new ItemStack(item).getHoverName().getString().toLowerCase(java.util.Locale.ROOT).contains(needle)
                    || BuiltInRegistries.ITEM.getKey(item).getPath().contains(needle.replace(' ', '_'))) {
                seeds.add(item);
            }
        }
        scrollRow = 0;
    }

    private int panelWidth() {
        return COLUMNS * CELL + PADDING * 2;
    }

    private int panelHeight() {
        // The size of the whole list, not the matches, so the panel does not jump about as it is searched.
        int rows = Math.min(MAX_ROWS, (all.size() + COLUMNS - 1) / COLUMNS);
        return GRID_TOP + rows * CELL + 40;
    }

    private int left() {
        return (width - panelWidth()) / 2;
    }

    private int top() {
        return (height - panelHeight()) / 2;
    }

    @Override
    protected void init() {
        String previous = search == null ? "" : search.getValue();
        search = addRenderableWidget(new EditBox(font, left() + PADDING, top() + 24, panelWidth() - PADDING * 2, 16, Component.translatable("screen.projecthivemind.search")));
        search.setHint(Component.translatable("screen.projecthivemind.search").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        search.setResponder(this::applySearch);
        search.setValue(previous);
        setInitialFocus(search);
        int buttonY = top() + panelHeight() - 28;
        int half = (panelWidth() - PADDING * 2 - 4) / 2;
        addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.seed.none"), button -> choose(null))
                .bounds(left() + PADDING, buttonY, half, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose())
                .bounds(left() + PADDING + half + 4, buttonY, half, 20).build());
    }

    private void choose(@Nullable Item item) {
        onPick.accept(item);
        minecraft.setScreen(parent);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    /** The seed under the mouse, or null. */
    @Nullable
    private Item seedAt(double mouseX, double mouseY) {
        double x = mouseX - (left() + PADDING);
        double y = mouseY - (top() + GRID_TOP);
        if (x < 0 || y < 0 || x >= COLUMNS * CELL) {
            return null;
        }
        int row = (int) (y / CELL);
        if (row >= MAX_ROWS) {
            return null;
        }
        int index = (row + scrollRow) * COLUMNS + (int) (x / CELL);
        return index >= 0 && index < seeds.size() ? seeds.get(index) : null;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Item item = seedAt(mouseX, mouseY);
        if (item != null && button == 0) {
            choose(item);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        HiveStyle.panel(graphics, left(), top(), panelWidth(), panelHeight());
        graphics.drawString(font, title, left() + PADDING, top() + 10, HiveStyle.LABEL, false);
        Item hovered = seedAt(mouseX, mouseY);
        for (int i = scrollRow * COLUMNS; i < seeds.size() && i < (scrollRow + MAX_ROWS) * COLUMNS; i++) {
            int x = left() + PADDING + (i % COLUMNS) * CELL;
            int y = top() + GRID_TOP + (i / COLUMNS - scrollRow) * CELL;
            graphics.fill(x, y, x + CELL - 2, y + CELL - 2, seeds.get(i) == hovered ? 0xFF6B2A2A : 0xFF3A2424);
            graphics.renderItem(new ItemStack(seeds.get(i)), x + 2, y + 2);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        Item hovered = seedAt(mouseX, mouseY);
        if (hovered != null) {
            graphics.renderTooltip(font, new ItemStack(hovered), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int rows = (seeds.size() + COLUMNS - 1) / COLUMNS;
        scrollRow = Math.max(0, Math.min(Math.max(0, rows - MAX_ROWS), scrollRow - (int) Math.signum(scrollY)));
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
