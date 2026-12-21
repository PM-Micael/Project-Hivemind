package com.projecthivemind.network;

import com.projecthivemind.HiveActions;
import com.projecthivemind.HivePortals;
import com.projecthivemind.HivemindManager;
import com.projecthivemind.ScoutItems;
import com.projecthivemind.menu.HiveMenu;
import com.projecthivemind.menu.ScoutTradeMenu;
import com.projecthivemind.menu.ScrollableStorage;
import com.projecthivemind.menu.SpectatorClickable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Handlers that run on the server. Every request is re-validated by {@link HivemindManager}; never trust the client. */
public final class ServerPayloads {
    private ServerPayloads() {
    }

    public static void onControlRequest(ControlRequestPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.ScoutControl.request(player, payload.scoutId());
        }
    }

    public static void onControlInput(ControlInputPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.ScoutControl.input(player, payload);
        }
    }

    public static void onControlSelect(ControlSelectPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.ScoutControl.select(player, payload.slot());
        }
    }

    public static void onChooseMode(ChooseModePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.choose(player, payload.hivemind());
        }
    }

    /** Spectators cannot use vanilla container clicks, so the hive menu's clicks arrive here and are applied if safe. */
    public static void onHiveMenuClick(HiveMenuClickPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)
                || !(player.containerMenu instanceof SpectatorClickable)
                || player.containerMenu.containerId != payload.containerId()
                || !player.containerMenu.stillValid(player)) {
            return;
        }
        AbstractContainerMenu menu = player.containerMenu;
        // Allowed: pick up / place, shift-click, drag-spread, double-click collect. Everything else is refused:
        // number-key swaps would trade with the hidden hotbar, and throws would drop items from the camera.
        ClickType type = payload.clickType();
        boolean allowed = type == ClickType.PICKUP || type == ClickType.QUICK_MOVE
                || type == ClickType.QUICK_CRAFT || type == ClickType.PICKUP_ALL;
        // Slot -999 is "outside the window": it ends a drag-spread, but must never drop the cursor item into the world.
        boolean outside = payload.slot() == OUTSIDE_SLOT;
        if (!allowed || (outside && type != ClickType.QUICK_CRAFT) || (!outside && !menu.isValidSlotIndex(payload.slot()))) {
            menu.sendAllDataToRemote();
            return;
        }
        menu.clicked(payload.slot(), payload.button(), type, player);
        // The hive keeps its storage in order: do it now, in the same moment as the click, not at the Heart's next sort.
        if (menu instanceof com.projecthivemind.menu.HiveMenu hive) {
            hive.sortStorageNow();
        }
        menu.broadcastChanges();
    }

    private static final int OUTSIDE_SLOT = -999;

    /** The hive menu changed tab: remember which slots are on show. Only the known groups are kept. */
    public static void onSetMenuView(SetMenuViewPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.visibleGroups = payload.groups() & (HiveMenu.GROUP_STORAGE | HiveMenu.GROUP_CRAFT | HiveMenu.GROUP_FURNACE | HiveMenu.GROUP_BREWING | HiveMenu.GROUP_GEAR | HiveMenu.GROUP_ENCHANT | HiveMenu.GROUP_JUKEBOX | HiveMenu.GROUP_CARTOGRAPHY | HiveMenu.GROUP_ANVIL | HiveMenu.GROUP_SMITHING | HiveMenu.GROUP_TRASH | HiveMenu.GROUP_COMPACT | HiveMenu.GROUP_FLUIDS);
            menu.setCompact((payload.groups() & HiveMenu.GROUP_COMPACT) != 0);
            menu.setFluidLayout((payload.groups() & HiveMenu.GROUP_FLUIDS) != 0);
        }
    }

    /** The player typed in the storage search box of the open menu. */
    public static void onStorageSearch(com.projecthivemind.network.SetStorageSearchPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player
                && player.containerMenu instanceof ScrollableStorage menu
                && player.containerMenu.containerId == payload.containerId()) {
            menu.storageScroll().setSearch(payload.text());
            player.containerMenu.broadcastChanges();
        }
    }

    /** The player pressed the button under the trash slot: what is in it is deleted. */
    public static void onClearTrash(ClearTrashPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.clearTrash();
            menu.broadcastChanges();
        }
    }

    /** The player typed in the search box on the scouts' page. */
    public static void onScoutSearch(SetScoutSearchPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.scoutScroll().setSearch(payload.text());
            menu.broadcastChanges();
        }
    }

    /** The mouse wheel moved the window onto the storage on the scouts' page. */
    public static void onScrollScoutStorage(ScrollScoutStoragePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.scoutScroll().scrollTo(payload.row());
            menu.broadcastChanges();
        }
    }

    /** The mouse wheel moved the hive storage window in the open menu. */
    public static void onScrollStorage(ScrollStoragePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player
                && player.containerMenu instanceof ScrollableStorage menu
                && player.containerMenu.containerId == payload.containerId()) {
            menu.storageScroll().scrollTo(payload.row());
            player.containerMenu.broadcastChanges();
        }
    }

    /** The player pressed a trade in the scout's trade screen. */
    public static void onTrade(TradePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player
                && player.containerMenu instanceof ScoutTradeMenu menu
                && menu.containerId == payload.containerId()
                && menu.stillValid(player)) {
            menu.trade(payload.offerIndex(), player);
            menu.broadcastChanges();
        }
    }
    public static void onPlacePortal(PlacePortalPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.placePortal(player, payload);
        }
    }

    public static void onDehydratorOrder(com.projecthivemind.network.DehydratorOrderPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.dehydratorOrder(player, payload);
        }
    }

    public static void onGoToPortal(com.projecthivemind.network.GoToPortalPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HivePortals.goTo(player, payload.index());
        }
    }

    public static void onGoToConstruction(com.projecthivemind.network.GoToConstructionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HiveConstructions.goTo(player, payload.dimension(), payload.pos());
        }
    }

    public static void onDeletePortal(DeletePortalPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HivePortals.delete(player, payload.index());
        }
    }

    public static void onBuildGenerator(BuildGeneratorPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.buildGenerator(player, payload);
        }
    }

    public static void onBuildNetherPortal(BuildNetherPortalPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.buildNetherPortal(player, payload);
        }
    }

    public static void onBuildTunnel(BuildTunnelPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.buildTunnel(player, payload);
        }
    }

    public static void onTogglePortalResummon(TogglePortalResummonPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HivePortals.toggleResummon(player, payload.index());
        }
    }


    public static void onSummonUnits(SummonUnitsPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HivePortals.summon(player, payload.target(), payload.unitIds());
        }
    }


    public static void onScoutUse(ScoutUsePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.scoutUse(player, payload);
        }
    }
    public static void onPlaceTorch(com.projecthivemind.network.PlaceTorchPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.placeTorch(player, payload);
        }
    }


    public static void onSignText(SignTextPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            ScoutItems.writeSign(player, payload.pos(), payload.lines());
        }
    }

    public static void onPlaceConstructionSite(com.projecthivemind.network.PlaceConstructionSitePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.placeConstructionSite(player, payload);
        }
    }

    public static void onFocusUnit(FocusUnitPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.focusUnit(player, payload.unitId());
        }
    }

    public static void onDropItem(DropItemPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.scoutDrop(player, payload);
        }
    }

    public static void onSetWorkerCompost(com.projecthivemind.network.SetWorkerCompostPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setWorkerCompost(player, payload.unitId(), payload.item());
        }
    }

    public static void onSetWorkerFill(SetWorkerFillPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setWorkerFill(player, payload.unitId(), payload.item());
        }
    }

    public static void onSetCollectorTask(SetCollectorTaskPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setCollectorTask(player, payload.unitId(), payload.op(), payload.seed(), payload.pos());
        }
    }

    public static void onSetUnitBehavior(SetUnitBehaviorPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setUnitBehavior(player, payload.unitId(), payload.flags(), payload.radii());
        }
    }
    public static void onKillAllUnits(com.projecthivemind.network.KillAllUnitsPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.killAllUnits(player);
        }
    }

    public static void onKillUnit(KillUnitPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.killUnit(player, payload.unitId());
        }
    }


    public static void onCancelJob(CancelJobPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.cancelUnitJob(player, payload.unitId());
        }
    }

    public static void onSetJobResume(SetJobResumePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setJobResume(player, payload.unitId(), payload.resume());
        }
    }

    public static void onViewUnit(ViewUnitPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.viewUnit(payload.unitId(), payload.seq());
        }
    }

    public static void onBuildTower(BuildTowerPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.buildTower(player, payload);
        }
    }

    public static void onDigStaircase(DigStaircasePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.digStaircase(player, payload);
        }
    }

    public static void onSelection(SelectionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && payload.unitIds().size() <= BlockActionPayload.MAX_UNITS) {
            HivemindManager.setSelection(player, payload.unitIds());
        }
    }





    public static void onMobAction(MobActionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.handleMob(player, payload);
        }
    }

    public static void onBlockAction(BlockActionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.handle(player, payload);
        }
    }

    public static void onToggleInventoryMode(ToggleInventoryModePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.toggleInventoryMode(player);
        }
    }

    public static void onReturnToHeart(ReturnToHeartPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.returnToHeart(player);
        }
    }

    public static void onLocateStronghold(LocateStrongholdPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HiveLocationActions.locateStronghold(player);
        }
    }

    public static void onDeleteLocation(DeleteLocationPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HiveLocationActions.delete(player, payload.index());
        }
    }

    public static void onTravelToLocation(TravelToLocationPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            com.projecthivemind.HiveLocationActions.sendScout(player, payload.index(), payload.scoutId());
        }
    }

    public static void onReinforce(ReinforcePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivePortals.reinforce(player);
        }
    }

    public static void onDrainFluids(com.projecthivemind.network.DrainFluidsPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.drainFluids();
            menu.broadcastChanges();
        }
    }

    public static void onSetHeartSettings(com.projecthivemind.network.SetHeartSettingsPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.setHeartEating(payload.honeyBelow(), payload.slotBelow(), payload.honeyFirst(), payload.perfect());
        }
    }

    public static void onSetFurnaceLava(com.projecthivemind.network.SetFurnaceLavaPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.setFurnaceUseLava(payload.on());
        }
    }

    public static void onPullFluids(com.projecthivemind.network.PullFluidsPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.pullFluids();
            menu.broadcastChanges();
        }
    }

    public static void onSetFurnaceFuel(com.projecthivemind.network.SetFurnaceFuelPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.setFurnaceAutoFuel(payload.item());
        }
    }

    public static void onScrollFluids(com.projecthivemind.network.ScrollFluidsPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.setFluidScroll(payload.column());
            menu.broadcastChanges();
        }
    }

    public static void onReturnToBase(ReturnToBasePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.returnToBase(player, payload.unitId());
        }
    }

    public static void onSetUnitTeam(SetUnitTeamPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setUnitTeam(player, payload.unitId(), payload.team());
        }
    }

    public static void onAssignConstruction(AssignConstructionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.assignConstruction(player, payload);
        }
    }

    public static void onUpdateConstruction(UpdateConstructionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.updateConstruction(player, payload);
        }
    }

    public static void onFinishConstruction(FinishConstructionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.finishConstruction(player, payload);
        }
    }

    public static void onApplyEnchant(com.projecthivemind.network.ApplyEnchantPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof com.projecthivemind.menu.HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.applyEnchant(payload.enchantment());
        }
    }

    public static void onConsumeEnchant(com.projecthivemind.network.ConsumeEnchantPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof com.projecthivemind.menu.HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.consumeEnchantBook(payload.enchantment());
        }
    }

    public static void onSetRedstone(com.projecthivemind.network.SetRedstonePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof com.projecthivemind.menu.HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.setRedstone(payload.flags(), payload.percent());
        }
    }

    public static void onPlaceRecipe(com.projecthivemind.network.PlaceRecipePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof com.projecthivemind.menu.HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.placeRecipe(payload.recipe());
        }
    }

    public static void onConsumeEvolve(ConsumeEvolvePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof com.projecthivemind.menu.HiveMenu menu
                && menu.containerId == payload.containerId()) {
            menu.consumeEvolveTask(payload.task());
        }
    }

    public static void onFocusTeam(FocusTeamPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.focusTeam(player, payload.team());
        }
    }

    public static void onSetTeamRadius(com.projecthivemind.network.SetTeamRadiusPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setTeamRadius(player, payload.team(), payload.radius(), payload.attack());
        }
    }

    public static void onBuildWall(com.projecthivemind.network.BuildWallPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.setWorkerWall(player, payload.unitId(), payload.item());
        }
    }

    public static void onBuildBridge(com.projecthivemind.network.BuildBridgePayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HiveActions.buildBridge(player, payload);
        }
    }

    public static void onOpenHiveMenu(OpenHiveMenuPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) {
            HivemindManager.openMenu(player);
        }
    }
}
