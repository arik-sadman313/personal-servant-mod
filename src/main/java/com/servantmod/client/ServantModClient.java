package com.servantmod.client;

import com.servantmod.ServantMod;
import com.servantmod.registry.ModEntityTypes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Client-only mod entrypoint and entity renderer registration.
 */
@Mod(value = ServantMod.MODID, dist = Dist.CLIENT)
@EventBusSubscriber(modid = ServantMod.MODID, value = Dist.CLIENT)
public class ServantModClient {
    @SubscribeEvent
    public static void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntityTypes.SERVANT.get(), ServantRenderer::new);
    }
}
