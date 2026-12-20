package com.projecthivemind;

import java.util.UUID;

import javax.annotation.Nullable;

import com.projecthivemind.entity.HiveHeart;
import com.projecthivemind.entity.HiveSoldier;
import com.projecthivemind.entity.HiveWorker;

import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the hive can equip its soldiers with. The Heart holds armor (one piece per slot) and nine tool/weapon slots.
 * Each new soldier gets a copy of that gear, linked back to the original so wear on the copy wears the original.
 */
public final class HiveEquipment {
    /** Order of the four armor slots in the hive menu, top to bottom. */
    public static final EquipmentSlot[] ARMOR_SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    public static final int TOOL_SLOTS = 9;

    private HiveEquipment() {
    }

    /** True if this item is worn in the given armor slot. */
    public static boolean isArmorFor(ItemStack stack, EquipmentSlot slot) {
        Equipable equipable = Equipable.get(stack);
        return equipable != null && equipable.getEquipmentSlot() == slot;
    }

    /**
     * The numbers on an item's tooltip start from a bare-handed player: 1 attack damage and 4.0 attack speed. The
     * item's own modifiers are added to those, so a diamond sword shows 7 damage at 1.6 speed.
     */
    private static final double BASE_ATTACK_DAMAGE = 1.0D;
    private static final double BASE_ATTACK_SPEED = 4.0D;

    /** What a main-hand attribute comes to with this item held, applied the way the game applies modifiers. */
    private static double mainHandValue(ItemStack stack, Holder<Attribute> attribute, double base) {
        double[] added = {0.0D};
        double[] multipliedBase = {0.0D};
        double[] multipliedTotal = {1.0D};
        stack.getAttributeModifiers().forEach(EquipmentSlotGroup.MAINHAND, (modified, modifier) -> {
            if (!modified.is(attribute)) {
                return;
            }
            switch (modifier.operation()) {
                case ADD_VALUE -> added[0] += modifier.amount();
                case ADD_MULTIPLIED_BASE -> multipliedBase[0] += modifier.amount();
                case ADD_MULTIPLIED_TOTAL -> multipliedTotal[0] *= 1.0D + modifier.amount();
            }
        });
        double value = base + added[0];
        return (value + value * multipliedBase[0]) * multipliedTotal[0];
    }

    /** True if holding this item changes the attack damage at all, which is what makes something a weapon. */
    public static boolean isWeapon(ItemStack stack) {
        boolean[] weapon = {false};
        stack.getAttributeModifiers().forEach(EquipmentSlotGroup.MAINHAND, (attribute, modifier) -> {
            if (attribute.is(Attributes.ATTACK_DAMAGE)) {
                weapon[0] = true;
            }
        });
        return weapon[0];
    }

    /**
     * Average damage per second with this item: damage per hit times hits per second (the attack speed). Enchantments
     * are not counted; this is the plain tool, as its tooltip describes it.
     */
    public static double averageDps(ItemStack stack) {
        double damage = mainHandValue(stack, Attributes.ATTACK_DAMAGE, BASE_ATTACK_DAMAGE);
        double speed = mainHandValue(stack, Attributes.ATTACK_SPEED, BASE_ATTACK_SPEED);
        return damage * speed;
    }

    /** Attacks per second with this item in hand, as its tooltip shows (4.0 for an empty hand). */
    public static double attackSpeed(ItemStack stack) {
        return mainHandValue(stack, Attributes.ATTACK_SPEED, BASE_ATTACK_SPEED);
    }

    /** A bow is a weapon for a soldier set to fight at range, though holding one changes no attack damage. */
    public static boolean isBow(ItemStack stack) {
        return stack.getItem() instanceof BowItem;
    }

    /** The five slots hold tools and weapons. */
    public static boolean isToolOrWeapon(ItemStack stack) {
        return !stack.isEmpty()
                && (stack.getItem() instanceof DiggerItem || stack.getItem() instanceof ShearsItem || isBow(stack) || isWeapon(stack));
    }

    /** The tool slot of the hive's bow, the first from the left, or -1. */
    public static int bowSlot(HiveHeart heart) {
        for (int i = 0; i < TOOL_SLOTS; i++) {
            if (isBow(heart.getToolGear().getItem(i))) {
                return i;
            }
        }
        return -1;
    }

    @Nullable
    public static UUID link(ItemStack stack) {
        return stack.isEmpty() ? null : stack.get(ModComponents.HIVE_LINK.get());
    }

    /** Copy the piece in a hive slot, first stamping the original so the two stay linked. */
    public static ItemStack linkedCopy(SimpleContainer container, int index) {
        ItemStack original = container.getItem(index);
        if (original.isEmpty()) {
            return ItemStack.EMPTY;
        }
        if (link(original) == null) {
            original.set(ModComponents.HIVE_LINK.get(), UUID.randomUUID());
            container.setChanged();
        }
        // A full copy: same enchantments, name, trim, durability, everything.
        return original.copy();
    }

    /**
     * How fast this tool breaks this block, as a player would get it: the tool's own speed, plus what the Efficiency
     * enchantment adds (level squared plus one) when the tool is any faster than a bare hand on that block.
     */
    public static float miningSpeed(ItemStack tool, BlockState state, RegistryAccess registries) {
        float speed = tool.getDestroySpeed(state);
        if (speed > 1.0F) {
            Holder<Enchantment> efficiency = registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY);
            int level = tool.getEnchantments().getLevel(efficiency);
            if (level > 0) {
                speed += level * level + 1;
            }
        }
        return speed;
    }

    /**
     * The tool slot of the hive's best weapon: only weapons (things that change attack damage) compete, by average damage per
     * second, and on a tie the earlier slot wins. -1 if there is none.
     */
    public static int bestWeaponSlot(HiveHeart heart) {
        int best = -1;
        double bestDps = 0.0D;
        for (int i = 0; i < TOOL_SLOTS; i++) {
            ItemStack candidate = heart.getToolGear().getItem(i);
            if (!isWeapon(candidate)) {
                continue;
            }
            double dps = averageDps(candidate);
            if (dps > bestDps) {
                bestDps = dps;
                best = i;
            }
        }
        return best;
    }

    /**
     * The tool slot the hive uses for this block: the first one from the left that is fitted for it. A block that drops nothing without the
     * right tool (an ore) skips the tools that cannot harvest it, so a better tool is only used when the block needs it. Only tools fitted
     * for the block count (a sword on dirt, an axe on stone, a block or food never do): -1 if the hive has none (the hand stays empty).
     */
    public static int bestToolSlot(HiveHeart heart, RegistryAccess registries, BlockState state) {
        return bestToolSlot(heart, registries, state, null, null);
    }

    /**
     * The same, and when a place is given: for a block no tool is fitted for that drops nothing by hand but something with Silk Touch (glass, an ice
     * block), a tool with Silk Touch is used, so that the hive can take it.
     */
    public static int bestToolSlot(HiveHeart heart, RegistryAccess registries, BlockState state, @Nullable net.minecraft.server.level.ServerLevel level, @Nullable net.minecraft.core.BlockPos pos) {
        boolean needsCorrect = state.requiresCorrectToolForDrops();
        int fallback = -1;
        for (int i = 0; i < TOOL_SLOTS; i++) {
            ItemStack tool = heart.getToolGear().getItem(i);
            if (tool.isEmpty()) {
                continue;
            }
            boolean correct = tool.isCorrectToolForDrops(state);
            if (!correct && tool.getDestroySpeed(state) <= 1.0F) {
                continue;
            }
            if (correct || !needsCorrect) {
                return i;
            }
            // Fitted but cannot harvest it: only if no tool can.
            if (fallback == -1) {
                fallback = i;
            }
        }
        if (fallback == -1 && level != null && pos != null) {
            fallback = silkTouchSlot(heart, registries, state, level, pos);
        }
        return fallback;
    }

    /** The first tool slot holding a Silk Touch tool that makes this block drop something it does not drop by hand, or -1. */
    private static int silkTouchSlot(HiveHeart heart, RegistryAccess registries, BlockState state, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        Holder<Enchantment> silk = registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH);
        if (!state.getFluidState().isEmpty() || !net.minecraft.world.level.block.Block.getDrops(state, level, pos, level.getBlockEntity(pos), null, ItemStack.EMPTY).isEmpty()) {
            return -1;
        }
        for (int i = 0; i < TOOL_SLOTS; i++) {
            ItemStack tool = heart.getToolGear().getItem(i);
            if (!tool.isEmpty() && tool.getEnchantments().getLevel(silk) > 0 && isToolOrWeapon(tool)
                    && !net.minecraft.world.level.block.Block.getDrops(state, level, pos, level.getBlockEntity(pos), null, tool).isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Put a copy of the hive's best tool for this block into a worker's hand. A tool that can harvest the block (so it
     * drops its items) beats one that cannot; among those, the one that breaks it fastest wins, Efficiency included.
     * With no tools in the hive the hand is empty.
     */
    public static void equipBestTool(HiveWorker worker, HiveHeart heart, BlockState state) {
        equipBestTool(worker, heart, state, null);
    }

    /** The same, knowing where the block is, so that a Silk Touch tool can be picked for what only it can take. */
    public static void equipBestTool(HiveWorker worker, HiveHeart heart, BlockState state, @Nullable net.minecraft.core.BlockPos pos) {
        int best = bestToolSlot(heart, worker.level().registryAccess(), state, worker.level() instanceof net.minecraft.server.level.ServerLevel serverLevel ? serverLevel : null, pos);
        // Tell the durability mirror the swap is deliberate, or it would read it as the old tool breaking.
        worker.resetGearMirror();
        worker.setItemSlot(EquipmentSlot.MAINHAND, best >= 0 ? linkedCopy(heart.getToolGear(), best) : ItemStack.EMPTY);
    }

    /**
     * Equip a newly spawned soldier from the hive's slots: a copy of each armor piece, and a copy of the tool or weapon
     * with the best average damage per second ({@link #averageDps}) in its main hand (or the hive's bow, for a soldier set to fight at range). The soldier never drops any of it.
     */
    public static void equipSoldier(HiveSoldier soldier, HiveHeart heart) {
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            ItemStack copy = linkedCopy(heart.getArmorGear(), i);
            if (!copy.isEmpty()) {
                soldier.setItemSlot(ARMOR_SLOTS[i], copy);
            }
        }

        // A soldier set to fight at range wields the hive's bow if there is one; otherwise, and always for the rest, the best melee weapon.
        int best = soldier.behavior().ranged() ? bowSlot(heart) : -1;
        if (best < 0) {
            best = bestWeaponSlot(heart);
        }
        if (best >= 0) {
            soldier.setItemSlot(EquipmentSlot.MAINHAND, linkedCopy(heart.getToolGear(), best));
        }

        for (EquipmentSlot slot : EquipmentSlot.values()) {
            soldier.setDropChance(slot, 0.0F);
        }
    }
}
