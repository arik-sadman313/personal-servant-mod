package com.servantmod.task;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable 3D block-by-block construction blueprint for a farm structure.
 */
public class FarmBlueprint {
    public record Step(BlockPos offset, BlockState state, boolean secondPass) {}

    private final FarmType farmType;
    private final List<Step> steps;
    private final BlockPos defaultChestOffset;
    private final BlockPos workStandOffset;
    private final Map<Item, Integer> materialSummary;

    public FarmBlueprint(FarmType farmType, List<Step> steps, BlockPos defaultChestOffset, BlockPos workStandOffset) {
        this.farmType = farmType;
        this.steps = List.copyOf(steps);
        this.defaultChestOffset = defaultChestOffset;
        this.workStandOffset = workStandOffset;
        this.materialSummary = computeMaterials(this.steps);
    }

    public FarmType farmType() {
        return farmType;
    }

    public List<Step> steps() {
        return steps;
    }

    public BlockPos defaultChestOffset() {
        return defaultChestOffset;
    }

    public BlockPos workStandOffset() {
        return workStandOffset;
    }

    public Map<Item, Integer> materialSummary() {
        return materialSummary;
    }

    /**
     * Maps a placed BlockState to the survival item consumed when building it.
     */
    public static Item itemForBlockState(BlockState state) {
        Block block = state.getBlock();
        if (block == Blocks.WATER) return Items.WATER_BUCKET;
        if (block == Blocks.LAVA) return Items.LAVA_BUCKET;
        if (block == Blocks.FARMLAND) return Items.DIRT;
        if (block == Blocks.WALL_TORCH) return Items.TORCH;
        if (block == Blocks.WHEAT) return Items.WHEAT_SEEDS;
        if (block == Blocks.CARROTS) return Items.CARROT;
        if (block == Blocks.POTATOES) return Items.POTATO;
        if (block == Blocks.OAK_SAPLING) return Items.OAK_SAPLING;
        if (block == Blocks.SUGAR_CANE) return Items.SUGAR_CANE;
        return block.asItem();
    }

    private static Map<Item, Integer> computeMaterials(List<Step> steps) {
        Map<Item, Integer> map = new LinkedHashMap<>();
        int waterCount = 0;
        for (Step step : steps) {
            if (step.state().isAir()) continue;
            Block block = step.state().getBlock();
            if (block == Blocks.WATER) {
                waterCount++;
                continue;
            }
            Item item = itemForBlockState(step.state());
            if (item != Items.AIR) {
                map.merge(item, 1, Integer::sum);
            }
        }
        if (waterCount > 0) {
            // Two water buckets make an infinite source; single bucket suffices for 1 water block
            map.put(Items.WATER_BUCKET, Math.min(2, waterCount));
        }
        return Map.copyOf(map);
    }

    public static class Builder {
        private final Map<BlockPos, Step> byPos = new LinkedHashMap<>();

        public Builder set(int x, int y, int z, BlockState state) {
            return set(x, y, z, state, false);
        }

        public Builder setSecond(int x, int y, int z, BlockState state) {
            return set(x, y, z, state, true);
        }

        public Builder set(int x, int y, int z, BlockState state, boolean second) {
            BlockPos pos = new BlockPos(x, y, z);
            byPos.put(pos, new Step(pos, state, second));
            return this;
        }

        public Builder fill(int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
                for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
                    for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                        set(x, y, z, state, false);
                    }
                }
            }
            return this;
        }

        public FarmBlueprint build(FarmType type, BlockPos chestOffset, BlockPos workStandOffset) {
            List<Step> firstPass = new ArrayList<>();
            List<Step> secondPass = new ArrayList<>();
            for (Step s : byPos.values()) {
                if (s.secondPass()) {
                    secondPass.add(s);
                } else {
                    firstPass.add(s);
                }
            }
            // Sort first pass bottom-to-top so floors precede walls and roofs
            firstPass.sort((a, b) -> {
                int dy = Integer.compare(a.offset().getY(), b.offset().getY());
                if (dy != 0) return dy;
                int dz = Integer.compare(a.offset().getZ(), b.offset().getZ());
                return dz != 0 ? dz : Integer.compare(a.offset().getX(), b.offset().getX());
            });
            List<Step> ordered = new ArrayList<>(firstPass.size() + secondPass.size());
            ordered.addAll(firstPass);
            ordered.addAll(secondPass);
            return new FarmBlueprint(type, ordered, chestOffset, workStandOffset);
        }
    }
}
