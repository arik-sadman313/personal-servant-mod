package com.servantmod.network;

import com.servantmod.ServantMod;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * Client-to-server command payload issued from the Servant Controller GUI.
 */
public record ServerboundServantCommandPayload(
        Action action,
        UUID servantUuid,
        String textParam,
        BlockPos posParam,
        int intParam,
        boolean flag1,
        boolean flag2
) implements CustomPacketPayload {
    public enum Action {
        REQUEST_REFRESH,
        RENAME,
        FREEFORM_COMMAND,
        SET_IDLE,
        SET_FOLLOW,
        SET_GUARD,
        SET_GATHER,
        SET_BUILD_FARM,
        SET_WORK_FARM,
        SET_HUNT,
        SET_CLEAR,
        SET_DEPOSIT,
        LINK_STORAGE,
        RECALL_HERE,
        OPEN_INVENTORY
    }

    public static final Type<ServerboundServantCommandPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(ServantMod.MODID, "servant_command"));

    public static final StreamCodec<ByteBuf, ServerboundServantCommandPayload> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ServerboundServantCommandPayload decode(ByteBuf buf) {
            Action action = Action.values()[Math.max(0, Math.min(Action.values().length - 1, ByteBufCodecs.VAR_INT.decode(buf)))];
            UUID id = UUIDUtil.STREAM_CODEC.decode(buf);
            String text = ByteBufCodecs.STRING_UTF8.decode(buf);
            BlockPos pos = BlockPos.STREAM_CODEC.decode(buf);
            int intP = ByteBufCodecs.VAR_INT.decode(buf);
            boolean f1 = ByteBufCodecs.BOOL.decode(buf);
            boolean f2 = ByteBufCodecs.BOOL.decode(buf);
            return new ServerboundServantCommandPayload(action, id, text, pos, intP, f1, f2);
        }

        @Override
        public void encode(ByteBuf buf, ServerboundServantCommandPayload p) {
            ByteBufCodecs.VAR_INT.encode(buf, p.action.ordinal());
            UUIDUtil.STREAM_CODEC.encode(buf, p.servantUuid);
            ByteBufCodecs.STRING_UTF8.encode(buf, p.textParam);
            BlockPos.STREAM_CODEC.encode(buf, p.posParam);
            ByteBufCodecs.VAR_INT.encode(buf, p.intParam);
            ByteBufCodecs.BOOL.encode(buf, p.flag1);
            ByteBufCodecs.BOOL.encode(buf, p.flag2);
        }
    };

    private static final UUID ZERO_UUID = new UUID(0L, 0L);

    public static ServerboundServantCommandPayload requestRefresh() {
        return new ServerboundServantCommandPayload(Action.REQUEST_REFRESH, ZERO_UUID, "", BlockPos.ZERO, 0, false, false);
    }

    public static ServerboundServantCommandPayload simple(Action action, UUID servantUuid) {
        return new ServerboundServantCommandPayload(action, servantUuid, "", BlockPos.ZERO, 0, false, false);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
