package com.servantmod.task;

import com.servantmod.entity.ServantInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/**
 * Uniform chest / container / NeoForge IItemHandler capability helpers so Servants can
 * inspect, withdraw, and deposit items into vanilla chests, barrels, hoppers, and modded storage.
 */
public final class ServantStorageHelper {
    private ServantStorageHelper() {}

    public static boolean isStorageBlock(ServerLevel level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container) return true;
        return getHandler(level, pos) != null;
    }

    public static @Nullable BlockPos findNearestStorage(ServerLevel level, BlockPos center, int radius) {
        return findStorageMatching(level, center, radius, stack -> true, pos -> true, false);
    }

    public static @Nullable BlockPos findStorageMatching(
            ServerLevel level,
            BlockPos center,
            int radius,
            Predicate<ItemStack> itemFilter,
            Predicate<BlockPos> posFilter,
            boolean requireItemMatch
    ) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        int minCx = (center.getX() - radius) >> 4;
        int maxCx = (center.getX() + radius) >> 4;
        int minCz = (center.getZ() - radius) >> 4;
        int maxCz = (center.getZ() + radius) >> 4;
        double maxDistSq = (double) radius * radius;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getBlockPos();
                    if (Math.abs(pos.getY() - center.getY()) > 6) continue;
                    double dx = pos.getX() - center.getX();
                    double dz = pos.getZ() - center.getZ();
                    double horizSq = dx * dx + dz * dz;
                    if (horizSq > maxDistSq) continue;
                    double d = pos.distSqr(center);
                    if (d >= bestDist) continue;
                    if (!isStorageBlock(level, pos)) continue;
                    if (requireItemMatch && countMatchingInStorage(level, pos, itemFilter) <= 0) continue;
                    if (!posFilter.test(pos)) continue;
                    bestDist = d;
                    best = pos.immutable();
                }
            }
        }
        return best;
    }

    public static int countInStorage(ServerLevel level, @Nullable BlockPos pos, Item item) {
        return countMatchingInStorage(level, pos, stack -> stack.is(item));
    }

    public static int countMatchingInStorage(ServerLevel level, @Nullable BlockPos pos, Predicate<ItemStack> predicate) {
        if (pos == null) return 0;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) {
            int count = 0;
            for (int i = 0; i < container.getContainerSize(); i++) {
                ItemStack stack = container.getItem(i);
                if (!stack.isEmpty() && predicate.test(stack)) {
                    count += stack.getCount();
                }
            }
            return count;
        }
        IItemHandler handler = getHandler(level, pos);
        if (handler != null) {
            int count = 0;
            for (int i = 0; i < handler.getSlots(); i++) {
                ItemStack stack = handler.getStackInSlot(i);
                if (!stack.isEmpty() && predicate.test(stack)) {
                    count += stack.getCount();
                }
            }
            return count;
        }
        return 0;
    }

    public static int withdrawInto(ServerLevel level, @Nullable BlockPos pos, Predicate<ItemStack> predicate, int maxAmount, ServantInventory dest) {
        if (pos == null || maxAmount <= 0) return 0;
        int pulled = 0;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) {
            for (int i = 0; i < container.getContainerSize() && pulled < maxAmount; i++) {
                ItemStack stack = container.getItem(i);
                if (!stack.isEmpty() && predicate.test(stack)) {
                    int want = Math.min(maxAmount - pulled, stack.getCount());
                    ItemStack toInsert = stack.copyWithCount(want);
                    if (!dest.hasSpaceFor(toInsert)) {
                        toInsert.setCount(1);
                        if (!dest.hasSpaceFor(toInsert)) break;
                        want = 1;
                    }
                    ItemStack extracted = container.removeItem(i, want);
                    ItemStack rem = dest.insertStack(extracted.copy());
                    int accepted = extracted.getCount() - rem.getCount();
                    if (!rem.isEmpty()) {
                        ItemStack existing = container.getItem(i);
                        if (existing.isEmpty()) {
                            container.setItem(i, rem);
                        } else if (ItemStack.isSameItemSameComponents(existing, rem)) {
                            existing.grow(rem.getCount());
                        }
                    }
                    pulled += accepted;
                    container.setChanged();
                }
            }
            return pulled;
        }

        IItemHandler handler = getHandler(level, pos);
        if (handler != null) {
            for (int i = 0; i < handler.getSlots() && pulled < maxAmount; i++) {
                ItemStack stack = handler.getStackInSlot(i);
                if (!stack.isEmpty() && predicate.test(stack)) {
                    int want = Math.min(maxAmount - pulled, stack.getCount());
                    ItemStack extracted = handler.extractItem(i, want, false);
                    if (!extracted.isEmpty()) {
                        int count = extracted.getCount();
                        ItemStack rem = dest.insertStack(extracted);
                        int accepted = count - rem.getCount();
                        if (!rem.isEmpty()) {
                            handler.insertItem(i, rem, false);
                        }
                        pulled += accepted;
                    }
                }
            }
        }
        return pulled;
    }

    public static int depositStack(ServerLevel level, @Nullable BlockPos pos, ItemStack stack) {
        if (pos == null || stack.isEmpty()) return 0;
        int startCount = stack.getCount();
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container container) {
            for (int i = 0; i < container.getContainerSize() && !stack.isEmpty(); i++) {
                ItemStack slot = container.getItem(i);
                if (!slot.isEmpty() && ItemStack.isSameItemSameComponents(slot, stack) && container.canPlaceItem(i, stack)) {
                    int max = Math.min(container.getMaxStackSize(), slot.getMaxStackSize());
                    int add = Math.min(stack.getCount(), max - slot.getCount());
                    if (add > 0) {
                        slot.grow(add);
                        stack.shrink(add);
                    }
                }
            }
            for (int i = 0; i < container.getContainerSize() && !stack.isEmpty(); i++) {
                if (container.getItem(i).isEmpty() && container.canPlaceItem(i, stack)) {
                    int move = Math.min(stack.getCount(), Math.min(container.getMaxStackSize(), stack.getMaxStackSize()));
                    container.setItem(i, stack.split(move));
                }
            }
            int moved = startCount - stack.getCount();
            if (moved > 0) container.setChanged();
            return moved;
        }

        IItemHandler handler = getHandler(level, pos);
        if (handler != null) {
            ItemStack rem = ItemHandlerHelper.insertItemStacked(handler, stack.copy(), false);
            int moved = startCount - rem.getCount();
            stack.setCount(rem.getCount());
            return moved;
        }
        return 0;
    }

    private static @Nullable IItemHandler getHandler(ServerLevel level, BlockPos pos) {
        IItemHandler h = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
        return h != null ? h : level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
    }
}
