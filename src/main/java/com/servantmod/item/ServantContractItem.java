package com.servantmod.item;

import com.servantmod.data.ServantWorldData;
import com.servantmod.entity.ServantEntity;
import com.servantmod.registry.ModEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Craftable summoning scroll that spawns a personal Servant bound to the player
 * and automatically assigns sequential names ("Servant 1", "Servant 2", ...).
 */
public class ServantContractItem extends Item {
    public ServantContractItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;

        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }

        if (level instanceof ServerLevel serverLevel) {
            BlockPos spawnPos = context.getClickedPos().relative(context.getClickedFace());
            if (!level.getBlockState(spawnPos).isAir() || !level.getBlockState(spawnPos.above()).isAir()) {
                spawnPos = context.getClickedPos().above();
            }

            ServantEntity servant = ModEntityTypes.SERVANT.get().create(
                    serverLevel, null, spawnPos, MobSpawnType.SPAWN_EGG, false, false);
            if (servant == null) {
                return InteractionResult.FAIL;
            }

            ServantWorldData data = ServantWorldData.get(serverLevel.getServer());
            int number = data.allocateNextServantNumber(player.getUUID());
            String name = "Servant " + number;

            servant.setOwner(player);
            servant.setServantNumber(number);
            servant.setServantName(name);
            servant.setHomePos(spawnPos);
            servant.setPos(spawnPos.getX() + 0.5, spawnPos.getY(), spawnPos.getZ() + 0.5);
            servant.setYRot(player.getYRot() + 180.0f);

            serverLevel.addFreshEntity(servant);
            data.updateFromEntity(servant);

            serverLevel.playSound(null, spawnPos, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.15f);
            player.displayClientMessage(Component.literal("Summoned " + name + "! Use the Servant Controller to issue commands."), true);

            if (!player.getAbilities().instabuild) {
                context.getItemInHand().shrink(1);
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.add(Component.translatable("tooltip.servantmod.servant_contract"));
    }
}
