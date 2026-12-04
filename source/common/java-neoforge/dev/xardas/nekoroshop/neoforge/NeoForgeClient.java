package dev.xardas.nekoroshop.neoforge;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

import dev.xardas.nekoroshop.NekoroShop;
import dev.xardas.nekoroshop.client.ClientShop;
import dev.xardas.nekoroshop.client.ShopScreen;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** NeoForge client events, connected to the shared client code. */
public final class NeoForgeClient {
    private NeoForgeClient() { }

    public static void init(IEventBus modBus) {
        dev.xardas.nekoroshop.api.ShopClientApi.register();
        modBus.addListener((RegisterMenuScreensEvent event) -> event.register(NekoroShop.MENU.get(), ShopScreen::new));
        var bus = net.neoforged.neoforge.common.NeoForge.EVENT_BUS;
        bus.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) -> ClientShop.reset());
    }
}
