package com.servantmod.client;

import com.servantmod.ServantMod;
import com.servantmod.entity.ServantEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;

/**
 * Client renderer for {@link ServantEntity} (NeoForge 1.21.1), rendering a humanoid steward model
 * with held tools/weapons and equipped armor.
 */
public class ServantRenderer extends HumanoidMobRenderer<ServantEntity, HumanoidModel<ServantEntity>> {
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(ServantMod.MODID, "textures/entity/servant.png");

    public ServantRenderer(EntityRendererProvider.Context context) {
        super(context, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
        this.addLayer(new HumanoidArmorLayer<>(
                this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager()
        ));
    }

    @Override
    public ResourceLocation getTextureLocation(ServantEntity entity) {
        return TEXTURE;
    }
}
