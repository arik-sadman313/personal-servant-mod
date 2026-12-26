package com.servantmod.item;

import com.servantmod.data.ServantWorldData;
import com.servantmod.entity.ServantEntity;
import com.servantmod.network.ModNetworking;
import com.servantmod.task.ServantStorageHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Primary Servant Controller item: right-clicking opens the Servant Controller GUI
 * listing all owned servants, their progress, and command controls.
 * Shift+Right-Clicking a storage chest binds it to nearby servants.
 */
public class ServantControllerItem extends Item {
    public ServantControllerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;

        BlockPos pos = context.getClickedPos();
        if (player.isShiftKeyDown() && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            if (ServantStorageHelper.isStorageBlock(serverLevel, pos)) {
                int updated = 0;
                for (ServantWorldData.ServantRecord rec : ServantWorldData.get(serverLevel.getServer()).getRecordsForOwner(player.getUUID())) {
                    ServantEntity servant = ServantWorldData.findLoadedServant(serverLevel.getServer(), rec.servantUuid());
                    if (servant != null) {
                        servant.setStoragePos(pos);
                        updated++;
                    }
                }
                serverPlayer.displayClientMessage(Component.literal(
                        "Linked chest at [" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + "] to " + updated + " active servant(s)."
                ), true);
                return InteractionResult.SUCCESS;
            }
        }
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            ModNetworking.sendServantSyncToPlayer(serverPlayer, null);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.add(Component.translatable("tooltip.servantmod.servant_controller"));
    }
}
