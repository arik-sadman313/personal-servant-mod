package com.servantmod.registry;

import com.servantmod.ServantMod;
import com.servantmod.entity.ServantEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registers custom entities and their base attributes.
 */
@EventBusSubscriber(modid = ServantMod.MODID)
public final class ModEntityTypes {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, ServantMod.MODID);

    public static final DeferredHolder<EntityType<?>, EntityType<ServantEntity>> SERVANT = ENTITY_TYPES.register(
            "servant",
            () -> EntityType.Builder.of(ServantEntity::new, MobCategory.MISC)
                    .sized(0.6f, 1.8f)
                    .eyeHeight(1.62f)
                    .clientTrackingRange(10)
                    .updateInterval(2)
                    .build(ResourceLocation.fromNamespaceAndPath(ServantMod.MODID, "servant").toString())
    );

    @SubscribeEvent
    public static void registerAttributes(EntityAttributeCreationEvent event) {
        event.put(SERVANT.get(), ServantEntity.createAttributes().build());
    }

    private ModEntityTypes() {}
}
