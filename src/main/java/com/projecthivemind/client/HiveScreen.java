package com.projecthivemind.client;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.projecthivemind.HiveLevel;
import com.projecthivemind.HiveLevels;
import com.projecthivemind.FeederBehavior;
import com.projecthivemind.SoldierBehavior;
import com.projecthivemind.UnitKind;
import com.projecthivemind.entity.HiveCollector;
import com.projecthivemind.WorkerBehavior;
import com.projecthivemind.menu.HiveMenu;
import com.projecthivemind.menu.StorageScroll;
import com.projecthivemind.network.CancelJobPayload;
import com.projecthivemind.network.FocusUnitPayload;
import com.projecthivemind.network.HiveMenuClickPayload;
import com.projecthivemind.network.ReturnToHeartPayload;
import com.projecthivemind.network.ScrollStoragePayload;
import com.projecthivemind.network.SetJobResumePayload;
import com.projecthivemind.network.SetCollectorTaskPayload;
import com.projecthivemind.network.SetUnitTeamPayload;
import com.projecthivemind.network.SetStorageSearchPayload;
import com.projecthivemind.network.SetTeamRadiusPayload;
import com.projecthivemind.network.SyncPortalsPayload;
import com.projecthivemind.network.SetMenuViewPayload;
import com.projecthivemind.network.SyncUnitsPayload;
import com.projecthivemind.network.SetUnitBehaviorPayload;
import com.projecthivemind.network.ToggleInventoryModePayload;
import com.projecthivemind.network.ViewUnitPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The hive menu. The Hive tab is the hive's inventory: shared storage, the crafting grid, gear, food, the scout's
 * hand, and the unit counts. The Quests tab is the level-up quest. Under the tabs is a row of buttons, one for each
 * kind of unit, each showing the head of that unit's mob model (its name is the tooltip). A unit's button opens its page:
 * a head for each unit of that kind that is out, and next to them that one unit's behaviour settings. Drawn with plain
 * rectangles until there is real art.
 */
public class HiveScreen extends AbstractContainerScreen<HiveMenu> {
    private static final int PANEL = 0xF0201414;
    private static final int PANEL_EDGE = 0xFF6B2A2A;
    private static final int SLOT_EDGE = 0xFF120A0A;
    private static final int SLOT_FILL = 0xFF3A2424;
    private static final int HIGHLIGHT = 0xFFFFDD55;

    /** How far apart the row of unit counts is spread. */
    private static final int COUNTS_SPACING = 62;

    // Layout, relative to the panel.
    /** The row of unit buttons, under the text tabs. */
    private static final int UNIT_TAB_Y = 50;
    /** Where the labels over the slot grids sit, just above the slots. */
    private static final int LABEL_Y = HiveMenu.STORAGE_Y - 10;
    /** A unit page: the column of heads on the left, then the behaviour settings. */
    private static final int UNIT_LIST_X = 12;
    private static final int UNIT_LIST_TOP = 94;
    private static final int UNIT_HEAD = 28;
    private static final int BEHAVIOR_X = 60;
    /** A unit's job, above its settings: a line saying what it is, and the tick box for taking it up again. */
    private static final int HEALTH_Y = 97;
    /** The unit info box: health, what the unit is doing, and what the kind of unit is. */
    private static final int INFO_TOP = 91;
    private static final int INFO_HEIGHT = 30;
    /** The column at the right of a unit page for the buttons that act on the unit itself, with a line between it and the settings. */
    private static final int UNIT_ACTIONS_WIDTH = 36;

    private int unitActionX() {
        return imageWidth - 12 - 20;
    }

    /** Where the settings of a unit end on the right: the line before the action buttons. */
    private int unitRight() {
        return imageWidth - 12 - UNIT_ACTIONS_WIDTH;
    }
    private static final int JOB_TOP = 88;
    private static final int BEHAVIOR_TOP = 126;
    /** A collector's two planting rows (crops, then saplings), and the hint under them. */
    private static final int CROP_ROW_Y = BEHAVIOR_TOP + 32;
    private static final int SAPLING_ROW_Y = BEHAVIOR_TOP + 62;
    private static final int BEHAVIOR_ROW = 18;
    /** The row of the worker page where the "Woodwork" group begins: its heading is drawn there, and its options are the rows after it. */
    /** The rows of the worker page where its groups of options begin: the heading is drawn there and the options are the rows after it. */
    /** The worker's options are icons in sections of two columns: a heading, then the buttons. */
    private static final int WORKER_SECTION = 40;
    private static final int WORKER_COLUMN = 132;
    private static final int WORKER_SECTIONS = 3;

    private enum Tab {
        HIVE, QUESTS, UNITS, BLOCKS, EVOLVE, FLUIDS, HEART
    }

    /** The order of the row of unit buttons: the same as the command bar's keys, then the collectors. */
    private static final UnitKind[] KINDS = {UnitKind.SCOUT, UnitKind.SOLDIER, UnitKind.WORKER, UnitKind.COLLECTOR, UnitKind.FEEDER};

    private Tab tab = Tab.HIVE;
    /** Which kind's page the Units tab is showing. */
    private UnitKind unitPage = UnitKind.SOLDIER;
    private Button hiveTab;
    private Button questsTab;
    private Button blocksTab;
    private Button evolveTab;
    private Button fluidsTab;
    private Button heartTab;
    private EditBox heartHoneyBox;
    private EditBox heartSlotBox;
    private ToggleButton heartHoneyFirst;
    private ToggleButton heartPerfect;
    /** The icons that stand for the Heart tab's settings (with their text on hover). */
    private final List<AbstractWidget> heartLabels = new ArrayList<>();
    private AbstractWidget heartInfoButton;
    /** The widgets for drinking honey: only there once the hive has the bee nest. */
    private AbstractWidget heartHoneyLabel;
    private Button fluidLeft;
    private Button fluidRight;
    private Button fluidPull;
    private Button fluidDrain;
    private SeedButton furnaceFuelButton;
    private Checkbox furnaceLavaBox;
    private boolean furnaceLavaFilling;
    /** The enchanting station's list of what the hive can enchant with: a search box, and rows that the mouse wheel scrolls. */
    private static final int ENCHANT_ROWS = 5;
    private EditBox enchantSearch;
    private final Button[] enchantRows = new Button[ENCHANT_ROWS];
    private int enchantScroll;
    private List<EnchantEntry> enchantShown = List.of();
    /** The Evolve tab's Enchantments section: a search box, and how many rows of its grid are scrolled off the top. */
    private EditBox evolveEnchantSearch;
    private int evolveEnchantScroll;
    /** What the empty food slot shows an outline of. */
    private static final ResourceLocation EMPTY_FOOD = ResourceLocation.fromNamespaceAndPath("projecthivemind", "textures/gui/empty_food.png");
    private static final ResourceLocation EMPTY_CREEP = ResourceLocation.fromNamespaceAndPath("projecthivemind", "textures/gui/empty_creep.png");
    /** The search box over the hive storage: only what has this text in its name is shown. */
    private EditBox storageSearch;
    /** The search box of the storage window on the scouts' page. */
    private EditBox scoutSearch;
    /** The button under the trash slot, which deletes what is in it. */
    private Button clearTrashButton;
    private final Map<UnitKind, Button> kindTabs = new EnumMap<>(UnitKind.class);

    /** The units of the open page whose heads are shown, and their buttons. */
    private final List<Integer> shownUnits = new ArrayList<>();
    private final List<AbstractWidget> unitButtons = new ArrayList<>();
    /** The unit whose settings are shown: its entity id, or -1. */
    private int viewedUnit = -1;
    /** Numbers each request for a unit's settings, so a late answer for an earlier unit is not taken for this one's. */
    private int viewSeq;

    // Soldier settings.
    private ToggleButton allInHiveArea;
    private ToggleButton hostileInHiveArea;
    /** The idle switch: wander about (selected) or gather at the Hive Heart (not selected). */
    private ToggleButton soldierIdle;
    private ToggleButton soldierRanged;

    // Worker settings.
    private final EditBox[] workerRadii = new EditBox[3];
    private ToggleButton mineOre;
    private ToggleButton digThrough;
    private ToggleButton clearPlants;

    // Collector setting: just the one.
    /** The collector's planting task: the seed it plants, and clearing the soil block it plants on. */
    private Button seedButton;
    private Button saplingButton;
    private Button clearSaplingSpotsButton;
    private Button clearSpotButton;

    // The collector's setting.
    private ToggleButton collectorPickUp;
    /** The idle switch: wander about (selected) or gather at the Hive Heart (not selected). */
    private ToggleButton workerIdle;
    private ToggleButton flattenGround;
    private ToggleButton flattenTeam;
    private ToggleButton channelCrops;
    private ToggleButton useBoneMeal;
    private ToggleButton channelSaplings;
    private ToggleButton fellTrees;
    private ToggleButton workerFlee;
    private ToggleButton useComposter;
    private ToggleButton gatherPollen;
    private SeedButton compostButton;
    /** How far the unit page's settings are scrolled up, in pixels; and how far the widgets have been moved for it so far. */
    private int behaviorScroll;
    private int appliedScroll;
    private SeedButton fillButton;

    private final List<AbstractWidget> soldierWidgets = new ArrayList<>();
    private final List<AbstractWidget> workerWidgets = new ArrayList<>();
    private final List<AbstractWidget> collectorWidgets = new ArrayList<>();
    private final List<AbstractWidget> feederWidgets = new ArrayList<>();

    /** True while the widgets are being filled from the server's values, so that does not count as the player editing. */
    private boolean filling;
    /** The widgets show the viewed unit's real settings. Until then they are disabled, so nothing wrong can be sent back. */
    private boolean behaviorLoaded;
    /** The tick box for going back to the viewed unit's set-aside job; true while it is being set from the server's word. */
    private StatusIcon statusIcon;
    /** Ends the viewed unit's job, after the player has confirmed. */
    private Button killUnitButton;
    /** A scout page only: take control of it at once. */
    private Button controlUnitButton;
    private Button goUnitButton;
    /** While on, a change to the settings of this page is applied to every unit of this kind. */
    private ToggleButton editAllButton;
    /** Whether "edit all" is on: kept between openings of the menu (until the game is closed). */
    private static boolean editAllOn;
    /** The "!" at the top of the right-hand column: what this kind of unit is, and what to know about it, as a list, on hover. */
    private Button infoButton;
    private UnitKind infoFor;
    private Button heartSummonButton;
    private Button heartGoButton;
    private Button heartReinforceButton;
    private Button heartKillAllButton;

    /** A unit page the player asked for before the menu was open (from the popup over a unit): its kind and unit. */
    @Nullable
    private static UnitKind requestedKind;
    private static int requestedUnit = -1;

    /** Ask for the hive menu to open on this unit's page. Taken up, once, by the next hive menu to open. */
    static void requestUnitPage(UnitKind kind, int entityId) {
        requestedKind = kind;
        requestedUnit = entityId;
    }

    /** The tab and unit page the menu was left on, so that the next one opens there (this screen is made new every time the menu opens). */
    private static Tab lastTab = Tab.HIVE;
    private static UnitKind lastUnitPage = UnitKind.SOLDIER;

    /** Kept so that the screen can be swapped for the compact one. */
    private final Inventory inventory;

    public HiveScreen(HiveMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventory = inventory;
        this.tab = lastTab;
        this.unitPage = lastUnitPage;
        // Wide enough for the tabs, with room to spare for more.
        this.imageWidth = 360;
        // Tall enough for a unit's page, whatever the storage size.
        this.imageHeight = Math.max(HiveMenu.panelHeight(menu.storageRows()), 262);
        this.titleLabelX = 8;
        this.titleLabelY = 8;
    }

    @Override
    protected void init() {
        super.init();
        // Back from the compact inventory (or a fresh menu): the storage window is its usual size and the slots are where this screen has them.
        menu.setCompact(false);
        addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.compact.on"), button -> switchToCompact())
                .bounds(leftPos + imageWidth - 98, topPos + 5, 70, 18).tooltip(Tooltip.create(Component.translatable("screen.projecthivemind.compact.on.tooltip"))).build());
        // Top row: the text tabs. Second row: one button for each kind of unit, showing its head.
        hiveTab = tabButton(0, Items.BEE_NEST, "screen.projecthivemind.hive.tab_hive", Tab.HIVE);
        questsTab = tabButton(1, Items.BOOK, "screen.projecthivemind.hive.tab_quests", Tab.QUESTS);
        evolveTab = tabButton(4, Items.DRAGON_EGG, "screen.projecthivemind.hive.tab_evolve", Tab.EVOLVE);
        fluidsTab = tabButton(6, Items.CAULDRON, "screen.projecthivemind.hive.tab_fluids", Tab.FLUIDS);
        // The Hive Heart is on the row of the unit kinds, before them: its page is built like theirs.
        SeedButton heartTabButton = new SeedButton(leftPos + 8, topPos + UNIT_TAB_Y, 24, 20, () -> new ItemStack(Items.HEART_OF_THE_SEA),
                pressed -> showTab(Tab.HEART, unitPage));
        heartTabButton.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.hive.tab_heart")));
        heartTab = addRenderableWidget(heartTabButton);
        blocksTab = tabButton(3, Items.BRICKS, "screen.projecthivemind.hive.tab_blocks", Tab.BLOCKS);
        // The Heart tab is built like a unit's page: the Heart's portrait on the left, its info box (health, and what it is) on top, the settings under it,
        // and the buttons that act on it in the column on the right.
        IconLabel portrait = new IconLabel(leftPos + UNIT_LIST_X, topPos + UNIT_LIST_TOP, UNIT_HEAD, new ItemStack(Items.HEART_OF_THE_SEA));
        portrait.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.heart.name")));
        portrait.visible = false;
        heartLabels.add(addRenderableWidget(portrait));
        AbstractWidget heartInfo = new InfoButton(leftPos + BEHAVIOR_X + 4 + 110, topPos + INFO_TOP + (INFO_HEIGHT - 18) / 2, 18);
        heartInfo.visible = false;
        heartInfoButton = addRenderableWidget(heartInfo);
        heartLabels.add(heartInfoButton);
        heartSlotBox = heartBox(HEART_X + 30, HEART_ROW1 + 5, "screen.projecthivemind.heart.slot", "screen.projecthivemind.heart.slot.tip");
        AbstractWidget slotLabel = heartLabel(HEART_X, HEART_ROW1, Items.BREAD, "screen.projecthivemind.heart.slot", "screen.projecthivemind.heart.slot.tip");
        heartLabels.add(slotLabel);
        heartHoneyBox = heartBox(HEART_X + 102, HEART_ROW1 + 5, "screen.projecthivemind.heart.honey", "screen.projecthivemind.heart.honey.tip");
        heartHoneyLabel = heartLabel(HEART_X + 72, HEART_ROW1, Items.HONEY_BOTTLE, "screen.projecthivemind.heart.honey", "screen.projecthivemind.heart.honey.tip");
        heartLabels.add(heartHoneyLabel);
        heartHoneyFirst = addRenderableWidget(new ToggleButton(leftPos + HEART_X + 148, topPos + HEART_ROW1, new ItemStack(Items.HONEYCOMB),
                "screen.projecthivemind.heart.honey_first", this::sendHeartSettings));
        heartHoneyFirst.visible = false;
        heartPerfect = addRenderableWidget(new ToggleButton(leftPos + HEART_X + 178, topPos + HEART_ROW1, new ItemStack(Items.GOLDEN_APPLE),
                "screen.projecthivemind.heart.perfect", this::sendHeartSettings));
        heartPerfect.visible = false;
        // The Hive Heart's own actions, in the column on the right like a unit's: fly the camera to it, summon units to it, reinforce, and kill every unit.
        int actionX = leftPos + unitActionX();
        heartGoButton = addRenderableWidget(new GoButton(actionX, topPos + JOB_TOP, 20, Items.ENDER_EYE,
                Component.translatable("screen.projecthivemind.portals.go.heart"), button -> {
            PacketDistributor.sendToServer(new ReturnToHeartPayload());
            onClose();
        }));
        heartSummonButton = addRenderableWidget(new GoButton(actionX, topPos + JOB_TOP + 26, 20, Items.TOTEM_OF_UNDYING,
                action("screen.projecthivemind.portals.heart", "screen.projecthivemind.portals.heart.tooltip", net.minecraft.ChatFormatting.GOLD), button -> {
                    showTab(Tab.BLOCKS, unitPage);
                    openSummonPage(-1);
                }));
        heartReinforceButton = addRenderableWidget(new GoButton(actionX, topPos + JOB_TOP + 52, 20, Items.ENDER_PEARL,
                action("screen.projecthivemind.portals.reinforce", "screen.projecthivemind.portals.reinforce.tooltip", net.minecraft.ChatFormatting.WHITE),
                button -> PacketDistributor.sendToServer(new com.projecthivemind.network.ReinforcePayload())));
        heartKillAllButton = addRenderableWidget(new GoButton(actionX, topPos + JOB_TOP + 78, 20, Items.SKELETON_SKULL,
                action("screen.projecthivemind.portals.kill_all", "screen.projecthivemind.portals.kill_all.tooltip", net.minecraft.ChatFormatting.RED), button -> askToKillAllUnits()));
        heartSummonButton.visible = false;
        heartGoButton.visible = false;
        heartReinforceButton.visible = false;
        heartKillAllButton.visible = false;
        fluidLeft = addRenderableWidget(Button.builder(Component.literal("<"), button -> scrollFluids(-1)).bounds(leftPos + 8, topPos + HiveMenu.FLUID_METER_Y + 11, 20, 20).build());
        fluidRight = addRenderableWidget(Button.builder(Component.literal(">"), button -> scrollFluids(1)).bounds(leftPos + imageWidth - 28, topPos + HiveMenu.FLUID_METER_Y + 11, 20, 20).build());
        fluidPull = addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.fluids.pull"), button -> PacketDistributor.sendToServer(new com.projecthivemind.network.PullFluidsPayload(menu.containerId)))
                .bounds(leftPos + 8, topPos + HiveMenu.FLUID_OUTPUT_Y, 50, 18).tooltip(Tooltip.create(Component.translatable("screen.projecthivemind.fluids.pull.tooltip"))).build());
        fluidPull.visible = false;
        fluidDrain = addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.fluids.drain"), button -> askToDrainFluids())
                .bounds(leftPos + 8, topPos + HiveMenu.FLUID_OUTPUT_Y + 22, 50, 18).tooltip(Tooltip.create(Component.translatable("screen.projecthivemind.fluids.drain.tooltip"))).build());
        fluidDrain.visible = false;
        fluidLeft.visible = false;
        fluidRight.visible = false;
        createRedstoneWidgets();
        // The feeding and redstone sections move down when the Heart's hearts take more than one row (see updateHeartShift).
        heartShiftables.clear();
        for (AbstractWidget widget : new AbstractWidget[] {slotLabel, heartSlotBox, heartHoneyBox, heartHoneyLabel, heartHoneyFirst, heartPerfect, redstonePercentBox}) {
            heartShiftables.add(widget);
        }
        heartShiftables.addAll(java.util.Arrays.asList(redstoneBoxes));
        heartShift = 0;
        updateTabButtons();
        kindTabs.clear();
        for (int i = 0; i < KINDS.length; i++) {
            UnitKind kind = KINDS[i];
            Component name = Component.translatable("command.projecthivemind." + kind.name().toLowerCase(Locale.ROOT) + "s");
            UnitIconButton button = new UnitIconButton(leftPos + 8 + (i + 1) * 26, topPos + UNIT_TAB_Y, 24, 20, name,
                    () -> HeadIcons.standIn(kind), kind, () -> tab == Tab.UNITS && unitPage == kind, pressed -> showTab(Tab.UNITS, kind));
            button.setTooltip(Tooltip.create(name));
            kindTabs.put(kind, addRenderableWidget(button));
        }

        // The enchanting station's list, to the right of the item and lapis slots: a search box over rows of the enchantments the hive can use.
        enchantSearch = addRenderableWidget(new EditBox(font, leftPos + HiveMenu.ENCHANT_ITEM_X + 26, topPos + HiveMenu.ENCHANT_ITEM_Y - 14, 78, 12,
                Component.translatable("screen.projecthivemind.hive.search")));
        enchantSearch.setHint(Component.translatable("screen.projecthivemind.hive.search"));
        enchantSearch.setMaxLength(32);
        enchantSearch.setBordered(true);
        enchantSearch.setResponder(text -> enchantScroll = 0);
        enchantSearch.visible = false;
        for (int i = 0; i < ENCHANT_ROWS; i++) {
            int row = i;
            enchantRows[i] = addRenderableWidget(Button.builder(Component.empty(), button -> {
                int index = enchantScroll + row;
                if (index < enchantShown.size()) {
                    PacketDistributor.sendToServer(new com.projecthivemind.network.ApplyEnchantPayload(menu.containerId,
                            enchantShown.get(index).key()));
                }
            }).bounds(leftPos + HiveMenu.ENCHANT_ITEM_X + 26, topPos + HiveMenu.ENCHANT_ITEM_Y + i * 18, 78, 17).build());
            enchantRows[i].visible = false;
        }
        // The Evolve tab's search over its Enchantments section.
        evolveEnchantSearch = addRenderableWidget(new EditBox(font, leftPos + imageWidth - 12 - 110, topPos + EVOLVE_TOP, 110, 12,
                Component.translatable("screen.projecthivemind.hive.search")));
        evolveEnchantSearch.setHint(Component.translatable("screen.projecthivemind.hive.search"));
        evolveEnchantSearch.setMaxLength(32);
        evolveEnchantSearch.setBordered(true);
        evolveEnchantSearch.setResponder(text -> evolveEnchantScroll = 0);
        evolveEnchantSearch.visible = false;


        // Search the storage: what is typed here filters the storage grid to the items whose name has it in it.
        createStationButtons();
        clearTrashButton = addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.hive.trash_clear"),
                button -> PacketDistributor.sendToServer(new com.projecthivemind.network.ClearTrashPayload(menu.containerId)))
                .bounds(leftPos + HiveMenu.GRID_X - 8, topPos + HiveMenu.GRID_Y + 22, 50, 16).build());
        clearTrashButton.visible = false;
        // The furnace: choose a fuel to keep its fuel slot filled with from the storage.
        furnaceFuelButton = addRenderableWidget(new SeedButton(leftPos + HiveMenu.FURNACE_FUEL_X + 24, topPos + HiveMenu.FURNACE_FUEL_Y - 2, 20, 20,
                () -> new ItemStack(menu.furnaceAutoFuel()), button -> openFurnaceFuelPicker()));
        furnaceFuelButton.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.furnace_fuel.tooltip")));
        furnaceFuelButton.visible = false;
        furnaceLavaBox = addRenderableWidget(Checkbox.builder(Component.translatable("screen.projecthivemind.furnace_lava"), font)
                .tooltip(Tooltip.create(Component.translatable("screen.projecthivemind.furnace_lava.tooltip")))
                .onValueChange((box, value) -> {
                    if (!furnaceLavaFilling) {
                        PacketDistributor.sendToServer(new com.projecthivemind.network.SetFurnaceLavaPayload(menu.containerId, value));
                    }
                }).build());
        furnaceLavaBox.setPosition(leftPos + HiveMenu.FURNACE_FUEL_X, topPos + HiveMenu.FURNACE_FUEL_Y + 26);
        furnaceLavaBox.visible = false;
        storageSearch = addRenderableWidget(new EditBox(font, leftPos + HiveMenu.STORAGE_X + 46, topPos + LABEL_Y - 2, 112, 12,
                Component.translatable("screen.projecthivemind.hive.search")));
        storageSearch.setHint(Component.translatable("screen.projecthivemind.hive.search"));
        storageSearch.setMaxLength(32);
        storageSearch.setBordered(true);
        storageSearch.setResponder(text -> PacketDistributor.sendToServer(new SetStorageSearchPayload(menu.containerId, text)));

        // The same on the scouts' page, over the three rows of storage beside the scout armor.
        scoutSearch = addRenderableWidget(new EditBox(font, leftPos + HiveMenu.SCOUT_INV_X, topPos + HiveMenu.SCOUT_INV_Y - 14, HiveMenu.SCOUT_INV_COLUMNS * 18, 12,
                Component.translatable("screen.projecthivemind.hive.search")));
        scoutSearch.setHint(Component.translatable("screen.projecthivemind.hive.search"));
        scoutSearch.setMaxLength(32);
        scoutSearch.setBordered(true);
        scoutSearch.setResponder(text -> PacketDistributor.sendToServer(new com.projecthivemind.network.SetScoutSearchPayload(menu.containerId, text)));
        scoutSearch.visible = false;

        // Creative players can drop out of the hive to the normal inventory, e.g. to spawn items in for testing.
        if (ClientState.canSwapInventory()) {
            addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.swap.to_normal"), button -> {
                PacketDistributor.sendToServer(new ToggleInventoryModePayload());
                onClose();
            }).bounds(leftPos + imageWidth - 8 - 90, topPos + 28, 90, 18).build());
        }

        shownUnits.clear();
        unitButtons.clear();
        // Beside the hearts: what the unit is doing now, on hover.
        statusIcon = addRenderableWidget(new StatusIcon(leftPos + BEHAVIOR_X + 4 + 92, topPos + INFO_TOP + (INFO_HEIGHT - 16) / 2, 16));
        statusIcon.visible = false;
        // To the right of every unit's settings, under a line: the buttons that act on the unit itself (go to it, and kill it).
        killUnitButton = addRenderableWidget(new GoButton(leftPos + unitActionX(), topPos + JOB_TOP + 26, 20, Items.SKELETON_SKULL,
                Component.translatable("screen.projecthivemind.unit.kill").withStyle(net.minecraft.ChatFormatting.RED), button -> askToKillUnit()));
        killUnitButton.visible = false;
        goUnitButton = addRenderableWidget(new GoButton(leftPos + unitActionX(), topPos + JOB_TOP, 20,
                Component.translatable("screen.projecthivemind.unit.go"), button -> {
            if (viewedUnit >= 0) {
                // The camera goes to the unit, 3 blocks away, looking straight at it.
                ClientSelection.retain(Set.of());
                ClientSelection.select(viewedUnit);
                ClientSelection.flash(viewedUnit);
                PacketDistributor.sendToServer(new FocusUnitPayload(viewedUnit));
                onClose();
            }
        }));
        goUnitButton.visible = false;
        controlUnitButton = addRenderableWidget(new GoButton(leftPos + unitActionX(), topPos + JOB_TOP + 26, 20, Items.SPYGLASS,
                Component.translatable("screen.projecthivemind.unit.control"), button -> {
            if (viewedUnit >= 0) {
                // The menu closes and the player plays the scout from its point of view.
                int scoutId = viewedUnit;
                ClientSelection.deselect(scoutId);
                ClientControl.request(scoutId);
                onClose();
            }
        }));
        controlUnitButton.visible = false;
        editAllButton = addRenderableWidget(new ToggleButton(leftPos + unitActionX() - 2, topPos + JOB_TOP + 52, new ItemStack(Items.WRITABLE_BOOK),
                "screen.projecthivemind.unit.edit_all", () -> editAllOn = editAllButton.selected()));
        editAllButton.setSelected(editAllOn);
        editAllButton.visible = false;
        infoButton = addRenderableWidget(new InfoButton(leftPos + BEHAVIOR_X + 4 + 92 + 22, topPos + INFO_TOP + (INFO_HEIGHT - 18) / 2, 18));
        infoButton.visible = false;
        // The scout's page has two parts: its gear and inventory, and its team.
        scoutGearButton = addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.scout.pane_gear"), button -> setScoutPane(PANE_GEAR))
                .bounds(leftPos + BEHAVIOR_X, topPos + 122, 70, 14).build());
        scoutTeamButton = addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.scout.pane_team"), button -> setScoutPane(PANE_TEAM))
                .bounds(leftPos + BEHAVIOR_X + 74, topPos + 122, 70, 14).build());
        scoutLocationsButton = addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.scout.pane_locations"), button -> setScoutPane(PANE_LOCATIONS))
                .bounds(leftPos + BEHAVIOR_X + 148, topPos + 122, 70, 14).build());
        scoutGearButton.visible = false;
        scoutTeamButton.visible = false;
        scoutLocationsButton.visible = false;
        initBehaviorWidgets();
        // Opened from the popup over a unit: go straight to that unit's page.
        int requested = requestedUnit;
        UnitKind requestedPage = requestedKind;
        requestedKind = null;
        requestedUnit = -1;
        if (requestedPage != null) {
            showTab(Tab.UNITS, requestedPage);
            viewUnit(requested);
        } else {
            // A tab that is not there (yet) in this hive is not opened on.
            if (tab == Tab.EVOLVE && !evolveTab.visible) {
                tab = Tab.HIVE;
            }
            showTab(tab, unitPage);
        }
    }

    /** A square button for a tab, showing an item as its icon; the tab's name is its tooltip. */
    private Button tabButton(int index, net.minecraft.world.item.Item icon, String key, Tab target) {
        SeedButton button = new SeedButton(leftPos + 8 + index * TAB_STEP, topPos + 28, 20, 20, () -> new ItemStack(icon), pressed -> showTab(target, unitPage));
        button.setTooltip(Tooltip.create(Component.translatable(key)));
        return addRenderableWidget(button);
    }

    private static final int TAB_STEP = 22;

    /** Which tab buttons are there for this level, packed to the left: the Portals tab comes with level 2, the Evolve tab with level 2. */
    /** Set while this screen is being swapped for the compact one, so that the menu is not closed with it. */
    private boolean switching;

    private void switchToCompact() {
        ClientConfig.setCompactInventory(true);
        // The compact screen starts with an empty search box, so the storage is shown whole again.
        PacketDistributor.sendToServer(new SetStorageSearchPayload(menu.containerId, ""));
        switching = true;
        Minecraft.getInstance().setScreen(new CompactHiveScreen(menu, inventory, getTitle()));
    }

    @Override
    public void removed() {
        if (!switching) {
            super.removed();
        }
    }

    private void updateTabButtons() {
        evolveTab.visible = menu.level() >= com.projecthivemind.HiveLevels.EVOLVE_LEVEL;
        fluidsTab.visible = menu.hasFluids();
        // The Hive and Quests tabs come first; the rest are packed to the left after them, skipping those that are not there yet (Evolve is next to Quests, then the Hive Heart).
        int slot = 2;
        for (Button button : new Button[] {evolveTab, blocksTab, fluidsTab}) {
            if (button.visible) {
                button.setX(leftPos + 8 + slot++ * TAB_STEP);
            }
        }
    }

    /** A button that shows the head of a unit's mob model where a label would be. */
    /** How many bullet points each kind of unit has in its info text (keys screen.projecthivemind.info.KIND.p1 and on). */
    private static int infoPoints(UnitKind kind) {
        return switch (kind) {
            case WORKER -> 5;
            case SOLDIER -> 4;
            case COLLECTOR -> 4;
            case FEEDER -> 3;
            case SCOUT -> 4;
        };
    }

    /** The popup of the "!" button: the kind of unit, a short description, then the important points as a list. */
    private static Component infoText(UnitKind kind) {
        String name = kind.name().toLowerCase(Locale.ROOT);
        return infoText(name, "unit.projecthivemind." + name, infoPoints(kind));
    }

    private static Component infoText(String name, String titleKey, int points) {
        net.minecraft.network.chat.MutableComponent text = Component.translatable(titleKey).withStyle(net.minecraft.ChatFormatting.GOLD)
                .append(Component.literal("\n")).append(Component.translatable("screen.projecthivemind.info." + name + ".desc").withStyle(net.minecraft.ChatFormatting.GRAY));
        for (int i = 1; i <= points; i++) {
            text.append(Component.literal("\n\u2022 ").withStyle(net.minecraft.ChatFormatting.YELLOW))
                    .append(Component.translatable("screen.projecthivemind.info." + name + ".p" + i).withStyle(net.minecraft.ChatFormatting.WHITE));
        }
        return text;
    }

    /** What the viewed unit is doing now, as the tooltip text. */
    private Component currentActivity() {
        SyncUnitsPayload.Entry entry = ClientUnits.entry(viewedUnit);
        if (entry == null || !entry.hasJob()) {
            return Component.translatable("screen.projecthivemind.job.idle").withStyle(net.minecraft.ChatFormatting.GRAY);
        }
        return Component.translatable("screen.projecthivemind.job.doing", entry.job().copy().withStyle(net.minecraft.ChatFormatting.WHITE)
                .append(entry.paused() ? Component.translatable("screen.projecthivemind.job.paused") : Component.empty())).withStyle(net.minecraft.ChatFormatting.YELLOW);
    }

    /** A small clock beside the unit's hearts: hover it to see what the unit is doing at the moment. */
    private final class StatusIcon extends AbstractWidget {
        private Component shown;

        StatusIcon(int x, int y, int size) {
            super(x, y, size, size, Component.empty());
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            Component now = currentActivity();
            if (!now.equals(shown)) {
                shown = now;
                setTooltip(Tooltip.create(now));
            }
            graphics.renderItem(new ItemStack(Items.CLOCK), getX(), getY());
        }

        @Override
        protected void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput output) {
        }
    }

    /** A small "!" button whose hover popup says what the unit is. */
    private static final class InfoButton extends Button {
        InfoButton(int x, int y, int size) {
            super(x, y, size, size, Component.literal("!"), button -> { }, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            super.renderWidget(graphics, mouseX, mouseY, partialTick);
            graphics.drawCenteredString(Minecraft.getInstance().font, Component.literal("!").withStyle(net.minecraft.ChatFormatting.BOLD), getX() + width / 2,
                    getY() + (height - 8) / 2, 0xFFFFDD55);
        }

        @Override
        public void renderString(GuiGraphics graphics, Font font, int color) {
        }
    }

    /** The place of a unit that died: its number is kept, and the slot shows it is gone. */
    private static final class DeadSlotButton extends Button {
        DeadSlotButton(int x, int y, int width, int height, Component name) {
            super(x, y, width, height, name, button -> { }, DEFAULT_NARRATION);
            this.active = false;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            super.renderWidget(graphics, mouseX, mouseY, partialTick);
            graphics.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1, 0x66300000);
            Font font = Minecraft.getInstance().font;
            graphics.drawCenteredString(font, "X", getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, 0xFFFF5555);
        }

        @Override
        public void renderString(GuiGraphics graphics, Font font, int color) {
        }
    }

    private static final class UnitIconButton extends Button {
        private final Supplier<LivingEntity> entity;
        private final UnitKind kind;
        private final BooleanSupplier highlighted;

        UnitIconButton(int x, int y, int width, int height, Component name, Supplier<LivingEntity> entity, UnitKind kind,
                       BooleanSupplier highlighted, Button.OnPress onPress) {
            super(x, y, width, height, name, onPress, DEFAULT_NARRATION);
            this.entity = entity;
            this.kind = kind;
            this.highlighted = highlighted;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            super.renderWidget(graphics, mouseX, mouseY, partialTick);
            if (highlighted.getAsBoolean()) {
                graphics.renderOutline(getX() - 1, getY() - 1, getWidth() + 2, getHeight() + 2, HIGHLIGHT);
            }
            HeadIcons.draw(graphics, getX() + 2, getY() + 2, getX() + getWidth() - 2, getY() + getHeight() - 2, entity.get(), kind);
        }

        /** The name is only a tooltip: drawing it on the button as well would put text behind the head. */
        @Override
        public void renderString(GuiGraphics graphics, Font font, int color) {
        }
    }

    // ---- the workstations: one at a time, chosen from a scrolling column of buttons ----

    /** One workstation of the right of the Hive tab: its slots, and the group of them the server sends shift-clicked items to. */
    private enum Station {
        CRAFT(HiveMenu.GROUP_CRAFT, "screen.projecthivemind.hive.crafting"), FURNACE(HiveMenu.GROUP_FURNACE, "screen.projecthivemind.hive.furnace"),
        BREWING(HiveMenu.GROUP_BREWING, "screen.projecthivemind.hive.brewing"), ENCHANT(HiveMenu.GROUP_ENCHANT, "screen.projecthivemind.hive.enchanting"),
        JUKEBOX(HiveMenu.GROUP_JUKEBOX, "screen.projecthivemind.hive.jukebox"), CARTOGRAPHY(HiveMenu.GROUP_CARTOGRAPHY, "screen.projecthivemind.hive.cartography"),
        ANVIL(HiveMenu.GROUP_ANVIL, "screen.projecthivemind.hive.anvil"), SMITHING(HiveMenu.GROUP_SMITHING, "screen.projecthivemind.hive.smithing"), TRASH(HiveMenu.GROUP_TRASH, "screen.projecthivemind.hive.trash");

        final int group;
        final String title;

        Station(int group, String title) {
            this.group = group;
            this.title = title;
        }
    }

    /** The buttons that choose the workstation sit in a column beside the storage's scrollbar: this wide, this far apart, and scrolled by the wheel. */
    private static final int STATION_BUTTON_SIZE = 20;
    private static final int STATION_BUTTON_STEP = 24;
    private static final int STATION_BUTTON_X = HiveMenu.STORAGE_X + 9 * 18 + 10;
    private final SeedButton[] stationButtons = new SeedButton[Station.values().length];
    private int stationScroll;
    /** The workstation that is open: its slots show, and shift-click sends items to it. */
    private Station focusedStation = Station.CRAFT;
    private final boolean[] stationShown = new boolean[Station.values().length];
    /** The server was last told these groups were the ones shift-click goes to. */
    private int sentGroups = -1;

    private boolean stationAvailable(Station station) {
        return switch (station) {
            case FURNACE -> menu.hasFurnace();
            case BREWING -> menu.hasBrewing();
            case ENCHANT -> menu.hasEnchanting();
            case JUKEBOX -> menu.hasJukebox();
            case CARTOGRAPHY -> menu.hasCartography();
            case ANVIL -> menu.hasAnvil();
            case SMITHING -> menu.hasSmithing();
            default -> true;
        };
    }

    private net.minecraft.world.item.Item stationIcon(Station station) {
        return switch (station) {
            case CRAFT -> Items.CRAFTING_TABLE;
            case FURNACE -> Items.FURNACE;
            case BREWING -> Items.BREWING_STAND;
            case ENCHANT -> Items.ENCHANTING_TABLE;
            case JUKEBOX -> Items.JUKEBOX;
            case CARTOGRAPHY -> Items.CARTOGRAPHY_TABLE;
            case ANVIL -> Items.ANVIL;
            case SMITHING -> Items.SMITHING_TABLE;
            case TRASH -> Items.CAULDRON;
        };
    }

    /** The buttons are made when the screen is: one for each workstation. */
    private void createStationButtons() {
        for (Station station : Station.values()) {
            SeedButton button = addRenderableWidget(new SeedButton(leftPos + STATION_BUTTON_X, topPos + HiveMenu.STORAGE_Y, STATION_BUTTON_SIZE, STATION_BUTTON_SIZE,
                    () -> new ItemStack(stationIcon(station)), pressed -> {
                        focusedStation = station;
                        layoutStations();
                    }));
            button.setTooltip(Tooltip.create(Component.translatable(station.title)));
            button.visible = false;
            stationButtons[station.ordinal()] = button;
        }
    }

    /** How tall the window the buttons are seen through is: the storage grid's height. */
    private int stationViewHeight() {
        return menu.storageScroll().visibleRows() * 18;
    }

    private int stationButtonsHeight() {
        int count = 0;
        for (boolean shown : stationShown) {
            count += shown ? 1 : 0;
        }
        return Math.max(0, count * STATION_BUTTON_STEP - (STATION_BUTTON_STEP - STATION_BUTTON_SIZE));
    }

    private int maxStationScroll() {
        return Math.max(0, stationButtonsHeight() - stationViewHeight());
    }

    private void scrollStations(int pixels) {
        stationScroll = Math.max(0, Math.min(maxStationScroll(), stationScroll + pixels));
        layoutStations();
    }

    /** The panel x of the buttons' scrollbar. */
    private int stationBarX() {
        return STATION_BUTTON_X + STATION_BUTTON_SIZE + 2;
    }

    /** The open workstation's name goes where the workstation's title always was. */
    private int stationTitleY(Station station) {
        return LABEL_Y;
    }

    /** The open workstation is drawn where its slots were made. */
    private int stationDy(Station station) {
        return 0;
    }

    private boolean stationInView(Station station) {
        return tab == Tab.HIVE && stationShown[station.ordinal()] && station == focusedStation;
    }

    /**
     * Every tick (and when the tab changes): the buttons for the workstations the hive has, in a column scrolled as far as the player has scrolled it
     * (a button not wholly in the window is hidden), and the slots of the open workstation shown and the rest hidden. The server is told which group
     * shift-click sends items to.
     */
    private void layoutStations() {
        int row = 0;
        for (Station station : Station.values()) {
            boolean there = stationAvailable(station);
            stationShown[station.ordinal()] = there;
            SeedButton button = stationButtons[station.ordinal()];
            if (button == null) {
                continue;
            }
            if (there) {
                int y = HiveMenu.STORAGE_Y + row * STATION_BUTTON_STEP - stationScroll;
                button.setX(leftPos + STATION_BUTTON_X);
                button.setY(topPos + y);
                // With the one workstation there is nothing to choose between.
                button.visible = tab == Tab.HIVE && stationButtonsHeight() > STATION_BUTTON_SIZE && y >= HiveMenu.STORAGE_Y
                        && y + STATION_BUTTON_SIZE <= HiveMenu.STORAGE_Y + stationViewHeight();
                button.active = station != focusedStation;
                row++;
            } else {
                button.visible = false;
            }
        }
        stationScroll = Math.max(0, Math.min(stationScroll, maxStationScroll()));
        if (!stationShown[focusedStation.ordinal()]) {
            focusedStation = Station.CRAFT;
        }
        for (Station station : Station.values()) {
            // Only the open workstation's slots are in view.
            boolean open = stationInView(station);
            menu.layoutStation(station.group, 0, open ? Integer.MIN_VALUE : Integer.MAX_VALUE, open ? Integer.MAX_VALUE : Integer.MAX_VALUE);
        }
        if (furnaceFuelButton != null) {
            furnaceFuelButton.visible = stationInView(Station.FURNACE);
            boolean lavaShown = stationInView(Station.FURNACE) && menu.hasFluids();
            furnaceLavaBox.visible = lavaShown;
            if (lavaShown && furnaceLavaBox.selected() != menu.furnaceUseLava()) {
                furnaceLavaFilling = true;
                furnaceLavaBox.onPress();
                furnaceLavaFilling = false;
            }
        }
        if (clearTrashButton != null) {
            clearTrashButton.visible = stationInView(Station.TRASH);
        }
        // The scouts' page shows the armor every scout wears; the other tabs have no slots.
        int groups = tab == Tab.HIVE ? HiveMenu.GROUP_STORAGE | HiveMenu.GROUP_GEAR | focusedStation.group
                : tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_GEAR ? HiveMenu.GROUP_SCOUT_ARMOR | HiveMenu.GROUP_SCOUT_STORAGE
                : tab == Tab.FLUIDS ? HiveMenu.GROUP_STORAGE | HiveMenu.GROUP_FLUIDS : 0;
        if (scoutSearch != null) {
            scoutSearch.visible = tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_GEAR;
        }
        if (menu.visibleGroups != groups || sentGroups != groups) {
            // The storage is laid out as the Fluids tab's small window while that tab is open, and as usual otherwise.
            menu.setCompact(false);
            menu.setFluidLayout((groups & HiveMenu.GROUP_FLUIDS) != 0);
            menu.visibleGroups = groups;
            sentGroups = groups;
            PacketDistributor.sendToServer(new SetMenuViewPayload(menu.containerId, groups));
        }
    }

    /** The enchanting options are there while the enchanting station is open. */
    private boolean enchantVisible() {
        return stationInView(Station.ENCHANT) && menu.hasEnchanting();
    }


    /** The evolve slot is there from level 2. */
    private boolean evolveAvailable() {
        return menu.level() >= com.projecthivemind.HiveLevels.EVOLVE_LEVEL;
    }


    /** One level of one enchantment: what the hive makes available by consuming a book with exactly that level, and what a row of the list is. */
    private record EnchantEntry(net.minecraft.core.Holder.Reference<net.minecraft.world.item.enchantment.Enchantment> holder, int level) {
        String id() {
            return holder.key().location().toString();
        }

        /** How the hive keeps it, and how it is sent to the server. */
        String key() {
            return com.projecthivemind.HiveEnchanting.key(id(), level);
        }

        /** "Sharpness III". */
        Component fullName() {
            return net.minecraft.world.item.enchantment.Enchantment.getFullname(holder, level);
        }

        /** An enchanted book with exactly this level is in the hive's storage, and the level is not learnt yet: the hive can learn it now. */
        boolean ready() {
            return ClientEnchants.isReady(key());
        }

        boolean available() {
            return com.projecthivemind.HiveEnchanting.isAvailable(ClientEnchants.all(), id(), holder, level);
        }

        /** An enchanted book of this enchantment at this level, as the icon. */
        ItemStack icon() {
            return net.minecraft.world.item.EnchantedBookItem.createForEnchantment(new net.minecraft.world.item.enchantment.EnchantmentInstance(holder, level));
        }

        boolean matches(String filter) {
            return filter.isEmpty() || fullName().getString().toLowerCase(Locale.ROOT).contains(filter);
        }
    }

    /** Every level of every enchantment of the game, vanilla and modded, in order of name and then level. Worked out again only when the game's registries change. */
    private List<EnchantEntry> allEnchantments;
    private Object allEnchantmentsFor;

    private List<EnchantEntry> allEnchantments() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return List.of();
        }
        net.minecraft.core.Registry<net.minecraft.world.item.enchantment.Enchantment> registry =
                minecraft.level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        if (allEnchantments == null || allEnchantmentsFor != registry) {
            List<EnchantEntry> entries = new ArrayList<>();
            registry.holders().sorted(java.util.Comparator.comparing((net.minecraft.core.Holder.Reference<net.minecraft.world.item.enchantment.Enchantment> holder) ->
                    holder.value().description().getString().toLowerCase(Locale.ROOT))).forEach(holder -> {
                for (int level = 1; level <= com.projecthivemind.HiveEnchanting.maxLevel(holder); level++) {
                    entries.add(new EnchantEntry(holder, level));
                }
            });
            allEnchantments = List.copyOf(entries);
            allEnchantmentsFor = registry;
        }
        return allEnchantments;
    }

    /**
     * The enchanting station's list: the levels of enchantments the hive has made available, filtered by what is typed in the search box, as rows the
     * mouse wheel scrolls. A row is dimmed when its enchantment cannot go on the item in the station, or the hive cannot pay for it; its popup says why,
     * and what it costs in lapis lazuli and levels (red where the hive is short).
     */
    private void updateEnchantList() {
        boolean shown = enchantVisible();
        enchantSearch.visible = shown;
        Minecraft minecraft = Minecraft.getInstance();
        if (!shown || minecraft.player == null) {
            enchantShown = List.of();
            for (Button row : enchantRows) {
                row.visible = false;
            }
            return;
        }
        String filter = enchantSearch.getValue().toLowerCase(Locale.ROOT).trim();
        enchantShown = allEnchantments().stream().filter(EnchantEntry::available).filter(entry -> entry.matches(filter)).toList();
        enchantScroll = Math.max(0, Math.min(enchantScroll, enchantShown.size() - ENCHANT_ROWS));
        ItemStack item = menu.enchantItem();
        boolean free = minecraft.player.hasInfiniteMaterials();
        for (int i = 0; i < ENCHANT_ROWS; i++) {
            Button button = enchantRows[i];
            int index = enchantScroll + i;
            if (index >= enchantShown.size()) {
                button.visible = false;
                continue;
            }
            EnchantEntry entry = enchantShown.get(index);
            int lapisCost = com.projecthivemind.HiveEnchanting.lapisCost(entry.level());
            int levelCost = com.projecthivemind.HiveEnchanting.levelCost(entry.level());
            boolean lapisOk = free || menu.enchantLapis() >= lapisCost;
            boolean levelsOk = free || minecraft.player.experienceLevel >= levelCost;
            String problem = com.projecthivemind.HiveEnchanting.problem(item, entry.holder(), entry.level());
            button.visible = true;
            // The row is drawn by drawEnchantRows (the name, cut to fit, and the level always in view at the right).
            button.setMessage(Component.empty());
            button.active = problem == null && lapisOk && levelsOk;
            net.minecraft.network.chat.MutableComponent text = Component.empty().append(entry.fullName());
            if (problem != null) {
                text.append("\n").append(Component.translatable("screen.projecthivemind.enchant.problem." + problem).withStyle(net.minecraft.ChatFormatting.RED));
            }
            text.append("\n").append(Component.translatable(lapisCost == 1 ? "container.enchant.lapis.one" : "container.enchant.lapis.many", lapisCost)
                    .withStyle(lapisOk ? net.minecraft.ChatFormatting.GRAY : net.minecraft.ChatFormatting.RED));
            text.append("\n").append(Component.translatable(levelCost == 1 ? "container.enchant.level.one" : "container.enchant.level.many", levelCost)
                    .withStyle(levelsOk ? net.minecraft.ChatFormatting.GRAY : net.minecraft.ChatFormatting.RED));
            button.setTooltip(Tooltip.create(text));
        }
    }

    /** The enchanting station's rows: the name cut to fit, and the level (a numeral) at the right end, so it is never the part that is cut off. */
    private void drawEnchantRows(GuiGraphics graphics) {
        for (int i = 0; i < ENCHANT_ROWS; i++) {
            Button button = enchantRows[i];
            int index = enchantScroll + i;
            if (!button.visible || index >= enchantShown.size()) {
                continue;
            }
            EnchantEntry entry = enchantShown.get(index);
            int color = button.active ? 0xFFFFFF : 0xA0A0A0;
            String level = entry.level() > 10 ? String.valueOf(entry.level()) : Component.translatable("enchantment.level." + entry.level()).getString();
            int levelWidth = font.width(level);
            // A single-level enchantment (Mending) has no numeral of its own, so none is added.
            boolean numeral = !(entry.level() == 1 && com.projecthivemind.HiveEnchanting.maxLevel(entry.holder()) == 1);
            String name = entry.holder().value().description().getString();
            int room = button.getWidth() - 8 - (numeral ? levelWidth + 4 : 0);
            graphics.drawString(font, font.plainSubstrByWidth(name, room), button.getX() + 4, button.getY() + 5, color, false);
            if (numeral) {
                graphics.drawString(font, level, button.getX() + button.getWidth() - 4 - levelWidth, button.getY() + 5, button.active ? 0xFFDD55 : 0xA09040, false);
            }
        }
    }

    /** Switch tab. Each tab shows its own slots, and the Units tab shows the page of one kind of unit. */
    private void showTab(Tab newTab, UnitKind kind) {
        tab = newTab;
        unitPage = kind;
        lastTab = newTab;
        lastUnitPage = kind;
        unitListScroll = 0;
        behaviorScroll = 0;
        // Only the Hive tab has slots; on the others they are hidden and cannot be clicked. The server is told, so that
        // shift-click agrees.
        layoutStations();
        hiveTab.active = newTab != Tab.HIVE;
        questsTab.active = newTab != Tab.QUESTS;
        dragUnit = -1;
        clearTeamWidgets();
        scoutTeamKey = List.of();
        blocksTab.active = newTab != Tab.BLOCKS;
        evolveTab.active = newTab != Tab.EVOLVE;
        fluidsTab.active = newTab != Tab.FLUIDS;
        heartTab.active = newTab != Tab.HEART;
        heartSlotBox.visible = newTab == Tab.HEART;
        heartHoneyBox.visible = newTab == Tab.HEART;
        heartHoneyFirst.visible = newTab == Tab.HEART;
        heartLabels.forEach(label -> label.visible = newTab == Tab.HEART);
        heartPerfect.visible = newTab == Tab.HEART;
        storageSearch.visible = newTab == Tab.HIVE || newTab == Tab.FLUIDS;
        if (newTab == Tab.FLUIDS) {
            storageSearch.setX(leftPos + HiveMenu.FLUID_STORAGE_X);
            storageSearch.setY(topPos + HiveMenu.FLUID_STORAGE_Y - 15);
            storageSearch.setWidth(9 * 18);
        } else {
            storageSearch.setX(leftPos + HiveMenu.STORAGE_X + 46);
            storageSearch.setY(topPos + LABEL_Y - 2);
            storageSearch.setWidth(112);
        }

        if (newTab == Tab.BLOCKS) {
            // Always opens on the list: of portals, then of constructions.
            portalTarget = PORTAL_LIST;
            constructionTarget = -1;
            dehydratorTarget = -1;
            summonChoice.clear();
            portalScroll = 0;
            blocksScroll = 0;
            blocksMode = -1;
            refreshBlocks(true);
        } else if (newTab == Tab.UNITS) {
            // Start on the first unit of this kind (not selecting it: that is for the player to do).
            shownUnits.clear();
            refreshUnitList(true);
        } else {
            clearUnitButtons();
        }
        updateBehaviorVisibility();
        updateRedstoneWidgets();
    }

    private void updateBehaviorVisibility() {
        boolean units = tab == Tab.UNITS && viewedUnit >= 0;
        killUnitButton.visible = units;
        goUnitButton.visible = units;
        // A scout can be taken over at once: that button sits under Go, and the kill button moves down under it.
        controlUnitButton.visible = units && unitPage == UnitKind.SCOUT;
        killUnitButton.setY(topPos + JOB_TOP + (unitPage == UnitKind.SCOUT ? 52 : 26));
        infoButton.visible = units;
        statusIcon.visible = units;
        if (units && infoFor != unitPage) {
            infoFor = unitPage;
        }
        editAllButton.visible = units && (unitPage == UnitKind.SOLDIER || unitPage == UnitKind.WORKER || unitPage == UnitKind.FEEDER || unitPage == UnitKind.COLLECTOR);
        boolean scoutPage = units && unitPage == UnitKind.SCOUT;
        scoutGearButton.visible = scoutPage;
        scoutTeamButton.visible = scoutPage;
        scoutLocationsButton.visible = scoutPage;
        scoutLocationsButton.active = scoutPane != PANE_LOCATIONS;
        scoutGearButton.active = scoutPane != PANE_GEAR;
        scoutTeamButton.active = scoutPane != PANE_TEAM;
        soldierWidgets.forEach(widget -> widget.visible = units && unitPage == UnitKind.SOLDIER);
        workerWidgets.forEach(widget -> widget.visible = units && unitPage == UnitKind.WORKER);
        collectorWidgets.forEach(widget -> widget.visible = units && unitPage == UnitKind.COLLECTOR);
        feederWidgets.forEach(widget -> widget.visible = units && unitPage == UnitKind.FEEDER);
        applyBehaviorScroll();
    }

    // ---- scrolling the settings ----

    /** The bottom of the settings area, in the panel's own coordinates: a little above the panel's edge. */
    private int behaviorViewBottom() {
        return imageHeight - 32;
    }

    /** Where the unit page's settings end if nothing is scrolled: how tall the settings of this kind of unit are. */
    private int behaviorContentBottom() {
        return switch (unitPage) {
            case SOLDIER -> BEHAVIOR_TOP + 2 * BEHAVIOR_ROW;
            case WORKER -> BEHAVIOR_TOP + WORKER_SECTIONS * WORKER_SECTION;
            case FEEDER -> BEHAVIOR_TOP + 2 * BEHAVIOR_ROW;
            default -> 0;
        };
    }

    private int maxBehaviorScroll() {
        return Math.max(0, behaviorContentBottom() - behaviorViewBottom());
    }

    /**
     * Move the settings widgets to match the scroll, and hide the ones that are not wholly inside the settings area, so that they
     * neither show nor take clicks outside it. Called whenever the page or the scroll changes.
     */
    private void applyBehaviorScroll() {
        int delta = appliedScroll - behaviorScroll;
        if (delta != 0) {
            for (List<AbstractWidget> group : List.of(soldierWidgets, workerWidgets, collectorWidgets, feederWidgets)) {
                for (AbstractWidget widget : group) {
                    widget.setY(widget.getY() + delta);
                }
            }
            appliedScroll = behaviorScroll;
        }
        int top = topPos + BEHAVIOR_TOP - 4;
        int bottom = topPos + behaviorViewBottom();
        for (List<AbstractWidget> group : List.of(soldierWidgets, workerWidgets, collectorWidgets, feederWidgets)) {
            for (AbstractWidget widget : group) {
                if (widget.visible && (widget.getY() < top || widget.getY() + widget.getHeight() > bottom)) {
                    widget.visible = false;
                }
            }
        }
    }

    private void scrollBehavior(int pixels) {
        int next = Math.max(0, Math.min(maxBehaviorScroll(), behaviorScroll + pixels));
        if (next != behaviorScroll) {
            behaviorScroll = next;
            updateBehaviorVisibility();
        }
    }

    /**
     * Shows that the settings scroll: a bar beside the settings (against the line that separates them from the unit's buttons), a fade and a pulsing arrow
     * at the bottom while there is more below, and the same at the top once scrolled.
     */
    private void renderBehaviorScrollbar(GuiGraphics graphics) {
        int max = maxBehaviorScroll();
        if (max <= 0) {
            return;
        }
        int top = BEHAVIOR_TOP - 4;
        int height = behaviorViewBottom() - top;
        int thumb = Math.max(16, height * height / (height + max));
        int thumbY = top + (height - thumb) * behaviorScroll / max;
        int barX = unitRight() + 1;
        graphics.fill(barX, top, barX + 4, top + height, 0x66000000);
        graphics.fill(barX, thumbY, barX + 4, thumbY + thumb, 0xFFE0E0E0);
        graphics.renderOutline(barX - 1, top - 1, 6, height + 2, 0x55FFFFFF);
        int arrowColor = 0xFF000000 | (0xA0 + (int) (0x5F * (0.5D + 0.5D * Math.sin(System.currentTimeMillis() / 250.0D))) << 16)
                | (0xA0 + (int) (0x5F * (0.5D + 0.5D * Math.sin(System.currentTimeMillis() / 250.0D))) << 8) | 0xA0;
        int arrowX = (BEHAVIOR_X + unitRight()) / 2;
        if (behaviorScroll < max) {
            graphics.fillGradient(BEHAVIOR_X, behaviorViewBottom() - 14, unitRight(), behaviorViewBottom(), 0x00000000, 0xAA000000);
            graphics.drawCenteredString(font, "\u25BC", arrowX, behaviorViewBottom() - 10, arrowColor);
        }
        if (behaviorScroll > 0) {
            graphics.fillGradient(BEHAVIOR_X, top, unitRight(), top + 12, 0xAA000000, 0x00000000);
            graphics.drawCenteredString(font, "\u25B2", arrowX, top + 2, arrowColor);
        }
    }

    private static final String[][] WORKER_HEADINGS = {
            {"0", "0", "screen.projecthivemind.behavior.group.safety"}, {"1", "0", "screen.projecthivemind.behavior.group.mining"},
            {"0", "1", "screen.projecthivemind.behavior.group.farming"}, {"1", "1", "screen.projecthivemind.behavior.group.woodwork"},
            {"0", "2", "screen.projecthivemind.behavior.group.terrain"}, {"1", "2", "screen.projecthivemind.behavior.group.idle"}};

    private void renderWorkerNote(GuiGraphics graphics) {
        // The headings of the sections of options.
        for (String[] heading : WORKER_HEADINGS) {
            int headingY = BEHAVIOR_TOP + Integer.parseInt(heading[1]) * WORKER_SECTION - behaviorScroll;
            if (headingY >= BEHAVIOR_TOP - 4 && headingY + 9 <= behaviorViewBottom()) {
                int x = BEHAVIOR_X + 2 + Integer.parseInt(heading[0]) * WORKER_COLUMN;
                graphics.drawString(font, Component.translatable(heading[2]), x, headingY, 0xFFDD55, false);
                graphics.fill(x, headingY + 10, x + WORKER_COLUMN - 10, headingY + 11, 0x44FFFFFF);
            }
        }
    }

    // ---- the unit pages ----

    private void clearUnitButtons() {
        for (AbstractWidget button : unitButtons) {
            removeWidget(button);
        }
        unitButtons.clear();
    }

    /**
     * Keep the column of heads in step with the units that are out: when one is made or lost the column is rebuilt, and if
     * the unit whose settings are shown is gone, the first one is shown instead.
     */
    private void refreshUnitList(boolean force) {
        List<Integer> ids = ClientUnits.ofKind(unitPage);
        // The slots in the order of their numbers: a unit keeps its number whatever happens to the others, and one that died keeps its place, marked.
        // A slot is the id of the unit in it, or minus its number if it is dead.
        List<Integer> slots = new ArrayList<>(ids);
        for (int number : ClientUnits.deadNumbers(unitPage)) {
            slots.add(-number);
        }
        slots.sort(java.util.Comparator.comparingInt(slot -> slot >= 0 ? ClientUnits.numberOf(slot) : -slot));
        if (!force && slots.equals(shownUnits)) {
            return;
        }
        clearUnitButtons();
        shownUnits.clear();
        shownUnits.addAll(slots);
        for (int slot : slots) {
            if (slot < 0) {
                Component dead = Component.translatable("screen.projecthivemind.unit.numbered",
                        Component.translatable("unit.projecthivemind." + unitPage.name().toLowerCase(Locale.ROOT)), -slot);
                DeadSlotButton gone = new DeadSlotButton(leftPos + UNIT_LIST_X, topPos + UNIT_LIST_TOP, UNIT_HEAD, UNIT_HEAD, dead);
                gone.setTooltip(Tooltip.create(dead.copy().append(Component.translatable("screen.projecthivemind.unit.dead"))));
                unitButtons.add(addRenderableWidget(gone));
                continue;
            }
            int id = slot;
            Component name = Component.translatable("screen.projecthivemind.unit.numbered",
                    Component.translatable("unit.projecthivemind." + unitPage.name().toLowerCase(Locale.ROOT)), Math.max(1, ClientUnits.numberOf(id)));
            UnitIconButton button = new UnitIconButton(leftPos + UNIT_LIST_X, topPos + UNIT_LIST_TOP, UNIT_HEAD, UNIT_HEAD,
                    name, () -> unitEntity(id, unitPage), unitPage, () -> id == viewedUnit, pressed -> {
                viewUnit(id);
                // Clicking a head also highlights that one unit in the world, and only it.
                ClientSelection.retain(Set.of());
                ClientSelection.select(id);
            });
            SyncUnitsPayload.Entry shown = ClientUnits.entry(id);
            button.setTooltip(Tooltip.create(shown != null && shown.away()
                    ? name.copy().append(Component.translatable("screen.projecthivemind.unit.away")) : name));
            unitButtons.add(addRenderableWidget(button));
        }
        unitListScroll = Math.max(0, Math.min(unitListScroll, Math.max(0, slots.size() - unitListVisible())));
        layoutUnitButtons();
        if (!ids.contains(viewedUnit)) {
            viewUnit(ids.isEmpty() ? -1 : ids.get(0));
        }
    }

    // ---- scrolling the list of units ----

    /** How far the column of unit heads is scrolled, in heads. */
    private int unitListScroll;

    /** How many unit heads fit in the column above the bottom of the panel. */
    private int unitListVisible() {
        return Math.max(1, (imageHeight - UNIT_LIST_TOP - 10) / (UNIT_HEAD + 4));
    }

    /** Put each head where the scroll says, and hide the ones that are scrolled out of the column. */
    private void layoutUnitButtons() {
        int visible = unitListVisible();
        for (int i = 0; i < unitButtons.size(); i++) {
            AbstractWidget button = unitButtons.get(i);
            button.setY(topPos + UNIT_LIST_TOP + (i - unitListScroll) * (UNIT_HEAD + 4));
            button.visible = i >= unitListScroll && i < unitListScroll + visible;
        }
    }

    /** A thin bar beside the column of heads when there are more than fit. */
    private void renderUnitListScrollbar(GuiGraphics graphics) {
        int visible = unitListVisible();
        int count = shownUnits.size();
        if (count <= visible) {
            return;
        }
        int height = visible * (UNIT_HEAD + 4) - 4;
        int thumb = Math.max(10, height * visible / count);
        int thumbY = UNIT_LIST_TOP + (height - thumb) * unitListScroll / (count - visible);
        int x = UNIT_LIST_X + UNIT_HEAD + 3;
        graphics.fill(x, UNIT_LIST_TOP, x + 2, UNIT_LIST_TOP + height, 0x44000000);
        graphics.fill(x, thumbY, x + 2, thumbY + thumb, 0xFFC0C0C0);
    }

    /** The live unit to draw, or a stand-in of its kind when it is out of the client's sight. */
    @Nullable
    private static LivingEntity unitEntity(int id, UnitKind kind) {
        Minecraft minecraft = Minecraft.getInstance();
        // A crouching (sneaking) scout is drawn with its head pushed down out of the button, so it gets the stand-in instead.
        if (minecraft.level != null && minecraft.level.getEntity(id) instanceof LivingEntity living && !living.isCrouching()) {
            return living;
        }
        return HeadIcons.standIn(kind);
    }

    /** Show this unit's settings: ask the server for them, and wait for them before letting them be edited. */
    private void viewUnit(int id) {
        viewedUnit = id;
        behaviorScroll = 0;
        behaviorLoaded = false;
        setBehaviorEnabled(false);
        if (id >= 0) {
            viewSeq = (viewSeq + 1) % 30000;
            PacketDistributor.sendToServer(new ViewUnitPayload(menu.containerId, id, viewSeq));
        }
        updateBehaviorVisibility();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        // The portal network and the evolve slot come with a level of the hive; their tabs are there once the hive has it.
        layoutStations();
        updateEnchantList();
        updateEvolveEnchantUi();
        if (tab == Tab.EVOLVE && !evolveTab.visible) {
            showTab(Tab.HIVE, unitPage);
        }
        if (tab == Tab.FLUIDS && !fluidsTab.visible) {
            showTab(Tab.HIVE, unitPage);
        }
        updateTabButtons();
        updateHeartWidgets();
        boolean scrollableFluids = tab == Tab.FLUIDS && menu.fluidColumnCount() > HiveMenu.FLUID_COLUMNS;
        fluidPull.visible = tab == Tab.FLUIDS;
        fluidDrain.visible = tab == Tab.FLUIDS;
        fluidLeft.visible = scrollableFluids;
        fluidRight.visible = scrollableFluids;
        updateRedstoneWidgets();
        if (tab == Tab.BLOCKS) {
            refreshBlocks(false);
        }
        if (tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_LOCATIONS) {
            refreshScoutLocations(false);
        }
        if (tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_TEAM) {
            refreshScoutTeam(false);
        }
        if (tab == Tab.UNITS) {
            refreshUnitList(false);
            if (!behaviorLoaded && viewedUnit >= 0 && menu.viewReady(viewSeq) && menu.viewKind() == unitPage) {
                loadBehavior();
            }
        }
    }

    /** Killing a unit cannot be undone, so the player is asked first. Whatever the answer, this screen is shown again. */
    private void askToKillAllUnits() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.KillAllUnitsPayload());
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.portals.kill_all_title"), Component.translatable("screen.projecthivemind.portals.kill_all_message"),
                CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    private void askToKillUnit() {
        int unit = viewedUnit;
        if (unit < 0) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.KillUnitPayload(unit));
                viewedUnit = -1;
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.unit.kill_title"),
                Component.translatable("screen.projecthivemind.unit.kill_message"),
                CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    /** Whether the page's unit has a job to show: only soldiers, workers and scouts (on a trip) do jobs. */
    /** Clearing every planting spot of a kind cannot be undone, so the player is asked first; this screen comes back either way. */
    private void askToClearSpots(HiveCollector.PlantKind kind) {
        int unit = viewedUnit;
        if (unit < 0) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new SetCollectorTaskPayload(unit, taskOp(kind, 2), "", BlockPos.ZERO));
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.collector.clear_title." + kind.name().toLowerCase(Locale.ROOT)),
                Component.translatable("screen.projecthivemind.collector.clear_message"),
                CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }


    /** Close the menu so that the player can left click the blocks to plant on, in the world. */
    private void startPlantPick(HiveCollector.PlantKind kind) {
        if (viewedUnit < 0) {
            return;
        }
        int unit = viewedUnit;
        onClose();
        HiveSelection.startPlantPick(unit, kind == HiveCollector.PlantKind.SAPLING);
    }

    /** The operation number the server wants: saplings are the same as crops, plus 10. */
    private static int taskOp(HiveCollector.PlantKind kind, int op) {
        return kind == HiveCollector.PlantKind.SAPLING ? op + 10 : op;
    }

    /** What the viewed collector plants for this kind, as an item stack to draw (empty for none). */
    private ItemStack currentPlant(HiveCollector.PlantKind kind) {
        SyncUnitsPayload.Entry entry = ClientUnits.entry(viewedUnit);
        if (entry == null) {
            return ItemStack.EMPTY;
        }
        String name = kind == HiveCollector.PlantKind.SAPLING ? entry.task().sapling() : entry.task().seed();
        ResourceLocation id = name.isEmpty() ? null : ResourceLocation.tryParse(name);
        return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** Pick what is planted: a list of everything that can be planted that way, shown over this screen. */
    private void openPlantPicker(HiveCollector.PlantKind kind) {
        int unit = viewedUnit;
        if (unit < 0) {
            return;
        }
        Minecraft.getInstance().setScreen(new SeedPickerScreen(this, kind, item ->
                PacketDistributor.sendToServer(new SetCollectorTaskPayload(unit, taskOp(kind, 0),
                        item == null ? "" : BuiltInRegistries.ITEM.getKey(item).toString(), BlockPos.ZERO))));
    }

    /** The block the viewed worker fills gaps with, as an item to show on the button; empty if none is chosen. */
    private ItemStack currentFill() {
        SyncUnitsPayload.Entry entry = ClientUnits.entry(viewedUnit);
        String name = entry == null || unitPage != UnitKind.WORKER ? "" : entry.task().seed();
        ResourceLocation id = name.isEmpty() ? null : ResourceLocation.tryParse(name);
        return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** Pick the fill block: every plain full block, as a scrolling grid shown over this screen. */
    private void openFillPicker() {
        int unit = viewedUnit;
        if (unit < 0) {
            return;
        }
        Minecraft.getInstance().setScreen(new SeedPickerScreen(this, Component.translatable("screen.projecthivemind.fill.title"),
                item -> com.projecthivemind.entity.HiveWorker.fillBlock(item) != null,
                item -> PacketDistributor.sendToServer(new com.projecthivemind.network.SetWorkerFillPayload(unit,
                        item == null ? "" : BuiltInRegistries.ITEM.getKey(item).toString()))));
    }

    /** Pick the fuel the furnace is kept filled with: everything that burns, as a scrolling grid shown over this screen. */
    private void openFurnaceFuelPicker() {
        int container = menu.containerId;
        Minecraft.getInstance().setScreen(new SeedPickerScreen(this, Component.translatable("screen.projecthivemind.furnace_fuel.title"),
                item -> com.projecthivemind.HiveFurnace.isFuel(new ItemStack(item)),
                item -> PacketDistributor.sendToServer(new com.projecthivemind.network.SetFurnaceFuelPayload(container,
                        item == null ? "" : BuiltInRegistries.ITEM.getKey(item).toString()))));
    }

    /** The item the viewed worker puts in composters, as an item to show on the button; empty if none is chosen. */
    private ItemStack currentCompost() {
        SyncUnitsPayload.Entry entry = ClientUnits.entry(viewedUnit);
        String name = entry == null || unitPage != UnitKind.FEEDER ? "" : entry.task().sapling();
        ResourceLocation id = name.isEmpty() ? null : ResourceLocation.tryParse(name);
        return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** Pick the item for the composters: everything that can be composted, as a scrolling grid shown over this screen. */
    private void openCompostPicker() {
        int unit = viewedUnit;
        if (unit < 0) {
            return;
        }
        Minecraft.getInstance().setScreen(new SeedPickerScreen(this, Component.translatable("screen.projecthivemind.compost.title"),
                com.projecthivemind.entity.HiveWorker::compostable,
                item -> PacketDistributor.sendToServer(new com.projecthivemind.network.SetWorkerCompostPayload(unit,
                        item == null ? "" : BuiltInRegistries.ITEM.getKey(item).toString()))));
    }

    /** A button that shows the seed chosen, as its item, where a label would be. */
    private static final class SeedButton extends Button {
        private final Supplier<ItemStack> seed;

        SeedButton(int x, int y, int width, int height, Supplier<ItemStack> seed, Button.OnPress onPress) {
            super(x, y, width, height, Component.empty(), onPress, DEFAULT_NARRATION);
            this.seed = seed;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            super.renderWidget(graphics, mouseX, mouseY, partialTick);
            ItemStack stack = seed.get();
            if (!stack.isEmpty()) {
                graphics.renderItem(stack, getX() + 2, getY() + 2);
            }
        }

        @Override
        public void renderString(GuiGraphics graphics, Font font, int color) {
        }
    }

    /** A square button showing an item as its icon, with a tooltip saying what it does: the Go buttons use it, so they take little room. */
    private static final class GoButton extends Button {
        private final ItemStack icon;

        GoButton(int x, int y, int size, Component description, Button.OnPress onPress) {
            this(x, y, size, Items.ENDER_EYE, description, onPress);
        }

        GoButton(int x, int y, int size, net.minecraft.world.item.Item item, Component description, Button.OnPress onPress) {
            super(x, y, size, size, Component.empty(), onPress, DEFAULT_NARRATION);
            this.icon = new ItemStack(item);
            setTooltip(Tooltip.create(description));
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            super.renderWidget(graphics, mouseX, mouseY, partialTick);
            graphics.renderItem(icon, getX() + (width - 16) / 2, getY() + (height - 16) / 2);
        }

        @Override
        public void renderString(GuiGraphics graphics, Font font, int color) {
        }
    }

    /**
     * An on/off option drawn as an icon: lit with a green frame when it is on, dimmed when off. What it is and what it does is in its tooltip,
     * which also says whether it is on.
     */
    private static final class ToggleButton extends Button {
        private final ItemStack icon;
        private final Component title;
        private final Component description;
        /** For a switch between two things (not on and off): what it shows and says while it is "off"; null for a plain on/off option. */
        private ItemStack offIcon;
        private Component offTitle;
        private Component offDescription;
        private boolean selected;

        /** A switch between two modes: it shows the icon and text of the one it is in; a click goes to the other. */
        ToggleButton(int x, int y, ItemStack onIcon, String onKey, ItemStack offIcon, String offKey, Runnable onChange) {
            this(x, y, onIcon, onKey, onChange);
            this.offIcon = offIcon;
            this.offTitle = Component.translatable(offKey);
            this.offDescription = Component.translatable(offKey + ".desc");
            refreshTooltip();
        }

        ToggleButton(int x, int y, ItemStack icon, String key, Runnable onChange) {
            super(x, y, 24, 24, Component.empty(), button -> {
                ToggleButton toggle = (ToggleButton) button;
                toggle.setSelected(!toggle.selected);
                onChange.run();
            }, DEFAULT_NARRATION);
            this.icon = icon;
            this.title = Component.translatable(key);
            this.description = Component.translatable(key + ".desc");
            refreshTooltip();
        }

        boolean selected() {
            return selected;
        }

        /** Set it without telling anyone (for showing what the unit already has). */
        void setSelected(boolean value) {
            selected = value;
            refreshTooltip();
        }

        private void refreshTooltip() {
            if (offIcon != null) {
                Component mode = selected ? title : offTitle;
                Component about = selected ? description : offDescription;
                setTooltip(Tooltip.create(Component.empty().append(mode.copy().withStyle(net.minecraft.ChatFormatting.WHITE))
                        .append(Component.literal("\n")).append(about.copy().withStyle(net.minecraft.ChatFormatting.GRAY))
                        .append(Component.literal("\n")).append(Component.translatable("screen.projecthivemind.toggle.switch").withStyle(net.minecraft.ChatFormatting.DARK_GRAY))));
                return;
            }
            Component state = Component.translatable(selected ? "screen.projecthivemind.toggle.on" : "screen.projecthivemind.toggle.off")
                    .withStyle(selected ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED);
            setTooltip(Tooltip.create(Component.empty()
                    .append(title.copy().withStyle(net.minecraft.ChatFormatting.WHITE)).append(Component.literal("  ")).append(state)
                    .append(Component.literal("\n")).append(description.copy().withStyle(net.minecraft.ChatFormatting.GRAY))));
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            super.renderWidget(graphics, mouseX, mouseY, partialTick);
            if (offIcon != null) {
                // A switch: always lit, with the picture of the mode it is in.
                graphics.renderItem(selected ? icon : offIcon, getX() + 4, getY() + 4);
                graphics.renderOutline(getX(), getY(), getWidth(), getHeight(), active ? 0xFF55AAFF : 0xFF2C4A7A);
                return;
            }
            graphics.renderItem(icon, getX() + 4, getY() + 4);
            if (!selected) {
                // Off: the icon is dimmed.
                graphics.fill(getX() + 2, getY() + 2, getX() + getWidth() - 2, getY() + getHeight() - 2, 0x99000000);
            } else {
                graphics.renderOutline(getX(), getY(), getWidth(), getHeight(), active ? 0xFF55FF55 : 0xFF2C7A2C);
            }
        }

        @Override
        public void renderString(GuiGraphics graphics, Font font, int color) {
        }
    }

    // ---- the behaviour settings of the viewed unit ----

    /**
     * Build the checkboxes and the radius fields, disabled and empty. They are filled in, and enabled, by
     * {@link #loadBehavior()} once the server's real settings for the viewed unit have reached the client: showing
     * placeholders would hide the real settings and let them be overwritten. Each option that has a radius has its own
     * number field at the right of its row.
     */
    private void initBehaviorWidgets() {
        behaviorLoaded = false;
        filling = true;
        soldierWidgets.clear();
        workerWidgets.clear();
        collectorWidgets.clear();
        feederWidgets.clear();

        // Soldiers: icon options in a row. Combat first (which mobs they go after, then the bow), a gap and a line, then movement: what they do when idle.
        hostileInHiveArea = behaviorToggle(soldierWidgets, 0, Items.IRON_SWORD, "screen.projecthivemind.behavior.hostile_in_hive", this::sendSoldierBehavior);
        allInHiveArea = behaviorToggle(soldierWidgets, 30, Items.DIAMOND_SWORD, "screen.projecthivemind.behavior.all_in_hive", this::sendSoldierBehavior);
        soldierRanged = behaviorToggle(soldierWidgets, 60, Items.BOW, "screen.projecthivemind.behavior.ranged", this::sendSoldierBehavior);
        // Soldiers always stay inside the border; when idle they either wander about or gather at the Heart: one switch.
        soldierIdle = behaviorSwitch(soldierWidgets, 116, Items.LEATHER_BOOTS, "screen.projecthivemind.behavior.wander", Items.BEE_NEST,
                "screen.projecthivemind.behavior.stay_at_heart", this::sendSoldierBehavior);

        // Workers: icon options in sections (two columns): what to run from, mine, farm, chop, flatten, and what to do when idle. A radius box sits beside
        // the options that have one. The widgets are made at their unscrolled places.
        behaviorScroll = 0;
        appliedScroll = 0;
        Runnable send = this::sendWorkerBehavior;
        // Safety (column 0, section 0)
        workerFlee = workerToggle(0, 0, 0, Items.SHIELD, "screen.projecthivemind.behavior.worker_flee", send);
        workerRadii[2] = workerRadius(0, 0, 28, 2, send);
        // Mining (column 1, section 0)
        mineOre = workerToggle(1, 0, 0, Items.IRON_PICKAXE, "screen.projecthivemind.behavior.mine_ore", send);
        workerRadii[0] = workerRadius(1, 0, 28, 0, send);
        digThrough = workerToggle(1, 0, 66, Items.DIAMOND_SHOVEL, "screen.projecthivemind.behavior.dig_through", send);
        // Farming (column 0, section 1)
        clearPlants = workerToggle(0, 1, 0, Items.SHEARS, "screen.projecthivemind.behavior.clear_plants", send);
        // Woodwork (column 1, section 1)
        fellTrees = workerToggle(1, 1, 0, Items.IRON_AXE, "screen.projecthivemind.behavior.fell_trees", send);
        // Terrain (column 0, section 2): flatten the hive area, the block that fills the gaps (chosen from a list), and the team area.
        flattenGround = workerToggle(0, 2, 0, Items.GRASS_BLOCK, "screen.projecthivemind.behavior.flatten_ground", send);
        fillButton = addRenderableWidget(new SeedButton(leftPos + BEHAVIOR_X + 2 + 28, topPos + BEHAVIOR_TOP + 2 * WORKER_SECTION + 14, 20, 20,
                this::currentFill, button -> openFillPicker()));
        fillButton.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.behavior.flatten_ground.tooltip")));
        workerWidgets.add(fillButton);
        flattenTeam = workerToggle(0, 2, 54, Items.RECOVERY_COMPASS, "screen.projecthivemind.behavior.flatten_team", send);
        // Idle (column 1, section 2): always inside the border; idle, it wanders or gathers at the Heart.
        workerIdle = workerSwitch(1, 2, 0, Items.LEATHER_BOOTS, "screen.projecthivemind.behavior.wander", Items.BEE_NEST, "screen.projecthivemind.behavior.stay_at_heart", send);

        // Feeders: channelling on crops (with bone meal, which only counts while channelling), channelling on saplings, and composters:
        // the box, and at the end of its row the item put in them (chosen from what can be composted).
        channelCrops = behaviorToggle(feederWidgets, 0, Items.WHEAT, "screen.projecthivemind.feeder.channel_crops");
        channelSaplings = behaviorToggle(feederWidgets, 30, Items.OAK_SAPLING, "screen.projecthivemind.feeder.channel_saplings");
        useBoneMeal = behaviorToggle(feederWidgets, 60, Items.BONE_MEAL, "screen.projecthivemind.feeder.bone_meal");
        useComposter = behaviorToggle(feederWidgets, 100, Items.COMPOSTER, "screen.projecthivemind.feeder.composter");
        // The item the composters are fed with, beside the composter option.
        compostButton = addRenderableWidget(new SeedButton(leftPos + BEHAVIOR_X + 128, topPos + BEHAVIOR_TOP + 2, 20, 20,
                this::currentCompost, button -> openCompostPicker()));
        compostButton.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.behavior.use_composter.tooltip")));
        feederWidgets.add(compostButton);
        gatherPollen = behaviorToggle(feederWidgets, 170, Items.HONEYCOMB, "screen.projecthivemind.feeder.pollen");

        // Collectors: two planting tasks, crops and saplings. For each, the item (picked from a list) and the soil blocks it is
        // planted on (set in the world). Their rows: the item, how many spots, and a button to clear them.
        int labelEnd = font.width(Component.translatable("screen.projecthivemind.collector.seed")) + 8;
        seedButton = addRenderableWidget(new SeedButton(leftPos + BEHAVIOR_X + 4 + labelEnd, topPos + CROP_ROW_Y, 20, 20,
                () -> currentPlant(HiveCollector.PlantKind.CROP), button -> openPlantPicker(HiveCollector.PlantKind.CROP)));
        seedButton.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.collector.seed.tooltip")));
        collectorWidgets.add(seedButton);
        collectorWidgets.add(addRenderableWidget(new GoButton(leftPos + BEHAVIOR_X + 4 + labelEnd + 24, topPos + CROP_ROW_Y, 20, Items.IRON_HOE,
                Component.translatable("screen.projecthivemind.collector.select_area"), button -> startPlantPick(HiveCollector.PlantKind.CROP))));
        clearSpotButton = addRenderableWidget(new GoButton(leftPos + unitRight() - 22, topPos + CROP_ROW_Y, 20, Items.BARRIER,
                Component.translatable("screen.projecthivemind.collector.clear_spots"), button -> askToClearSpots(HiveCollector.PlantKind.CROP)));
        collectorWidgets.add(clearSpotButton);
        int saplingLabelEnd = font.width(Component.translatable("screen.projecthivemind.collector.sapling")) + 8;
        saplingButton = addRenderableWidget(new SeedButton(leftPos + BEHAVIOR_X + 4 + saplingLabelEnd, topPos + SAPLING_ROW_Y, 20, 20,
                () -> currentPlant(HiveCollector.PlantKind.SAPLING), button -> openPlantPicker(HiveCollector.PlantKind.SAPLING)));
        saplingButton.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.collector.sapling.tooltip")));
        collectorWidgets.add(saplingButton);
        collectorWidgets.add(addRenderableWidget(new GoButton(leftPos + BEHAVIOR_X + 4 + saplingLabelEnd + 24, topPos + SAPLING_ROW_Y, 20, Items.IRON_HOE,
                Component.translatable("screen.projecthivemind.collector.select_area"), button -> startPlantPick(HiveCollector.PlantKind.SAPLING))));
        clearSaplingSpotsButton = addRenderableWidget(new GoButton(leftPos + unitRight() - 22, topPos + SAPLING_ROW_Y, 20, Items.BARRIER,
                Component.translatable("screen.projecthivemind.collector.clear_spots"), button -> askToClearSpots(HiveCollector.PlantKind.SAPLING)));
        collectorWidgets.add(clearSaplingSpotsButton);
        collectorPickUp = behaviorToggle(collectorWidgets, 2, Items.HOPPER, "screen.projecthivemind.behavior.collector_pickup", this::sendCollectorBehavior);

        setBehaviorEnabled(false);
        filling = false;
    }

    private ToggleButton workerToggle(int column, int section, int dx, net.minecraft.world.item.Item icon, String key, Runnable onChange) {
        ToggleButton toggle = new ToggleButton(leftPos + BEHAVIOR_X + 2 + column * WORKER_COLUMN + dx, topPos + BEHAVIOR_TOP + section * WORKER_SECTION + 14,
                new ItemStack(icon), key, onChange);
        workerWidgets.add(toggle);
        return addRenderableWidget(toggle);
    }

    private ToggleButton workerSwitch(int column, int section, int dx, net.minecraft.world.item.Item onIcon, String onKey, net.minecraft.world.item.Item offIcon, String offKey, Runnable onChange) {
        ToggleButton toggle = new ToggleButton(leftPos + BEHAVIOR_X + 2 + column * WORKER_COLUMN + dx, topPos + BEHAVIOR_TOP + section * WORKER_SECTION + 14,
                new ItemStack(onIcon), onKey, new ItemStack(offIcon), offKey, onChange);
        workerWidgets.add(toggle);
        return addRenderableWidget(toggle);
    }

    /** A radius box beside an icon of a section. */
    private EditBox workerRadius(int column, int section, int dx, int index, Runnable onChange) {
        EditBox box = radiusBox(workerWidgets, 0, index, onChange);
        box.setPosition(leftPos + BEHAVIOR_X + 2 + column * WORKER_COLUMN + dx, topPos + BEHAVIOR_TOP + section * WORKER_SECTION + 18);
        return box;
    }

    /** The number field at the right of an option's row: how far that option reaches. Reports each valid number typed. */
    private EditBox radiusBox(List<AbstractWidget> group, int row, int index, Runnable onChange) {
        EditBox box = addRenderableWidget(new EditBox(font, leftPos + unitRight() - 34, topPos + BEHAVIOR_TOP + row * BEHAVIOR_ROW - 1, 32, 16,
                Component.translatable("screen.projecthivemind.behavior.radius")));
        box.setMaxLength(2);
        box.setFilter(text -> text.matches("\\d*"));
        box.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.behavior.radius.tooltip")));
        box.setResponder(text -> {
            if (!text.isEmpty() && !filling && behaviorLoaded) {
                onChange.run();
            }
        });
        group.add(box);
        return box;
    }

    /** What a radius box says, or 0 when it is empty. */
    private static int number(EditBox box) {
        return box.getValue().isEmpty() ? 0 : Integer.parseInt(box.getValue());
    }


    private Checkbox behaviorBox(List<AbstractWidget> group, int row, String key, Runnable onChange) {
        Checkbox box = Checkbox.builder(Component.translatable(key), font)
                .maxWidth(unitRight() - BEHAVIOR_X)
                .onValueChange((checkbox, value) -> onChange.run())
                .build();
        box.setPosition(leftPos + BEHAVIOR_X, topPos + BEHAVIOR_TOP + row * BEHAVIOR_ROW);
        group.add(box);
        return addRenderableWidget(box);
    }

    /** An icon option at this many pixels from the left of the settings area, in the first row. */
    private ToggleButton behaviorToggle(List<AbstractWidget> group, int x, net.minecraft.world.item.Item icon, String key) {
        return behaviorToggle(group, x, icon, key, this::sendFeederBehavior);
    }

    private ToggleButton behaviorSwitch(List<AbstractWidget> group, int x, net.minecraft.world.item.Item onIcon, String onKey, net.minecraft.world.item.Item offIcon,
                                        String offKey, Runnable onChange) {
        ToggleButton toggle = new ToggleButton(leftPos + BEHAVIOR_X + x, topPos + BEHAVIOR_TOP, new ItemStack(onIcon), onKey, new ItemStack(offIcon), offKey, onChange);
        group.add(toggle);
        return addRenderableWidget(toggle);
    }

    private ToggleButton behaviorToggle(List<AbstractWidget> group, int x, net.minecraft.world.item.Item icon, String key, Runnable onChange) {
        ToggleButton toggle = new ToggleButton(leftPos + BEHAVIOR_X + x, topPos + BEHAVIOR_TOP, new ItemStack(icon), key, onChange);
        group.add(toggle);
        return addRenderableWidget(toggle);
    }

    private void setBehaviorEnabled(boolean enabled) {
        for (List<AbstractWidget> group : List.of(soldierWidgets, workerWidgets, collectorWidgets, feederWidgets)) {
            for (AbstractWidget widget : group) {
                if (widget instanceof EditBox editBox) {
                    editBox.setEditable(enabled);
                } else {
                    widget.active = enabled;
                }
            }
        }
        if (enabled && useBoneMeal != null) {
            useBoneMeal.active = channelCrops.selected() || channelSaplings.selected();
        }
    }

    /** Fill the widgets of the open page from the viewed unit's real settings, once, and let the player edit them. */
    private void loadBehavior() {
        int flags = menu.viewFlags();
        int[] radii = {menu.viewRadius(0), menu.viewRadius(1), menu.viewRadius(2), menu.viewRadius(3)};
        filling = true;
        switch (unitPage) {
            case SOLDIER -> {
                SoldierBehavior soldier = SoldierBehavior.from(flags, radii);
                allInHiveArea.setSelected(soldier.allInHiveArea());
                hostileInHiveArea.setSelected(soldier.hostileInHiveArea());
                soldierIdle.setSelected(soldier.wander());
                soldierRanged.setSelected(soldier.ranged());
            }
            case WORKER -> {
                WorkerBehavior worker = WorkerBehavior.from(flags, radii);
                mineOre.setSelected(worker.mineOre());
                digThrough.setSelected(worker.digThrough());
                clearPlants.setSelected(worker.clearPlants());
                workerIdle.setSelected(worker.wander());
                flattenGround.setSelected(worker.flattenGround());
                flattenTeam.setSelected(worker.flattenTeam());
                fellTrees.setSelected(worker.fellTrees());
                workerFlee.setSelected(worker.fleeHostiles());
                int[] values = worker.radii();
                for (int i = 0; i < workerRadii.length; i++) {
                    if (workerRadii[i] != null) {
                        workerRadii[i].setValue(String.valueOf(values[i]));
                    }
                }
            }
            case FEEDER -> {
                FeederBehavior feeder = FeederBehavior.from(flags, radii);
                channelCrops.setSelected(feeder.channelCrops());
                channelSaplings.setSelected(feeder.channelSaplings());
                useBoneMeal.setSelected(feeder.useBoneMeal());
                useComposter.setSelected(feeder.useComposter());
                gatherPollen.setSelected(feeder.gatherPollen());
                useBoneMeal.active = channelCrops.selected() || channelSaplings.selected();
            }
            case COLLECTOR -> {
                // The tasks come with the unit list; the tick box is a setting.
                collectorPickUp.setSelected((flags & 1) != 0);
            }
            case SCOUT -> {
            }
        }
        filling = false;
        behaviorLoaded = true;
        setBehaviorEnabled(true);
    }

    /** Tick a checkbox to match a value, without that counting as the player clicking it. */
    private static void setChecked(Checkbox box, boolean value) {
        if (box.selected() != value) {
            box.onPress();
        }
    }

    private boolean canSend() {
        return !filling && behaviorLoaded && viewedUnit >= 0;
    }

    private void sendSoldierBehavior() {
        if (canSend()) {
            SoldierBehavior behavior = new SoldierBehavior(allInHiveArea.selected(), hostileInHiveArea.selected(), true, soldierIdle.selected(), !soldierIdle.selected(), soldierRanged.selected());
            sendBehavior(behavior.flags(), behavior.radii());
        }
    }

    private void sendWorkerBehavior() {
        if (canSend()) {
            WorkerBehavior behavior = new WorkerBehavior(mineOre.selected(), number(workerRadii[0]), false,
                    0, digThrough.selected(), true, false, clearPlants.selected(), workerIdle.selected(), flattenGround.selected(), flattenTeam.selected(), fellTrees.selected(), workerFlee.selected(), number(workerRadii[2]), !workerIdle.selected());
            sendBehavior(behavior.flags(), behavior.radii());
        }
    }

    private void sendFeederBehavior() {
        // The bone meal tick belongs to channelling: it can only be changed while that is ticked.
        useBoneMeal.active = channelCrops.selected() || channelSaplings.selected();
        if (canSend()) {
            FeederBehavior behavior = new FeederBehavior(channelCrops.selected(), useBoneMeal.selected(), channelSaplings.selected(), useComposter.selected(), gatherPollen.selected());
            sendBehavior(behavior.flags(), behavior.radii());
        }
    }

    private void sendCollectorBehavior() {
        if (canSend()) {
            sendBehavior(collectorPickUp.selected() ? 1 : 0, new int[4]);
        }
    }


    private void sendBehavior(int flags, int[] radii) {
        List<Integer> list = new ArrayList<>();
        for (int radius : radii) {
            list.add(radius);
        }
        if (editAllButton.selected()) {
            // Every unit of this kind gets these settings.
            for (SyncUnitsPayload.Entry entry : ClientUnits.all()) {
                if (entry.kind() == unitPage.ordinal()) {
                    PacketDistributor.sendToServer(new SetUnitBehaviorPayload(entry.entityId(), flags, list));
                }
            }
            return;
        }
        PacketDistributor.sendToServer(new SetUnitBehaviorPayload(viewedUnit, flags, list));
    }

    // ---- clicks and drawing ----

    /**
     * The server ignores vanilla container clicks from spectators, which the bodyless hivemind is. Send the click
     * over our own packet instead; the server applies it and sends the result back.
     */
    @Override
    protected void slotClicked(@Nullable Slot slot, int slotId, int mouseButton, ClickType type) {
        if (slot != null) {
            slotId = slot.index;
        }
        PacketDistributor.sendToServer(new HiveMenuClickPayload(menu.containerId, slotId, mouseButton, type));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        layoutStations();
        mouseXNow = mouseX;
        mouseYNow = mouseY;
        super.render(graphics, mouseX, mouseY, partialTick);
        drawTotemStatus(graphics, mouseX, mouseY);
        drawEnchantRows(graphics);
        // The Evolve tab lights up green, and pulses, while there is a task the hive can do now, or an enchanted book in storage that it could learn from.
        if (evolveTab.visible && ((menu.evolveReady() & ~menu.evolveMask()) != 0 || (menu.hasEnchanting() && ClientEnchants.anyReady()))) {
            double pulse = 0.5D + 0.5D * Math.sin(System.currentTimeMillis() / 300.0D);
            int x = evolveTab.getX();
            int y = evolveTab.getY();
            graphics.fill(x, y, x + evolveTab.getWidth(), y + evolveTab.getHeight(), ((int) (0x30 + 0x40 * pulse) << 24) | 0x55FF55);
            graphics.renderOutline(x - 1, y - 1, evolveTab.getWidth() + 2, evolveTab.getHeight() + 2, 0xFF000000 | ((0x80 + (int) (0x7F * pulse)) << 8) | 0x40);
        }
        // The Blocks tab glows orange while a construction is held up (workers short of blocks or a tool), green while one is done.
        boolean held = anyConstructionLacking();
        if (blocksTab.visible && (held || anyConstructionDone())) {
            int colour = held ? 0xFF9020 : 0x55DD55;
            double pulse = 0.5D + 0.5D * Math.sin(System.currentTimeMillis() / 300.0D);
            int x = blocksTab.getX();
            int y = blocksTab.getY();
            graphics.fill(x, y, x + blocksTab.getWidth(), y + blocksTab.getHeight(), ((int) (0x30 + 0x40 * pulse) << 24) | colour);
            graphics.renderOutline(x - 1, y - 1, blocksTab.getWidth() + 2, blocksTab.getHeight() + 2, 0xFF000000 | colour);
        }
        // The head being dragged to another team follows the cursor.
        SyncUnitsPayload.Entry dragged = dragUnit >= 0 && (tab == Tab.BLOCKS || scoutTeamShown()) ? ClientUnits.entry(dragUnit) : null;
        if (dragged != null) {
            UnitKind dragKind = UnitKind.values()[dragged.kind()];
            graphics.pose().pushPose();
            graphics.pose().translate(0.0F, 0.0F, 400.0F);
            HeadIcons.draw(graphics, mouseX - TEAM_HEAD / 2, mouseY - TEAM_HEAD / 2, mouseX + TEAM_HEAD / 2, mouseY + TEAM_HEAD / 2, unitEntity(dragUnit, dragKind), dragKind);
            graphics.pose().popPose();
        } else {
            dragUnit = -1;
        }
        if (tab == Tab.HIVE) {
            renderUnitIcons(graphics, mouseX, mouseY);
            renderRecentRecipes(graphics, mouseX, mouseY);
            net.minecraft.world.inventory.Slot trash = menu.trashSlot();
            if (trash.isActive() && !trash.hasItem() && mouseX >= leftPos + trash.x && mouseX < leftPos + trash.x + 16 && mouseY >= topPos + trash.y && mouseY < topPos + trash.y + 16) {
                graphics.renderTooltip(font, Component.translatable("screen.projecthivemind.hive.trash.about"), mouseX, mouseY);
            }
        }
        if (tab == Tab.EVOLVE) {
            renderEvolveTooltips(graphics, mouseX, mouseY);
            renderEvolveEnchantTooltip(graphics, mouseX, mouseY);
        }
        if (tab == Tab.FLUIDS) {
            renderFluidTooltips(graphics, mouseX, mouseY);
        }
        if (overRedstoneHeading(mouseX, mouseY)) {
            graphics.renderTooltip(font, font.split(Component.translatable("screen.projecthivemind.redstone.help"), 240), mouseX, mouseY);
        }
        if (heartInfoButton.visible && heartInfoButton.isHovered()) {
            graphics.renderTooltip(font, font.split(infoText("heart", "screen.projecthivemind.heart.name", 4), 240), mouseX, mouseY);
        }
        // The info popup of the "!" button is drawn here, by the cursor and kept on the screen, wide enough to read in a few lines.
        if (infoButton.visible && infoButton.isHovered()) {
            graphics.renderTooltip(font, font.split(infoText(unitPage), 240), mouseX, mouseY);
        }
        this.renderTooltip(graphics, mouseX, mouseY);
    }

    // ---- the Fluids tab: a meter for each fluid the hive keeps, with a slot over it to empty a container into it and one under it to fill one ----

    private void askToDrainFluids() {
        Minecraft minecraft = Minecraft.getInstance();
        int container = menu.containerId;
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.DrainFluidsPayload(container));
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.fluids.drain_title"), Component.translatable("screen.projecthivemind.fluids.drain_message"),
                CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    private void scrollFluids(int by) {
        int max = Math.max(0, menu.fluidColumnCount() - HiveMenu.FLUID_COLUMNS);
        int column = Math.max(0, Math.min(max, menu.fluidScroll() + by));
        if (column != menu.fluidScroll()) {
            PacketDistributor.sendToServer(new com.projecthivemind.network.ScrollFluidsPayload(menu.containerId, column));
        }
    }

    private static Component fluidAmount(net.minecraft.resources.ResourceLocation id, int amount) {
        if (id.equals(com.projecthivemind.HiveFluids.XP)) {
            return Component.translatable("screen.projecthivemind.fluids.xp", amount, com.projecthivemind.HiveFluids.XP_CAPACITY);
        }
        return Component.translatable("screen.projecthivemind.fluids.amount", String.format(Locale.ROOT, "%.2f", amount / (double) com.projecthivemind.HiveFluids.BUCKET),
                com.projecthivemind.HiveFluids.CAPACITY / com.projecthivemind.HiveFluids.BUCKET);
    }

    private void renderFluids(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable("screen.projecthivemind.fluids.output_label"), HiveMenu.FLUID_OUTPUT_X - 44, HiveMenu.FLUID_OUTPUT_Y + 4, 0xA0A0A0, false);
        List<com.projecthivemind.network.SyncFluidsPayload.Entry> fluids = ClientFluids.all();
        for (int c = 0; c < HiveMenu.FLUID_COLUMNS; c++) {
            int column = menu.fluidScroll() + c;
            if (column >= menu.fluidColumnCount()) {
                break;
            }
            int x = HiveMenu.FLUID_X + c * HiveMenu.FLUID_STEP - 4;
            int y = HiveMenu.FLUID_METER_Y;
            int height = HiveMenu.FLUID_METER_HEIGHT;
            graphics.fill(x - 1, y - 1, x + 25, y + height + 1, SLOT_EDGE);
            graphics.fill(x, y, x + 24, y + height, SLOT_FILL);
            String label;
            if (column < fluids.size()) {
                com.projecthivemind.network.SyncFluidsPayload.Entry entry = fluids.get(column);
                int filled = (int) ((long) height * entry.amount() / com.projecthivemind.HiveFluids.capacity(entry.id()));
                if (entry.amount() > 0 && filled < 1) {
                    // A little in the meter always shows, even when it is less than a pixel (experience, a bottle at a time).
                    filled = 1;
                }
                graphics.fill(x, y + height - filled, x + 24, y + height, ClientFluids.color(entry.id()));
                for (int quarter = 1; quarter < 4; quarter++) {
                    graphics.fill(x, y + height * quarter / 4, x + 6, y + height * quarter / 4 + 1, 0x80FFFFFF);
                }
                label = ClientFluids.name(entry.id()).getString();
            } else {
                graphics.drawString(font, "+", x + 12 - font.width("+") / 2, y + height / 2 - 4, 0xFF909090, false);
                label = Component.translatable("screen.projecthivemind.fluids.new").getString();
            }
            String shown = font.plainSubstrByWidth(label, HiveMenu.FLUID_STEP - 4);
            graphics.drawString(font, shown, x + 12 - font.width(shown) / 2, HiveMenu.FLUID_TOP_Y - 12, 0xA0A0A0, false);
        }
    }

    private void renderFluidTooltips(GuiGraphics graphics, int mouseX, int mouseY) {
        List<com.projecthivemind.network.SyncFluidsPayload.Entry> fluids = ClientFluids.all();
        for (int c = 0; c < HiveMenu.FLUID_COLUMNS; c++) {
            int column = menu.fluidScroll() + c;
            if (column >= menu.fluidColumnCount()) {
                break;
            }
            int x = leftPos + HiveMenu.FLUID_X + c * HiveMenu.FLUID_STEP - 4;
            int y = topPos + HiveMenu.FLUID_METER_Y;
            if (mouseX >= x && mouseX < x + 24 && mouseY >= y && mouseY < y + HiveMenu.FLUID_METER_HEIGHT) {
                if (column < fluids.size()) {
                    com.projecthivemind.network.SyncFluidsPayload.Entry entry = fluids.get(column);
                    graphics.renderComponentTooltip(font, List.of(ClientFluids.name(entry.id()), fluidAmount(entry.id(), entry.amount())), mouseX, mouseY);
                } else {
                    graphics.renderTooltip(font, Component.translatable("screen.projecthivemind.fluids.new.tooltip"), mouseX, mouseY);
                }
                return;
            }
        }
        // An empty slot says what it is for.
        if (hoveredSlot != null && menu.isFluidSlot(hoveredSlot) && hoveredSlot.isActive() && !hoveredSlot.hasItem()) {
            graphics.renderTooltip(font, Component.translatable(menu.isFluidOutputSlot(hoveredSlot) ? "screen.projecthivemind.fluids.output"
                    : menu.isFluidTopSlot(hoveredSlot) ? "screen.projecthivemind.fluids.top" : "screen.projecthivemind.fluids.bottom"),
                    mouseX, mouseY);
        }
    }

    // ---- the Heart tab: settings of the Heart itself ----

    private static final int HEART_X = BEHAVIOR_X + 2;
    private static final int HEART_HEAD_Y = 126;
    private static final int HEART_ROW1 = 140;

    /** A name in a colour, then what it does in grey, as one tooltip. */
    private static Component action(String nameKey, String descKey, net.minecraft.ChatFormatting colour) {
        return Component.empty().append(Component.translatable(nameKey).withStyle(colour)).append(Component.literal("\n"))
                .append(Component.translatable(descKey).withStyle(net.minecraft.ChatFormatting.GRAY));
    }

    /** An icon that stands for a setting beside it: its name and what it does show on hover. */
    private AbstractWidget heartLabel(int x, int y, net.minecraft.world.item.Item item, String nameKey, String descKey) {
        IconLabel label = new IconLabel(leftPos + x, topPos + y, 24, new ItemStack(item));
        label.setTooltip(Tooltip.create(action(nameKey, descKey, net.minecraft.ChatFormatting.WHITE)));
        label.visible = false;
        return addRenderableWidget(label);
    }

    /** A plain icon with a tooltip, for naming the number box beside it. */
    private static final class IconLabel extends AbstractWidget {
        private final ItemStack icon;

        IconLabel(int x, int y, int size, ItemStack icon) {
            super(x, y, size, size, Component.empty());
            this.icon = icon;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            graphics.fill(getX(), getY(), getX() + width, getY() + height, 0x33000000);
            graphics.renderOutline(getX(), getY(), width, height, isHoveredOrFocused() ? 0xFFFFFFFF : 0x55FFFFFF);
            graphics.renderItem(icon, getX() + (width - 16) / 2, getY() + (height - 16) / 2);
        }

        @Override
        protected void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput output) {
        }
    }

    /** A box for a food level (0 to 19) beside its icon, on the Heart tab. */
    private EditBox heartBox(int x, int y, String labelKey, String descKey) {
        EditBox box = addRenderableWidget(new EditBox(font, leftPos + x, topPos + y, 30, 14, Component.translatable(labelKey)));
        box.setMaxLength(2);
        box.setFilter(text -> text.isEmpty() || text.chars().allMatch(Character::isDigit));
        box.setTooltip(Tooltip.create(action(labelKey, descKey, net.minecraft.ChatFormatting.WHITE)));
        box.setResponder(text -> {
            if (!text.isEmpty() && box.isFocused()) {
                sendHeartSettings();
            }
        });
        box.visible = false;
        return box;
    }

    private static int foodLevelIn(EditBox box, int otherwise) {
        return box.getValue().isEmpty() ? otherwise : Math.min(19, Integer.parseInt(box.getValue()));
    }

    private void sendHeartSettings() {
        if (heartFilling) {
            return;
        }
        PacketDistributor.sendToServer(new com.projecthivemind.network.SetHeartSettingsPayload(menu.containerId,
                foodLevelIn(heartHoneyBox, menu.heartHoneyBelow()), foodLevelIn(heartSlotBox, menu.heartSlotBelow()), heartHoneyFirst.selected(), heartPerfect.selected()));
    }

    /** True while the Heart tab's widgets are being filled from what the server said, so that filling them does not send it back. */
    private boolean heartFilling;

    /** The widgets of the Heart tab's lower sections, which move down with {@link #heartShift}. */
    private final List<AbstractWidget> heartShiftables = new ArrayList<>();
    /** How far down (in pixels) the Heart tab's feeding and redstone sections are pushed by hearts that take more than one row. */
    private int heartShift;

    private static final int HEART_ROW_LIMIT = 28;

    private boolean heartsStyle() {
        return ClientConfig.healthStyle() == ClientConfig.HealthStyle.HEARTS;
    }

    /** How many rows of hearts the Heart's info box needs (1 when the health is shown as a bar). */
    private int heartRows() {
        return heartsStyle() ? Math.max(1, HeartsBar.rows(ClientState.heartMaxHealth(), (int) Math.ceil(ClientState.heartAbsorption()), HEART_ROW_LIMIT)) : 1;
    }

    /** Work out how far the lower sections are pushed down, and move their widgets to match. */
    private void updateHeartShift() {
        int shift = (heartRows() - 1) * 10;
        if (shift != heartShift) {
            int delta = shift - heartShift;
            for (AbstractWidget widget : heartShiftables) {
                widget.setY(widget.getY() + delta);
            }
            heartShift = shift;
        }
        // The info "!" sits at the end of the box when there are hearts, and beside the bar otherwise.
        heartInfoButton.setX(leftPos + (heartsStyle() ? unitRight() - 22 : BEHAVIOR_X + 4 + 110));
        heartInfoButton.setY(topPos + INFO_TOP + (INFO_HEIGHT + heartShift - 18) / 2);
    }

    private void renderHeartPage(GuiGraphics graphics) {
        updateHeartShift();
        // Like a unit's page: the name over the portrait, the info box, the line before the buttons on the right, then the settings.
        graphics.drawString(font, Component.translatable("screen.projecthivemind.heart.name"), UNIT_LIST_X, UNIT_LIST_TOP - 14, 0xFFFFFF, false);
        graphics.renderOutline(UNIT_LIST_X - 1, UNIT_LIST_TOP - 1, UNIT_HEAD + 2, UNIT_HEAD + 2, HIGHLIGHT);
        graphics.fill(unitRight() + 6, JOB_TOP - 6, unitRight() + 7, imageHeight - 12, 0x66FFFFFF);
        graphics.fill(BEHAVIOR_X, INFO_TOP, unitRight(), INFO_TOP + INFO_HEIGHT + heartShift, 0x33000000);
        graphics.renderOutline(BEHAVIOR_X, INFO_TOP, unitRight() - BEHAVIOR_X, INFO_HEIGHT + heartShift, 0x55FFFFFF);
        float health = ClientState.heartHealth();
        float max = Math.max(1.0F, ClientState.heartMaxHealth());
        int barX = BEHAVIOR_X + 4;
        int barY = INFO_TOP + 6;
        int gold = (int) Math.ceil(ClientState.heartAbsorption());
        int textY = barY + 11;
        if (heartsStyle()) {
            // The hearts as in the game (and the extra health as gold ones), as many rows as the health takes.
            HeartsBar.draw(graphics, barX, barY, health, max, HEART_ROW_LIMIT, gold);
            textY = barY + heartRows() * 10 + 2;
        } else {
            graphics.fill(barX - 1, barY - 1, barX + 101, barY + 9, 0xFF000000);
            graphics.fill(barX, barY, barX + 100, barY + 8, 0xFF3A1010);
            graphics.fill(barX, barY, barX + (int) (100 * Math.min(1.0F, health / max)), barY + 8, 0xFFE02020);
            if (gold > 0) {
                // The extra (absorption) health: a gold line along the bar.
                graphics.fill(barX, barY + 6, barX + (int) (100 * Math.min(1.0F, gold / max)), barY + 8, 0xFFFFC020);
            }
        }
        Component healthText = Component.translatable("screen.projecthivemind.heart.health", (int) Math.ceil(health), (int) Math.ceil(max));
        graphics.drawString(font, healthText, barX, textY, 0xE0E0E0, false);
        if (gold > 0) {
            graphics.drawString(font, Component.literal(" +" + gold), barX + font.width(healthText), textY, 0xFFC020, false);
        }
        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, heartShift, 0.0F);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.heart.group.feeding"), HEART_X, HEART_HEAD_Y, 0xFFDD55, false);
        graphics.fill(HEART_X, HEART_HEAD_Y + 10, unitRight() - 4, HEART_HEAD_Y + 11, 0x44FFFFFF);
        graphics.fill(HEART_X + (menu.hasHoney() ? 138 : 66), HEART_ROW1, HEART_X + (menu.hasHoney() ? 139 : 67), HEART_ROW1 + 24, 0x44FFFFFF);
        graphics.pose().popPose();
    }

    /** Keep the Heart tab's widgets showing what the server says, unless the player is typing in one. */
    private void updateHeartWidgets() {
        boolean onHeart = tab == Tab.HEART;
        // Drinking honey is not there until the hive has the bee nest; "best moment" then takes its place beside the food slot.
        boolean honey = menu.hasHoney();
        heartHoneyBox.visible = onHeart && honey;
        heartHoneyFirst.visible = onHeart && honey;
        heartHoneyLabel.visible = onHeart && honey;
        heartPerfect.setX(leftPos + HEART_X + (honey ? 178 : 76));
        heartSummonButton.visible = onHeart && portalsAvailable();
        heartGoButton.visible = onHeart;
        heartReinforceButton.visible = onHeart && com.projecthivemind.EvolveTask.ENDER_EYE.doneIn(menu.evolveMask());
        heartKillAllButton.visible = onHeart;
        if (tab != Tab.HEART) {
            return;
        }
        heartFilling = true;
        if (!heartHoneyBox.isFocused() && !heartHoneyBox.getValue().equals(String.valueOf(menu.heartHoneyBelow()))) {
            heartHoneyBox.setValue(String.valueOf(menu.heartHoneyBelow()));
        }
        if (!heartSlotBox.isFocused() && !heartSlotBox.getValue().equals(String.valueOf(menu.heartSlotBelow()))) {
            heartSlotBox.setValue(String.valueOf(menu.heartSlotBelow()));
        }
        if (heartPerfect.selected() != menu.heartPerfectEating()) {
            heartPerfect.setSelected(menu.heartPerfectEating());
        }
        if (heartHoneyFirst.selected() != menu.heartHoneyFirst()) {
            heartHoneyFirst.setSelected(menu.heartHoneyFirst());
        }
        heartFilling = false;
    }

    // ---- the Heart tab's Redstone section (once learned): what the Heart gives and takes through hive relays ----

    private static final int REDSTONE_HEAD_Y = 178;
    private static final int REDSTONE_ROW_Y = 192;
    /** The settings: hostile mob, any mob, health, recall. */
    private final ToggleButton[] redstoneBoxes = new ToggleButton[4];
    private EditBox redstonePercentBox;
    /** Ticks left in which the screen keeps what the player just set, before the server's values are shown again. */
    private int redstoneHold;
    private boolean redstoneFilling;

    private void createRedstoneWidgets() {
        String[] keys = {"hostile", "any", "health", "recall"};
        net.minecraft.world.item.Item[] icons = {Items.ROTTEN_FLESH, Items.EGG, Items.APPLE, Items.REPEATER};
        int[] xs = {HEART_X, HEART_X + 30, HEART_X + 60, HEART_X + 148};
        for (int i = 0; i < 4; i++) {
            ToggleButton button = new ToggleButton(leftPos + xs[i], topPos + REDSTONE_ROW_Y, new ItemStack(icons[i]), "screen.projecthivemind.redstone." + keys[i], this::sendRedstone);
            button.visible = false;
            redstoneBoxes[i] = addRenderableWidget(button);
        }
        redstonePercentBox = addRenderableWidget(new EditBox(font, leftPos + HEART_X + 92, topPos + REDSTONE_ROW_Y + 5, 30, 14,
                Component.translatable("screen.projecthivemind.redstone.health")));
        redstonePercentBox.setMaxLength(3);
        redstonePercentBox.setFilter(text -> text.isEmpty() || text.chars().allMatch(Character::isDigit));
        redstonePercentBox.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.redstone.health.percent")));
        redstonePercentBox.setResponder(text -> sendRedstone());
        redstonePercentBox.visible = false;
    }

    private void sendRedstone() {
        if (redstoneFilling) {
            return;
        }
        int flags = 0;
        for (int i = 0; i < 4; i++) {
            flags |= redstoneBoxes[i].selected() ? 1 << i : 0;
        }
        String text = redstonePercentBox.getValue();
        int percent = text.isEmpty() ? 1 : Math.max(1, Math.min(100, Integer.parseInt(text)));
        redstoneHold = 20;
        PacketDistributor.sendToServer(new com.projecthivemind.network.SetRedstonePayload(menu.containerId, flags, percent));
    }

    /** Show the section's widgets on the Heart tab once redstone is learned, and fill them from what the server last said (unless the player has just changed something). */
    private void updateRedstoneWidgets() {
        boolean shown = tab == Tab.HEART && menu.hasRedstone();
        for (ToggleButton button : redstoneBoxes) {
            button.visible = shown;
        }
        redstonePercentBox.visible = shown;
        if (!shown) {
            return;
        }
        if (redstoneHold > 0) {
            redstoneHold--;
            return;
        }
        redstoneFilling = true;
        int flags = menu.redstoneFlags();
        for (int i = 0; i < 4; i++) {
            boolean on = (flags >> i & 1) != 0;
            if (redstoneBoxes[i].selected() != on) {
                redstoneBoxes[i].setSelected(on);
            }
        }
        if (!redstonePercentBox.isFocused() && !redstonePercentBox.getValue().equals(String.valueOf(menu.redstonePercent()))) {
            redstonePercentBox.setValue(String.valueOf(menu.redstonePercent()));
        }
        redstoneFilling = false;
    }

    private void renderRedstone(GuiGraphics graphics) {
        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, heartShift, 0.0F);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.redstone.title"), HEART_X, REDSTONE_HEAD_Y, 0xFFDD55, false);
        graphics.drawString(font, "(?)", HEART_X + font.width(Component.translatable("screen.projecthivemind.redstone.title")) + 4, REDSTONE_HEAD_Y, 0x909090, false);
        graphics.fill(HEART_X, REDSTONE_HEAD_Y + 10, unitRight() - 4, REDSTONE_HEAD_Y + 11, 0x44FFFFFF);
        graphics.fill(HEART_X + 138, REDSTONE_ROW_Y, HEART_X + 139, REDSTONE_ROW_Y + 24, 0x44FFFFFF);
        graphics.drawString(font, "%", HEART_X + 92 + 33, REDSTONE_ROW_Y + 8, 0xA0A0A0, false);
        // A lamp under each output, lit while the Heart is giving it.
        int live = menu.redstoneFlags() >> 4;
        for (int i = 0; i < 3; i++) {
            int x = HEART_X + i * 30;
            int y = REDSTONE_ROW_Y + 27;
            graphics.fill(x, y, x + 24, y + 4, 0xFF000000);
            graphics.fill(x + 1, y + 1, x + 23, y + 3, (live >> i & 1) != 0 ? 0xFFFF3020 : 0xFF3A1010);
        }
        graphics.pose().popPose();
    }

    /** Hovering the section's heading says how the relays that do the giving and taking are made. */
    private boolean overRedstoneHeading(int mouseX, int mouseY) {
        int width = font.width(Component.translatable("screen.projecthivemind.redstone.title")) + 4 + font.width("(?)");
        return tab == Tab.HEART && menu.hasRedstone() && mouseX >= leftPos + HEART_X && mouseX < leftPos + HEART_X + width
                && mouseY >= topPos + REDSTONE_HEAD_Y + heartShift && mouseY < topPos + REDSTONE_HEAD_Y + heartShift + font.lineHeight;
    }

    // ---- the Crafter: the recipes made last, under the crafting grid ----

    private static final int RECENT_X = HiveMenu.GRID_X;
    private static final int RECENT_Y = HiveMenu.RESULT_Y + 36;
    private static final int RECENT_STEP = 20;

    private boolean recentVisible() {
        return stationInView(Station.CRAFT) && menu.hasCrafter();
    }

    /** What the recipe makes, for its icon (empty if the recipe is not known any more). */
    private ItemStack recentResult(String id) {
        Minecraft minecraft = Minecraft.getInstance();
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (minecraft.level == null || location == null) {
            return ItemStack.EMPTY;
        }
        return minecraft.level.getRecipeManager().byKey(location)
                .map(holder -> holder.value().getResultItem(minecraft.level.registryAccess())).orElse(ItemStack.EMPTY);
    }

    /** The recipe whose box is at this screen position, or -1. */
    private int recentAt(double mouseX, double mouseY) {
        if (!recentVisible()) {
            return -1;
        }
        int count = ClientRecipes.recent().size();
        for (int i = 0; i < count; i++) {
            int x = leftPos + RECENT_X + i * RECENT_STEP;
            int y = topPos + RECENT_Y;
            if (mouseX >= x && mouseX < x + 16 && mouseY >= y && mouseY < y + 16) {
                return i;
            }
        }
        return -1;
    }

    private void renderRecentRecipes(GuiGraphics graphics, int mouseX, int mouseY) {
        if (!recentVisible()) {
            return;
        }
        graphics.drawString(font, Component.translatable("screen.projecthivemind.crafter.recent"), leftPos + RECENT_X, topPos + RECENT_Y - 12, 0xA0A0A0, false);
        int hovered = recentAt(mouseX, mouseY);
        for (int i = 0; i < com.projecthivemind.entity.HiveHeart.RECENT_RECIPES; i++) {
            int x = leftPos + RECENT_X + i * RECENT_STEP;
            int y = topPos + RECENT_Y;
            graphics.fill(x - 1, y - 1, x + 17, y + 17, SLOT_EDGE);
            graphics.fill(x, y, x + 16, y + 16, i == hovered ? 0xFF5A5A5A : SLOT_FILL);
            if (i < ClientRecipes.recent().size()) {
                ItemStack result = recentResult(ClientRecipes.recent().get(i));
                graphics.renderItem(result, x, y);
                graphics.renderItemDecorations(font, result, x, y);
            }
        }
        if (hovered >= 0) {
            ItemStack result = recentResult(ClientRecipes.recent().get(hovered));
            if (!result.isEmpty()) {
                List<Component> lines = new java.util.ArrayList<>(net.minecraft.client.gui.screens.Screen.getTooltipFromItem(Minecraft.getInstance(), result));
                lines.add(Component.translatable("screen.projecthivemind.crafter.click").withStyle(net.minecraft.ChatFormatting.GREEN));
                graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
            }
        }
    }

    /**
     * With the totem task done, a totem of undying at the top right of the menu: bright when the Heart's effect is ready, dimmed with the time
     * until it is ready again under it when it has been used.
     */
    private void drawTotemStatus(GuiGraphics graphics, int mouseX, int mouseY) {
        if (!com.projecthivemind.EvolveTask.TOTEM.doneIn(menu.evolveMask())) {
            return;
        }
        int x = leftPos + imageWidth - 8 - 16;
        int y = topPos + 6;
        int ticks = menu.totemCooldownTicks();
        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, 0.0F, 300.0F);
        graphics.renderItem(new ItemStack(Items.TOTEM_OF_UNDYING), x, y);
        Component text;
        if (ticks > 0) {
            graphics.fill(x, y, x + 16, y + 16, 0xB0000000);
            int seconds = (ticks + 19) / 20;
            String time = String.format("%d:%02d", seconds / 60, seconds % 60);
            graphics.drawString(font, time, x + 8 - font.width(time) / 2, y + 18, 0xFFFFFF, true);
            text = Component.translatable("screen.projecthivemind.totem.cooldown", time);
        } else {
            text = Component.translatable("screen.projecthivemind.totem.ready");
        }
        graphics.pose().popPose();
        if (mouseX >= x && mouseX < x + 16 && mouseY >= y && mouseY < y + 16) {
            graphics.renderTooltip(font, text, mouseX, mouseY);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos - 1, topPos - 1, leftPos + imageWidth + 1, topPos + imageHeight + 1, PANEL_EDGE);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, PANEL);

        for (Slot slot : menu.slots) {
            if (slot.isActive()) {
                int x = leftPos + slot.x;
                int y = topPos + slot.y;
                graphics.fill(x - 1, y - 1, x + 17, y + 17, SLOT_EDGE);
                boolean trash = slot == menu.trashSlot();
                graphics.fill(x, y, x + 16, y + 16, trash ? 0xFF4A1818 : SLOT_FILL);
                if (trash && !slot.hasItem()) {
                    // The trash: a reddish slot with a cross, so it reads as where things are thrown away.
                    graphics.drawString(font, "\u00D7", x + 8 - font.width("\u00D7") / 2, y + 4, 0xFFAA5555, false);
                }
                if (slot == menu.pooSlot() && !slot.hasItem()) {
                    // The empty slot for the creep blocks the hive makes: the outline of a block.
                    graphics.blit(EMPTY_CREEP, x, y, 0, 0, 16, 16, 16, 16);
                }
                if (slot == menu.foodSlot() && !slot.hasItem()) {
                    // The empty food slot shows what goes in it, as the outline of a steak.
                    graphics.blit(EMPTY_FOOD, x, y, 0, 0, 16, 16, 16, 16);
                }
            }
        }

        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, stationDy(Station.FURNACE), 0.0F);
        // The furnace's flame (burning fuel left) between its input and fuel slots, and its arrow (how far the item has cooked).
        if (stationInView(Station.FURNACE)) {
            int flameX = leftPos + HiveMenu.FURNACE_INPUT_X + 4;
            int flameY = topPos + (HiveMenu.FURNACE_INPUT_Y + HiveMenu.FURNACE_FUEL_Y) / 2 + 1;
            graphics.fill(flameX, flameY, flameX + 8, flameY + 14, 0xFF3A2A18);
            int burn = Math.round(14 * menu.furnaceBurn());
            graphics.fill(flameX, flameY + 14 - burn, flameX + 8, flameY + 14, 0xFFE8741A);
            int arrowX = leftPos + HiveMenu.FURNACE_INPUT_X + 26;
            int arrowY = topPos + HiveMenu.FURNACE_INPUT_Y + 6;
            graphics.fill(arrowX, arrowY, arrowX + 24, arrowY + 6, 0xFF3A2A18);
            graphics.fill(arrowX, arrowY, arrowX + Math.round(24 * menu.furnaceProgress()), arrowY + 6, 0xFFE0E0E0);
        }

        graphics.pose().popPose();
        graphics.pose().pushPose();
        graphics.pose().translate(0.0F, stationDy(Station.BREWING), 0.0F);
        // The brewing stand's progress: the bubbling bar under the ingredient, and the blaze powder's charges beside the fuel.
        if (stationInView(Station.BREWING)) {
            int barX = leftPos + HiveMenu.BREW_INGREDIENT_X + 6;
            int barY = topPos + HiveMenu.BREW_INGREDIENT_Y + 22;
            graphics.fill(barX, barY, barX + 4, barY + 28, 0xFF3A2A18);
            int done = Math.round(28 * (1.0F - menu.brewTime() / (float) com.projecthivemind.HiveBrewing.BREW_TICKS));
            if (menu.brewTime() > 0) {
                graphics.fill(barX, barY + 28 - done, barX + 4, barY + 28, 0xFF6FCBE8);
            }
            int fuelX = leftPos + HiveMenu.BREW_FUEL_X;
            int fuelY = topPos + HiveMenu.BREW_FUEL_Y + 20;
            graphics.fill(fuelX, fuelY, fuelX + 18, fuelY + 4, 0xFF3A2A18);
            graphics.fill(fuelX, fuelY, fuelX + Math.round(18 * menu.brewFuel() / (float) com.projecthivemind.HiveBrewing.FUEL_CHARGES), fuelY + 4, 0xFFE8741A);
        }

        graphics.pose().popPose();

        if (tab == Tab.HIVE) {
            // The list of workstations has a scrollbar of its own, at the panel's right edge.
            HiveStyle.scrollbar(graphics, leftPos + stationBarX(), topPos + HiveMenu.STORAGE_Y, stationViewHeight(), stationButtonsHeight(), stationViewHeight(), stationScroll);
            StorageScroll scroll = menu.storageScroll();
            HiveStyle.scrollbar(graphics, leftPos + HiveMenu.STORAGE_X + 9 * 18 + 1, topPos + HiveMenu.STORAGE_Y,
                    scroll.visibleRows() * 18, scroll.totalRows(), scroll.visibleRows(), scroll.row());
        }
        if (tab == Tab.FLUIDS) {
            StorageScroll fluidStorage = menu.storageScroll();
            HiveStyle.scrollbar(graphics, leftPos + HiveMenu.FLUID_STORAGE_X + 9 * 18 + 1, topPos + HiveMenu.FLUID_STORAGE_Y,
                    fluidStorage.visibleRows() * 18, fluidStorage.totalRows(), fluidStorage.visibleRows(), fluidStorage.row());
        }

        if (tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_GEAR) {
            StorageScroll scoutScroll = menu.scoutScroll();
            HiveStyle.scrollbar(graphics, leftPos + HiveMenu.SCOUT_INV_X + HiveMenu.SCOUT_INV_COLUMNS * 18 + 1, topPos + HiveMenu.SCOUT_INV_Y,
                    scoutScroll.visibleRows() * 18, scoutScroll.totalRows(), scoutScroll.visibleRows(), scoutScroll.row());
        }
    }

    /**
     * While the search box has the keyboard, keys are for typing: otherwise the inventory key (E) would close the menu on every E typed.
     */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        for (EditBox box : new EditBox[] {storageSearch, scoutSearch, enchantSearch, evolveEnchantSearch}) {
            if (box != null && box.visible && box.isFocused() && keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
                return box.keyPressed(keyCode, scanCode, modifiers) || box.canConsumeInput();
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /** The mouse wheel over the hive storage scrolls it. */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (tab == Tab.FLUIDS) {
            StorageScroll fluidStorage = menu.storageScroll();
            if (fluidStorage.maxRow() > 0 && mouseX >= leftPos + HiveMenu.FLUID_STORAGE_X && mouseX < leftPos + HiveMenu.FLUID_STORAGE_X + 9 * 18 + 6
                    && mouseY >= topPos + HiveMenu.FLUID_STORAGE_Y && mouseY < topPos + HiveMenu.FLUID_STORAGE_Y + fluidStorage.visibleRows() * 18) {
                int row = HiveStyle.scrolledRow(fluidStorage.row(), scrollY, fluidStorage.maxRow());
                if (row != fluidStorage.row()) {
                    PacketDistributor.sendToServer(new ScrollStoragePayload(menu.containerId, row));
                }
                return true;
            }
            if (menu.fluidColumnCount() > HiveMenu.FLUID_COLUMNS && mouseY < topPos + HiveMenu.FLUID_OUTPUT_Y) {
                scrollFluids(-(int) Math.signum(scrollY));
                return true;
            }
        }
        StorageScroll scroll = menu.storageScroll();
        StorageScroll scoutScroll = menu.scoutScroll();
        if (tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_GEAR && scoutScroll.maxRow() > 0 && mouseX >= leftPos + HiveMenu.SCOUT_INV_X
                && mouseX < leftPos + HiveMenu.SCOUT_INV_X + HiveMenu.SCOUT_INV_COLUMNS * 18 + 6 && mouseY >= topPos + HiveMenu.SCOUT_INV_Y
                && mouseY < topPos + HiveMenu.SCOUT_INV_Y + scoutScroll.visibleRows() * 18) {
            int row = HiveStyle.scrolledRow(scoutScroll.row(), scrollY, scoutScroll.maxRow());
            if (row != scoutScroll.row()) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.ScrollScoutStoragePayload(menu.containerId, row));
            }
            return true;
        }
        if (tab == Tab.HIVE && scroll.maxRow() > 0 && mouseX >= leftPos + HiveMenu.STORAGE_X && mouseX < leftPos + HiveMenu.STORAGE_X + 9 * 18 + 6
                && mouseY >= topPos + HiveMenu.STORAGE_Y && mouseY < topPos + HiveMenu.STORAGE_Y + scroll.visibleRows() * 18) {
            int row = HiveStyle.scrolledRow(scroll.row(), scrollY, scroll.maxRow());
            if (row != scroll.row()) {
                PacketDistributor.sendToServer(new ScrollStoragePayload(menu.containerId, row));
            }
            return true;
        }
        if (tab == Tab.HIVE && maxStationScroll() > 0 && mouseX >= leftPos + STATION_BUTTON_X - 2 && mouseX < leftPos + stationBarX() + 8
                && mouseY >= topPos + HiveMenu.STORAGE_Y && mouseY < topPos + HiveMenu.STORAGE_Y + stationViewHeight()) {
            scrollStations(-(int) Math.signum(scrollY) * STATION_BUTTON_STEP);
            return true;
        }
        if (tab == Tab.EVOLVE && evolveEnchantSection() && mouseY >= topPos + evolveEnchantTop() && mouseY < topPos + evolveEnchantTop() + EVOLVE_ENCHANT_VIEW_ROWS * EVOLVE_STEP) {
            int maxScroll = Math.max(0, evolveEnchantRows(evolveEnchantList().size()) - EVOLVE_ENCHANT_VIEW_ROWS);
            evolveEnchantScroll = Math.max(0, Math.min(maxScroll, evolveEnchantScroll - (int) Math.signum(scrollY)));
            return true;
        }
        if (stationInView(Station.ENCHANT) && enchantVisible() && mouseX >= leftPos + HiveMenu.ENCHANT_ITEM_X + 26 && mouseX < leftPos + HiveMenu.ENCHANT_ITEM_X + 26 + 78
                && mouseY >= topPos + HiveMenu.ENCHANT_ITEM_Y && mouseY < topPos + HiveMenu.ENCHANT_ITEM_Y + ENCHANT_ROWS * 18) {
            enchantScroll = Math.max(0, Math.min(Math.max(0, enchantShown.size() - ENCHANT_ROWS), enchantScroll - (int) Math.signum(scrollY)));
            return true;
        }
        if (tab == Tab.EVOLVE && evolveDoneRows() > evolveVisibleRows() && mouseY >= topPos + evolveDoneTop()) {
            evolveScroll = Math.max(0, Math.min(evolveDoneRows() - evolveVisibleRows(), evolveScroll - (int) Math.signum(scrollY)));
            return true;
        }
        if (tab == Tab.BLOCKS && blocksMode == MODE_LIST && maxBlocksScroll(blockRows()) > 0) {
            blocksScroll = Math.max(0, Math.min(maxBlocksScroll(blockRows()), blocksScroll - (int) Math.signum(scrollY)));
            refreshBlocks(true);
            return true;
        }
        if (tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_LOCATIONS && ClientLocations.all().size() > locationRows()) {
            locationScroll -= (int) Math.signum(scrollY);
            refreshScoutLocations(true);
            return true;
        }
        if (tab == Tab.BLOCKS && portalTarget != PORTAL_LIST && !summonGrid.isEmpty() && mouseX >= leftPos && mouseX < leftPos + imageWidth
                && mouseY >= topPos + PORTAL_TOP && mouseY < topPos + imageHeight - PORTAL_BUTTONS_HEIGHT) {
            portalScroll -= (int) Math.signum(scrollY);
            layoutSummonGrid();
            return true;
        }
        if (tab == Tab.UNITS && shownUnits.size() > unitListVisible() && mouseX >= leftPos + UNIT_LIST_X && mouseX < leftPos + UNIT_LIST_X + UNIT_HEAD + 6
                && mouseY >= topPos + UNIT_LIST_TOP && mouseY < topPos + UNIT_LIST_TOP + unitListVisible() * (UNIT_HEAD + 4)) {
            unitListScroll = Math.max(0, Math.min(shownUnits.size() - unitListVisible(), unitListScroll - (int) Math.signum(scrollY)));
            layoutUnitButtons();
            return true;
        }
        if (tab == Tab.UNITS && viewedUnit >= 0 && maxBehaviorScroll() > 0 && mouseX >= leftPos + BEHAVIOR_X && mouseX < leftPos + imageWidth
                && mouseY >= topPos + BEHAVIOR_TOP - 4 && mouseY < topPos + behaviorViewBottom()) {
            scrollBehavior(-(int) Math.signum(scrollY) * BEHAVIOR_ROW);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, Component.translatable("screen.projecthivemind.hive.header", menu.level()), titleLabelX, titleLabelY, 0xFFFFFF, false);

        switch (tab) {
            case QUESTS -> renderQuests(graphics);
            case UNITS -> renderUnitPage(graphics);
            case BLOCKS -> renderBlocks(graphics);
            case EVOLVE -> renderEvolve(graphics);
            case FLUIDS -> renderFluids(graphics);
            case HEART -> {
                renderHeartPage(graphics);
                if (menu.hasRedstone()) {
                    renderRedstone(graphics);
                }
            }
            default -> renderHiveLabels(graphics);
        }
    }

    /**
     * The collector page: a note, then a row for crops and one for saplings, each with the label of its item (the button is
     * a widget) and how many spots it has. The spots themselves are only shown in the world, as particles, not as coordinates.
     */
    private void renderCollectorTask(GuiGraphics graphics) {
        SyncUnitsPayload.Entry entry = ClientUnits.entry(viewedUnit);
        int crops = entry == null ? 0 : entry.task().spots().size();
        int saplings = entry == null ? 0 : entry.task().saplingSpots().size();
        graphics.drawString(font, Component.translatable("screen.projecthivemind.collector.seed"), BEHAVIOR_X + 4, CROP_ROW_Y + 6, 0xE0E0E0, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.collector.spots", crops, HiveCollector.MAX_PLANT_SPOTS),
                BEHAVIOR_X + 150, CROP_ROW_Y + 6, 0xA0A0A0, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.collector.sapling"), BEHAVIOR_X + 4, SAPLING_ROW_Y + 6, 0xE0E0E0, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.collector.spots", saplings, HiveCollector.MAX_PLANT_SPOTS),
                BEHAVIOR_X + 150, SAPLING_ROW_Y + 6, 0xA0A0A0, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.collector.spot_hint"),
                BEHAVIOR_X + 4, SAPLING_ROW_Y + 30, 0x909090, false);
    }


    /** A unit page: how many of the kind are out, and the labels of the settings (or that there is none). */
    private void renderUnitPage(GuiGraphics graphics) {
        renderUnitListScrollbar(graphics);
        String countKey = "screen.projecthivemind.hive." + unitPage.name().toLowerCase(Locale.ROOT) + "s";
        boolean atLimit = menu.unitCount(unitPage) >= menu.unitCap(unitPage);
        graphics.drawString(font, Component.translatable(countKey, menu.unitCount(unitPage), menu.unitCap(unitPage)),
                UNIT_LIST_X, UNIT_LIST_TOP - 14, atLimit ? 0xFFAA00 : 0xFFFFFF, false);
        if (viewedUnit < 0) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.unit.none"), BEHAVIOR_X + 4, BEHAVIOR_TOP + 4, 0x909090, false);
            return;
        }
        // The line between the unit's settings and the buttons that act on the unit itself.
        graphics.fill(unitRight() + 6, JOB_TOP - 6, unitRight() + 7, imageHeight - 12, 0x66FFFFFF);
        SyncUnitsPayload.Entry viewed = ClientUnits.entry(viewedUnit);
        // The unit's own info, in a box: its health, then the icons for what it is doing and for what this kind of unit is.
        graphics.fill(BEHAVIOR_X, INFO_TOP, unitRight(), INFO_TOP + INFO_HEIGHT, 0x33000000);
        graphics.renderOutline(BEHAVIOR_X, INFO_TOP, unitRight() - BEHAVIOR_X, INFO_HEIGHT, 0x55FFFFFF);
        if (viewed != null) {
            HeartsBar.draw(graphics, BEHAVIOR_X + 4, HEALTH_Y, viewed.health(), viewed.maxHealth());
        }
        switch (unitPage) {
            case COLLECTOR -> renderCollectorTask(graphics);
            case SCOUT -> {
                if (scoutPane == PANE_TEAM) {
                    renderScoutTeam(graphics);
                } else if (scoutPane == PANE_LOCATIONS) {
                    renderScoutLocations(graphics);
                } else {
                    graphics.drawString(font, Component.translatable("screen.projecthivemind.scout_armor"), BEHAVIOR_X + 4, HiveMenu.SCOUT_ARMOR_Y - 12, 0xA0A0A0, false);
                    graphics.drawString(font, Component.translatable("screen.projecthivemind.scout_hotbar"), HiveMenu.SCOUT_HOTBAR_X, HiveMenu.SCOUT_HOTBAR_Y - 11, 0xA0A0A0, false);
                }
            }
            case SOLDIER -> graphics.fill(BEHAVIOR_X + 96, BEHAVIOR_TOP, BEHAVIOR_X + 97, BEHAVIOR_TOP + 24, 0x66FFFFFF);
            case WORKER -> renderWorkerNote(graphics);
            default -> {
            }
        }
        // Any page whose settings do not all fit shows that they scroll.
        renderBehaviorScrollbar(graphics);
    }

    // ---- the Team tab ----

    /** Where the first team's block starts, and how tall each block is: a heading line, then the units' heads in one row. */
    private static final int TEAM_TOP = 98 - 14;
    private static final int TEAM_BLOCK = 44;
    private static final int TEAM_HEAD = 20;
    private static final int TEAM_STEP = TEAM_HEAD + 2;
    /** What the Team tab last showed: each unit's id and team, and how many teams there were. */
    /** The unit whose head is being dragged to another team, or -1. */
    private int dragUnit = -1;
    private int mouseXNow;
    private int mouseYNow;

    // ---- the scout's page: its inventory, and its team ----

    private static final int PANE_GEAR = 0;
    private static final int PANE_TEAM = 1;
    private static final int PANE_LOCATIONS = 2;
    private int scoutPane = PANE_GEAR;
    private Button scoutGearButton;
    private Button scoutTeamButton;
    private Button scoutLocationsButton;
    private final List<AbstractWidget> teamWidgets = new ArrayList<>();
    private List<Object> scoutTeamKey = List.of();
    private static final int TEAM_PANE_TOP = 140;
    private static final int TEAM_HEADING_Y = 160;
    private static final int TEAM_HEADS_Y = 172;
    private static final int TEAM_ROWS = 3;
    private static final int TEAM_COLUMNS = 5;
    private static final int TEAM_OTHERS_X = 192;

    private boolean scoutTeamShown() {
        return tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_TEAM && viewedUnit >= 0;
    }

    private void setScoutPane(int pane) {
        scoutPane = pane;
        dragUnit = -1;
        scoutTeamKey = List.of();
        locationScroll = 0;
        clearTeamWidgets();
        updateBehaviorVisibility();
        layoutStations();
    }

    private void clearTeamWidgets() {
        for (AbstractWidget widget : teamWidgets) {
            removeWidget(widget);
        }
        teamWidgets.clear();
        locationKey = List.of();
    }

    /** The first team of the hive that has no scout, or -1: where a scout that has no team can form one. */
    private static int freeTeam() {
        for (int team = 0; team < ClientTeams.count(); team++) {
            boolean taken = false;
            for (SyncUnitsPayload.Entry entry : ClientUnits.all()) {
                if (entry.kind() == UnitKind.SCOUT.ordinal() && entry.teamIndex() == team) {
                    taken = true;
                }
            }
            if (!taken) {
                return team;
            }
        }
        return -1;
    }

    /** The units that can be in a team: not the scouts (each leads its own), and not the collectors and feeders. */
    private static List<SyncUnitsPayload.Entry> teamable() {
        return ClientUnits.all().stream().filter(entry -> entry.kind() != UnitKind.SCOUT.ordinal() && !UnitKind.values()[entry.kind()].passive()).toList();
    }

    /**
     * The Team part of a scout's page: the team the scout leads. A scout with no team can form one; otherwise there are the sliders for how far its units keep
     * around it (the blue ring) and how far its soldiers go after hostile mobs (the yellow ring), the heads of its units, and those that are in no team of this
     * scout. Dragging a head from one side to the other puts the unit in the team, or takes it out.
     */
    private void refreshScoutTeam(boolean force) {
        if (!scoutTeamShown()) {
            if (!teamWidgets.isEmpty()) {
                clearTeamWidgets();
            }
            scoutTeamKey = List.of();
            return;
        }
        SyncUnitsPayload.Entry scout = ClientUnits.entry(viewedUnit);
        if (scout == null) {
            return;
        }
        int team = scout.teamIndex();
        List<SyncUnitsPayload.Entry> others = teamable();
        List<Object> key = new ArrayList<>(List.of(viewedUnit, team, ClientTeams.count(), team >= 0 ? ClientTeams.radius(team) : 0, team >= 0 ? ClientTeams.attackRadius(team) : 0, freeTeam()));
        for (SyncUnitsPayload.Entry entry : others) {
            key.add(entry.entityId() * 16 + entry.teamIndex() + 1);
        }
        if (!force && key.equals(scoutTeamKey)) {
            return;
        }
        scoutTeamKey = key;
        clearTeamWidgets();
        int x = leftPos + BEHAVIOR_X;
        if (team < 0) {
            int free = freeTeam();
            Button form = Button.builder(Component.translatable("screen.projecthivemind.scout_team.form"),
                    button -> PacketDistributor.sendToServer(new SetUnitTeamPayload(viewedUnit, free))).bounds(x, topPos + TEAM_PANE_TOP, 160, 20).build();
            form.active = free >= 0;
            form.setTooltip(Tooltip.create(Component.translatable(free >= 0 ? "screen.projecthivemind.scout_team.form.tooltip" : "screen.projecthivemind.scout_team.no_free")));
            teamWidgets.add(addRenderableWidget(form));
            return;
        }
        int index = team;
        TeamAreaSlider area = new TeamAreaSlider(x, topPos + TEAM_PANE_TOP, 124, 14, ClientTeams.radius(team),
                com.projecthivemind.entity.HiveTeams.MIN_RADIUS, com.projecthivemind.entity.HiveTeams.MAX_RADIUS, "screen.projecthivemind.team.area",
                radius -> PacketDistributor.sendToServer(new SetTeamRadiusPayload(index, radius, false)));
        area.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.team.area.tooltip")));
        teamWidgets.add(addRenderableWidget(area));
        TeamAreaSlider attack = new TeamAreaSlider(leftPos + TEAM_OTHERS_X, topPos + TEAM_PANE_TOP, 120, 14, ClientTeams.attackRadius(team),
                com.projecthivemind.entity.HiveTeams.MIN_RADIUS, com.projecthivemind.entity.HiveTeams.MAX_ATTACK_RADIUS, "screen.projecthivemind.team.attack_area",
                radius -> PacketDistributor.sendToServer(new SetTeamRadiusPayload(index, radius, true)));
        attack.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.team.attack_area.tooltip")));
        teamWidgets.add(addRenderableWidget(attack));
        int members = 0;
        int away = 0;
        for (SyncUnitsPayload.Entry entry : others) {
            boolean member = entry.teamIndex() == team;
            int slot = member ? members++ : away++;
            if (slot >= TEAM_ROWS * TEAM_COLUMNS) {
                continue;
            }
            UnitKind kind = UnitKind.values()[entry.kind()];
            int id = entry.entityId();
            int headX = (member ? BEHAVIOR_X : TEAM_OTHERS_X) + (slot % TEAM_COLUMNS) * TEAM_STEP;
            Component name = Component.translatable("screen.projecthivemind.unit.numbered",
                    Component.translatable("unit.projecthivemind." + kind.name().toLowerCase(Locale.ROOT)), ClientUnits.numberOf(id));
            UnitIconButton head = new UnitIconButton(leftPos + headX, topPos + TEAM_HEADS_Y + (slot / TEAM_COLUMNS) * TEAM_STEP, TEAM_HEAD, TEAM_HEAD, name,
                    () -> unitEntity(id, kind), kind, () -> dragUnit == id, pressed -> dragUnit = id);
            head.setTooltip(Tooltip.create(name.copy().append(Component.translatable("screen.projecthivemind.team.drag"))));
            teamWidgets.add(addRenderableWidget(head));
        }
        Button disband = Button.builder(Component.translatable("screen.projecthivemind.scout_team.disband").withStyle(net.minecraft.ChatFormatting.RED), button -> {
            PacketDistributor.sendToServer(new SetUnitTeamPayload(viewedUnit, -1));
            for (SyncUnitsPayload.Entry entry : others) {
                if (entry.teamIndex() == index) {
                    PacketDistributor.sendToServer(new SetUnitTeamPayload(entry.entityId(), -1));
                }
            }
        }).bounds(x, topPos + imageHeight - 26, 110, 18).build();
        disband.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.scout_team.disband.tooltip")));
        teamWidgets.add(addRenderableWidget(disband));
    }

    private static boolean overTeamMembers(double x, double y) {
        return x >= BEHAVIOR_X - 4 && x < TEAM_OTHERS_X - 3 && y >= TEAM_HEADING_Y - 2 && y < TEAM_HEADS_Y + TEAM_ROWS * TEAM_STEP;
    }

    private boolean overTeamOthers(double x, double y) {
        return x >= TEAM_OTHERS_X - 3 && x < unitRight() + 4 && y >= TEAM_HEADING_Y - 2 && y < TEAM_HEADS_Y + TEAM_ROWS * TEAM_STEP;
    }

    /** Letting go of a head on the scout's team page: over the team's units it joins the team; over the other side it leaves it. */
    private void dropOnScoutTeam(int unit, double mouseX, double mouseY) {
        SyncUnitsPayload.Entry scout = ClientUnits.entry(viewedUnit);
        SyncUnitsPayload.Entry entry = ClientUnits.entry(unit);
        if (scout == null || entry == null || scout.teamIndex() < 0) {
            return;
        }
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        if (overTeamMembers(x, y) && entry.teamIndex() != scout.teamIndex()) {
            PacketDistributor.sendToServer(new SetUnitTeamPayload(unit, scout.teamIndex()));
        } else if (overTeamOthers(x, y) && entry.teamIndex() == scout.teamIndex()) {
            PacketDistributor.sendToServer(new SetUnitTeamPayload(unit, -1));
        }
    }

    private void renderScoutTeam(GuiGraphics graphics) {
        SyncUnitsPayload.Entry scout = ClientUnits.entry(viewedUnit);
        if (scout == null) {
            return;
        }
        if (scout.teamIndex() < 0) {
            graphics.drawWordWrap(font, Component.translatable("screen.projecthivemind.scout_team.none"), BEHAVIOR_X + 4, TEAM_PANE_TOP + 28, unitRight() - BEHAVIOR_X - 8, 0x909090);
            return;
        }
        List<SyncUnitsPayload.Entry> others = teamable();
        long members = others.stream().filter(entry -> entry.teamIndex() == scout.teamIndex()).count();
        if (dragUnit >= 0) {
            if (overTeamMembers(mouseXNow - leftPos, mouseYNow - topPos)) {
                graphics.fill(BEHAVIOR_X - 4, TEAM_HEADING_Y - 2, TEAM_OTHERS_X - 3, TEAM_HEADS_Y + TEAM_ROWS * TEAM_STEP, 0x40FFFF55);
            } else if (overTeamOthers(mouseXNow - leftPos, mouseYNow - topPos)) {
                graphics.fill(TEAM_OTHERS_X - 3, TEAM_HEADING_Y - 2, unitRight() + 4, TEAM_HEADS_Y + TEAM_ROWS * TEAM_STEP, 0x40FFFF55);
            }
        }
        graphics.drawString(font, Component.translatable("screen.projecthivemind.scout_team.members", members), BEHAVIOR_X, TEAM_HEADING_Y, 0xFFFFFF, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.scout_team.others"), TEAM_OTHERS_X, TEAM_HEADING_Y, 0xA0A0A0, false);
        if (members == 0) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.team.empty"), BEHAVIOR_X + 4, TEAM_HEADS_Y + 6, 0x909090, false);
        }
        if (members == others.size()) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.team.none_left"), TEAM_OTHERS_X + 4, TEAM_HEADS_Y + 6, 0x909090, false);
        }
    }

    /** Letting go of a dragged head: on the Hive blocks page it puts a worker on a construction; on a scout's team page it moves the unit in or out of the team. */
    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragUnit >= 0 && button == 0 && tab == Tab.BLOCKS) {
            int unit = dragUnit;
            dragUnit = -1;
            dropWorker(unit, mouseX, mouseY);
            return true;
        }
        if (dragUnit >= 0 && button == 0) {
            int unit = dragUnit;
            dragUnit = -1;
            if (scoutTeamShown()) {
                dropOnScoutTeam(unit, mouseX, mouseY);
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    // ---- the Evolve tab ----

    private static final int EVOLVE_TOP = 98;
    private static final int EVOLVE_ROW = 22;
    /** The step between the icons of the tasks to do: 16 of them fit across the panel. */
    private static final int EVOLVE_STEP = 18;
    /** How many rows of the Completed list are scrolled off the top. */
    private int evolveScroll;

    /** How many rows of the Completed list fit under its heading. */
    private int evolveVisibleRows() {
        return Math.max(1, (imageHeight - 12 - evolveDoneTop()) / EVOLVE_STEP);
    }

    /** How many rows the Completed list has in all: the icons are laid out in rows like the tasks to do. */
    private int evolveDoneRows() {
        int done = 0;
        for (com.projecthivemind.EvolveTask task : com.projecthivemind.EvolveTask.values()) {
            done += task.doneIn(menu.evolveMask()) ? 1 : 0;
        }
        return (done + evolveColumns() - 1) / evolveColumns();
    }

    /** One task's icon on the Evolve tab: whether it is done, whether the hive can do it now, and where it is (in the panel's own coordinates). */
    private record EvolveIcon(com.projecthivemind.EvolveTask task, boolean done, boolean ready, int x, int y) {
    }

    /** How many tasks fit in a row under "Tasks": as many as the panel is wide. */
    private int evolveColumns() {
        return Math.max(1, (imageWidth - 24) / EVOLVE_STEP);
    }

    /** How many rows the tasks still to do take. */
    private int evolveTaskRows() {
        int todo = 0;
        for (com.projecthivemind.EvolveTask task : com.projecthivemind.EvolveTask.values()) {
            todo += task.doneIn(menu.evolveMask()) ? 0 : 1;
        }
        return Math.max(1, (todo + evolveColumns() - 1) / evolveColumns());
    }

    /** Where the Completed list starts: under the rows of tasks still to do. */
    private int evolveDoneTop() {
        // (Under the Enchantments section too, once there is one: its heading, its rows and the gap under them.)
        return EVOLVE_TOP + 24 + evolveTaskRows() * EVOLVE_STEP + (menu.hasEnchanting() ? 24 + EVOLVE_ENCHANT_VIEW_ROWS * EVOLVE_STEP : 0);
    }

    /**
     * The icons of the tab: the tasks still to do side by side under "Tasks", with those the hive can do now (its storage has the item) first,
     * and those done in two columns under "Completed".
     */
    private List<EvolveIcon> evolveIcons() {
        List<EvolveIcon> icons = new ArrayList<>();
        long mask = menu.evolveMask();
        long readyMask = menu.evolveReady();
        int todo = 0;
        int done = 0;
        for (boolean readyFirst : new boolean[] {true, false}) {
            for (com.projecthivemind.EvolveTask task : com.projecthivemind.EvolveTask.values()) {
                boolean ready = !task.doneIn(mask) && (readyMask & task.bit()) != 0;
                if (!task.doneIn(mask) && ready == readyFirst) {
                    icons.add(new EvolveIcon(task, false, ready, UNIT_LIST_X + (todo % evolveColumns()) * EVOLVE_STEP, EVOLVE_TOP + (todo++ / evolveColumns()) * EVOLVE_STEP));
                }
            }
        }
        for (com.projecthivemind.EvolveTask task : com.projecthivemind.EvolveTask.values()) {
            if (task.doneIn(mask)) {
                // Side by side like the tasks to do, and only the rows in view are there.
                int row = done / evolveColumns();
                if (row >= evolveScroll && row < evolveScroll + evolveVisibleRows()) {
                    icons.add(new EvolveIcon(task, true, false, UNIT_LIST_X + (done % evolveColumns()) * EVOLVE_STEP, evolveDoneTop() + (row - evolveScroll) * EVOLVE_STEP));
                }
                done++;
            }
        }
        return icons;
    }

    private void renderEvolve(GuiGraphics graphics) {
        evolveScroll = Math.max(0, Math.min(evolveScroll, evolveDoneRows() - evolveVisibleRows()));
        // A thin bar beside the Completed list when it has more rows than fit.
        if (evolveDoneRows() > evolveVisibleRows()) {
            int top = evolveDoneTop();
            int height = evolveVisibleRows() * EVOLVE_STEP;
            int thumb = Math.max(10, height * evolveVisibleRows() / evolveDoneRows());
            int thumbY = top + (height - thumb) * evolveScroll / (evolveDoneRows() - evolveVisibleRows());
            graphics.fill(imageWidth - 8, top, imageWidth - 6, top + height, 0x44000000);
            graphics.fill(imageWidth - 8, thumbY, imageWidth - 6, thumbY + thumb, 0xFFC0C0C0);
        }
        List<EvolveIcon> icons = evolveIcons();
        renderEvolveEnchantments(graphics);
        Component researchTitle = Component.translatable("screen.projecthivemind.evolve.tasks");
        graphics.drawString(font, researchTitle, UNIT_LIST_X, EVOLVE_TOP - 14, 0xFFFFFF, false);
        graphics.drawString(font, "(?)", UNIT_LIST_X + font.width(researchTitle) + 4, EVOLVE_TOP - 14, 0x909090, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.evolve.completed"), UNIT_LIST_X, evolveDoneTop() - 14, 0xFFFFFF, false);
        if (icons.stream().allMatch(EvolveIcon::done)) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.evolve.no_tasks"), UNIT_LIST_X + 4, EVOLVE_TOP + 4, 0x909090, false);
        }
        if (icons.stream().noneMatch(EvolveIcon::done)) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.evolve.none_done"), UNIT_LIST_X + 4, evolveDoneTop() + 4, 0x909090, false);
        }
        for (EvolveIcon icon : icons) {
            // A task the hive can do now is highlighted in green.
            graphics.fill(icon.x() - 1, icon.y() - 1, icon.x() + 17, icon.y() + 17, icon.ready() ? 0xFF55FF55 : SLOT_EDGE);
            graphics.fill(icon.x(), icon.y(), icon.x() + 16, icon.y() + 16, icon.ready() ? 0xFF2E6B2E : SLOT_FILL);
            graphics.renderItem(new ItemStack(icon.task().item()), icon.x(), icon.y());
        }
    }

    /**
     * Hovering over a task still to do names the item, and says under it either "Click to Consume" (green: the hive has it) or "Requirements not
     * met" (red). Drawn after the rest of the screen, so it is in the screen's own coordinates.
     */
    private void renderEvolveTooltips(GuiGraphics graphics, int mouseX, int mouseY) {
        // The (?) beside "Research" says where the rewards can be shown.
        int helpX = leftPos + UNIT_LIST_X + font.width(Component.translatable("screen.projecthivemind.evolve.tasks")) + 4;
        int helpY = topPos + EVOLVE_TOP - 14;
        if (mouseX >= helpX && mouseX < helpX + font.width("(?)") && mouseY >= helpY && mouseY < helpY + font.lineHeight) {
            graphics.renderComponentTooltip(font, List.of(Component.translatable(ClientConfig.showEvolutionRewards() ? "screen.projecthivemind.evolve.rewards_help.shown" : "screen.projecthivemind.evolve.rewards_help")), mouseX, mouseY);
        }
        for (EvolveIcon icon : evolveIcons()) {
            int x = leftPos + icon.x();
            int y = topPos + icon.y();
            if (mouseX >= x && mouseX < x + 16 && mouseY >= y && mouseY < y + 16) {
                ItemStack stack = new ItemStack(icon.task().item());
                if (icon.done()) {
                    // A completed task: the item, and what it gave (the text is wrapped to fit).
                    java.util.List<net.minecraft.util.FormattedCharSequence> lines = new java.util.ArrayList<>();
                    lines.add(stack.getHoverName().getVisualOrderText());
                    lines.addAll(font.split(Component.translatable("screen.projecthivemind.evolve.reward." + icon.task().name().toLowerCase(Locale.ROOT))
                            .withStyle(net.minecraft.ChatFormatting.GREEN), 220));
                    graphics.renderTooltip(font, lines, mouseX, mouseY);
                } else {
                    java.util.List<Component> lines = new java.util.ArrayList<>();
                    lines.add(stack.getHoverName());
                    if (ClientConfig.showEvolutionRewards()) {
                        lines.add(Component.translatable("screen.projecthivemind.evolve.reward." + icon.task().name().toLowerCase(Locale.ROOT)).withStyle(net.minecraft.ChatFormatting.GRAY));
                    }
                    lines.add(icon.ready()
                            ? Component.translatable("screen.projecthivemind.evolve.click").withStyle(net.minecraft.ChatFormatting.GREEN)
                            : Component.translatable("screen.projecthivemind.evolve.unmet").withStyle(net.minecraft.ChatFormatting.RED));
                    graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
                }
            }
        }
    }

    /** Clicking a task the hive can do consumes its item from the hive's storage. */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (tab == Tab.HIVE && button == 0) {
            int recent = recentAt(mouseX, mouseY);
            if (recent >= 0) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.PlaceRecipePayload(menu.containerId, ClientRecipes.recent().get(recent)));
                return true;
            }
        }
        if (tab == Tab.EVOLVE && button == 0) {
            EnchantEntry clicked = evolveEnchantAt(mouseX, mouseY);
            if (clicked != null) {
                if (clicked.ready()) {
                    PacketDistributor.sendToServer(new com.projecthivemind.network.ConsumeEnchantPayload(menu.containerId, clicked.key()));
                }
                return true;
            }
            for (EvolveIcon icon : evolveIcons()) {
                int x = leftPos + icon.x();
                int y = topPos + icon.y();
                if (icon.ready() && mouseX >= x && mouseX < x + 16 && mouseY >= y && mouseY < y + 16) {
                    PacketDistributor.sendToServer(new com.projecthivemind.network.ConsumeEvolvePayload(menu.containerId, icon.task().ordinal()));
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    // ---- the Enchantments section of the Evolve tab ----

    /** How many rows of enchantment icons are in view at once in the section. */
    private static final int EVOLVE_ENCHANT_VIEW_ROWS = 2;

    /** The section is there once the hive has consumed an enchanting table. */
    private boolean evolveEnchantSection() {
        return menu.hasEnchanting();
    }

    /** Where the section's grid starts: under the tasks, with its heading above it. */
    private int evolveEnchantTop() {
        return EVOLVE_TOP + 24 + evolveTaskRows() * EVOLVE_STEP;
    }

    /**
     * The levels of enchantments the section shows: those the search matches, the ones the hive has not made available yet first (they are the tasks),
     * then those it has.
     */
    private List<EnchantEntry> evolveEnchantList() {
        String filter = evolveEnchantSearch == null ? "" : evolveEnchantSearch.getValue().toLowerCase(Locale.ROOT).trim();
        List<EnchantEntry> matching = allEnchantments().stream().filter(entry -> !entry.available() && entry.matches(filter)).toList();
        List<EnchantEntry> ordered = new ArrayList<>();
        for (boolean ready : new boolean[] {true, false}) {
            for (EnchantEntry entry : matching) {
                if (entry.ready() == ready) {
                    ordered.add(entry);
                }
            }
        }
        return ordered;
    }

    private int evolveEnchantRows(int count) {
        return (count + evolveColumns() - 1) / evolveColumns();
    }

    /** Every tick: the section's search box is there on the Evolve tab once the hive can enchant, at the section's heading. */
    private void updateEvolveEnchantUi() {
        boolean shown = tab == Tab.EVOLVE && evolveEnchantSection();
        evolveEnchantSearch.visible = shown;
        if (shown) {
            evolveEnchantSearch.setY(topPos + evolveEnchantTop() - 16);
        }
    }

    /** The level of an enchantment under this mouse position in the section (screen coordinates), or null. */
    @javax.annotation.Nullable
    private EnchantEntry evolveEnchantAt(double mouseX, double mouseY) {
        if (tab != Tab.EVOLVE || !evolveEnchantSection()) {
            return null;
        }
        List<EnchantEntry> list = evolveEnchantList();
        int columns = evolveColumns();
        for (int row = 0; row < EVOLVE_ENCHANT_VIEW_ROWS; row++) {
            for (int column = 0; column < columns; column++) {
                int index = (evolveEnchantScroll + row) * columns + column;
                if (index >= list.size()) {
                    return null;
                }
                int x = leftPos + UNIT_LIST_X + column * EVOLVE_STEP;
                int y = topPos + evolveEnchantTop() + row * EVOLVE_STEP;
                if (mouseX >= x && mouseX < x + 16 && mouseY >= y && mouseY < y + 16) {
                    return list.get(index);
                }
            }
        }
        return null;
    }

    /** The section in the panel's own coordinates: its heading, how many are available, and the visible rows of icons. */
    private void renderEvolveEnchantments(GuiGraphics graphics) {
        if (!evolveEnchantSection()) {
            return;
        }
        List<EnchantEntry> list = evolveEnchantList();
        int columns = evolveColumns();
        int rows = evolveEnchantRows(list.size());
        evolveEnchantScroll = Math.max(0, Math.min(evolveEnchantScroll, rows - EVOLVE_ENCHANT_VIEW_ROWS));
        int top = evolveEnchantTop();
        long learnt = allEnchantments().stream().filter(EnchantEntry::available).count();
        graphics.drawString(font, Component.translatable("screen.projecthivemind.evolve.enchantments", learnt, allEnchantments().size()), UNIT_LIST_X, top - 14, 0xFFFFFF, false);
        if (list.isEmpty()) {
            graphics.drawString(font, Component.translatable(evolveEnchantSearch.getValue().isBlank() ? "screen.projecthivemind.evolve.enchantments.all" : "screen.projecthivemind.evolve.enchantments.none"),
                    UNIT_LIST_X + 4, top + 4, 0x909090, false);
        }
        for (int row = 0; row < EVOLVE_ENCHANT_VIEW_ROWS; row++) {
            for (int column = 0; column < columns; column++) {
                int index = (evolveEnchantScroll + row) * columns + column;
                if (index >= list.size()) {
                    break;
                }
                EnchantEntry entry = list.get(index);
                boolean ready = entry.ready();
                int x = UNIT_LIST_X + column * EVOLVE_STEP;
                int y = top + row * EVOLVE_STEP;
                // One the hive has a book for is highlighted in green, as a task it can do is.
                graphics.fill(x - 1, y - 1, x + 17, y + 17, ready ? 0xFF55FF55 : SLOT_EDGE);
                graphics.fill(x, y, x + 16, y + 16, ready ? 0xFF2E6B2E : SLOT_FILL);
                graphics.renderItem(entry.icon(), x, y);
            }
        }
        if (rows > EVOLVE_ENCHANT_VIEW_ROWS) {
            int height = EVOLVE_ENCHANT_VIEW_ROWS * EVOLVE_STEP;
            int thumb = Math.max(10, height * EVOLVE_ENCHANT_VIEW_ROWS / rows);
            int thumbY = top + (height - thumb) * evolveEnchantScroll / (rows - EVOLVE_ENCHANT_VIEW_ROWS);
            graphics.fill(imageWidth - 8, top, imageWidth - 6, top + height, 0x44000000);
            graphics.fill(imageWidth - 8, thumbY, imageWidth - 6, thumbY + thumb, 0xFFC0C0C0);
        }
    }

    /** Hovering over a level of an enchantment names it: green if it is available in the enchanting station already, otherwise how to make it so. */
    private void renderEvolveEnchantTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        EnchantEntry hovered = evolveEnchantAt(mouseX, mouseY);
        if (hovered == null) {
            return;
        }
        graphics.renderComponentTooltip(font, List.of(hovered.fullName(),
                hovered.ready() ? Component.translatable("screen.projecthivemind.evolve.click").withStyle(net.minecraft.ChatFormatting.GREEN)
                        : Component.translatable("screen.projecthivemind.evolve.unmet").withStyle(net.minecraft.ChatFormatting.RED)), mouseX, mouseY);
    }

    // ---- the portal network ----

    /** The Portals tab is on the list of portals (as opposed to the page for choosing units to summon to one). */
    private static final int PORTAL_LIST = -2;
    private static final int PORTAL_TOP = 98;
    /** The widths of a portal's name button and of the Go to button beside it (the Delete button comes after). */
    private static final int PORTAL_LABEL_WIDTH = 200;
    private static final int PORTAL_GO_WIDTH = 22;
    /** Room kept under the grid for the Back and Summon buttons. */
    private static final int PORTAL_BUTTONS_HEIGHT = 36;

    /** Where the Portals tab is: the list, the Hive Heart (-1) or the portal with this index. */
    private int portalTarget = PORTAL_LIST;
    private final Set<Integer> summonChoice = new LinkedHashSet<>();
    private final List<UnitIconButton> summonGrid = new ArrayList<>();
    private Button summonButton;
    private int portalScroll;
    private List<Object> portalKey = List.of();

    private List<SyncUnitsPayload.Entry> summonable() {
        // Collectors cannot be summoned.
        return ClientUnits.all().stream().filter(entry -> !UnitKind.values()[entry.kind()].passive()).toList();
    }

    private static Component portalName(int target) {
        return target < 0 ? Component.translatable("screen.projecthivemind.portals.heart")
                : Component.translatable("screen.projecthivemind.portals.portal", target + 1);
    }

    private static String dimensionName(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            default -> dimension.substring(dimension.indexOf(':') + 1);
        };
    }

    private int portalColumns() {
        return Math.max(1, (imageWidth - 24 - 8) / TEAM_STEP);
    }

    private int portalRows() {
        return Math.max(1, (imageHeight - PORTAL_TOP - PORTAL_BUTTONS_HEIGHT) / TEAM_STEP);
    }

    /** Build what the Portals tab shows, when something it depends on has changed (or when forced). */
    private void refreshPortals(boolean force) {
        boolean summoning = ClientPortals.summoning();
        List<Object> key = new ArrayList<>(List.of(summoning, portalTarget, ClientPortals.portals().size(), ClientPortals.max(),
                com.projecthivemind.EvolveTask.ENDER_EYE.doneIn(menu.evolveMask())));
        if (portalTarget != PORTAL_LIST && !summoning) {
            summonable().forEach(entry -> key.add(entry.entityId()));
        }
        if (!force && key.equals(portalKey)) {
            return;
        }
        portalKey = key;
        clearUnitButtons();
        summonGrid.clear();
        summonButton = null;
        if (summoning) {
            return;
        }
        int x = leftPos + UNIT_LIST_X;
        // Choosing the units to summon: a grid of heads, in rows that scroll, with the buttons under it.
        List<SyncUnitsPayload.Entry> entries = summonable();
        for (SyncUnitsPayload.Entry entry : entries) {
            UnitKind kind = UnitKind.values()[entry.kind()];
            int id = entry.entityId();
            Component name = Component.translatable("screen.projecthivemind.unit.numbered",
                    Component.translatable("unit.projecthivemind." + kind.name().toLowerCase(Locale.ROOT)), ClientUnits.numberOf(id));
            UnitIconButton button = new UnitIconButton(x, topPos + PORTAL_TOP, UNIT_HEAD, UNIT_HEAD, name, () -> unitEntity(id, kind), kind,
                    () -> summonChoice.contains(id), pressed -> {
                if (!summonChoice.remove(id)) {
                    summonChoice.add(id);
                }
                updateSummonButton();
            });
            button.setTooltip(Tooltip.create(entry.away() ? name.copy().append(Component.translatable("screen.projecthivemind.unit.away_short")) : name));
            summonGrid.add(button);
            unitButtons.add(addRenderableWidget(button));
        }
        int bottom = topPos + imageHeight - 28;
        unitButtons.add(addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.portals.back"), button -> {
            portalTarget = PORTAL_LIST;
            summonChoice.clear();
            refreshBlocks(true);
        }).bounds(x, bottom, 70, 20).build()));
        summonButton = addRenderableWidget(Button.builder(Component.empty(), button -> askToSummon()).bounds(x + 76, bottom, 150, 20).build());
        unitButtons.add(summonButton);
        updateSummonButton();
        layoutSummonGrid();
    }

    /** Deleting a portal cannot be undone, so the player is asked first. Whatever the answer, this screen is shown again. */
    private void askToDeletePortal(int index) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.DeletePortalPayload(index));
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.portals.delete_title", index + 1),
                Component.translatable("screen.projecthivemind.portals.delete_message"),
                CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    private void openSummonPage(int target) {
        portalTarget = target;
        summonChoice.clear();
        portalScroll = 0;
        refreshBlocks(true);
    }

    private void updateSummonButton() {
        if (summonButton != null) {
            summonButton.setMessage(Component.translatable("screen.projecthivemind.portals.summon", summonChoice.size()));
            summonButton.active = !summonChoice.isEmpty();
        }
    }

    /** Put the heads in their rows for the scroll, hiding those that are scrolled out of the area. */
    private void layoutSummonGrid() {
        int columns = portalColumns();
        int rows = portalRows();
        int maxScroll = Math.max(0, (summonGrid.size() + columns - 1) / columns - rows);
        portalScroll = Math.max(0, Math.min(maxScroll, portalScroll));
        for (int i = 0; i < summonGrid.size(); i++) {
            UnitIconButton button = summonGrid.get(i);
            int row = i / columns - portalScroll;
            button.setX(leftPos + UNIT_LIST_X + (i % columns) * TEAM_STEP);
            button.setY(topPos + PORTAL_TOP + row * TEAM_STEP);
            button.visible = row >= 0 && row < rows;
        }
    }

    /** Summoning kills the units, so the player is asked first. Whatever the answer, this screen is shown again. */
    private void askToSummon() {
        if (summonChoice.isEmpty()) {
            return;
        }
        int target = portalTarget;
        List<Integer> ids = List.copyOf(summonChoice);
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.SummonUnitsPayload(target, ids));
                summonChoice.clear();
                portalTarget = PORTAL_LIST;
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.portals.confirm_title", ids.size(), portalName(target)),
                Component.translatable("screen.projecthivemind.portals.confirm_message"),
                CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    private void renderPortals(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable("screen.projecthivemind.portals.title"), UNIT_LIST_X, PORTAL_TOP - 28, 0xFFFFFF, false);
        if (ClientPortals.summoning()) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.portals.count", ClientPortals.portals().size(), ClientPortals.max()),
                    UNIT_LIST_X, PORTAL_TOP - 16, 0xA0A0A0, false);
        }
        if (ClientPortals.summoning()) {
            int y = PORTAL_TOP;
            graphics.drawString(font, Component.translatable("screen.projecthivemind.portals.summoning_at", portalName(ClientPortals.summonTarget())),
                    UNIT_LIST_X, y, 0xFFDD55, false);
            y += 14;
            graphics.drawString(font, Component.translatable("screen.projecthivemind.portals.next_in", ClientPortals.secondsToNext()), UNIT_LIST_X, y, 0xE0E0E0, false);
            y += 18;
            graphics.drawString(font, Component.translatable("screen.projecthivemind.portals.waiting"), UNIT_LIST_X, y, 0xA0A0A0, false);
            y += 12;
            int number = 1;
            for (int ordinal : ClientPortals.queue()) {
                if (y + 10 > imageHeight - 8) {
                    graphics.drawString(font, Component.literal("..."), UNIT_LIST_X + 4, y, 0x909090, false);
                    break;
                }
                UnitKind kind = UnitKind.values()[ordinal];
                graphics.drawString(font, Component.literal(number++ + ". ").append(Component.translatable("unit.projecthivemind." + kind.name().toLowerCase(Locale.ROOT))),
                        UNIT_LIST_X + 4, y, 0xE0E0E0, false);
                y += 11;
            }
            return;
        }
        graphics.drawString(font, Component.translatable("screen.projecthivemind.portals.pick", portalName(portalTarget)), UNIT_LIST_X, PORTAL_TOP - 16, 0xFFDD55, false);
        if (summonGrid.isEmpty()) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.portals.no_units"), UNIT_LIST_X + 4, PORTAL_TOP + 10, 0x909090, false);
        }
    }

    // ---- the scout's Locations part: the places the hive knows, to send this scout to ----

    private static final int LOCATION_ROW = 26;
    private static final int LOCATION_DELETE_WIDTH = 24;
    private int locationScroll;
    private List<Object> locationKey = List.of();

    /** How many locations fit on the list at once. */
    private int locationRows() {
        return Math.max(1, (imageHeight - TEAM_PANE_TOP - 16) / LOCATION_ROW);
    }

    private static Component locationName(com.projecthivemind.network.SyncLocationsPayload.Location location) {
        com.projecthivemind.entity.HiveLocations.Kind[] kinds = com.projecthivemind.entity.HiveLocations.Kind.values();
        String kind = kinds[Math.max(0, Math.min(kinds.length - 1, location.kind()))].name().toLowerCase(Locale.ROOT);
        return Component.translatable("location.projecthivemind." + kind);
    }

    /** The spot the viewed scout is travelling to (as the server says), or null if it is not sent anywhere. */
    @Nullable
    private BlockPos travellingTo() {
        SyncUnitsPayload.Entry entry = ClientUnits.entry(viewedUnit);
        return entry == null || entry.task().spots().isEmpty() ? null : entry.task().spots().get(0);
    }

    private boolean scoutLocationsShown() {
        return tab == Tab.UNITS && unitPage == UnitKind.SCOUT && scoutPane == PANE_LOCATIONS && viewedUnit >= 0;
    }

    /** Build what the Locations part shows, when something it depends on has changed (or when forced): a button for each place, which sends this scout there. */
    private void refreshScoutLocations(boolean force) {
        if (!scoutLocationsShown()) {
            return;
        }
        List<com.projecthivemind.network.SyncLocationsPayload.Location> locations = ClientLocations.all();
        locationScroll = Math.max(0, Math.min(Math.max(0, locations.size() - locationRows()), locationScroll));
        boolean eye = com.projecthivemind.EvolveTask.ENDER_EYE.doneIn(menu.evolveMask());
        BlockPos travelling = travellingTo();
        List<Object> key = new ArrayList<>(List.of(viewedUnit, locationScroll, eye, locations));
        key.add(travelling == null ? "" : travelling);
        if (!force && key.equals(locationKey)) {
            return;
        }
        locationKey = key;
        clearTeamWidgets();
        locationKey = key;
        int x = leftPos + BEHAVIOR_X;
        if (eye) {
            // Researching the Eye of Ender gives this button: it saves the stronghold nearest the Hive Heart.
            GoButton locate = new GoButton(leftPos + unitRight() - 20, topPos + 118, 20, Items.ENDER_EYE,
                    Component.translatable("screen.projecthivemind.locations.locate.tooltip"),
                    button -> PacketDistributor.sendToServer(new com.projecthivemind.network.LocateStrongholdPayload()));
            teamWidgets.add(addRenderableWidget(locate));
        }
        int scout = viewedUnit;
        int width = unitRight() - BEHAVIOR_X - LOCATION_DELETE_WIDTH - 4;
        int y = topPos + TEAM_PANE_TOP;
        for (int i = locationScroll; i < locations.size() && i < locationScroll + locationRows(); i++) {
            int index = i;
            com.projecthivemind.network.SyncLocationsPayload.Location location = locations.get(i);
            // The switch: the scout is on its way here (on, click to stop) or not (off, click to send it).
            ToggleButton[] self = new ToggleButton[1];
            ToggleButton go = new ToggleButton(x, y, new ItemStack(Items.BARRIER), "screen.projecthivemind.locations.stop", new ItemStack(Items.LEATHER_BOOTS),
                    "screen.projecthivemind.locations.go",
                    () -> PacketDistributor.sendToServer(new com.projecthivemind.network.TravelToLocationPayload(self[0].selected() ? index : -1, scout)));
            self[0] = go;
            go.setSelected(travelling != null && travelling.getX() == location.pos().getX() && travelling.getZ() == location.pos().getZ());
            teamWidgets.add(addRenderableWidget(go));
            Button delete = Button.builder(Component.literal("X").withStyle(net.minecraft.ChatFormatting.RED), button -> askToDeleteLocation(index))
                    .bounds(x + width + 4, y + 2, LOCATION_DELETE_WIDTH, 20).build();
            delete.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.locations.delete")));
            teamWidgets.add(addRenderableWidget(delete));
            y += LOCATION_ROW;
        }
    }

    /** Forgetting a location cannot be undone, so the player is asked first. Whatever the answer, this screen is shown again. */
    private void askToDeleteLocation(int index) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.DeleteLocationPayload(index));
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.locations.delete_title"),
                Component.translatable("screen.projecthivemind.locations.delete_message"),
                CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    private void renderScoutLocations(GuiGraphics graphics) {
        List<com.projecthivemind.network.SyncLocationsPayload.Location> locations = ClientLocations.all();
        graphics.drawString(font, Component.translatable("screen.projecthivemind.locations.count", locations.size(), com.projecthivemind.entity.HiveLocations.MAX),
                BEHAVIOR_X + 4, TEAM_PANE_TOP - 14, 0xA0A0A0, false);
        BlockPos travelling = travellingTo();
        for (int i = locationScroll; i < locations.size() && i < locationScroll + locationRows(); i++) {
            com.projecthivemind.network.SyncLocationsPayload.Location location = locations.get(i);
            boolean here = travelling != null && travelling.getX() == location.pos().getX() && travelling.getZ() == location.pos().getZ();
            graphics.drawString(font, Component.translatable("screen.projecthivemind.locations.entry", locationName(location), location.pos().getX(), location.pos().getZ()),
                    BEHAVIOR_X + 30, TEAM_PANE_TOP + (i - locationScroll) * LOCATION_ROW + 9, here ? 0x55FF55 : 0xFFFFFF, false);
        }
        if (locations.isEmpty()) {
            boolean eye = com.projecthivemind.EvolveTask.ENDER_EYE.doneIn(menu.evolveMask());
            graphics.drawWordWrap(font, Component.translatable(eye ? "screen.projecthivemind.locations.none_eye" : "screen.projecthivemind.locations.none"),
                    BEHAVIOR_X + 4, TEAM_PANE_TOP + 4, unitRight() - BEHAVIOR_X - 8, 0x909090);
        }
    }

    // ---- the Constructions tab ----

    private static final int CONSTRUCTION_ROW = 22;

    /** The Constructions tab is on the list (-1), or on the page of the construction with this index in {@link ClientConstructions#all()}. */
    private int constructionTarget = -1;
    private List<Object> constructionKey = List.of();

    // ---- the Blocks tab: the hive's portals and constructions on one page ----

    /** What the Blocks tab shows: the list of both, a portal's summon page, or one construction's page. */
    private static final int MODE_LIST = 0;
    private static final int MODE_PORTAL = 1;
    private static final int MODE_CONSTRUCTION = 2;
    private int blocksMode = -1;
    /** The row of the list the page starts at (rows above it are scrolled off). */
    private int blocksScroll;
    private List<Object> blocksKey = List.of();

    /** The strip along the bottom of the list: the workers that are on no construction. */
    private static final int CONSTRUCTION_STRIP = 38;
    private static final int CONSTRUCTION_LABEL_WIDTH_WITH_HEADS = 150;
    private static final int BLOCKS_TOP = PORTAL_TOP - 14;
    private static final int ROW_PORTALS = 0;
    private static final int ROW_PORTAL = 2;
    private static final int ROW_PORTALS_NONE = 3;
    private static final int ROW_CONSTRUCTIONS = 4;
    private static final int ROW_CONSTRUCTION = 5;
    private static final int ROW_CONSTRUCTIONS_NONE = 6;
    private static final int ROW_DEHYDRATORS = 7;
    private static final int ROW_DEHYDRATOR = 8;
    private static final int ROW_DEHYDRATORS_NONE = 9;
    private static final int MODE_DEHYDRATOR = 3;
    /** The dehydrator whose page is shown (an index of ClientDehydrators), or -1 for the list. */
    private int dehydratorTarget = -1;

    /** One line of the list: a heading (with its count), a block, or the note that there are none. */
    private record BlockRow(int type, int index) {
        int height() {
            return switch (type) {
                case ROW_PORTALS, ROW_CONSTRUCTIONS, ROW_DEHYDRATORS -> 22;
                case ROW_PORTALS_NONE, ROW_CONSTRUCTIONS_NONE, ROW_DEHYDRATORS_NONE -> 14;
                default -> 24;
            };
        }
    }

    /** A bit of text of the list, as the last refresh laid it out (in the panel's own coordinates). */
    private record BlockText(int x, int y, Component text, int color) {
    }

    private final List<BlockText> blockTexts = new ArrayList<>();
    /** Where each construction's row is, for dropping a worker on it: top y and the construction's index. */
    private final List<int[]> constructionBands = new ArrayList<>();

    /** Portals only come with a level of the hive: below it the page has constructions alone. */
    private boolean portalsAvailable() {
        return menu.level() >= com.projecthivemind.HiveLevels.PORTAL_LEVEL;
    }

    private List<BlockRow> blockRows() {
        List<BlockRow> rows = new ArrayList<>();
        if (portalsAvailable()) {
            rows.add(new BlockRow(ROW_PORTALS, 0));
            for (int i = 0; i < ClientPortals.portals().size(); i++) {
                rows.add(new BlockRow(ROW_PORTAL, i));
            }
            if (ClientPortals.portals().isEmpty()) {
                rows.add(new BlockRow(ROW_PORTALS_NONE, 0));
            }
        }
        rows.add(new BlockRow(ROW_CONSTRUCTIONS, 0));
        for (int i = 0; i < ClientConstructions.all().size(); i++) {
            rows.add(new BlockRow(ROW_CONSTRUCTION, i));
        }
        if (ClientConstructions.all().isEmpty()) {
            rows.add(new BlockRow(ROW_CONSTRUCTIONS_NONE, 0));
        }
        // Dehydrators come with the sponge research.
        if (ClientState.dehydrators()) {
            rows.add(new BlockRow(ROW_DEHYDRATORS, 0));
            for (int i = 0; i < ClientDehydrators.all().size(); i++) {
                rows.add(new BlockRow(ROW_DEHYDRATOR, i));
            }
            if (ClientDehydrators.all().isEmpty()) {
                rows.add(new BlockRow(ROW_DEHYDRATORS_NONE, 0));
            }
        }
        return rows;
    }

    private int blocksBottom() {
        return imageHeight - CONSTRUCTION_STRIP - 4;
    }

    /** The furthest the list scrolls: the first row such that it and all those after it fit. */
    private int maxBlocksScroll(List<BlockRow> rows) {
        int used = 0;
        int first = rows.size();
        while (first > 0 && BLOCKS_TOP + used + rows.get(first - 1).height() <= blocksBottom()) {
            used += rows.get(first - 1).height();
            first--;
        }
        return first;
    }

    /** What the Blocks tab shows is rebuilt when something it depends on has changed (or when forced). */
    private void refreshBlocks(boolean force) {
        if (portalTarget >= ClientPortals.portals().size()) {
            portalTarget = PORTAL_LIST;
        }
        if (constructionTarget >= ClientConstructions.all().size()) {
            constructionTarget = -1;
        }
        if (dehydratorTarget >= ClientDehydrators.all().size()) {
            dehydratorTarget = -1;
        }
        int mode = ClientPortals.summoning() || portalTarget != PORTAL_LIST ? MODE_PORTAL : constructionTarget >= 0 ? MODE_CONSTRUCTION
                : dehydratorTarget >= 0 ? MODE_DEHYDRATOR : MODE_LIST;
        if (mode != blocksMode) {
            blocksMode = mode;
            force = true;
            blocksKey = List.of();
            portalKey = List.of();
            constructionKey = List.of();
        }
        switch (mode) {
            case MODE_PORTAL -> refreshPortals(force);
            case MODE_CONSTRUCTION -> refreshConstructions(force);
            case MODE_DEHYDRATOR -> refreshDehydrator(force);
            default -> refreshBlockList(force);
        }
    }

    private void refreshBlockList(boolean force) {
        List<BlockRow> rows = blockRows();
        blocksScroll = Math.max(0, Math.min(maxBlocksScroll(rows), blocksScroll));
        List<Object> key = List.of(blocksScroll, rows, new ArrayList<>(ClientPortals.portals()), ClientPortals.max(),
                com.projecthivemind.EvolveTask.ENDER_EYE.doneIn(menu.evolveMask()), new ArrayList<>(ClientConstructions.all()), freeWorkers(), ClientUnits.all().size(),
                new ArrayList<>(ClientDehydrators.all()), ClientState.dehydrators());
        if (!force && key.equals(blocksKey)) {
            return;
        }
        blocksKey = key;
        clearUnitButtons();
        blockTexts.clear();
        constructionBands.clear();
        int x = leftPos + UNIT_LIST_X;
        int right = leftPos + imageWidth - 12;
        int y = BLOCKS_TOP;
        for (int r = blocksScroll; r < rows.size(); r++) {
            BlockRow row = rows.get(r);
            if (y + row.height() > blocksBottom()) {
                break;
            }
            int top = topPos + y;
            switch (row.type()) {
                case ROW_PORTALS -> {
                    blockTexts.add(new BlockText(UNIT_LIST_X, y + 6, Component.translatable("screen.projecthivemind.blocks.portals",
                            ClientPortals.portals().size(), ClientPortals.max()), 0xFFFFFF));
                }
                case ROW_PORTAL -> {
                    int index = row.index();
                    SyncPortalsPayload.Portal portal = ClientPortals.portals().get(index);
                    Component label = portal.owner() >= 0
                            ? Component.translatable("screen.projecthivemind.portals.entry_owner", portal.owner() + 1, dimensionName(portal.dimension()),
                                    portal.pos().getX(), portal.pos().getY(), portal.pos().getZ())
                            : Component.translatable("screen.projecthivemind.portals.entry", index + 1, dimensionName(portal.dimension()),
                                    portal.pos().getX(), portal.pos().getY(), portal.pos().getZ());
                    unitButtons.add(addRenderableWidget(Button.builder(label, button -> openSummonPage(index)).bounds(x, top, PORTAL_LABEL_WIDTH, 20).build()));
                    // Then: fly the camera to the portal.
                    unitButtons.add(addRenderableWidget(new GoButton(x + PORTAL_LABEL_WIDTH + 2, top, 20,
                            Component.translatable("screen.projecthivemind.portals.go.portal"), button -> {
                        PacketDistributor.sendToServer(new com.projecthivemind.network.GoToPortalPayload(index));
                        GoHighlight.show(portal.dimension(), portal.pos());
                        onClose();
                    })));
                    // To the right of the portal: delete it (after asking).
                    Button delete = Button.builder(Component.translatable("screen.projecthivemind.portals.delete").withStyle(net.minecraft.ChatFormatting.RED),
                            button -> askToDeletePortal(index)).bounds(x + PORTAL_LABEL_WIDTH + PORTAL_GO_WIDTH + 6, top, 48, 20).build();
                    delete.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.portals.delete.tooltip")));
                    unitButtons.add(addRenderableWidget(delete));
                }
                case ROW_PORTALS_NONE -> blockTexts.add(new BlockText(UNIT_LIST_X + 4, y + 2, Component.translatable("screen.projecthivemind.portals.none"), 0x909090));
                case ROW_CONSTRUCTIONS -> {
                    blockTexts.add(new BlockText(UNIT_LIST_X, y + 6, Component.translatable("screen.projecthivemind.blocks.constructions",
                            ClientConstructions.all().size(), com.projecthivemind.build.Constructions.MAX), 0xFFFFFF));
                    // The plus: pick a spot in the world for a new construction.
                    Button add = Button.builder(Component.literal("+"), button -> startConstructionPlacement()).bounds(right - 20, top, 20, 20).build();
                    add.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.constructions.add.tooltip")));
                    unitButtons.add(addRenderableWidget(add));
                }
                case ROW_DEHYDRATORS -> {
                    blockTexts.add(new BlockText(UNIT_LIST_X, y + 6, Component.translatable("screen.projecthivemind.blocks.dehydrators",
                            ClientDehydrators.all().size(), com.projecthivemind.build.DehydratorSites.MAX), 0xFFFFFF));
                    // The plus: pick the block the dehydrator goes against; a worker near it comes and puts it down.
                    Button add = Button.builder(Component.literal("+"), button -> ConstructionPicker.start(Component.translatable("message.projecthivemind.dehydrator_pick"),
                            hit -> PacketDistributor.sendToServer(new com.projecthivemind.network.DehydratorOrderPayload(0, hit.getBlockPos(), hit.getDirection(), -1))))
                            .bounds(right - 20, top, 20, 20).build();
                    add.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.dehydrators.add.tooltip")));
                    unitButtons.add(addRenderableWidget(add));
                }
                case ROW_DEHYDRATORS_NONE -> blockTexts.add(new BlockText(UNIT_LIST_X + 4, y + 2, Component.translatable("screen.projecthivemind.dehydrators.none"), 0x909090));
                case ROW_DEHYDRATOR -> {
                    int index = row.index();
                    com.projecthivemind.network.SyncDehydratorsPayload.Info dehydrator = ClientDehydrators.all().get(index);
                    unitButtons.add(addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.dehydrators.entry", dehydratorState(dehydrator)), button -> {
                        dehydratorTarget = index;
                        refreshBlocks(true);
                    }).bounds(x, top, right - x - 24, 20).build()));
                    Button minus = Button.builder(Component.literal("-").withStyle(net.minecraft.ChatFormatting.RED), button -> askToRemoveDehydrator(dehydrator.pos()))
                            .bounds(right - 20, top, 20, 20).build();
                    minus.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.dehydrators.remove.tooltip")));
                    unitButtons.add(addRenderableWidget(minus));
                }
                case ROW_CONSTRUCTION -> {
                    int index = row.index();
                    com.projecthivemind.network.SyncConstructionsPayload.Info info = ClientConstructions.all().get(index);
                    Component label = Component.translatable("screen.projecthivemind.constructions.entry_short", constructionName(info), constructionState(info));
                    if (lackingText(info) != null) {
                        label = label.copy().withStyle(net.minecraft.ChatFormatting.GOLD);
                    }
                    unitButtons.add(addRenderableWidget(Button.builder(label, button -> {
                        constructionTarget = index;
                        refreshBlocks(true);
                    }).bounds(x, top, CONSTRUCTION_LABEL_WIDTH_WITH_HEADS, 20).build()));
                    // Then: fly the camera to it.
                    unitButtons.add(addRenderableWidget(new GoButton(x + CONSTRUCTION_LABEL_WIDTH_WITH_HEADS + 2, top, 20,
                            Component.translatable("screen.projecthivemind.constructions.go"), button -> {
                        PacketDistributor.sendToServer(new com.projecthivemind.network.GoToConstructionPayload(info.dimension(), info.pos()));
                        GoHighlight.show(info.dimension(), info.pos());
                        onClose();
                    })));
                    // The workers on it, to the right: drag one to another construction, or to the strip below to take it off.
                    int headX = x + CONSTRUCTION_LABEL_WIDTH_WITH_HEADS + 26;
                    for (int worker : info.workerIds()) {
                        unitButtons.add(addRenderableWidget(unitHead(worker, headX, top, UnitKind.WORKER)));
                        headX += TEAM_STEP;
                    }
                    // Then the soldiers guarding it (as many as fit; the rest are counted).
                    int room = Math.max(0, (right - 22 - headX) / TEAM_STEP);
                    int shown = Math.min(room, info.guardIds().size());
                    if (shown < info.guardIds().size() && shown > 0) {
                        shown--;
                    }
                    for (int g = 0; g < shown; g++) {
                        unitButtons.add(addRenderableWidget(unitHead(info.guardIds().get(g), headX, top, UnitKind.SOLDIER)));
                        headX += TEAM_STEP;
                    }
                    if (shown < info.guardIds().size()) {
                        blockTexts.add(new BlockText(headX + 2, y + 6, Component.translatable("screen.projecthivemind.constructions.guards_more", info.guardIds().size() - shown), 0xFFB070));
                    }
                    // The minus at the end of the row takes the construction down (after asking).
                    Button minus = Button.builder(Component.literal("-").withStyle(net.minecraft.ChatFormatting.RED), button -> askToRemoveConstruction(info.pos()))
                            .bounds(right - 20, top, 20, 20).build();
                    minus.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.constructions.remove.tooltip")));
                    unitButtons.add(addRenderableWidget(minus));
                    constructionBands.add(new int[] {y, index});
                }
                default -> blockTexts.add(new BlockText(UNIT_LIST_X + 4, y + 2, Component.translatable("screen.projecthivemind.constructions.none"), 0x909090));
            }
            y += row.height();
        }
        // The workers that are on no construction.
        int stripX = x;
        for (int worker : freeWorkers()) {
            unitButtons.add(addRenderableWidget(unitHead(worker, stripX, topPos + imageHeight - CONSTRUCTION_STRIP + 12, UnitKind.WORKER)));
            stripX += TEAM_STEP;
        }
        // The soldiers guarding nothing: they can be dragged onto a construction to guard it.
        for (int soldier : freeSoldiers()) {
            if (stripX + TEAM_HEAD > leftPos + imageWidth - 12) {
                break;
            }
            unitButtons.add(addRenderableWidget(unitHead(soldier, stripX, topPos + imageHeight - CONSTRUCTION_STRIP + 12, UnitKind.SOLDIER)));
            stripX += TEAM_STEP;
        }
    }

    private void renderBlocks(GuiGraphics graphics) {
        switch (blocksMode) {
            case MODE_PORTAL -> {
                renderPortals(graphics);
                return;
            }
            case MODE_CONSTRUCTION -> {
                renderConstructions(graphics);
                return;
            }
            case MODE_DEHYDRATOR -> {
                renderDehydrator(graphics);
                return;
            }
            default -> {
            }
        }
        graphics.drawString(font, Component.translatable("screen.projecthivemind.blocks.title"), UNIT_LIST_X, PORTAL_TOP - 28, 0xFFFFFF, false);
        for (BlockText text : blockTexts) {
            graphics.drawString(font, text.text(), text.x(), text.y(), text.color(), false);
        }
        // The constructions that are held up are lit orange.
        if (constructionTarget < 0) {
            for (int[] band : constructionBands) {
                if (band[1] >= ClientConstructions.all().size()) {
                    continue;
                }
                com.projecthivemind.network.SyncConstructionsPayload.Info lit = ClientConstructions.all().get(band[1]);
                boolean held = lackingText(lit) != null;
                boolean done = lit.kind() != com.projecthivemind.network.SyncConstructionsPayload.Info.SITE && lit.state() == 2;
                if (held || done) {
                    int colour = held ? 0xFF9020 : 0x55DD55;
                    graphics.fill(UNIT_LIST_X - 4, band[0] - 1, imageWidth - 8, band[0] + 21, 0x40000000 | colour);
                    graphics.renderOutline(UNIT_LIST_X - 4, band[0] - 1, imageWidth - 8 - UNIT_LIST_X + 4, 22, 0xB0000000 | colour);
                }
            }
        }
        // While a head is held: the construction it would go on, or the strip it would be taken off to, is lit.
        if (dragUnit >= 0) {
            int over = constructionRowAt(mouseXNow - leftPos, mouseYNow - topPos);
            if (over >= 0) {
                for (int[] band : constructionBands) {
                    if (band[1] == over) {
                        graphics.fill(UNIT_LIST_X - 4, band[0] - 1, imageWidth - 8, band[0] + 21, 0x40FFFF55);
                    }
                }
            } else if (overConstructionStrip(mouseXNow - leftPos, mouseYNow - topPos)) {
                graphics.fill(UNIT_LIST_X - 4, imageHeight - CONSTRUCTION_STRIP - 2, imageWidth - 8, imageHeight - 4, 0x40FFFF55);
            }
        }
        graphics.fill(UNIT_LIST_X - 4, imageHeight - CONSTRUCTION_STRIP - 4, imageWidth - 8, imageHeight - CONSTRUCTION_STRIP - 3, 0x40FFFFFF);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.free_workers"), UNIT_LIST_X, imageHeight - CONSTRUCTION_STRIP, 0xA0A0A0, false);
        if (freeWorkers().isEmpty() && freeSoldiers().isEmpty()) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.no_free_workers"), UNIT_LIST_X + 4, imageHeight - CONSTRUCTION_STRIP + 14, 0x707070, false);
        }
    }

    /** Which construction (its index) this point, in the panel's own coordinates, is over a row of; or -1. */
    private int constructionRowAt(double x, double y) {
        if (x < UNIT_LIST_X - 4 || x > imageWidth - 8) {
            return -1;
        }
        for (int[] band : constructionBands) {
            if (y >= band[0] - 1 && y <= band[0] + 21) {
                return band[1];
            }
        }
        return -1;
    }

    /** The workers on no construction, by entity id. */
    private static List<Integer> freeWorkers() {
        java.util.Set<Integer> busy = new java.util.HashSet<>();
        for (com.projecthivemind.network.SyncConstructionsPayload.Info info : ClientConstructions.all()) {
            busy.addAll(info.workerIds());
        }
        List<Integer> free = new ArrayList<>();
        for (SyncUnitsPayload.Entry entry : ClientUnits.all()) {
            if (entry.kind() == UnitKind.WORKER.ordinal() && !busy.contains(entry.entityId())) {
                free.add(entry.entityId());
            }
        }
        return free;
    }

    /** The soldiers that guard no construction, by entity id. */
    private static List<Integer> freeSoldiers() {
        java.util.Set<Integer> busy = new java.util.HashSet<>();
        for (com.projecthivemind.network.SyncConstructionsPayload.Info info : ClientConstructions.all()) {
            busy.addAll(info.guardIds());
        }
        List<Integer> free = new ArrayList<>();
        for (SyncUnitsPayload.Entry entry : ClientUnits.all()) {
            if (entry.kind() == UnitKind.SOLDIER.ordinal() && !busy.contains(entry.entityId())) {
                free.add(entry.entityId());
            }
        }
        return free;
    }

    private boolean overConstructionStrip(double x, double y) {
        return x >= UNIT_LIST_X - 4 && x <= imageWidth - 8 && y >= imageHeight - CONSTRUCTION_STRIP - 2 && y <= imageHeight - 4;
    }

    private UnitIconButton unitHead(int id, int x, int y, UnitKind kind) {
        Component name = Component.translatable("screen.projecthivemind.unit.numbered", Component.translatable(kind == UnitKind.SOLDIER ? "unit.projecthivemind.soldier" : "unit.projecthivemind.worker"), ClientUnits.numberOf(id));
        // Pressing a head picks it up; letting go over a construction (see mouseReleased) puts the worker on it.
        UnitIconButton head = new UnitIconButton(x, y, TEAM_HEAD, TEAM_HEAD, name, () -> unitEntity(id, kind), kind, () -> dragUnit == id,
                pressed -> dragUnit = id);
        head.setTooltip(Tooltip.create(name.copy().append(Component.translatable(kind == UnitKind.SOLDIER
                ? "screen.projecthivemind.constructions.drag_soldier" : "screen.projecthivemind.constructions.drag"))));
        return head;
    }

    /** Letting go of a worker's head: over a construction it goes to work there; over the strip at the bottom it is taken off its construction. */
    private void dropWorker(int unit, double mouseX, double mouseY) {
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        int index = constructionRowAt(x, y);
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        if (index >= 0) {
            com.projecthivemind.network.SyncConstructionsPayload.Info info = ClientConstructions.all().get(index);
            if (info.kind() == com.projecthivemind.network.SyncConstructionsPayload.Info.SITE || info.state() == 2) {
                if (player != null) {
                    player.displayClientMessage(Component.translatable(info.kind() == com.projecthivemind.network.SyncConstructionsPayload.Info.SITE
                            ? "message.projecthivemind.construction_set_up_first" : "message.projecthivemind.construction_is_done").withStyle(net.minecraft.ChatFormatting.RED), true);
                }
            } else if (!info.workerIds().contains(unit) && !info.guardIds().contains(unit)) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.AssignConstructionPayload(List.of(unit), info.pos()));
            }
        } else if (overConstructionStrip(x, y) && !freeWorkers().contains(unit) && !freeSoldiers().contains(unit)) {
            PacketDistributor.sendToServer(new CancelJobPayload(unit));
        }
    }

    private static final String[] CONSTRUCTION_KINDS = {"bridge", "staircase", "tower", "unset"};

    /** What a construction is, in a word: a tunnel and a bridge are the same job underneath, so are a shaft and a tower. */
    private static Component constructionName(com.projecthivemind.network.SyncConstructionsPayload.Info info) {
        net.minecraft.nbt.CompoundTag config = info.config();
        String kind = CONSTRUCTION_KINDS[Math.max(0, Math.min(CONSTRUCTION_KINDS.length - 1, info.kind()))];
        if (info.kind() == 0) {
            kind = config.getInt("TunnelSize") > 0 ? "tunnel" : config.getBoolean("Generator") ? "generator" : config.getBoolean("Portal") ? "nether_portal" : "bridge";
        } else if (info.kind() == 2 && config.getInt("Direction") == 1) {
            kind = "shaft";
        }
        return Component.translatable("screen.projecthivemind.constructions.kind." + kind);
    }

    /** What holds this construction up (an item the hive has none of, or a tool it has none for), in words; or null if nothing does. */
    @javax.annotation.Nullable
    private static Component lackingText(com.projecthivemind.network.SyncConstructionsPayload.Info info) {
        String key = info.config().getString("Lacking");
        if (key.isEmpty() || info.state() == 2) {
            return null;
        }
        boolean tool = key.startsWith("tool:");
        net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(tool ? key.substring(5) : key);
        if (id == null) {
            return null;
        }
        if (tool) {
            return Component.translatable("screen.projecthivemind.constructions.status.no_tool",
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(id).map(block -> block.getName()).orElse(Component.literal(id.toString())));
        }
        return Component.translatable("screen.projecthivemind.constructions.status.no_block",
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).map(item -> item.getDescription()).orElse(Component.literal(id.toString())));
    }

    /** True if a construction is done (and so still lit green, until it is taken down or its settings make it unfinished again). */
    private static boolean anyConstructionDone() {
        for (com.projecthivemind.network.SyncConstructionsPayload.Info info : ClientConstructions.all()) {
            if (info.kind() != com.projecthivemind.network.SyncConstructionsPayload.Info.SITE && info.state() == 2) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyConstructionLacking() {
        for (com.projecthivemind.network.SyncConstructionsPayload.Info info : ClientConstructions.all()) {
            if (lackingText(info) != null) {
                return true;
            }
        }
        return false;
    }

    private static Component constructionState(com.projecthivemind.network.SyncConstructionsPayload.Info info) {
        if (info.kind() == com.projecthivemind.network.SyncConstructionsPayload.Info.SITE) {
            return Component.translatable("screen.projecthivemind.constructions.state.unset").withStyle(net.minecraft.ChatFormatting.GRAY);
        }
        return switch (info.state()) {
            case 2 -> Component.translatable("screen.projecthivemind.constructions.state.done").withStyle(net.minecraft.ChatFormatting.GREEN);
            case 1 -> Component.translatable("screen.projecthivemind.constructions.state.working", info.workers(), info.max()).withStyle(net.minecraft.ChatFormatting.YELLOW);
            default -> Component.translatable("screen.projecthivemind.constructions.state.idle", info.workers(), info.min()).withStyle(net.minecraft.ChatFormatting.RED);
        };
    }

    /** Build what the Constructions tab shows, when something it depends on has changed (or when forced). */
    private void refreshConstructions(boolean force) {
        List<com.projecthivemind.network.SyncConstructionsPayload.Info> all = ClientConstructions.all();
        if (constructionTarget >= all.size()) {
            constructionTarget = -1;
        }
        List<Object> key = List.of(constructionTarget, all, freeWorkers(), freeSoldiers(), ClientUnits.all().size());
        if (!force && key.equals(constructionKey)) {
            return;
        }
        constructionKey = key;
        clearUnitButtons();
        int x = leftPos + UNIT_LIST_X;
        Minecraft minecraft = Minecraft.getInstance();
        // One construction: what to build if it is not set up, or its options, and taking it down.
        com.projecthivemind.network.SyncConstructionsPayload.Info info = all.get(constructionTarget);
        BlockPos pos = info.pos();
        int y = topPos + PORTAL_TOP + 8;
        if (info.kind() == com.projecthivemind.network.SyncConstructionsPayload.Info.SITE) {
            String[] kinds = {"staircase", "tower", "tunnel", "bridge"};
            for (String kind : kinds) {
                Button choice = Button.builder(Component.translatable("screen.projecthivemind.construct." + kind), button -> chooseConstruction(kind, pos))
                        .bounds(x, y, 160, 20).build();
                choice.setTooltip(Tooltip.create(Component.translatable("screen.projecthivemind.construct." + kind + ".about")));
                unitButtons.add(addRenderableWidget(choice));
                y += CONSTRUCTION_ROW;
            }
        } else {
            boolean editable = !(info.kind() == 0 && (info.config().getBoolean("Portal") || info.config().getBoolean("Generator")));
            Button options = Button.builder(Component.translatable("action.projecthivemind.construction_options"), button -> openConstructionOptions(info))
                    .bounds(x, y, 160, 20).build();
            options.active = editable;
            options.setY(y + 40);
            unitButtons.add(addRenderableWidget(options));
            // Remove sits beside Options, and under them the units on it (pressed: taken off) and the free ones (pressed: put on it).
            unitButtons.add(addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.constructions.remove").withStyle(net.minecraft.ChatFormatting.RED),
                    button -> askToRemoveConstruction(pos)).bounds(x + 168, y + 40, 160, 20).build()));
            if (!info.config().isEmpty() && info.state() != 2) {
                int headX = x;
                int assignedY = topPos + PORTAL_TOP + 80;
                for (int worker : info.workerIds()) {
                    unitButtons.add(addRenderableWidget(clickHead(worker, headX, assignedY, UnitKind.WORKER, "screen.projecthivemind.constructions.take_off",
                            () -> PacketDistributor.sendToServer(new CancelJobPayload(worker)))));
                    headX += TEAM_STEP;
                }
                for (int guard : info.guardIds()) {
                    if (headX + TEAM_HEAD > leftPos + imageWidth - 12) {
                        break;
                    }
                    unitButtons.add(addRenderableWidget(clickHead(guard, headX, assignedY, UnitKind.SOLDIER, "screen.projecthivemind.constructions.take_off",
                            () -> PacketDistributor.sendToServer(new CancelJobPayload(guard)))));
                    headX += TEAM_STEP;
                }
                headX = x;
                int freeY = topPos + PORTAL_TOP + 114;
                for (int worker : freeWorkers()) {
                    unitButtons.add(addRenderableWidget(clickHead(worker, headX, freeY, UnitKind.WORKER, "screen.projecthivemind.constructions.put_on",
                            () -> PacketDistributor.sendToServer(new com.projecthivemind.network.AssignConstructionPayload(List.of(worker), pos)))));
                    headX += TEAM_STEP;
                }
                for (int soldier : freeSoldiers()) {
                    if (headX + TEAM_HEAD > leftPos + imageWidth - 12) {
                        break;
                    }
                    unitButtons.add(addRenderableWidget(clickHead(soldier, headX, freeY, UnitKind.SOLDIER, "screen.projecthivemind.constructions.put_on_guard",
                            () -> PacketDistributor.sendToServer(new com.projecthivemind.network.AssignConstructionPayload(List.of(soldier), pos)))));
                    headX += TEAM_STEP;
                }
            }
            y += CONSTRUCTION_ROW + 40;
        }
        if (info.kind() == com.projecthivemind.network.SyncConstructionsPayload.Info.SITE) {
            unitButtons.add(addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.constructions.remove").withStyle(net.minecraft.ChatFormatting.RED),
                    button -> askToRemoveConstruction(pos)).bounds(x, y + 6, 160, 20).build()));
        }
        unitButtons.add(addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.portals.back"), button -> {
            constructionTarget = -1;
            refreshBlocks(true);
        }).bounds(x, topPos + imageHeight - 28, 70, 20).build()));
    }

    // ---- a dehydrator's page ----

    private static Component dehydratorState(com.projecthivemind.network.SyncDehydratorsPayload.Info info) {
        String key = switch (info.state()) {
            case 0 -> "waiting";
            case 1 -> "no_collector";
            case 2 -> "working";
            default -> "collector_away";
        };
        net.minecraft.ChatFormatting colour = switch (info.state()) {
            case 2 -> net.minecraft.ChatFormatting.GREEN;
            case 0 -> net.minecraft.ChatFormatting.GRAY;
            default -> net.minecraft.ChatFormatting.GOLD;
        };
        return Component.translatable("screen.projecthivemind.dehydrators.state." + key).withStyle(colour);
    }

    /** The collectors that are on no dehydrator, by entity id. */
    private static List<Integer> freeCollectors() {
        java.util.Set<Integer> busy = new java.util.HashSet<>();
        for (com.projecthivemind.network.SyncDehydratorsPayload.Info info : ClientDehydrators.all()) {
            busy.add(info.collectorId());
        }
        List<Integer> free = new ArrayList<>();
        for (SyncUnitsPayload.Entry entry : ClientUnits.all()) {
            if (entry.kind() == UnitKind.COLLECTOR.ordinal() && !busy.contains(entry.entityId())) {
                free.add(entry.entityId());
            }
        }
        return free;
    }

    /** A head that does something when it is pressed (assign it, or take it off), unlike the ones that are dragged. */
    private UnitIconButton clickHead(int id, int x, int y, UnitKind kind, String hintKey, Runnable onClick) {
        Component name = Component.translatable("screen.projecthivemind.unit.numbered", Component.translatable("unit.projecthivemind." + kind.name().toLowerCase(java.util.Locale.ROOT)), ClientUnits.numberOf(id));
        UnitIconButton head = new UnitIconButton(x, y, TEAM_HEAD, TEAM_HEAD, name, () -> unitEntity(id, kind), kind, () -> false, pressed -> onClick.run());
        head.setTooltip(Tooltip.create(name.copy().append(Component.translatable(hintKey))));
        return head;
    }

    private void refreshDehydrator(boolean force) {
        List<com.projecthivemind.network.SyncDehydratorsPayload.Info> all = ClientDehydrators.all();
        if (dehydratorTarget >= all.size()) {
            dehydratorTarget = -1;
            return;
        }
        List<Object> key = List.of(dehydratorTarget, all, freeCollectors(), ClientUnits.all().size());
        if (!force && key.equals(constructionKey)) {
            return;
        }
        constructionKey = key;
        clearUnitButtons();
        com.projecthivemind.network.SyncDehydratorsPayload.Info info = all.get(dehydratorTarget);
        BlockPos pos = info.pos();
        int x = leftPos + UNIT_LIST_X;
        unitButtons.add(addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.dehydrators.remove").withStyle(net.minecraft.ChatFormatting.RED),
                button -> askToRemoveDehydrator(pos)).bounds(x, topPos + PORTAL_TOP + 44, 160, 20).build()));
        // The collector on it: pressed, it is taken off. The ones that are free: pressed, one is put on it.
        if (info.collectorId() >= 0) {
            unitButtons.add(addRenderableWidget(clickHead(info.collectorId(), x, topPos + PORTAL_TOP + 90, UnitKind.COLLECTOR,
                    "screen.projecthivemind.dehydrators.take_off", () -> PacketDistributor.sendToServer(new com.projecthivemind.network.DehydratorOrderPayload(3, pos, net.minecraft.core.Direction.UP, -1)))));
        }
        int headX = x;
        for (int collector : freeCollectors()) {
            if (headX + TEAM_HEAD > leftPos + imageWidth - 12) {
                break;
            }
            unitButtons.add(addRenderableWidget(clickHead(collector, headX, topPos + PORTAL_TOP + 130, UnitKind.COLLECTOR,
                    "screen.projecthivemind.dehydrators.put_on", () -> PacketDistributor.sendToServer(new com.projecthivemind.network.DehydratorOrderPayload(2, pos, net.minecraft.core.Direction.UP, collector)))));
            headX += TEAM_STEP;
        }
        unitButtons.add(addRenderableWidget(Button.builder(Component.translatable("screen.projecthivemind.portals.back"), button -> {
            dehydratorTarget = -1;
            refreshBlocks(true);
        }).bounds(x, topPos + imageHeight - 28, 70, 20).build()));
    }

    private void renderDehydrator(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable("screen.projecthivemind.dehydrators.title"), UNIT_LIST_X, PORTAL_TOP - 28, 0xFFFFFF, false);
        List<com.projecthivemind.network.SyncDehydratorsPayload.Info> all = ClientDehydrators.all();
        if (dehydratorTarget >= all.size()) {
            return;
        }
        com.projecthivemind.network.SyncDehydratorsPayload.Info info = all.get(dehydratorTarget);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.dehydrators.entry", dehydratorState(info)), UNIT_LIST_X, PORTAL_TOP - 16, 0xFFDD55, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.status.where", info.pos().getX(), info.pos().getY(), info.pos().getZ()),
                UNIT_LIST_X, PORTAL_TOP - 2, 0xC0C0C0, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.dehydrators.needs"), UNIT_LIST_X, PORTAL_TOP + 12, 0xA0A0A0, false);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.dehydrators.assigned"), UNIT_LIST_X, PORTAL_TOP + 76, 0xFFDD55, false);
        if (info.collectorId() < 0) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.dehydrators.none_assigned"), UNIT_LIST_X + 4, PORTAL_TOP + 96, 0x909090, false);
        }
        graphics.drawString(font, Component.translatable("screen.projecthivemind.dehydrators.free"), UNIT_LIST_X, PORTAL_TOP + 116, 0xFFDD55, false);
        if (freeCollectors().isEmpty()) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.dehydrators.no_free"), UNIT_LIST_X + 4, PORTAL_TOP + 136, 0x909090, false);
        }
    }

    private void askToRemoveDehydrator(BlockPos pos) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.DehydratorOrderPayload(1, pos, net.minecraft.core.Direction.UP, -1));
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.dehydrators.remove_title"),
                Component.translatable("screen.projecthivemind.dehydrators.remove_message"), CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    /** Taking a construction down cannot be undone, so the player is asked first. Whatever the answer, this screen is shown again. */
    private void askToRemoveConstruction(BlockPos pos) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                PacketDistributor.sendToServer(new com.projecthivemind.network.FinishConstructionPayload(pos));
            }
            minecraft.setScreen(this);
        }, Component.translatable("screen.projecthivemind.constructions.remove_title"),
                Component.translatable("screen.projecthivemind.constructions.remove_message"), CommonComponents.GUI_YES, CommonComponents.GUI_NO));
    }

    /** The plus: the menu closes and the player points at where the construction portal is to go. A scout within 10 blocks of it puts it down. */
    private void startConstructionPlacement() {
        ConstructionPicker.start(Component.translatable("message.projecthivemind.construction_pick"),
                hit -> PacketDistributor.sendToServer(new com.projecthivemind.network.PlaceConstructionSitePayload(hit.getBlockPos(), hit.getDirection())));
    }

    private void chooseConstruction(String kind, BlockPos portal) {
        ConstructionSiteScreen.choose(kind, portal);
    }

    private static void openConstructionOptions(com.projecthivemind.network.SyncConstructionsPayload.Info info) {
        Minecraft minecraft = Minecraft.getInstance();
        BlockPos pos = info.pos();
        net.minecraft.nbt.CompoundTag config = info.config();
        switch (info.kind()) {
            case 0 -> minecraft.setScreen(config.getInt("TunnelSize") > 0 ? new BuildTunnelScreen(pos, config) : new BuildBridgeScreen(pos, config));
            case 1 -> minecraft.setScreen(new DigStaircaseScreen(pos, config));
            default -> minecraft.setScreen(new BuildTowerScreen(pos, config));
        }
    }

    private void renderConstructions(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.title"), UNIT_LIST_X, PORTAL_TOP - 28, 0xFFFFFF, false);
        List<com.projecthivemind.network.SyncConstructionsPayload.Info> all = ClientConstructions.all();
        if (constructionTarget >= all.size()) {
            return; // the list changed since the last refresh; the next tick goes back to it
        }
        com.projecthivemind.network.SyncConstructionsPayload.Info info = all.get(constructionTarget);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.entry_short", constructionName(info), constructionState(info)),
                UNIT_LIST_X, PORTAL_TOP - 16, 0xFFDD55, false);
        if (info.kind() == com.projecthivemind.network.SyncConstructionsPayload.Info.SITE) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.choose"), UNIT_LIST_X, PORTAL_TOP - 2, 0xA0A0A0, false);
            return;
        }
        // The overall status: where it is, who is on it, and what holds it up.
        int line = PORTAL_TOP - 2;
        graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.status.where", info.pos().getX(), info.pos().getY(), info.pos().getZ()),
                UNIT_LIST_X, line, 0xC0C0C0, false);
        line += 12;
        graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.status.workers", info.workers(), info.min(), info.max()),
                UNIT_LIST_X, line, 0xC0C0C0, false);
        line += 12;
        graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.status.guards", info.guardIds().size()), UNIT_LIST_X, line, 0xC0C0C0, false);
        line += 12;
        if (info.state() != 2) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.on_it"), UNIT_LIST_X, PORTAL_TOP + 68, 0xFFDD55, false);
            graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.free_units"), UNIT_LIST_X, PORTAL_TOP + 102, 0xFFDD55, false);
        }
        Component lacking = lackingText(info);
        if (lacking != null) {
            graphics.drawString(font, lacking, UNIT_LIST_X, line, 0xFFAA33, false);
        } else if (info.state() == 1) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.status.fine"), UNIT_LIST_X, line, 0x77DD77, false);
        } else if (info.state() == 0) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.constructions.status.needs_workers", info.min()), UNIT_LIST_X, line, 0xFF7777, false);
        }
    }

    // ---- the Quests tab ----

    private static final int QUEST_X = 12;
    private static final int QUEST_Y = 84;
    private static final int DONE = 0x77DD77;
    private static final int TODO = 0xE0E0E0;

    /** The level-up quest, its progress, and what the next level unlocks. */
    private void renderQuests(GuiGraphics graphics) {
        int level = menu.level();
        HiveLevel.Quest quest = HiveLevels.get(level).quest();
        if (quest == null || !HiveLevels.hasNext(level)) {
            graphics.drawString(font, Component.translatable("screen.projecthivemind.quest.max_level"), QUEST_X, QUEST_Y, 0xA0A0A0, false);
            return;
        }
        HiveLevel current = HiveLevels.get(level);
        HiveLevel next = HiveLevels.get(level + 1);
        int y = QUEST_Y;
        graphics.drawString(font, Component.translatable("screen.projecthivemind.quest.title", next.level()), QUEST_X, y, 0xFFDD55, false);
        y += 14;
        // Only the parts this level's quest actually asks for.
        if (quest.logs() > 0) {
            y = questLine(graphics, y, Component.translatable("screen.projecthivemind.quest.logs", quest.logs()), menu.questLogs(), quest.logs(), 1, "");
        }
        if (quest.chunks() > 0) {
            y = questLine(graphics, y, Component.translatable("screen.projecthivemind.quest.chunks", quest.chunks()), menu.questChunks(), quest.chunks(), 1, "");
        }
        if (quest.kills() > 0) {
            y = questLine(graphics, y, Component.translatable("screen.projecthivemind.quest.kills", quest.kills()), menu.questKills(), quest.kills(), 1, "");
        }
        if (quest.survivalTicks() > 0) {
            // Shown in minutes of play: 24000 ticks is a whole day and night, 20 minutes.
            y = questLine(graphics, y, Component.translatable("screen.projecthivemind.quest.survive"), menu.questSeconds(), quest.survivalTicks() / 20, 60, " min");
        }
        if (quest.reachY() != null) {
            int lowest = menu.questLowestY();
            boolean reached = lowest <= quest.reachY();
            y = questLineText(graphics, y, Component.translatable("screen.projecthivemind.quest.depth", quest.reachY()), reached,
                    (lowest > 30000 ? "-" : String.valueOf(lowest)) + " / " + quest.reachY());
        }
        if (quest.coal() > 0) {
            y = questLine(graphics, y, Component.translatable("screen.projecthivemind.quest.coal", quest.coal()), menu.questCoal(), quest.coal(), 1, "");
        }
        if (quest.ironIngots() > 0) {
            y = questLine(graphics, y, Component.translatable("screen.projecthivemind.quest.iron", quest.ironIngots()), menu.questIron(), quest.ironIngots(), 1, "");
        }
        if (quest.nether()) {
            y = questLineText(graphics, y, Component.translatable("screen.projecthivemind.quest.nether"), menu.questNether(), menu.questNether() ? "1 / 1" : "0 / 1");
        }
        if (quest.dragon()) {
            y = questLineText(graphics, y, Component.translatable("screen.projecthivemind.quest.dragon"), menu.questDragon(), menu.questDragon() ? "1 / 1" : "0 / 1");
        }
        if (quest.blazeRods() > 0) {
            y = questLine(graphics, y, Component.translatable("screen.projecthivemind.quest.blaze", quest.blazeRods()), menu.questBlaze(), quest.blazeRods(), 1, "");
        }
        if (quest.evolve() != null) {
            boolean evolved = quest.evolve().doneIn(menu.evolveMask());
            y = questLineText(graphics, y, Component.translatable("screen.projecthivemind.quest.evolve", new ItemStack(quest.evolve().item()).getHoverName()), evolved, evolved ? "1 / 1" : "0 / 1");
        }

        y += 8;
        graphics.drawString(font, Component.translatable("screen.projecthivemind.quest.unlocks", next.level()), QUEST_X, y, 0xFFDD55, false);
        y += 14;
        // Only what actually changes at the next level.
        for (UnitKind kind : new UnitKind[] {UnitKind.SOLDIER, UnitKind.WORKER, UnitKind.SCOUT, UnitKind.COLLECTOR, UnitKind.FEEDER}) {
            if (next.cap(kind) != current.cap(kind)) {
                y = unlockLine(graphics, y, Component.translatable("screen.projecthivemind.quest.unlock_cap",
                        Component.translatable("command.projecthivemind." + kind.name().toLowerCase(Locale.ROOT) + "s"), next.cap(kind)));
            }
        }
        if (next.maxHealth() != current.maxHealth()) {
            y = unlockLine(graphics, y, Component.translatable("screen.projecthivemind.quest.unlock_health", hearts((int) next.maxHealth())));
        }
        if (next.storageSlots() != current.storageSlots()) {
            String key = next.storageSlots() > StorageScroll.MAX_VISIBLE ? "screen.projecthivemind.quest.unlock_storage_scroll" : "screen.projecthivemind.quest.unlock_storage";
            y = unlockLine(graphics, y, Component.translatable(key, next.storageSlots()));
        }
        if (next.infectionRadius() != current.infectionRadius()) {
            int size = next.infectionRadius() * 2 + 1;
            unlockLine(graphics, y, Component.translatable("screen.projecthivemind.quest.unlock_area", size, size));
        }
    }

    /** A goal of the quest whose progress is a text, not a count: the lowest height reached. */
    private int questLineText(GuiGraphics graphics, int y, Component text, boolean done, String progress) {
        graphics.drawString(font, done ? "✔" : "•", QUEST_X, y, done ? DONE : TODO, false);
        graphics.drawString(font, text, QUEST_X + 12, y, done ? DONE : TODO, false);
        graphics.drawString(font, progress, imageWidth - 12 - font.width(progress), y, done ? DONE : TODO, false);
        return y + 12;
    }

    /** One goal of the quest: a tick or a dot, what it asks, and how far along it is. Returns the next line's y. */
    private int questLine(GuiGraphics graphics, int y, Component text, int have, int need, int unitDivisor, String unitSuffix) {
        boolean done = have >= need;
        graphics.drawString(font, done ? "✔" : "•", QUEST_X, y, done ? DONE : TODO, false);
        graphics.drawString(font, text, QUEST_X + 12, y, done ? DONE : TODO, false);
        String progress = Math.min(have, need) / unitDivisor + " / " + need / unitDivisor + unitSuffix;
        graphics.drawString(font, progress, imageWidth - 12 - font.width(progress), y, done ? DONE : TODO, false);
        return y + 12;
    }

    private int unlockLine(GuiGraphics graphics, int y, Component text) {
        graphics.drawString(font, "•", QUEST_X, y, 0xA0A0A0, false);
        graphics.drawString(font, text, QUEST_X + 12, y, 0xE0E0E0, false);
        return y + 12;
    }

    /** Where the row of unit counts sits: under the tool row, which moves down as the storage grows. */
    private int countsY() {
        return HiveMenu.toolsY(menu.storageRows()) + 32;
    }

    private void renderHiveLabels(GuiGraphics graphics) {
        for (int column = 0; column < KINDS_IN_COUNTS.length; column++) {
            drawUnitCount(graphics, column, KINDS_IN_COUNTS[column]);
        }

        graphics.drawString(font, Component.translatable("screen.projecthivemind.hive.scout_hand"), HiveMenu.STORAGE_X + 22,
                HiveMenu.scoutHandY(menu.storageRows()) + 4, 0xA0A0A0, false);
        drawStationTitles(graphics);
        graphics.drawString(font, Component.translatable("screen.projecthivemind.hive.tools"),
                HiveMenu.TOOLS_X + com.projecthivemind.HiveEquipment.TOOL_SLOTS * 18 + 6, HiveMenu.toolsY(menu.storageRows()) + 5, 0xA0A0A0, false);
    }

    /** The name of each workstation in view, over its slots, and what the anvil's result costs. (Drawn in the panel's own coordinates.) */
    private void drawStationTitles(GuiGraphics graphics) {
        if (tab != Tab.HIVE) {
            return;
        }
        for (Station station : Station.values()) {
            if (!stationInView(station)) {
                continue;
            }
            String key = switch (station) {
                case CRAFT -> menu.hasCrafting() ? "screen.projecthivemind.hive.crafting" : "screen.projecthivemind.hive.crafting_small";
                case FURNACE -> "screen.projecthivemind.hive.furnace";
                case BREWING -> "screen.projecthivemind.hive.brewing";
                case ENCHANT -> "screen.projecthivemind.hive.enchanting";
                case JUKEBOX -> "screen.projecthivemind.hive.jukebox";
                case CARTOGRAPHY -> "screen.projecthivemind.hive.cartography";
                case ANVIL -> "screen.projecthivemind.hive.anvil";
                case SMITHING -> "screen.projecthivemind.hive.smithing";
                case TRASH -> "screen.projecthivemind.hive.trash";
            };
            graphics.drawString(font, Component.translatable(key), HiveMenu.GRID_X, stationTitleY(station), 0xA0A0A0, false);
        }
        if (enchantVisible() && enchantShown.isEmpty()) {
            // Nothing is available yet (or nothing matches the search): say how to get something.
            graphics.drawWordWrap(font, Component.translatable(enchantSearch.getValue().isBlank() ? "screen.projecthivemind.enchant.none" : "screen.projecthivemind.enchant.no_match"),
                    HiveMenu.ENCHANT_ITEM_X + 26, HiveMenu.ENCHANT_ITEM_Y + 2, 78, 0x909090);
        }
        if (stationInView(Station.ANVIL) && menu.anvilCost() > 0) {
            // What the result costs, in the hivemind's own levels: green when it has them, red when it has not.
            boolean affordable = minecraft.player != null && (minecraft.player.experienceLevel >= menu.anvilCost() || minecraft.player.getAbilities().instabuild);
            graphics.drawString(font, Component.translatable("container.repair.cost", menu.anvilCost()), HiveMenu.FURNACE_INPUT_X,
                    HiveMenu.FURNACE_FUEL_Y + 26 + stationDy(Station.ANVIL), affordable ? 0x80FF20 : 0xFF6060, false);
        }
    }

    /**
     * "1/1" beside the unit's icon: units out now, out of the most the hive allows (orange at the limit). What the hive's
     * next 10-second interval will do for them is in the icon's popup. The icon itself is drawn in {@link #renderUnitIcons}.
     */
    private void drawUnitCount(GuiGraphics graphics, int column, UnitKind kind) {
        int x = HiveMenu.STORAGE_X + column * COUNTS_SPACING;
        boolean atLimit = menu.unitCount(kind) >= menu.unitCap(kind);
        graphics.drawString(font, menu.unitCount(kind) + "/" + menu.unitCap(kind), x + COUNT_ICON + 4, countsY() + 3,
                atLimit ? 0xFFAA00 : 0xFFFFFF, false);
    }

    /** The size of a unit's icon in the row of counts. */
    private static final int COUNT_ICON = 18;

    /**
     * The icons of the row of unit counts, on the Hive tab: each kind's head in a small box. Hovering over one names the kind of unit in text.
     * Drawn after the rest of the screen, so it is in the screen's own coordinates.
     */
    private void renderUnitIcons(GuiGraphics graphics, int mouseX, int mouseY) {
        for (int column = 0; column < KINDS_IN_COUNTS.length; column++) {
            UnitKind kind = KINDS_IN_COUNTS[column];
            int x = leftPos + HiveMenu.STORAGE_X + column * COUNTS_SPACING;
            int y = topPos + countsY();
            graphics.fill(x, y, x + COUNT_ICON, y + COUNT_ICON, 0x66000000);
            HeadIcons.draw(graphics, x + 1, y + 1, x + COUNT_ICON - 1, y + COUNT_ICON - 1, HeadIcons.standIn(kind), kind);
            if (mouseX >= x && mouseX < x + COUNT_ICON && mouseY >= y && mouseY < y + COUNT_ICON) {
                // The kind in text, and under it what the hive's next 10-second interval will do for them, with the countdown.
                boolean spawning = menu.unitStatus(kind) == HiveMenu.STATUS_SPAWNING;
                Component status = spawning ? Component.translatable("screen.projecthivemind.hive.status.spawning", menu.secondsUntilSpawn())
                        : Component.translatable("screen.projecthivemind.hive.status.idle");
                graphics.renderComponentTooltip(font, List.of(Component.translatable("command.projecthivemind." + kind.name().toLowerCase(Locale.ROOT) + "s"),
                        status.copy().withStyle(spawning ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.GRAY)), mouseX, mouseY);
            }
        }
    }

    /** The order of the row of counts: the same as the command bar used to have, then the units you do not command. */
    private static final UnitKind[] KINDS_IN_COUNTS = {UnitKind.SCOUT, UnitKind.SOLDIER, UnitKind.WORKER, UnitKind.COLLECTOR, UnitKind.FEEDER};

    /** Health points as hearts: 2 points per heart, dropping a trailing ".0". */
    private static String hearts(int healthPoints) {
        float hearts = healthPoints / 2.0F;
        return hearts == Math.floor(hearts) ? String.valueOf((int) hearts) : String.format(Locale.ROOT, "%.1f", hearts);
    }
}
