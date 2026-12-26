package com.servantmod.task;

import com.servantmod.entity.ServantInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.world.item.crafting.RecipeManager;

/**
 * Survival recipe lookup and crafting/smelting helper backed by the server's RecipeManager (1.21.1).
 */
public final class ServantRecipeHelper {
    private static final Map<RecipeManager, Map<Item, List<CraftPlan>>> CRAFT_PLAN_CACHE = new WeakHashMap<>();
    private static final Map<RecipeManager, Map<Item, Optional<SmeltingRecipe>>> SMELT_CACHE = new WeakHashMap<>();

    private ServantRecipeHelper() {}

    public record CraftPlan(Item outputItem, int outputCount, List<Ingredient> ingredients) {}

    public static int tryCraftItem(
            ServerLevel level,
            ServantInventory inv,
            @Nullable BlockPos storagePos,
            Item target,
            int targetCountNeeded,
            Set<Item> visited
    ) {
        if (targetCountNeeded <= 0 || !visited.add(target)) return 0;
        try {
            List<CraftPlan> plans = findCraftingPlans(level, target);
            if (plans.isEmpty()) return 0;

            int craftedTotal = 0;
            for (CraftPlan plan : plans) {
                while (craftedTotal < targetCountNeeded) {
                    if (!ensureIngredientsAvailable(level, inv, storagePos, plan.ingredients(), visited)) {
                        break;
                    }
                    if (!consumeIngredients(inv, plan.ingredients())) {
                        break;
                    }
                    ItemStack result = new ItemStack(plan.outputItem(), plan.outputCount());
                    inv.insertStack(result);
                    craftedTotal += plan.outputCount();
                }
                if (craftedTotal > 0) return craftedTotal;
            }
            return craftedTotal;
        } finally {
            visited.remove(target);
        }
    }

    public static @Nullable Item findMissingRawMaterialForCraftOrSmelt(
            ServerLevel level,
            ServantInventory inv,
            @Nullable BlockPos storagePos,
            Item target,
            Set<Item> visited
    ) {
        if (!visited.add(target)) return null;
        try {
            List<CraftPlan> plans = findCraftingPlans(level, target);
            for (CraftPlan plan : plans) {
                Map<Ingredient, Integer> needMap = groupIngredients(plan.ingredients());
                Item missingCandidate = null;
                boolean canSatisfyThisPlan = true;
                for (Map.Entry<Ingredient, Integer> entry : needMap.entrySet()) {
                    Ingredient ing = entry.getKey();
                    int req = entry.getValue();
                    int have = inv.countMatching(ing::test) + ServantStorageHelper.countMatchingInStorage(level, storagePos, ing::test);
                    if (have < req) {
                        List<Item> choices = ingredientItems(ing);
                        if (choices.isEmpty()) {
                            canSatisfyThisPlan = false;
                            break;
                        }
                        Item firstChoice = preferAvailableOrCommonItem(choices, inv, storagePos, level);
                        Item subMissing = findMissingRawMaterialForCraftOrSmelt(level, inv, storagePos, firstChoice, visited);
                        missingCandidate = subMissing != null ? subMissing : firstChoice;
                        break;
                    }
                }
                if (canSatisfyThisPlan && missingCandidate != null) {
                    return missingCandidate;
                }
            }

            Optional<SmeltingRecipe> smelt = findSmeltingRecipe(level, target);
            if (smelt.isPresent() && !smelt.get().getIngredients().isEmpty()) {
                Ingredient input = smelt.get().getIngredients().get(0);
                int haveInput = inv.countMatching(input::test) + ServantStorageHelper.countMatchingInStorage(level, storagePos, input::test);
                if (haveInput <= 0) {
                    List<Item> choices = ingredientItems(input);
                    if (!choices.isEmpty()) {
                        return preferAvailableOrCommonItem(choices, inv, storagePos, level);
                    }
                }
                int haveFuel = inv.countMatching(ServantRecipeHelper::isSimpleFuel)
                        + ServantStorageHelper.countMatchingInStorage(level, storagePos, ServantRecipeHelper::isSimpleFuel);
                if (haveFuel <= 0) {
                    return Items.COAL;
                }
            }
            return null;
        } finally {
            visited.remove(target);
        }
    }

    public static Optional<SmeltingRecipe> findSmeltingRecipe(ServerLevel level, Item target) {
        RecipeManager rm = level.getRecipeManager();
        Map<Item, Optional<SmeltingRecipe>> byItem = SMELT_CACHE.computeIfAbsent(rm, k -> new HashMap<>());
        Optional<SmeltingRecipe> cached = byItem.get(target);
        if (cached != null) return cached;

        Optional<SmeltingRecipe> found = Optional.empty();
        for (RecipeHolder<SmeltingRecipe> holder : rm.getAllRecipesFor(RecipeType.SMELTING)) {
            SmeltingRecipe recipe = holder.value();
            ItemStack out = recipe.getResultItem(level.registryAccess());
            if (!out.isEmpty() && out.is(target)) {
                found = Optional.of(recipe);
                break;
            }
        }
        byItem.put(target, found);
        return found;
    }

    public static boolean isSimpleFuel(ItemStack stack) {
        return stack.is(Items.COAL) || stack.is(Items.CHARCOAL)
                || stack.is(ItemTags.PLANKS) || stack.is(ItemTags.LOGS) || stack.is(Items.STICK);
    }

    public static List<CraftPlan> findCraftingPlans(ServerLevel level, Item target) {
        RecipeManager rm = level.getRecipeManager();
        Map<Item, List<CraftPlan>> byItem = CRAFT_PLAN_CACHE.computeIfAbsent(rm, k -> new HashMap<>());
        List<CraftPlan> cached = byItem.get(target);
        if (cached != null) return cached;

        List<CraftPlan> plans = new ArrayList<>();
        for (RecipeHolder<CraftingRecipe> holder : rm.getAllRecipesFor(RecipeType.CRAFTING)) {
            CraftingRecipe recipe = holder.value();
            if (!(recipe instanceof ShapedRecipe) && !(recipe instanceof ShapelessRecipe)) continue;
            ItemStack out = recipe.getResultItem(level.registryAccess());
            if (out.isEmpty() || !out.is(target)) continue;

            List<Ingredient> ings = new ArrayList<>();
            for (Ingredient ing : recipe.getIngredients()) {
                if (!ing.isEmpty()) {
                    ings.add(ing);
                }
            }

            if (!ings.isEmpty()) {
                plans.add(new CraftPlan(out.getItem(), out.getCount(), ings));
            }
        }
        List<CraftPlan> immutable = List.copyOf(plans);
        byItem.put(target, immutable);
        return immutable;
    }

    private static boolean ensureIngredientsAvailable(
            ServerLevel level,
            ServantInventory inv,
            @Nullable BlockPos storagePos,
            List<Ingredient> ingredients,
            Set<Item> visited
    ) {
        Map<Ingredient, Integer> grouped = groupIngredients(ingredients);
        for (Map.Entry<Ingredient, Integer> entry : grouped.entrySet()) {
            Ingredient ing = entry.getKey();
            int needed = entry.getValue();
            int have = inv.countMatching(ing::test);
            if (have < needed && storagePos != null) {
                ServantStorageHelper.withdrawInto(level, storagePos, ing::test, needed - have, inv);
                have = inv.countMatching(ing::test);
            }
            if (have < needed) {
                // Prefer options whose sub-ingredients can actually be crafted (try all matching plank/wood species)
                for (Item option : sortPreferredOptions(ingredientItems(ing), inv)) {
                    int crafted = tryCraftItem(level, inv, storagePos, option, needed - have, visited);
                    if (crafted > 0) {
                        have = inv.countMatching(ing::test);
                        if (have >= needed) break;
                    }
                }
            }
            if (have < needed) {
                return false;
            }
        }
        return true;
    }

    private static boolean consumeIngredients(ServantInventory inv, List<Ingredient> ingredients) {
        Map<Ingredient, Integer> grouped = groupIngredients(ingredients);
        for (Map.Entry<Ingredient, Integer> entry : grouped.entrySet()) {
            if (inv.countMatching(entry.getKey()::test) < entry.getValue()) {
                return false;
            }
        }
        for (Map.Entry<Ingredient, Integer> entry : grouped.entrySet()) {
            inv.consumeMatching(entry.getKey()::test, entry.getValue());
        }
        return true;
    }

    private static Map<Ingredient, Integer> groupIngredients(List<Ingredient> ingredients) {
        Map<Ingredient, Integer> map = new HashMap<>();
        for (Ingredient ing : ingredients) {
            map.merge(ing, 1, Integer::sum);
        }
        return map;
    }

    private static List<Item> ingredientItems(Ingredient ing) {
        List<Item> list = new ArrayList<>();
        for (ItemStack stack : ing.getItems()) {
            if (!stack.isEmpty() && !list.contains(stack.getItem())) {
                list.add(stack.getItem());
            }
        }
        return list;
    }

    private static List<Item> sortPreferredOptions(List<Item> options, ServantInventory inv) {
        List<Item> sorted = new ArrayList<>(options.size());
        // If servant already holds spruce/birch/oak/dark_oak logs, try converting matching plank species first
        for (Item item : options) {
            String key = item.toString();
            boolean hasSpeciesLog = false;
            if (key.endsWith("_planks")) {
                String prefix = key.substring(0, key.length() - "_planks".length());
                hasSpeciesLog = inv.countMatching(s -> s.getItem().toString().startsWith(prefix) && s.is(ItemTags.LOGS)) > 0;
            }
            if (hasSpeciesLog || inv.countItem(item) > 0) {
                sorted.add(item);
            }
        }
        for (Item item : options) {
            if (!sorted.contains(item)) sorted.add(item);
        }
        return sorted;
    }

    private static Item preferAvailableOrCommonItem(
            List<Item> choices,
            ServantInventory inv,
            @Nullable BlockPos storagePos,
            ServerLevel level
    ) {
        for (Item item : choices) {
            if (inv.countItem(item) > 0 || ServantStorageHelper.countInStorage(level, storagePos, item) > 0) {
                return item;
            }
        }
        for (Item item : choices) {
            if (item == Items.OAK_LOG || item == Items.OAK_PLANKS || item == Items.COBBLESTONE
                    || item == Items.IRON_INGOT || item == Items.COAL || item == Items.CHARCOAL || item == Items.DIRT) {
                return item;
            }
        }
        return choices.get(0);
    }

    public static Set<Item> newVisitedSet() {
        return new HashSet<>();
    }
}
