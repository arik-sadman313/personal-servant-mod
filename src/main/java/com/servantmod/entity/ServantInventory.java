package com.servantmod.entity;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

/**
 * 27-slot backpack inventory carried by a Servant, with helpers for counting,
 * inserting, extracting, and persistence.
 */
public class ServantInventory extends SimpleContainer {
    public static final int SIZE = 27;
    private final ServantEntity owner;

    public ServantInventory(ServantEntity owner) {
        super(SIZE);
        this.owner = owner;
    }

    @Override
    public void setChanged() {
        super.setChanged();
        if (owner != null && !owner.level().isClientSide()) {
            owner.onInventoryModified();
        }
    }

    public int countItem(Item item) {
        int total = 0;
        for (int i = 0; i < getContainerSize(); i++) {
            ItemStack stack = getItem(i);
            if (!stack.isEmpty() && stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    public int countMatching(Predicate<ItemStack> predicate) {
        int total = 0;
        for (int i = 0; i < getContainerSize(); i++) {
            ItemStack stack = getItem(i);
            if (!stack.isEmpty() && predicate.test(stack)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    public boolean consumeItem(Item item, int count) {
        if (count <= 0) return true;
        if (countItem(item) < count) return false;
        int remaining = count;
        for (int i = 0; i < getContainerSize() && remaining > 0; i++) {
            ItemStack stack = getItem(i);
            if (!stack.isEmpty() && stack.is(item)) {
                int take = Math.min(remaining, stack.getCount());
                stack.shrink(take);
                remaining -= take;
                if (stack.isEmpty()) {
                    setItem(i, ItemStack.EMPTY);
                }
            }
        }
        setChanged();
        return true;
    }

    public int consumeMatching(Predicate<ItemStack> predicate, int count) {
        int removed = 0;
        for (int i = 0; i < getContainerSize() && removed < count; i++) {
            ItemStack stack = getItem(i);
            if (!stack.isEmpty() && predicate.test(stack)) {
                int take = Math.min(count - removed, stack.getCount());
                stack.shrink(take);
                removed += take;
                if (stack.isEmpty()) {
                    setItem(i, ItemStack.EMPTY);
                }
            }
        }
        if (removed > 0) setChanged();
        return removed;
    }

    /**
     * Inserts as much of {@code stack} as fits, mutating {@code stack} to reflect the remainder.
     */
    public ItemStack insertStack(ItemStack stack) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack remainder = addItem(stack.copy());
        stack.setCount(remainder.getCount());
        return remainder;
    }

    public boolean hasSpaceFor(ItemStack stack) {
        if (stack.isEmpty()) return true;
        int remaining = stack.getCount();
        for (int i = 0; i < getContainerSize(); i++) {
            ItemStack slot = getItem(i);
            if (slot.isEmpty()) return true;
            if (ItemStack.isSameItemSameComponents(slot, stack)) {
                remaining -= Math.max(0, slot.getMaxStackSize() - slot.getCount());
                if (remaining <= 0) return true;
            }
        }
        return false;
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        NonNullList<ItemStack> list = NonNullList.withSize(SIZE, ItemStack.EMPTY);
        for (int i = 0; i < SIZE; i++) {
            list.set(i, getItem(i));
        }
        ContainerHelper.saveAllItems(tag, list, registries);
        return tag;
    }

    public void load(CompoundTag tag, HolderLookup.Provider registries) {
        NonNullList<ItemStack> list = NonNullList.withSize(SIZE, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(tag, list, registries);
        for (int i = 0; i < SIZE; i++) {
            setItem(i, list.get(i));
        }
    }
}
