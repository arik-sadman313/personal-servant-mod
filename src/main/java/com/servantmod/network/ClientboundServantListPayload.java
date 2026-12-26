package com.servantmod.network;

import com.servantmod.ServantMod;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Server-to-client snapshot of all Servants belonging to the player, plus current looked-at block context.
 */
public record ClientboundServantListPayload(
        List<ServantSnapshot> servants,
        Optional<UUID> focusServantUuid,
        BlockPos playerPos,
        BlockPos lookedAtPos,
        boolean lookedAtIsStorage
) implements CustomPacketPayload {
    public static final Type<ClientboundServantListPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(ServantMod.MODID, "servant_list"));

    public static final StreamCodec<ByteBuf, ClientboundServantListPayload> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ClientboundServantListPayload decode(ByteBuf buf) {
            List<ServantSnapshot> list = ServantSnapshot.STREAM_CODEC.apply(ByteBufCodecs.list()).decode(buf);
            Optional<UUID> focus = ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC).decode(buf);
            BlockPos pPos = BlockPos.STREAM_CODEC.decode(buf);
            BlockPos lookPos = BlockPos.STREAM_CODEC.decode(buf);
            boolean isStorage = ByteBufCodecs.BOOL.decode(buf);
            return new ClientboundServantListPayload(list, focus, pPos, lookPos, isStorage);
        }

        @Override
        public void encode(ByteBuf buf, ClientboundServantListPayload p) {
            ServantSnapshot.STREAM_CODEC.apply(ByteBufCodecs.list()).encode(buf, p.servants);
            ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC).encode(buf, p.focusServantUuid);
            BlockPos.STREAM_CODEC.encode(buf, p.playerPos);
            BlockPos.STREAM_CODEC.encode(buf, p.lookedAtPos);
            ByteBufCodecs.BOOL.encode(buf, p.lookedAtIsStorage);
        }
    };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
