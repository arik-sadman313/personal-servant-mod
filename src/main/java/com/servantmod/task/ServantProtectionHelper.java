package com.servantmod.task;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;

/**
 * Safeguards player bases, buildings, furniture, and farms when Servants gather resources.
 */
public final class ServantProtectionHelper {
    private ServantProtectionHelper() {}

    /**
     * Returns true if {@code pos} is near crafted/player-placed building blocks or furniture,
     * preventing Servants from dismantling houses, log cabins, paths, or farms.
     */
    public static boolean isProtectedPlayerStructure(ServerLevel level, BlockPos pos) {
        BlockState center = level.getBlockState(pos);
        if (isExplicitStructureMarker(center)) return true;

        // Check a 3-block cube around pos for base/house markers using a zero-allocation mutable cursor
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int bx = pos.getX();
        int by = pos.getY();
        int bz = pos.getZ();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    cursor.set(bx + dx, by + dy, bz + dz);
                    if (isExplicitStructureMarker(level.getBlockState(cursor))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Verifies that a log block belongs to a real natural tree (connected to non-persistent
     * leaves above) and is NOT part of a player's log cabin, bench, or furniture.
     */
    public static boolean isNaturalTreeLog(ServerLevel level, BlockPos startPos) {
        if (!level.getBlockState(startPos).is(BlockTags.LOGS)) return false;
        if (isProtectedPlayerStructure(level, startPos)) return false;

        // BFS upward-biased through connected logs (up to 64 blocks to reach tall spruce/dark-oak canopies)
        Queue<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        queue.add(startPos);
        visited.add(startPos);

        boolean foundNaturalLeaves = false;
        int inspectedLogs = 0;

        while (!queue.isEmpty() && inspectedLogs < 64) {
            BlockPos cur = queue.poll();
            inspectedLogs++;

            if (inspectedLogs <= 12 && isProtectedPlayerStructure(level, cur)) {
                return false;
            }

            // Inspect neighbors upward-first around this log for attached natural leaves or continuing logs
            for (int dy = 1; dy >= -1; dy--) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos next = cur.offset(dx, dy, dz);
                        BlockState ns = level.getBlockState(next);
                        if (ns.is(BlockTags.LEAVES)) {
                            // Player-sheared decorative leaves have PERSISTENT = true
                            if (!ns.hasProperty(LeavesBlock.PERSISTENT) || !ns.getValue(LeavesBlock.PERSISTENT)) {
                                foundNaturalLeaves = true;
                                if (inspectedLogs >= 8) {
                                    return true;
                                }
                            }
                        } else if (ns.is(BlockTags.LOGS) && visited.add(next)) {
                            queue.add(next);
                        }
                    }
                }
            }
        }
        return foundNaturalLeaves;
    }

    public static boolean isExposedToAir(ServerLevel level, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            BlockState adj = level.getBlockState(pos.relative(dir));
            if (adj.isAir() || adj.canBeReplaced() || !adj.canOcclude()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether mining {@code pos} would drop/undermine a crop, rail, chest, torch, or tree above.
     */
    public static boolean hasImportantBlockAbove(ServerLevel level, BlockPos pos) {
        BlockState above = level.getBlockState(pos.above());
        if (above.isAir() || above.is(Blocks.SHORT_GRASS) || above.is(Blocks.TALL_GRASS)
                || above.is(Blocks.FERN) || above.is(Blocks.SNOW)) {
            return false;
        }
        // Only allow mining under another log/leaf/stone/dirt when mining that material, never under player objects
        return isExplicitStructureMarker(above) || above.is(BlockTags.CROPS) || above.is(BlockTags.SAPLINGS)
                || above.is(BlockTags.FLOWERS) || above.is(BlockTags.RAILS);
    }

    public static boolean isExplicitStructureMarker(BlockState state) {
        if (state.isAir()) return false;
        Block b = state.getBlock();
        if (b instanceof ChestBlock || b instanceof BarrelBlock || b instanceof FurnaceBlock
                || b instanceof HopperBlock || b instanceof BedBlock || b instanceof DoorBlock
                || b instanceof TrapDoorBlock || b instanceof StairBlock || b instanceof SlabBlock
                || b instanceof FenceBlock || b instanceof FenceGateBlock || b instanceof WallBlock) {
            return true;
        }
        if (state.is(BlockTags.PLANKS) || state.is(BlockTags.SIGNS) || state.is(BlockTags.BANNERS)
                || state.is(BlockTags.WOOL_CARPETS) || state.is(BlockTags.BEDS)
                || state.is(BlockTags.WOODEN_STAIRS) || state.is(BlockTags.WOODEN_SLABS)
                || state.is(BlockTags.STONE_BRICKS) || state.is(BlockTags.TERRACOTTA)) {
            return true;
        }
        return b == Blocks.CRAFTING_TABLE || b == Blocks.TORCH || b == Blocks.WALL_TORCH
                || b == Blocks.SOUL_TORCH || b == Blocks.SOUL_WALL_TORCH || b == Blocks.LANTERN
                || b == Blocks.SOUL_LANTERN || b == Blocks.GLASS || b == Blocks.GLASS_PANE
                || b == Blocks.TINTED_GLASS || b == Blocks.ANVIL || b == Blocks.CHIPPED_ANVIL
                || b == Blocks.DAMAGED_ANVIL || b == Blocks.ENCHANTING_TABLE || b == Blocks.BOOKSHELF
                || b == Blocks.BREWING_STAND || b == Blocks.LECTERN || b == Blocks.BELL
                || b == Blocks.CAMPFIRE || b == Blocks.SOUL_CAMPFIRE || b == Blocks.LADDER
                || b == Blocks.BRICKS || b == Blocks.STONE_BRICKS || b == Blocks.SMOOTH_STONE
                || b == Blocks.IRON_BARS || b == Blocks.COMPOSTER || b == Blocks.FARMLAND
                || b == Blocks.BLAST_FURNACE || b == Blocks.SMOKER || b == Blocks.COBBLESTONE;
    }
}
