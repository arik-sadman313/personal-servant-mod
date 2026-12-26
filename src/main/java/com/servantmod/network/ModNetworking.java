package com.servantmod.network;

import com.servantmod.ServantMod;
import com.servantmod.data.ServantWorldData;
import com.servantmod.entity.ServantEntity;
import com.servantmod.task.CustomCommandParser;
import com.servantmod.task.FarmType;
import com.servantmod.task.ServantStorageHelper;
import com.servantmod.task.ServantTask;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers custom payloads and validates/executes Servant Controller commands on the server.
 */
@EventBusSubscriber(modid = ServantMod.MODID)
public final class ModNetworking {
    private ModNetworking() {}

    @SubscribeEvent
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(
                ClientboundServantListPayload.TYPE,
                ClientboundServantListPayload.STREAM_CODEC,
                ModNetworking::handleClientSync
        );
        registrar.playToServer(
                ServerboundServantCommandPayload.TYPE,
                ServerboundServantCommandPayload.STREAM_CODEC,
                ModNetworking::handleServerCommand
        );
    }

    private static void handleClientSync(ClientboundServantListPayload payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> com.servantmod.client.ClientPacketHandler.handleServantList(payload));
    }

    private static void handleServerCommand(ServerboundServantCommandPayload payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (payload.action() == ServerboundServantCommandPayload.Action.REQUEST_REFRESH) {
                sendServantSyncToPlayer(player, null);
                return;
            }

            ServerLevel level = player.serverLevel();
            MinecraftServer server = level.getServer();
            ServantEntity servant = ServantWorldData.findLoadedServant(server, payload.servantUuid());
            if (servant == null) {
                player.displayClientMessage(Component.literal("Servant is currently in an unloaded area. Move closer to command them."), true);
                sendServantSyncToPlayer(player, payload.servantUuid());
                return;
            }
            if (!servant.isOwnedBy(player)) {
                player.displayClientMessage(Component.literal("You do not own this Servant."), true);
                return;
            }

            switch (payload.action()) {
                case RENAME -> {
                    servant.setServantName(payload.textParam());
                    player.displayClientMessage(Component.literal("Renamed servant to " + servant.getServantName()), true);
                }
                case FREEFORM_COMMAND -> {
                    BlockPos fallback = payload.posParam().equals(BlockPos.ZERO)
                            ? (CustomCommandParser.detectFarmType(payload.textParam().toLowerCase()) != null
                                    ? suggestBuildOrigin(player)
                                    : player.blockPosition())
                            : payload.posParam();
                    boolean ok = servant.issueFreeformCommand(payload.textParam(), fallback);
                    if (!ok) {
                        player.displayClientMessage(Component.literal("Could not understand command: \"" + payload.textParam() + "\""), true);
                    }
                }
                case SET_IDLE -> servant.assignTask(ServantTask.idle(), true);
                case SET_FOLLOW -> servant.assignTask(ServantTask.follow(), true);
                case SET_GUARD -> {
                    BlockPos anchor = payload.posParam().equals(BlockPos.ZERO) ? servant.blockPosition() : payload.posParam();
                    servant.assignTask(ServantTask.guard(anchor, payload.intParam(), payload.flag1(), payload.flag2()), true);
                }
                case SET_GATHER -> {
                    String raw = payload.textParam().trim().toLowerCase(java.util.Locale.ROOT);
                    String itemId;
                    if (raw.equals("fish") || raw.equals("fishes") || raw.equals("go fishing") || raw.equals("catch fish")) {
                        itemId = "fish";
                    } else if (raw.equals("log") || raw.equals("logs") || raw.equals("wood") || raw.equals("tree") || raw.equals("trees")) {
                        itemId = "logs";
                    } else {
                        Item resolved = CustomCommandParser.resolveItem(payload.textParam());
                        itemId = resolved != Items.AIR
                                ? BuiltInRegistries.ITEM.getKey(resolved).toString()
                                : payload.textParam();
                    }
                    servant.assignTask(ServantTask.gather(itemId, payload.intParam(), payload.flag1(), payload.flag2()), true);
                }
                case SET_BUILD_FARM -> {
                    FarmType farmType = FarmType.ZOMBIE_FARM;
                    try {
                        farmType = FarmType.valueOf(payload.textParam());
                    } catch (IllegalArgumentException ignored) {
                        FarmType detected = CustomCommandParser.detectFarmType(payload.textParam().toLowerCase());
                        if (detected != null) farmType = detected;
                    }
                    BlockPos origin = payload.posParam().equals(BlockPos.ZERO) ? suggestBuildOrigin(player) : payload.posParam();
                    servant.assignTask(ServantTask.buildFarm(farmType, origin, payload.flag1()), true);
                }
                case SET_WORK_FARM -> {
                    BlockPos anchor = payload.posParam().equals(BlockPos.ZERO)
                            ? (servant.getWorkPos() != null ? servant.getWorkPos() : player.blockPosition())
                            : payload.posParam();
                    servant.assignTask(ServantTask.workFarm(anchor, Math.max(8, payload.intParam()), payload.flag1()), true);
                }
                case SET_HUNT -> {
                    String entityId = CustomCommandParser.resolveEntityId(payload.textParam().toLowerCase());
                    servant.assignTask(ServantTask.hunt(entityId, payload.intParam(), payload.flag1()), true);
                }
                case SET_CLEAR -> {
                    BlockPos origin = payload.posParam().equals(BlockPos.ZERO) ? suggestBuildOrigin(player) : payload.posParam();
                    servant.assignTask(ServantTask.clearArea(origin, Math.max(2, payload.intParam())), true);
                }
                case SET_DEPOSIT -> {
                    BlockPos chest = payload.posParam().equals(BlockPos.ZERO) ? servant.getStoragePos() : payload.posParam();
                    servant.assignTask(ServantTask.deposit(chest), true);
                }
                case LINK_STORAGE -> {
                    BlockPos pos = payload.posParam();
                    if (servant.level() instanceof ServerLevel sLevel && ServantStorageHelper.isStorageBlock(sLevel, pos)) {
                        servant.setStoragePos(pos);
                        player.displayClientMessage(Component.literal("Linked storage chest to " + servant.getServantName()), true);
                    } else {
                        player.displayClientMessage(Component.literal("Target block is not a chest or container."), true);
                    }
                }
                case RECALL_HERE -> {
                    BlockPos target = player.blockPosition();
                    servant.teleportTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
                    servant.getNavigation().stop();
                    player.displayClientMessage(Component.literal("Recalled " + servant.getServantName() + " to your position."), true);
                }
                case OPEN_INVENTORY -> {
                    player.openMenu(new SimpleMenuProvider(
                            (id, playerInv, p) -> ChestMenu.threeRows(id, playerInv, servant.getInventory()),
                            Component.literal(servant.getServantName() + " Inventory")
                    ));
                    return;
                }
                case REQUEST_REFRESH -> {}
            }

            ServantWorldData.get(server).updateFromEntity(servant);
            sendServantSyncToPlayer(player, servant.getUUID());
        });
    }

    public static void sendServantSyncToPlayer(ServerPlayer player, @Nullable UUID focusServantUuid) {
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level.getServer();
        ServantWorldData data = ServantWorldData.get(server);
        List<ServantWorldData.ServantRecord> records = data.getRecordsForOwner(player.getUUID());

        List<ServantSnapshot> snapshots = new ArrayList<>(records.size());
        for (ServantWorldData.ServantRecord rec : records) {
            ServantEntity loaded = ServantWorldData.findLoadedServant(server, rec.servantUuid());
            if (loaded != null) {
                data.updateFromEntity(loaded);
                snapshots.add(ServantSnapshot.fromEntity(loaded));
            } else {
                snapshots.add(ServantSnapshot.fromRecord(rec));
            }
        }

        // Raycast looked-at block up to 24 blocks so GUI offers 1-click "Looked-at Pos" and "Link Chest"
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        BlockHitResult hit = level.clip(new ClipContext(
                eye,
                eye.add(look.scale(24.0)),
                ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE,
                player
        ));
        BlockPos lookedAtPos = hit.getType() == HitResult.Type.BLOCK
                ? hit.getBlockPos()
                : player.blockPosition();
        boolean isStorage = hit.getType() == HitResult.Type.BLOCK && ServantStorageHelper.isStorageBlock(level, lookedAtPos);

        PacketDistributor.sendToPlayer(player, new ClientboundServantListPayload(
                snapshots,
                Optional.ofNullable(focusServantUuid),
                player.blockPosition(),
                lookedAtPos,
                isStorage
        ));
    }

    private static BlockPos suggestBuildOrigin(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        BlockPos cand = player.blockPosition().relative(player.getDirection(), 3);
        int drops = 0;
        while (drops < 3 && cand.getY() > level.getMinBuildHeight() + 1
                && level.getBlockState(cand.below()).canBeReplaced()) {
            cand = cand.below();
            drops++;
        }
        return cand;
    }
}
