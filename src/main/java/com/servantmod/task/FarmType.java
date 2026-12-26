package com.servantmod.task;

/**
 * Available functional farm blueprints a Servant can build and operate.
 */
public enum FarmType {
    ZOMBIE_FARM("Zombie / Mob Farm", "Dark-room spawning tower with water flush, kill window, hoppers, and chest"),
    BLOCK_FARM("Block / Cobble Farm", "Cobblestone generator with lava/water chamber, hopper, and storage chest"),
    CROP_FARM("Crop Farm", "9x9 irrigated farmland with composter light, fence border, and chest"),
    SUGAR_CANE_FARM("Sugar Cane Farm", "Dual water-trench sand strip farm with chest"),
    TREE_FARM("Tree Farm", "Irrigated forestry yard with 4 sapling plots, torches, and chest"),
    GUARD_TOWER("Guard Outpost", "Stone watchtower with battlements, chest, crafting table, and furnace");

    private final String displayName;
    private final String description;

    FarmType(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }
}
