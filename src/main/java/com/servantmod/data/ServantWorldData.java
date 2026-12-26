package com.servantmod.data;

import com.servantmod.ServantMod;
import com.servantmod.entity.ServantEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Overworld SavedData index of all player-owned Servants so the Servant Controller
 * can display every Servant ("Servant 1", "Servant 2", ...) and their latest status
 * even across unloaded chunks or dimensions.
 */
public class ServantWorldData extends SavedData {
    private static final String DATA_NAME = ServantMod.MODID + "_servants";

    public record ServantRecord(
            UUID servantUuid,
            UUID ownerUuid,
            int servantNumber,
            String name,
            String dimensionId,
            BlockPos lastPos,
            String taskType,
            String taskSummary,
            String statusMessage,
            int progressCurrent,
            int progressTotal,
            float health,
            float maxHealth,
            Optional<BlockPos> storagePos,
            Optional<BlockPos> workPos
    ) {}

    public static final Factory<ServantWorldData> FACTORY = new Factory<>(ServantWorldData::new, ServantWorldData::load);

    private final Map<UUID, Integer> nextIndexByOwner = new HashMap<>();
    private final Map<UUID, ServantRecord> records = new HashMap<>();

    public ServantWorldData() {}

    public static ServantWorldData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag nextTag = new CompoundTag();
        for (Map.Entry<UUID, Integer> e : nextIndexByOwner.entrySet()) {
            nextTag.putInt(e.getKey().toString(), e.getValue());
        }
        tag.put("NextIndexByOwner", nextTag);

        ListTag list = new ListTag();
        for (ServantRecord rec : records.values()) {
            CompoundTag r = new CompoundTag();
            r.putUUID("ServantUuid", rec.servantUuid());
            r.putUUID("OwnerUuid", rec.ownerUuid());
            r.putInt("ServantNumber", rec.servantNumber());
            r.putString("Name", rec.name());
            r.putString("Dimension", rec.dimensionId());
            r.put("LastPos", NbtUtils.writeBlockPos(rec.lastPos()));
            r.putString("TaskType", rec.taskType());
            r.putString("TaskSummary", rec.taskSummary());
            r.putString("StatusMessage", rec.statusMessage());
            r.putInt("ProgressCurrent", rec.progressCurrent());
            r.putInt("ProgressTotal", rec.progressTotal());
            r.putFloat("Health", rec.health());
            r.putFloat("MaxHealth", rec.maxHealth());
            rec.storagePos().ifPresent(p -> r.put("StoragePos", NbtUtils.writeBlockPos(p)));
            rec.workPos().ifPresent(p -> r.put("WorkPos", NbtUtils.writeBlockPos(p)));
            list.add(r);
        }
        tag.put("Records", list);
        return tag;
    }

    public static ServantWorldData load(CompoundTag tag, HolderLookup.Provider registries) {
        ServantWorldData data = new ServantWorldData();
        CompoundTag nextTag = tag.getCompound("NextIndexByOwner");
        for (String key : nextTag.getAllKeys()) {
            try {
                data.nextIndexByOwner.put(UUID.fromString(key), nextTag.getInt(key));
            } catch (IllegalArgumentException ignored) {}
        }

        ListTag list = tag.getList("Records", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag r = list.getCompound(i);
            if (!r.hasUUID("ServantUuid") || !r.hasUUID("OwnerUuid")) continue;
            ServantRecord rec = new ServantRecord(
                    r.getUUID("ServantUuid"),
                    r.getUUID("OwnerUuid"),
                    r.getInt("ServantNumber"),
                    r.getString("Name"),
                    r.getString("Dimension"),
                    NbtUtils.readBlockPos(r, "LastPos").orElse(BlockPos.ZERO),
                    r.getString("TaskType"),
                    r.getString("TaskSummary"),
                    r.getString("StatusMessage"),
                    r.getInt("ProgressCurrent"),
                    r.getInt("ProgressTotal"),
                    r.contains("Health") ? r.getFloat("Health") : 30.0f,
                    r.contains("MaxHealth") ? r.getFloat("MaxHealth") : 30.0f,
                    NbtUtils.readBlockPos(r, "StoragePos"),
                    NbtUtils.readBlockPos(r, "WorkPos")
            );
            data.records.put(rec.servantUuid(), rec);
        }
        return data;
    }

    public synchronized int allocateNextServantNumber(UUID ownerUuid) {
        int next = nextIndexByOwner.getOrDefault(ownerUuid, 1);
        nextIndexByOwner.put(ownerUuid, next + 1);
        setDirty();
        return next;
    }

    public synchronized void updateFromEntity(ServantEntity servant) {
        UUID owner = servant.getOwnerUuid();
        if (owner == null) return;
        ServantRecord record = new ServantRecord(
                servant.getUUID(),
                owner,
                servant.getServantNumber(),
                servant.getServantName(),
                servant.level().dimension().location().toString(),
                servant.blockPosition(),
                servant.getCurrentTask().getType().name(),
                servant.getCurrentTask().describeShort(),
                servant.getStatusMessage(),
                servant.getCurrentTask().getProgressCurrent(),
                servant.getCurrentTask().getProgressTotal(),
                servant.getHealth(),
                servant.getMaxHealth(),
                Optional.ofNullable(servant.getStoragePos()),
                Optional.ofNullable(servant.getWorkPos())
        );
        records.put(servant.getUUID(), record);
        setDirty();
    }

    public synchronized void removeServant(UUID servantUuid) {
        if (records.remove(servantUuid) != null) {
            setDirty();
        }
    }

    public synchronized List<ServantRecord> getRecordsForOwner(UUID ownerUuid) {
        List<ServantRecord> list = new ArrayList<>();
        for (ServantRecord rec : records.values()) {
            if (rec.ownerUuid().equals(ownerUuid)) {
                list.add(rec);
            }
        }
        list.sort(Comparator.comparingInt(ServantRecord::servantNumber).thenComparing(ServantRecord::name));
        return list;
    }

    public synchronized @Nullable ServantRecord getRecord(UUID servantUuid) {
        return records.get(servantUuid);
    }

    public static @Nullable ServantEntity findLoadedServant(MinecraftServer server, UUID servantUuid) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(servantUuid);
            if (entity instanceof ServantEntity servant && servant.isAlive()) {
                return servant;
            }
        }
        return null;
    }
}
