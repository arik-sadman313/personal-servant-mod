package com.servantmod.client;

import com.servantmod.network.ClientboundServantListPayload;
import net.minecraft.client.Minecraft;

/**
 * Client-only packet dispatcher so dedicated servers never load Screen classes.
 */
public final class ClientPacketHandler {
    private ClientPacketHandler() {}

    public static void handleServantList(ClientboundServantListPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ServantControllerScreen screen) {
            screen.updateData(payload);
        } else {
            mc.setScreen(new ServantControllerScreen(payload));
        }
    }
}
