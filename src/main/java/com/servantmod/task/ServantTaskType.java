package com.servantmod.task;

/**
 * Supported high-level task behaviors that a Servant can execute.
 */
public enum ServantTaskType {
    IDLE("Idle", "Waiting for orders"),
    FOLLOW("Follow", "Following owner and protecting them"),
    GUARD("Guard", "Guarding assigned area against threats"),
    GATHER_ITEM("Gather Items", "Obtaining requested items or resources"),
    BUILD_FARM("Build Farm", "Constructing a farm structure"),
    WORK_FARM("Work Farm", "Operating, harvesting, and collecting from farm"),
    HUNT("Hunt Mobs", "Hunting target mobs and collecting drops"),
    CLEAR_AREA("Clear Area", "Excavating and clearing terrain"),
    DEPOSIT("Deposit Items", "Storing gathered items in chest");

    private final String displayName;
    private final String defaultDescription;

    ServantTaskType(String displayName, String defaultDescription) {
        this.displayName = displayName;
        this.defaultDescription = defaultDescription;
    }

    public String displayName() {
        return displayName;
    }

    public String defaultDescription() {
        return defaultDescription;
    }
}
