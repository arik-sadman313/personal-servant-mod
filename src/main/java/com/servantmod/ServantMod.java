package com.servantmod;

import com.mojang.logging.LogUtils;
import com.servantmod.registry.ModEntityTypes;
import com.servantmod.registry.ModItems;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * Main entrypoint for the Personal Servant mod (NeoForge 1.21.1).
 */
@Mod(ServantMod.MODID)
public class ServantMod {
    public static final String MODID = "servantmod";
    public static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> SERVANT_TAB = CREATIVE_TABS.register(
            "servant_tab",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup." + MODID))
                    .withTabsBefore(CreativeModeTabs.TOOLS_AND_UTILITIES)
                    .icon(() -> ModItems.SERVANT_CONTROLLER.get().getDefaultInstance())
                    .displayItems((parameters, output) -> {
                        output.accept(ModItems.SERVANT_CONTROLLER.get());
                        output.accept(ModItems.SERVANT_CONTRACT.get());
                    })
                    .build()
    );

    public ServantMod(IEventBus modEventBus, ModContainer modContainer) {
        ModItems.ITEMS.register(modEventBus);
        ModEntityTypes.ENTITY_TYPES.register(modEventBus);
        CREATIVE_TABS.register(modEventBus);
        LOGGER.info("Personal Servant mod initialized (NeoForge 1.21.1)");
    }
}
