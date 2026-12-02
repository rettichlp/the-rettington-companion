package de.rettichlp.therettingtoncompanion.services;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Unmodifiable;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.LOGGER;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.configuration;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.player;
import static java.lang.String.CASE_INSENSITIVE_ORDER;
import static java.util.Comparator.comparing;
import static java.util.Comparator.reverseOrder;
import static net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI;
import static net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS;
import static net.minecraft.core.registries.BuiltInRegistries.ITEM;
import static net.minecraft.network.chat.Component.translatable;
import static net.minecraft.sounds.SoundEvents.ARMOR_EQUIP_GENERIC;
import static net.minecraft.world.inventory.ContainerInput.PICKUP;
import static net.minecraft.world.inventory.ContainerInput.SWAP;
import static net.minecraft.world.item.ItemStack.isSameItemSameComponents;

public class InventoryService {

    private static final Comparator<ItemStack> STACK_COMPARATOR = comparing((ItemStack itemStack) -> itemStack.getItemName().getString(), CASE_INSENSITIVE_ORDER)
            .thenComparing(itemStack -> ITEM.getKey(itemStack.getItem()))
            .thenComparing(ItemStack::getCount, reverseOrder())
            .thenComparing(itemStack -> itemStack.getHoverName().getString());

    private int hotbarSlotIndex;
    private ItemStack itemStack;

    public void checkRestock() {
        int currentHotbarSlotIndex = player().getInventory().getSelectedSlot();
        ItemStack currentItemStack = player().getMainHandItem().copy();

        if (this.itemStack == null || this.hotbarSlotIndex != currentHotbarSlotIndex) {
            this.hotbarSlotIndex = currentHotbarSlotIndex;
            this.itemStack = currentItemStack;
            return;
        }

        if (!this.itemStack.isEmpty() && currentItemStack.isEmpty()) {
            if (restock(this.itemStack)) {
                Minecraft.getInstance().getSoundManager().play(forUI(ARMOR_EQUIP_GENERIC.value(), 1f, 2f));
                Component message = translatable("trc.message.auto_restock.restock_succeeded", this.itemStack.getHoverName());
                player().sendOverlayMessage(message);
            }
        }

        this.itemStack = currentItemStack;
    }

    public boolean restock(@NonNull ItemStack previousItemStack) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.gui.screen() != null || !configuration.inventory().isAutoRestock()) {
            LOGGER.debug("Auto restock is disabled or a screen is open");
            return false;
        }

        MultiPlayerGameMode gameMode = minecraft.gameMode;

        List<Integer> matchingSlotIds = getMatchingSlotIds(previousItemStack);
        if (gameMode == null || matchingSlotIds.isEmpty()) {
            LOGGER.debug("No matching item stacks found");
            return false;
        }

        int mostMatchingSlotIndex = matchingSlotIds.getFirst();

        // adjust slot ids for hotbar
        if (mostMatchingSlotIndex < 9) {
            mostMatchingSlotIndex += 36;
        }

        gameMode.handleContainerInput(player().containerMenu.containerId, mostMatchingSlotIndex, this.hotbarSlotIndex, SWAP, player());

        return true;
    }

    public List<Integer> getMatchingSlotIds(ItemStack itemStack) {
        List<Integer> matchingSlotIds = new ArrayList<>();
        Inventory inventory = player().getInventory();

        for (int i = 0; i < inventory.getNonEquipmentItems().size(); i++) {
            ItemStack is = inventory.getNonEquipmentItems().get(i);

            // skip current selected slot
            if (i == inventory.getSelectedSlot()) {
                continue;
            }

            // check for same type
            if (!is.is(itemStack.getItem())) {
                continue;
            }

            // if item damageable check for more than 10 durability
            if (is.isDamageableItem() && is.getMaxDamage() - is.getDamageValue() <= 10) {
                continue;
            }

            // check for same name
            if (!is.getHoverName().equals(itemStack.getHoverName())) {
                continue;
            }

            matchingSlotIds.add(i);
        }

        return matchingSlotIds;
    }

    /**
     * Sorts the container the given slot belongs to. If no slot is hovered, the first supported non-player container is sorted, or the
     * main inventory if there is none. Sorting is done with ordinary pickup clicks, so it works in single- and multiplayer.
     *
     * @return {@code true} if a container was sorted, {@code false} if nothing could be sorted
     */
    public boolean sortContainer(@NonNull AbstractContainerMenu menu, @Nullable Slot hoveredSlot) {
        MultiPlayerGameMode gameMode = Minecraft.getInstance().gameMode;
        if (gameMode == null || !menu.getCarried().isEmpty()) {
            return false;
        }

        List<Slot> slots;
        if (hoveredSlot == null) {
            slots = getSortableSlots(menu, false);
            if (slots.isEmpty()) {
                slots = getSortableSlots(menu, true);
            }
        } else if (isSortableSlot(menu, hoveredSlot)) {
            slots = getSortableSlots(menu, isOwnInventory(hoveredSlot));
        } else {
            return false;
        }

        if (slots.size() < 2) {
            return false;
        }

        // merge partial stacks of the same item
        for (int i = 0; i < slots.size(); i++) {
            Slot target = slots.get(i);
            for (int j = i + 1; j < slots.size(); j++) {
                Slot source = slots.get(j);
                if (isMergeable(target.getItem(), source.getItem())) {
                    swapOrMerge(gameMode, menu, source, target);
                }
            }
        }

        List<ItemStack> sortedStacks = slots.stream()
                .map(slot -> slot.getItem().copy())
                .filter(itemStack -> !itemStack.isEmpty())
                .sorted(STACK_COMPARATOR)
                .toList();

        // selection sort: bring the matching stack to each position
        for (int i = 0; i < sortedStacks.size(); i++) {
            Slot target = slots.get(i);
            ItemStack sortedStack = sortedStacks.get(i);
            if (ItemStack.matches(target.getItem(), sortedStack)) {
                continue;
            }

            for (int j = i + 1; j < slots.size(); j++) {
                Slot source = slots.get(j);
                if (ItemStack.matches(source.getItem(), sortedStack)) {
                    swapOrMerge(gameMode, menu, source, target);
                    break;
                }
            }
        }

        return true;
    }

    // picks up the source stack, clicks the target (swap or merge) and puts the remainder back into the source slot
    private void swapOrMerge(@NonNull MultiPlayerGameMode gameMode,
                             @NonNull AbstractContainerMenu menu,
                             @NonNull Slot source,
                             @NonNull Slot target) {
        gameMode.handleContainerInput(menu.containerId, source.index, 0, PICKUP, player());

        boolean involvesBundle = target.hasItem() && (menu.getCarried().has(BUNDLE_CONTENTS) || target.getItem().has(BUNDLE_CONTENTS));
        // a left click would insert into a bundle instead of swapping, a right click between two occupied stacks always swaps
        gameMode.handleContainerInput(menu.containerId, target.index, involvesBundle ? 1 : 0, PICKUP, player());

        if (!menu.getCarried().isEmpty()) {
            gameMode.handleContainerInput(menu.containerId, source.index, 0, PICKUP, player());
        }
    }

    private boolean isMergeable(@NonNull ItemStack first, @NonNull ItemStack second) {
        return !first.isEmpty() && !second.isEmpty()
                && first.getCount() < first.getMaxStackSize() && second.getCount() < second.getMaxStackSize()
                && isSameItemSameComponents(first, second);
    }

    private @NonNull @Unmodifiable List<Slot> getSortableSlots(@NonNull AbstractContainerMenu menu, boolean ownInventory) {
        return menu.slots.stream()
                .filter(slot -> isSortableSlot(menu, slot) && isOwnInventory(slot) == ownInventory)
                .toList();
    }

    // only the main inventory of the player and plain storage containers, other menus have slots with restrictions
    private boolean isSortableSlot(@NonNull AbstractContainerMenu menu, @NonNull Slot slot) {
        if (isOwnInventory(slot)) {
            return slot.getContainerSlot() >= 9 && slot.getContainerSlot() < 36;
        }

        return menu instanceof ChestMenu || menu instanceof ShulkerBoxMenu || menu instanceof HopperMenu || menu instanceof DispenserMenu;
    }

    private boolean isOwnInventory(@NonNull Slot slot) {
        return slot.container instanceof Inventory;
    }
}
