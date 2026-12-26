package com.servantmod.registry;

import com.servantmod.ServantMod;
import com.servantmod.item.ServantContractItem;
import com.servantmod.item.ServantControllerItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Central item registry for the Personal Servant mod.
 */
public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ServantMod.MODID);

    public static final DeferredItem<ServantControllerItem> SERVANT_CONTROLLER = ITEMS.registerItem(
            "servant_controller",
            ServantControllerItem::new,
            new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON)
    );

    public static final DeferredItem<ServantContractItem> SERVANT_CONTRACT = ITEMS.registerItem(
            "servant_contract",
            ServantContractItem::new,
            new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON)
    );

    private ModItems() {}
}
