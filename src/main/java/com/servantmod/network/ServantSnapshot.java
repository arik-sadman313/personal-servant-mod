package com.servantmod.network;

import com.servantmod.data.ServantWorldData;
import com.servantmod.entity.ServantEntity;
import com.servantmod.entity.ServantInventory;
import com.servantmod.task.ServantTask;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Lightweight immutable snapshot of a Servant's state sent to the Servant Controller GUI.
 */
public record ServantSnapshot(
        UUID servantUuid,
        int servantNumber,
        String name,
        boolean loaded,
        BlockPos pos,
        String dimension,
        float health,
        float maxHealth,
        String taskType,
        String taskSummary,
        String statusMessage,
        int progressCurrent,
        int progressTotal,
        int queueSize,
        String queuedSummary,
        Optional<BlockPos> storagePos,
        Optional<BlockPos> workPos,
        int blocksMined,
        int blocksPlaced,
        int itemsCollected,
        int mobsDefeated,
        int usedSlots,
        String inventorySummary
) {
    public static final StreamCodec<ByteBuf, ServantSnapshot> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ServantSnapshot decode(ByteBuf buf) {
            return new ServantSnapshot(
                    UUIDUtil.STREAM_CODEC.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.BOOL.decode(buf),
                    BlockPos.STREAM_CODEC.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.FLOAT.decode(buf),
                    ByteBufCodecs.FLOAT.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf),
                    ByteBufCodecs.optional(BlockPos.STREAM_CODEC).decode(buf),
                    ByteBufCodecs.optional(BlockPos.STREAM_CODEC).decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.VAR_INT.decode(buf),
                    ByteBufCodecs.STRING_UTF8.decode(buf)
            );
        }

        @Override
        public void encode(ByteBuf buf, ServantSnapshot s) {
            UUIDUtil.STREAM_CODEC.encode(buf, s.servantUuid);
            ByteBufCodecs.VAR_INT.encode(buf, s.servantNumber);
            ByteBufCodecs.STRING_UTF8.encode(buf, s.name);
            ByteBufCodecs.BOOL.encode(buf, s.loaded);
            BlockPos.STREAM_CODEC.encode(buf, s.pos);
            ByteBufCodecs.STRING_UTF8.encode(buf, s.dimension);
            ByteBufCodecs.FLOAT.encode(buf, s.health);
            ByteBufCodecs.FLOAT.encode(buf, s.maxHealth);
            ByteBufCodecs.STRING_UTF8.encode(buf, s.taskType);
            ByteBufCodecs.STRING_UTF8.encode(buf, s.taskSummary);
            ByteBufCodecs.STRING_UTF8.encode(buf, s.statusMessage);
            ByteBufCodecs.VAR_INT.encode(buf, s.progressCurrent);
            ByteBufCodecs.VAR_INT.encode(buf, s.progressTotal);
            ByteBufCodecs.VAR_INT.encode(buf, s.queueSize);
            ByteBufCodecs.STRING_UTF8.encode(buf, s.queuedSummary);
            ByteBufCodecs.optional(BlockPos.STREAM_CODEC).encode(buf, s.storagePos);
            ByteBufCodecs.optional(BlockPos.STREAM_CODEC).encode(buf, s.workPos);
            ByteBufCodecs.VAR_INT.encode(buf, s.blocksMined);
            ByteBufCodecs.VAR_INT.encode(buf, s.blocksPlaced);
            ByteBufCodecs.VAR_INT.encode(buf, s.itemsCollected);
            ByteBufCodecs.VAR_INT.encode(buf, s.mobsDefeated);
            ByteBufCodecs.VAR_INT.encode(buf, s.usedSlots);
            ByteBufCodecs.STRING_UTF8.encode(buf, s.inventorySummary);
        }
    };

    public static ServantSnapshot fromEntity(ServantEntity e) {
        ServantInventory inv = e.getInventory();
        int used = 0;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()) {
                used++;
                counts.merge(st.getHoverName().getString(), st.getCount(), Integer::sum);
            }
        }
        StringBuilder invText = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (shown >= 6) {
                invText.append(", +").append(counts.size() - 6).append(" more");
                break;
            }
            if (shown > 0) invText.append(", ");
            invText.append(entry.getValue()).append("x ").append(entry.getKey());
            shown++;
        }

        StringBuilder queueText = new StringBuilder();
        var queued = e.getQueuedTasks();
        for (int i = 0; i < Math.min(4, queued.size()); i++) {
            if (i > 0) queueText.append(" -> ");
            queueText.append(queued.get(i).describeShort());
        }
        if (queued.size() > 4) {
            queueText.append(" (+").append(queued.size() - 4).append(")");
        }

        return new ServantSnapshot(
                e.getUUID(),
                e.getServantNumber(),
                e.getServantName(),
                true,
                e.blockPosition(),
                e.level().dimension().location().toString(),
                e.getHealth(),
                e.getMaxHealth(),
                e.getCurrentTask().getType().name(),
                e.getCurrentTask().describeShort(),
                e.getStatusMessage(),
                e.getCurrentTask().getProgressCurrent(),
                e.getCurrentTask().getProgressTotal(),
                queued.size(),
                queueText.toString(),
                Optional.ofNullable(e.getStoragePos()),
                Optional.ofNullable(e.getWorkPos()),
                e.getBlocksMined(),
                e.getBlocksPlaced(),
                e.getItemsCollected(),
                e.getMobsDefeated(),
                used,
                invText.length() == 0 ? "Empty" : invText.toString()
        );
    }

    public static ServantSnapshot fromRecord(ServantWorldData.ServantRecord rec) {
        return new ServantSnapshot(
                rec.servantUuid(),
                rec.servantNumber(),
                rec.name(),
                false,
                rec.lastPos(),
                rec.dimensionId(),
                rec.health(),
                rec.maxHealth(),
                rec.taskType(),
                rec.taskSummary(),
                rec.statusMessage() + " (Unloaded)",
                rec.progressCurrent(),
                rec.progressTotal(),
                0,
                "",
                rec.storagePos(),
                rec.workPos(),
                0, 0, 0, 0, 0,
                "Unloaded"
        );
    }
}
