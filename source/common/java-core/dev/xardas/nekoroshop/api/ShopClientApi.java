package dev.xardas.nekoroshop.api;

import dev.xardas.nekorolibrary.client.NekoroMenus;
import dev.xardas.nekorolibrary.client.WaitMenu;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import dev.xardas.nekoroshop.client.ClientShop;

/** Client side only: for the menus of other Nekoro mods (found by name through reflection). Keep the names stable. */
public final class ShopClientApi {
    private ShopClientApi() { }

    /** The Shop menu: asks the server to open the shop window, which then goes back to parent. */
    public static Screen menu(Screen parent) {
        ClientShop.requestOpen();
        return new WaitMenu(net.minecraft.network.chat.Component.translatable("nekoro.menu.shop"), "shop", parent);
    }

    /** Whether this server opens the shop from the menus (shop.json "open_from_menu"). */
    public static boolean available() {
        return ClientShop.menuOn();
    }

    /** The inventory dot in the Nekoro menus' dot list: orange when own offers ran out, else 0. */
    public static int dotColor() {
        return ClientShop.menuOn() && ClientShop.expiredOwn() > 0 ? 0xFFFFAA30 : 0;
    }

    public static List<Component> dotTooltip() {
        int expired = ClientShop.expiredOwn();
        if (!ClientShop.menuOn() || expired <= 0) return List.of();
        return List.of(Component.translatable("gui.nekoroshop.dot.expired", expired).withStyle(ChatFormatting.GOLD));
    }

    /** Adds this mod's menu to the Nekoro menus (Nekoro Library); called from the client setup. */
    public static void register() {
        NekoroMenus.register(NekoroMenus.Menu.of("shop", 40, ShopClientApi::menu).available(ShopClientApi::available)
                .dot(ShopClientApi::dotColor, ShopClientApi::dotTooltip));
    }
}
