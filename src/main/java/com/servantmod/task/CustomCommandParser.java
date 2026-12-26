package com.servantmod.task;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Natural-language command parser for the Servant Controller's "Command Anything" prompt.
 * Translates free-form instructions (including chained "then" / "," / ";" orders) into
 * concrete {@link ServantTask} steps.
 */
public final class CustomCommandParser {
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\b(\\d{1,4})\\b");
    private static final Pattern COORDS_PATTERN = Pattern.compile("(-?\\d+)\\s+(-?\\d+)\\s+(-?\\d+)");

    private static final Map<String, String> ITEM_ALIASES = Map.ofEntries(
            Map.entry("wood", "minecraft:oak_log"),
            Map.entry("log", "minecraft:oak_log"),
            Map.entry("logs", "minecraft:oak_log"),
            Map.entry("oak", "minecraft:oak_log"),
            Map.entry("oak log", "minecraft:oak_log"),
            Map.entry("oak logs", "minecraft:oak_log"),
            Map.entry("oak wood", "minecraft:oak_log"),
            Map.entry("birch", "minecraft:birch_log"),
            Map.entry("birch log", "minecraft:birch_log"),
            Map.entry("spruce", "minecraft:spruce_log"),
            Map.entry("spruce log", "minecraft:spruce_log"),
            Map.entry("dark oak", "minecraft:dark_oak_log"),
            Map.entry("acacia", "minecraft:acacia_log"),
            Map.entry("jungle", "minecraft:jungle_log"),
            Map.entry("cherry", "minecraft:cherry_log"),
            Map.entry("planks", "minecraft:oak_planks"),
            Map.entry("cobble", "minecraft:cobblestone"),
            Map.entry("cobblestone", "minecraft:cobblestone"),
            Map.entry("stone", "minecraft:cobblestone"),
            Map.entry("smooth stone", "minecraft:stone"),
            Map.entry("iron", "minecraft:iron_ingot"),
            Map.entry("iron ore", "minecraft:raw_iron"),
            Map.entry("raw iron", "minecraft:raw_iron"),
            Map.entry("gold", "minecraft:gold_ingot"),
            Map.entry("diamond", "minecraft:diamond"),
            Map.entry("diamonds", "minecraft:diamond"),
            Map.entry("coal", "minecraft:coal"),
            Map.entry("copper", "minecraft:copper_ingot"),
            Map.entry("dirt", "minecraft:dirt"),
            Map.entry("sand", "minecraft:sand"),
            Map.entry("gravel", "minecraft:gravel"),
            Map.entry("glass", "minecraft:glass"),
            Map.entry("wheat", "minecraft:wheat"),
            Map.entry("bread", "minecraft:bread"),
            Map.entry("seeds", "minecraft:wheat_seeds"),
            Map.entry("sugar cane", "minecraft:sugar_cane"),
            Map.entry("sugarcane", "minecraft:sugar_cane"),
            Map.entry("cane", "minecraft:sugar_cane"),
            Map.entry("rotten flesh", "minecraft:rotten_flesh"),
            Map.entry("flesh", "minecraft:rotten_flesh"),
            Map.entry("bones", "minecraft:bone"),
            Map.entry("bone", "minecraft:bone"),
            Map.entry("string", "minecraft:string"),
            Map.entry("gunpowder", "minecraft:gunpowder"),
            Map.entry("leather", "minecraft:leather"),
            Map.entry("beef", "minecraft:beef"),
            Map.entry("steak", "minecraft:cooked_beef"),
            Map.entry("pork", "minecraft:porkchop"),
            Map.entry("wool", "minecraft:white_wool"),
            Map.entry("torch", "minecraft:torch"),
            Map.entry("torches", "minecraft:torch"),
            Map.entry("chest", "minecraft:chest"),
            Map.entry("chests", "minecraft:chest"),
            Map.entry("hopper", "minecraft:hopper"),
            Map.entry("hoppers", "minecraft:hopper"),
            Map.entry("sticks", "minecraft:stick"),
            Map.entry("stick", "minecraft:stick"),
            Map.entry("apple", "minecraft:apple"),
            Map.entry("apples", "minecraft:apple"),
            Map.entry("emerald", "minecraft:emerald"),
            Map.entry("redstone", "minecraft:redstone"),
            Map.entry("lapis", "minecraft:lapis_lazuli"),
            Map.entry("obsidian", "minecraft:obsidian"),
            Map.entry("fish", "minecraft:cod"),
            Map.entry("raw fish", "minecraft:cod"),
            Map.entry("cod", "minecraft:cod"),
            Map.entry("salmon", "minecraft:salmon"),
            Map.entry("pufferfish", "minecraft:pufferfish"),
            Map.entry("tropical fish", "minecraft:tropical_fish"),
            Map.entry("cooked fish", "minecraft:cooked_cod"),
            Map.entry("cooked cod", "minecraft:cooked_cod"),
            Map.entry("cooked salmon", "minecraft:cooked_salmon"),
            Map.entry("fishing rod", "minecraft:fishing_rod"),
            Map.entry("rod", "minecraft:fishing_rod"),
            Map.entry("shears", "minecraft:shears"),
            Map.entry("bow", "minecraft:bow")
    );

    private static final Map<String, String> ENTITY_ALIASES = Map.ofEntries(
            Map.entry("zombie", "minecraft:zombie"),
            Map.entry("zombies", "minecraft:zombie"),
            Map.entry("skeleton", "minecraft:skeleton"),
            Map.entry("skeletons", "minecraft:skeleton"),
            Map.entry("creeper", "minecraft:creeper"),
            Map.entry("creepers", "minecraft:creeper"),
            Map.entry("spider", "minecraft:spider"),
            Map.entry("spiders", "minecraft:spider"),
            Map.entry("enderman", "minecraft:enderman"),
            Map.entry("endermen", "minecraft:enderman"),
            Map.entry("cow", "minecraft:cow"),
            Map.entry("cows", "minecraft:cow"),
            Map.entry("pig", "minecraft:pig"),
            Map.entry("pigs", "minecraft:pig"),
            Map.entry("sheep", "minecraft:sheep"),
            Map.entry("chicken", "minecraft:chicken"),
            Map.entry("chickens", "minecraft:chicken"),
            Map.entry("slime", "minecraft:slime"),
            Map.entry("slimes", "minecraft:slime"),
            Map.entry("witch", "minecraft:witch"),
            Map.entry("witches", "minecraft:witch")
    );

    private CustomCommandParser() {}

    public static List<ServantTask> parse(String input, BlockPos fallbackOrigin) {
        List<ServantTask> result = new ArrayList<>();
        if (input == null || input.isBlank()) return result;

        String[] parts = input.split("\\s*(?:\\bthen\\b|;|\\band then\\b|,)\\s*");
        for (String part : parts) {
            ServantTask task = parseSingle(part.trim(), fallbackOrigin);
            if (task != null) {
                task.setRawCommand(part.trim());
                result.add(task);
            }
        }
        return result;
    }

    private static @Nullable ServantTask parseSingle(String raw, BlockPos fallbackOrigin) {
        if (raw.isEmpty()) return null;
        String lower = raw.toLowerCase(Locale.ROOT).trim();

        // Check explicit coordinates in text
        BlockPos parsedPos = fallbackOrigin;
        Matcher coordMatcher = COORDS_PATTERN.matcher(lower);
        if (coordMatcher.find()) {
            try {
                parsedPos = new BlockPos(
                        Integer.parseInt(coordMatcher.group(1)),
                        Integer.parseInt(coordMatcher.group(2)),
                        Integer.parseInt(coordMatcher.group(3))
                );
            } catch (NumberFormatException ignored) {}
        }

        // Stop / Idle
        if (lower.equals("stop") || lower.equals("idle") || lower.equals("stay")
                || lower.equals("wait") || lower.contains("stand down") || lower.contains("halt")) {
            return ServantTask.idle();
        }

        // Follow
        if (lower.startsWith("follow") || lower.contains("come here") || lower.contains("come to me")
                || lower.contains("with me") || lower.contains("protect me")) {
            return ServantTask.follow();
        }

        // Deposit
        if (lower.contains("deposit") || lower.contains("store items") || lower.contains("put in chest")
                || lower.contains("drop off") || lower.contains("empty inventory")) {
            return ServantTask.deposit(null);
        }

        // Guard
        if (lower.contains("guard") || lower.contains("defend") || lower.contains("patrol") || lower.contains("watch")) {
            if (lower.contains("tower") || lower.contains("outpost")) {
                return ServantTask.buildFarm(FarmType.GUARD_TOWER, parsedPos, true);
            }
            int radius = extractNumber(lower, 16);
            boolean attackNeutrals = lower.contains("all") || lower.contains("everything");
            return ServantTask.guard(parsedPos, radius, true, attackNeutrals);
        }

        // Build Farm
        if (lower.contains("build") || lower.contains("make") || lower.contains("create")
                || lower.contains("construct") || lower.contains("farm")) {
            if (lower.contains("work farm") || lower.contains("run farm") || lower.contains("tend")
                    || lower.contains("harvest") || lower.contains("operate")) {
                int radius = extractNumber(lower, 20);
                return ServantTask.workFarm(parsedPos, radius, true);
            }
            FarmType farmType = detectFarmType(lower);
            if (farmType != null) {
                return ServantTask.buildFarm(farmType, parsedPos, !lower.contains("no gather"));
            }
        }

        // Harvest / work existing farm
        if (lower.contains("harvest") || lower.contains("replant") || lower.contains("tend")) {
            return ServantTask.workFarm(parsedPos, extractNumber(lower, 20), true);
        }

        // Clear / excavate
        if (lower.startsWith("clear") || lower.startsWith("flatten") || lower.startsWith("excavate")
                || lower.startsWith("dig area")) {
            int radius = Math.min(12, Math.max(2, extractNumber(lower, 5)));
            return ServantTask.clearArea(parsedPos, radius);
        }

        // Hunt / kill mobs
        if (lower.startsWith("hunt") || lower.startsWith("kill") || lower.startsWith("slay")
                || lower.startsWith("attack") || lower.startsWith("fight")) {
            int count = extractNumber(lower, 0);
            String entityId = resolveEntityId(lower);
            boolean deliver = lower.contains("bring") || lower.contains("deliver") || lower.contains("give me");
            return ServantTask.hunt(entityId, count, deliver);
        }

        // Default: treat as item gathering / mining / crafting request ("get 32 oak logs", "iron", "bring me 10 diamonds", etc.)
        int count = extractNumber(lower, 16);
        if (lower.contains("forever") || lower.contains("continuous") || lower.contains("endless")) {
            count = 0;
        }
        boolean deliverToOwner = lower.contains("bring") || lower.contains("give me") || lower.contains("to me") || lower.contains("deliver");
        boolean depositToChest = lower.contains("chest") || lower.contains("store");

        // Generic wood/logs gathers all natural tree log types (oak, birch, spruce, dark oak, etc.)
        if ((lower.matches(".*\\b(logs?|wood)\\b.*"))
                && !lower.contains("planks")
                && !lower.contains("oak")
                && !lower.contains("birch")
                && !lower.contains("spruce")
                && !lower.contains("acacia")
                && !lower.contains("jungle")
                && !lower.contains("cherry")
                && !lower.contains("mangrove")
                && !lower.contains("charcoal")
                && !lower.contains("stick")
                && !lower.contains("sword")
                && !lower.contains("pickaxe")
                && !lower.contains("axe")
                && !lower.contains("shovel")
                && !lower.contains("hoe")) {
            return ServantTask.gather("logs", count, deliverToOwner, depositToChest);
        }

        // Generic fish / go fishing catches any raw fish (cod, salmon, tropical fish, pufferfish)
        if ((lower.matches(".*\\b(fish|fishes|fishing)\\b.*"))
                && !lower.contains("cooked")
                && !lower.contains("rod")
                && !lower.contains("bucket")
                && !lower.contains("puffer")
                && !lower.contains("tropical")
                && !lower.contains("salmon")
                && !lower.contains("cod")) {
            return ServantTask.gather("fish", count, deliverToOwner, depositToChest);
        }

        Item item = resolveItem(lower);
        if (item != Items.AIR) {
            return ServantTask.gather(BuiltInRegistries.ITEM.getKey(item).toString(), count, deliverToOwner, depositToChest);
        }

        // Fallback: if they mentioned a mob without "hunt", hunt it
        String entityFallback = resolveEntityId(lower);
        if (!entityFallback.isEmpty()) {
            return ServantTask.hunt(entityFallback, 0, deliverToOwner);
        }

        return null;
    }

    public static @Nullable FarmType detectFarmType(String lower) {
        if (lower.contains("zombie") || lower.contains("mob") || lower.contains("xp") || lower.contains("spawner") || lower.contains("monster")) {
            return FarmType.ZOMBIE_FARM;
        }
        if (lower.contains("block") || lower.contains("cobble") || lower.contains("stone") || lower.contains("generator")) {
            return FarmType.BLOCK_FARM;
        }
        if (lower.contains("sugar") || lower.contains("cane")) {
            return FarmType.SUGAR_CANE_FARM;
        }
        if (lower.contains("tree") || lower.contains("wood") || lower.contains("oak") || lower.contains("forest")) {
            return FarmType.TREE_FARM;
        }
        if (lower.contains("crop") || lower.contains("wheat") || lower.contains("carrot") || lower.contains("potato") || lower.contains("food") || lower.contains("farm")) {
            return FarmType.CROP_FARM;
        }
        if (lower.contains("guard") || lower.contains("tower") || lower.contains("outpost") || lower.contains("fort")) {
            return FarmType.GUARD_TOWER;
        }
        return null;
    }

    public static Item resolveItem(String text) {
        if (text == null || text.isBlank()) return Items.AIR;
        String clean = text.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(get|fetch|mine|gather|collect|craft|smelt|find|bring|give|me|some|any|please|to|in|chest|forever|continuous|items?|blocks?)\\b", " ")
                .replaceAll("\\b\\d+\\b", " ")
                .replaceAll("\\s+", " ")
                .trim();

        if (clean.isEmpty()) return Items.AIR;

        // 1. Direct registry ID like "minecraft:oak_log" or "oak_log"
        String slug = clean.replace(' ', '_');
        if (slug.contains(":")) {
            ResourceLocation id = ResourceLocation.tryParse(slug);
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                return BuiltInRegistries.ITEM.get(id);
            }
        }
        ResourceLocation mcId = ResourceLocation.tryParse("minecraft:" + slug);
        if (mcId != null && BuiltInRegistries.ITEM.containsKey(mcId)) {
            return BuiltInRegistries.ITEM.get(mcId);
        }

        // 2. Alias table lookup (longest matching phrase)
        String bestAlias = null;
        for (String key : ITEM_ALIASES.keySet()) {
            if (clean.contains(key) && (bestAlias == null || key.length() > bestAlias.length())) {
                bestAlias = key;
            }
        }
        if (bestAlias != null) {
            ResourceLocation aliasId = ResourceLocation.parse(ITEM_ALIASES.get(bestAlias));
            if (BuiltInRegistries.ITEM.containsKey(aliasId)) {
                return BuiltInRegistries.ITEM.get(aliasId);
            }
        }

        // 3. Singularize trailing 's' / 'es'
        if (slug.endsWith("s") && slug.length() > 3) {
            ResourceLocation singular = ResourceLocation.tryParse("minecraft:" + slug.substring(0, slug.length() - 1));
            if (singular != null && BuiltInRegistries.ITEM.containsKey(singular)) {
                return BuiltInRegistries.ITEM.get(singular);
            }
        }

        // 4. Substring match on vanilla item path
        for (ResourceLocation key : BuiltInRegistries.ITEM.keySet()) {
            if (key.getPath().equals(slug) || key.getPath().contains(slug)) {
                return BuiltInRegistries.ITEM.get(key);
            }
        }
        return Items.AIR;
    }

    public static String resolveEntityId(String lower) {
        for (Map.Entry<String, String> e : ENTITY_ALIASES.entrySet()) {
            if (lower.contains(e.getKey())) {
                return e.getValue();
            }
        }
        // Try direct minecraft:entity_id token
        for (String token : lower.split("\\s+")) {
            if (token.contains(":")) {
                ResourceLocation id = ResourceLocation.tryParse(token);
                if (id != null && BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
                    return id.toString();
                }
            } else {
                ResourceLocation id = ResourceLocation.tryParse("minecraft:" + token);
                if (id != null && BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
                    EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(id);
                    if (type != EntityType.PLAYER) {
                        return id.toString();
                    }
                }
            }
        }
        return "";
    }

    private static int extractNumber(String lower, int defaultValue) {
        Matcher m = NUMBER_PATTERN.matcher(lower);
        if (m.find()) {
            try {
                return Math.max(1, Integer.parseInt(m.group(1)));
            } catch (NumberFormatException ignored) {}
        }
        return defaultValue;
    }
}
