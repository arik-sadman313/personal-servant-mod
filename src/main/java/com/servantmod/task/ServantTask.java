package com.servantmod.task;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Represents a single executable command or queued step assigned to a Servant.
 */
public class ServantTask {
    private ServantTaskType type;
    private String targetItemId;
    private String targetEntityId;
    private FarmType farmType;
    private @Nullable BlockPos targetPos;
    private int radius;
    private int targetCount;
    private int progressCurrent;
    private int progressTotal;
    private boolean autoGatherMaterials;
    private boolean deliverToOwner;
    private boolean depositToChest;
    private boolean attackHostiles;
    private boolean attackNeutrals;
    private String rawCommand;

    public ServantTask(ServantTaskType type) {
        this(type, "", "", FarmType.ZOMBIE_FARM, Optional.empty(), 16, 0, 0, 0, true, false, false, true, false, "");
    }

    public ServantTask(
            ServantTaskType type,
            String targetItemId,
            String targetEntityId,
            FarmType farmType,
            Optional<BlockPos> targetPos,
            int radius,
            int targetCount,
            int progressCurrent,
            int progressTotal,
            boolean autoGatherMaterials,
            boolean deliverToOwner,
            boolean depositToChest,
            boolean attackHostiles,
            boolean attackNeutrals,
            String rawCommand
    ) {
        this.type = type;
        this.targetItemId = targetItemId == null ? "" : targetItemId;
        this.targetEntityId = targetEntityId == null ? "" : targetEntityId;
        this.farmType = farmType == null ? FarmType.ZOMBIE_FARM : farmType;
        this.targetPos = targetPos.orElse(null);
        this.radius = Math.max(2, Math.min(64, radius));
        this.targetCount = Math.max(0, targetCount);
        this.progressCurrent = Math.max(0, progressCurrent);
        this.progressTotal = Math.max(0, progressTotal);
        this.autoGatherMaterials = autoGatherMaterials;
        this.deliverToOwner = deliverToOwner;
        this.depositToChest = depositToChest;
        this.attackHostiles = attackHostiles;
        this.attackNeutrals = attackNeutrals;
        this.rawCommand = rawCommand == null ? "" : rawCommand;
    }

    public static ServantTask idle() {
        return new ServantTask(ServantTaskType.IDLE);
    }

    public static ServantTask follow() {
        return new ServantTask(ServantTaskType.FOLLOW);
    }

    public static ServantTask guard(@Nullable BlockPos anchor, int radius, boolean attackHostiles, boolean attackNeutrals) {
        ServantTask task = new ServantTask(ServantTaskType.GUARD);
        task.targetPos = anchor;
        task.radius = Math.max(4, Math.min(48, radius));
        task.attackHostiles = attackHostiles;
        task.attackNeutrals = attackNeutrals;
        return task;
    }

    public static ServantTask gather(String itemId, int count, boolean deliverToOwner, boolean depositToChest) {
        ServantTask task = new ServantTask(ServantTaskType.GATHER_ITEM);
        task.targetItemId = itemId;
        task.targetCount = Math.max(0, count);
        task.progressTotal = task.targetCount;
        task.deliverToOwner = deliverToOwner;
        task.depositToChest = depositToChest;
        return task;
    }

    public static ServantTask buildFarm(FarmType farmType, @Nullable BlockPos origin, boolean autoGatherMaterials) {
        ServantTask task = new ServantTask(ServantTaskType.BUILD_FARM);
        task.farmType = farmType;
        task.targetPos = origin;
        task.autoGatherMaterials = autoGatherMaterials;
        return task;
    }

    public static ServantTask workFarm(@Nullable BlockPos farmPos, int radius, boolean depositToChest) {
        ServantTask task = new ServantTask(ServantTaskType.WORK_FARM);
        task.targetPos = farmPos;
        task.radius = Math.max(6, Math.min(48, radius));
        task.depositToChest = depositToChest;
        return task;
    }

    public static ServantTask hunt(String entityId, int targetCount, boolean deliverToOwner) {
        ServantTask task = new ServantTask(ServantTaskType.HUNT);
        task.targetEntityId = entityId;
        task.targetCount = Math.max(0, targetCount);
        task.progressTotal = task.targetCount;
        task.deliverToOwner = deliverToOwner;
        return task;
    }

    public static ServantTask clearArea(BlockPos origin, int radius) {
        ServantTask task = new ServantTask(ServantTaskType.CLEAR_AREA);
        task.targetPos = origin;
        task.radius = Math.max(2, Math.min(16, radius));
        return task;
    }

    public static ServantTask deposit(@Nullable BlockPos chestPos) {
        ServantTask task = new ServantTask(ServantTaskType.DEPOSIT);
        task.targetPos = chestPos;
        return task;
    }

    public ServantTask copy() {
        return new ServantTask(
                type, targetItemId, targetEntityId, farmType, Optional.ofNullable(targetPos),
                radius, targetCount, progressCurrent, progressTotal,
                autoGatherMaterials, deliverToOwner, depositToChest,
                attackHostiles, attackNeutrals, rawCommand
        );
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Type", type.name());
        tag.putString("TargetItemId", targetItemId);
        tag.putString("TargetEntityId", targetEntityId);
        tag.putString("FarmType", farmType.name());
        if (targetPos != null) {
            tag.put("TargetPos", NbtUtils.writeBlockPos(targetPos));
        }
        tag.putInt("Radius", radius);
        tag.putInt("TargetCount", targetCount);
        tag.putInt("ProgressCurrent", progressCurrent);
        tag.putInt("ProgressTotal", progressTotal);
        tag.putBoolean("AutoGather", autoGatherMaterials);
        tag.putBoolean("DeliverToOwner", deliverToOwner);
        tag.putBoolean("DepositToChest", depositToChest);
        tag.putBoolean("AttackHostiles", attackHostiles);
        tag.putBoolean("AttackNeutrals", attackNeutrals);
        tag.putString("RawCommand", rawCommand);
        return tag;
    }

    public static ServantTask load(CompoundTag tag) {
        if (tag.isEmpty()) return ServantTask.idle();
        ServantTaskType loadedType = parseEnum(tag.getString("Type"), ServantTaskType.class, ServantTaskType.IDLE);
        FarmType loadedFarm = parseEnum(tag.getString("FarmType"), FarmType.class, FarmType.ZOMBIE_FARM);
        return new ServantTask(
                loadedType,
                tag.getString("TargetItemId"),
                tag.getString("TargetEntityId"),
                loadedFarm,
                NbtUtils.readBlockPos(tag, "TargetPos"),
                tag.contains("Radius") ? tag.getInt("Radius") : 16,
                tag.getInt("TargetCount"),
                tag.getInt("ProgressCurrent"),
                tag.getInt("ProgressTotal"),
                !tag.contains("AutoGather") || tag.getBoolean("AutoGather"),
                tag.getBoolean("DeliverToOwner"),
                tag.getBoolean("DepositToChest"),
                !tag.contains("AttackHostiles") || tag.getBoolean("AttackHostiles"),
                tag.getBoolean("AttackNeutrals"),
                tag.getString("RawCommand")
        );
    }

    private static <E extends Enum<E>> E parseEnum(String name, Class<E> enumClass, E fallback) {
        try {
            return Enum.valueOf(enumClass, name);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    public String describeShort() {
        return switch (type) {
            case IDLE -> "Idle";
            case FOLLOW -> "Following Owner";
            case GUARD -> "Guarding (" + radius + "m)";
            case GATHER_ITEM -> "Get " + (targetCount > 0 ? targetCount + "x " : "") + shortId(targetItemId);
            case BUILD_FARM -> "Build " + farmType.displayName();
            case WORK_FARM -> "Work Farm (" + radius + "m)";
            case HUNT -> "Hunt " + (targetEntityId.isEmpty() ? "Hostiles" : shortId(targetEntityId));
            case CLEAR_AREA -> "Clear Area (" + radius + "m)";
            case DEPOSIT -> "Deposit to Chest";
        };
    }

    private static String shortId(String id) {
        if (id == null || id.isEmpty()) return "Items";
        int colon = id.indexOf(':');
        return (colon >= 0 ? id.substring(colon + 1) : id).replace('_', ' ');
    }

    public ServantTaskType getType() { return type; }
    public void setType(ServantTaskType type) { this.type = type; }
    public String getTargetItemId() { return targetItemId; }
    public void setTargetItemId(String targetItemId) { this.targetItemId = targetItemId == null ? "" : targetItemId; }
    public String getTargetEntityId() { return targetEntityId; }
    public void setTargetEntityId(String targetEntityId) { this.targetEntityId = targetEntityId == null ? "" : targetEntityId; }
    public FarmType getFarmType() { return farmType; }
    public void setFarmType(FarmType farmType) { this.farmType = farmType; }
    public @Nullable BlockPos getTargetPos() { return targetPos; }
    public void setTargetPos(@Nullable BlockPos targetPos) { this.targetPos = targetPos; }
    public int getRadius() { return radius; }
    public void setRadius(int radius) { this.radius = Math.max(2, Math.min(64, radius)); }
    public int getTargetCount() { return targetCount; }
    public void setTargetCount(int targetCount) { this.targetCount = Math.max(0, targetCount); }
    public int getProgressCurrent() { return progressCurrent; }
    public void setProgressCurrent(int progressCurrent) { this.progressCurrent = Math.max(0, progressCurrent); }
    public int getProgressTotal() { return progressTotal; }
    public void setProgressTotal(int progressTotal) { this.progressTotal = Math.max(0, progressTotal); }
    public boolean isAutoGatherMaterials() { return autoGatherMaterials; }
    public void setAutoGatherMaterials(boolean autoGatherMaterials) { this.autoGatherMaterials = autoGatherMaterials; }
    public boolean isDeliverToOwner() { return deliverToOwner; }
    public void setDeliverToOwner(boolean deliverToOwner) { this.deliverToOwner = deliverToOwner; }
    public boolean isDepositToChest() { return depositToChest; }
    public void setDepositToChest(boolean depositToChest) { this.depositToChest = depositToChest; }
    public boolean isAttackHostiles() { return attackHostiles; }
    public void setAttackHostiles(boolean attackHostiles) { this.attackHostiles = attackHostiles; }
    public boolean isAttackNeutrals() { return attackNeutrals; }
    public void setAttackNeutrals(boolean attackNeutrals) { this.attackNeutrals = attackNeutrals; }
    public String getRawCommand() { return rawCommand; }
    public void setRawCommand(String rawCommand) { this.rawCommand = rawCommand == null ? "" : rawCommand; }
}
