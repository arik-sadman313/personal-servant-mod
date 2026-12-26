package com.servantmod.task;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.EnumMap;
import java.util.Map;

/**
 * Functional survival farm blueprints for all supported {@link FarmType}s.
 * Every structure is leak-proof, properly lit/darkened, and includes storage chests.
 */
public final class FarmBlueprints {
    private static final Map<FarmType, FarmBlueprint> CACHE = new EnumMap<>(FarmType.class);

    static {
        CACHE.put(FarmType.ZOMBIE_FARM, buildZombieFarm());
        CACHE.put(FarmType.BLOCK_FARM, buildBlockFarm());
        CACHE.put(FarmType.CROP_FARM, buildCropFarm());
        CACHE.put(FarmType.SUGAR_CANE_FARM, buildSugarCaneFarm());
        CACHE.put(FarmType.TREE_FARM, buildTreeFarm());
        CACHE.put(FarmType.GUARD_TOWER, buildGuardTower());
    }

    private FarmBlueprints() {}

    public static FarmBlueprint get(FarmType type) {
        return CACHE.getOrDefault(type, CACHE.get(FarmType.BLOCK_FARM));
    }

    /**
     * Compact 9x9 Dark-Room Zombie & Mob Drop Grinder (Height 13).
     * Survival-optimized: ~290 Cobblestone, 2 Hoppers, 1 Chest, 1 Slab, 1 Fence Gate, 4 Water, 5 Torches.
     * - Ground collection bay with chest at (4,1,2) & hoppers feeding from 1x1 central chute (4,y,4)
     * - Cobblestone slab kill window at (4,2,3)
     * - Enclosed 1x1 drop chute (y=2..8)
     * - Pitch-dark 7x7 interior spawning room (y=9..11) with 4 corner pads, 4 water channels,
     *   and 1 open oak fence gate over the chute so water stops cleanly while mobs flush straight down
     * - Lit roof (y=12..13) so mobs only spawn inside
     */
    private static FarmBlueprint buildZombieFarm() {
        FarmBlueprint.Builder b = new FarmBlueprint.Builder();
        BlockState cobble = Blocks.COBBLESTONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState torch = Blocks.TORCH.defaultBlockState();
        BlockState topSlab = Blocks.COBBLESTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
        BlockState chestNorth = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
        BlockState hopperNorth = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.NORTH);
        BlockState openGate = Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.OPEN, true);

        // Ground foundation around drop shaft & front work deck (x=3..5, z=1..5)
        b.fill(3, 0, 1, 5, 0, 5, cobble);

        // 2-hopper chain into chest at (4, 1, 2)
        b.setSecond(4, 1, 2, chestNorth);
        b.setSecond(4, 1, 3, hopperNorth);
        b.setSecond(4, 1, 4, hopperNorth);

        // Surround hoppers at y=1
        b.set(3, 1, 3, cobble); b.set(5, 1, 3, cobble);
        b.set(3, 1, 4, cobble); b.set(5, 1, 4, cobble);
        b.set(3, 1, 5, cobble); b.set(4, 1, 5, cobble); b.set(5, 1, 5, cobble);

        // Kill window slab at y=2 facing front (4, 2, 3)
        b.set(3, 2, 3, cobble); b.set(5, 2, 3, cobble);
        b.setSecond(4, 2, 3, topSlab);
        b.set(3, 2, 4, cobble); b.set(5, 2, 4, cobble);
        b.set(3, 2, 5, cobble); b.set(4, 2, 5, cobble); b.set(5, 2, 5, cobble);
        b.set(4, 2, 4, air);
        b.setSecond(3, 1, 2, torch);
        b.setSecond(5, 1, 2, torch);

        // Chute walls y=3..7 around inner 1x1 shaft (4, y, 4)
        for (int y = 3; y <= 7; y++) {
            for (int x = 3; x <= 5; x++) {
                for (int z = 3; z <= 5; z++) {
                    boolean inner = (x == 4 && z == 4);
                    b.set(x, y, z, inner ? air : cobble);
                }
            }
        }

        // Spawning chamber floor at y=8 (9x9, x=0..8, z=0..8)
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                if (!(x == 4 && z == 4)) {
                    b.set(x, 8, z, cobble);
                }
            }
        }

        // 4 raised spawning pads at y=9 (corners), leaving 1-wide water channels along x=4 and z=4
        for (int x = 1; x <= 7; x++) {
            for (int z = 1; z <= 7; z++) {
                boolean isChannel = (x == 4 || z == 4);
                if (!isChannel) {
                    b.set(x, 9, z, cobble);
                }
            }
        }

        // Open fence gate in shaft at y=9 so water stops at channel ends while mobs fall straight down
        b.setSecond(4, 9, 4, openGate);

        // Clear chamber interior y=9..11
        for (int y = 9; y <= 11; y++) {
            for (int x = 1; x <= 7; x++) {
                for (int z = 1; z <= 7; z++) {
                    boolean isShaft = (x == 4 && z == 4);
                    boolean isPadBlock = (y == 9) && !(x == 4 || z == 4);
                    if (!isShaft && !isPadBlock) {
                        b.set(x, y, z, air);
                    }
                }
            }
        }

        // Outer chamber walls y=9..11
        for (int y = 9; y <= 11; y++) {
            for (int i = 0; i <= 8; i++) {
                b.set(i, y, 0, cobble);
                b.set(i, y, 8, cobble);
                b.set(0, y, i, cobble);
                b.set(8, y, i, cobble);
            }
        }

        // 4 water sources at channel ends (y=9)
        BlockState water = Blocks.WATER.defaultBlockState();
        b.setSecond(1, 9, 4, water);
        b.setSecond(7, 9, 4, water);
        b.setSecond(4, 9, 1, water);
        b.setSecond(4, 9, 7, water);

        // Enclosed dark-room roof at y=12 + torches on top (y=13)
        b.fill(0, 12, 0, 8, 12, 8, cobble);
        b.setSecond(1, 13, 1, torch);
        b.setSecond(7, 13, 1, torch);
        b.setSecond(1, 13, 7, torch);
        b.setSecond(7, 13, 7, torch);
        b.setSecond(4, 13, 4, torch);

        return b.build(FarmType.ZOMBIE_FARM, new BlockPos(4, 1, 2), new BlockPos(4, 1, 1));
    }

    /**
     * Leak-proof, obsidian-proof Cobblestone / Block Generator Farm (6x4x4).
     * Target generated cobblestone forms at offset (3, 2, 1) above a hopper feeding the chest at (3, 1, 2).
     */
    private static FarmBlueprint buildBlockFarm() {
        FarmBlueprint.Builder b = new FarmBlueprint.Builder();
        BlockState cobble = Blocks.COBBLESTONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState chestSouth = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);
        BlockState hopperSouth = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.SOUTH);
        BlockState slab = Blocks.COBBLESTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        BlockState torch = Blocks.TORCH.defaultBlockState();

        // Base slab layer y=0
        b.fill(0, 0, 0, 5, 0, 3, cobble);

        // Layer y=1: pit under water flow at (2,1,1), hopper under gen block at (3,1,1), chest at (3,1,2)
        b.fill(0, 1, 0, 5, 1, 2, cobble);
        b.set(2, 1, 1, air); // Catch pit so water drops down rather than turning lava into obsidian
        b.setSecond(3, 1, 1, hopperSouth);
        b.setSecond(3, 1, 2, chestSouth);
        b.setSecond(3, 1, 3, slab); // Standing pad for servant/player

        // Layer y=2: fluid trough + open front mining window at (3,2,2)
        b.fill(0, 2, 0, 5, 2, 0, cobble); // back wall
        b.set(0, 2, 1, cobble);
        b.set(5, 2, 1, cobble);
        b.set(0, 2, 2, cobble);
        b.set(1, 2, 2, cobble);
        b.set(2, 2, 2, cobble);
        b.set(4, 2, 2, cobble);
        b.set(5, 2, 2, cobble);
        b.set(2, 2, 1, air);
        b.set(3, 2, 1, air); // Cobblestone generation cell
        b.set(3, 2, 2, air); // Mining window

        // Fluids placed secondPass after walls exist
        b.setSecond(1, 2, 1, Blocks.WATER.defaultBlockState());
        b.setSecond(4, 2, 1, Blocks.LAVA.defaultBlockState());

        // Roof cap over water/lava channels y=3
        b.fill(0, 3, 0, 5, 3, 2, cobble);
        b.setSecond(2, 3, 2, torch);
        b.setSecond(4, 3, 2, torch);

        return b.build(FarmType.BLOCK_FARM, new BlockPos(3, 1, 2), new BlockPos(3, 1, 3));
    }

    /**
     * 9x9 Irrigated Wheat / Crop Farm with fence perimeter, gate, center composter light, and chest.
     */
    private static FarmBlueprint buildCropFarm() {
        FarmBlueprint.Builder b = new FarmBlueprint.Builder();
        BlockState cobble = Blocks.COBBLESTONE.defaultBlockState();
        BlockState farmland = Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, FarmBlock.MAX_MOISTURE);
        BlockState fence = Blocks.OAK_FENCE.defaultBlockState();
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        BlockState chestSouth = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);
        BlockState torch = Blocks.TORCH.defaultBlockState();

        // 11x11 perimeter border at y=0, 9x9 farmland inside (x=1..9, z=1..9)
        for (int x = 0; x <= 10; x++) {
            for (int z = 0; z <= 10; z++) {
                boolean border = (x == 0 || x == 10 || z == 0 || z == 10);
                if (border) {
                    b.set(x, 0, z, cobble);
                    if (x == 5 && z == 10) {
                        b.setSecond(x, 1, z, gate);
                    } else if (x == 3 && z == 10) {
                        b.setSecond(x, 1, z, chestSouth);
                    } else {
                        b.setSecond(x, 1, z, fence);
                    }
                } else if (x == 5 && z == 5) {
                    b.set(x, -1, z, cobble);
                    b.setSecond(x, 0, z, Blocks.WATER.defaultBlockState());
                    b.setSecond(x, 1, z, Blocks.COMPOSTER.defaultBlockState());
                    b.setSecond(x, 2, z, torch);
                } else {
                    b.set(x, 0, z, farmland);
                    b.setSecond(x, 1, z, Blocks.WHEAT.defaultBlockState());
                }
            }
        }
        b.setSecond(0, 2, 0, torch);
        b.setSecond(10, 2, 0, torch);
        b.setSecond(0, 2, 10, torch);
        b.setSecond(10, 2, 10, torch);

        return b.build(FarmType.CROP_FARM, new BlockPos(3, 1, 10), new BlockPos(5, 1, 9));
    }

    /**
     * 9x5 Sugar Cane Farm with dual water troughs, sand rows, fence border, and collection chest.
     */
    private static FarmBlueprint buildSugarCaneFarm() {
        FarmBlueprint.Builder b = new FarmBlueprint.Builder();
        BlockState cobble = Blocks.COBBLESTONE.defaultBlockState();
        BlockState sand = Blocks.SAND.defaultBlockState();
        BlockState cane = Blocks.SUGAR_CANE.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState fence = Blocks.OAK_FENCE.defaultBlockState();
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);
        BlockState torch = Blocks.TORCH.defaultBlockState();

        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 4; z++) {
                boolean border = (x == 0 || x == 8 || z == 0 || z == 4);
                if (border) {
                    b.set(x, 0, z, cobble);
                    if (x == 4 && z == 4) {
                        b.setSecond(x, 1, z, gate);
                    } else if (x == 2 && z == 4) {
                        b.setSecond(x, 1, z, chest);
                    } else {
                        b.setSecond(x, 1, z, fence);
                    }
                } else if (z == 2) {
                    b.set(x, -1, z, cobble);
                    b.setSecond(x, 0, z, water);
                } else {
                    b.set(x, 0, z, sand);
                    b.setSecond(x, 1, z, cane);
                }
            }
        }
        b.setSecond(0, 2, 0, torch);
        b.setSecond(8, 2, 0, torch);
        b.setSecond(0, 2, 4, torch);
        b.setSecond(8, 2, 4, torch);

        return b.build(FarmType.SUGAR_CANE_FARM, new BlockPos(2, 1, 4), new BlockPos(4, 1, 3));
    }

    /**
     * 11x11 Forestry Tree Farm with 4 spaced dirt pads, torches, crafting table, and storage chest.
     */
    private static FarmBlueprint buildTreeFarm() {
        FarmBlueprint.Builder b = new FarmBlueprint.Builder();
        BlockState cobble = Blocks.COBBLESTONE.defaultBlockState();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        BlockState sapling = Blocks.OAK_SAPLING.defaultBlockState();
        BlockState torch = Blocks.TORCH.defaultBlockState();
        BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);

        for (int x = 0; x <= 10; x++) {
            for (int z = 0; z <= 10; z++) {
                boolean isPad = (x == 2 && z == 2) || (x == 8 && z == 2) || (x == 2 && z == 8) || (x == 8 && z == 8);
                b.set(x, 0, z, isPad ? dirt : cobble);
                if (isPad) {
                    b.setSecond(x, 1, z, sapling);
                }
            }
        }
        b.setSecond(5, 1, 5, torch);
        b.setSecond(5, 1, 10, chest);
        b.set(6, 1, 10, Blocks.CRAFTING_TABLE.defaultBlockState());
        b.setSecond(0, 1, 0, torch);
        b.setSecond(10, 1, 0, torch);
        b.setSecond(0, 1, 10, torch);
        b.setSecond(10, 1, 10, torch);

        return b.build(FarmType.TREE_FARM, new BlockPos(5, 1, 10), new BlockPos(5, 1, 9));
    }

    /**
     * 7x7 Guard Watchtower & Supply Outpost with ladder, battlements, chest, crafting table, and furnace.
     */
    private static FarmBlueprint buildGuardTower() {
        FarmBlueprint.Builder b = new FarmBlueprint.Builder();
        BlockState bricks = Blocks.STONE_BRICKS.defaultBlockState();
        BlockState planks = Blocks.OAK_PLANKS.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState torch = Blocks.TORCH.defaultBlockState();
        BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
        BlockState ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.SOUTH);
        BlockState door = Blocks.OAK_DOOR.defaultBlockState();

        // Ground floor y=0
        b.fill(0, 0, 0, 6, 0, 6, bricks);

        // Walls y=1..4 (interior 5x5)
        for (int y = 1; y <= 4; y++) {
            for (int x = 0; x <= 6; x++) {
                for (int z = 0; z <= 6; z++) {
                    boolean wall = (x == 0 || x == 6 || z == 0 || z == 6);
                    if (wall) {
                        if (x == 3 && z == 6 && y <= 2) {
                            b.set(x, y, z, air);
                        } else {
                            b.set(x, y, z, bricks);
                        }
                    } else {
                        b.set(x, y, z, air);
                    }
                }
            }
        }
        // Entrance archway + utility stations inside
        b.setSecond(3, 1, 6, door);
        b.setSecond(1, 1, 1, chest);
        b.set(2, 1, 1, Blocks.CRAFTING_TABLE.defaultBlockState());
        b.set(3, 1, 1, Blocks.FURNACE.defaultBlockState());
        b.setSecond(1, 2, 5, torch);
        b.setSecond(5, 2, 5, torch);

        // Upper deck at y=5 with ladder shaft at (5, y, 2)
        b.fill(1, 5, 1, 5, 5, 5, planks);
        for (int i = 0; i <= 6; i++) {
            b.set(i, 5, 0, bricks);
            b.set(i, 5, 6, bricks);
            b.set(0, 5, i, bricks);
            b.set(6, 5, i, bricks);
        }
        b.set(5, 5, 2, air);
        for (int y = 1; y <= 5; y++) {
            b.setSecond(5, y, 2, ladder);
        }

        // Battlements y=6
        for (int i = 0; i <= 6; i += 2) {
            b.set(i, 6, 0, bricks);
            b.set(i, 6, 6, bricks);
            b.set(0, 6, i, bricks);
            b.set(6, 6, i, bricks);
        }
        b.setSecond(0, 7, 0, torch);
        b.setSecond(6, 7, 0, torch);
        b.setSecond(0, 7, 6, torch);
        b.setSecond(6, 7, 6, torch);

        return b.build(FarmType.GUARD_TOWER, new BlockPos(1, 1, 1), new BlockPos(3, 6, 3));
    }
}
