package dev.xardas.nekoroshop.client;

import dev.xardas.nekorolibrary.client.FlatButton;
import dev.xardas.nekorolibrary.client.NekoroContainerMenu;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import org.lwjgl.glfw.GLFW;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import dev.xardas.nekoroshop.Inventories;
import dev.xardas.nekoroshop.NekoroShop;
import dev.xardas.nekoroshop.Payloads;
import dev.xardas.nekoroshop.ShopMenu;
import dev.xardas.nekoroshop.ShopService;

/**
 * The shop in the frame of the Nekoro menus. Top: the balance (or the last message) and square buttons for the four
 * parts of the shop (Buy and Sell with the server, Market and My Shop with players), sorting, and Edit for operators.
 * Content: price range and search, the category row, the grid of items and the player's inventory at the bottom.
 * A click on an item, in the shop or in the inventory, opens a ShopDialog with the amount and the price.
 */
public final class ShopScreen extends NekoroContainerMenu<ShopMenu> {
    private static final int DIM_COLOR = 0xB0101010;
    /** Own offers on the Market; offers whose time ran out (seen only by their seller). */
    private static final int OWN_COLOR = 0xFFB04CFF, EXPIRED_COLOR = 0xFF000000;
    private static final ResourceLocation FIELD = NekoroShop.id("field");
    private static final int FIELD_H = 14, SCROLL_W = 8;

    private enum Mode { BUY, SELL, MARKET, MY_SHOP }

    private enum Sort { SHOP, NEWEST, OLDEST, NAME, PRICE_LOW, PRICE_HIGH, MOD }

    private static final ItemStack[] MODE_ICONS = {
            new ItemStack(Items.CHEST), new ItemStack(Items.HOPPER), new ItemStack(Items.BELL), new ItemStack(Items.BARREL) };

    /** The server shop has its own order; the market sorts by when offers were listed instead. */
    private static final Sort[] SERVER_SORTS = { Sort.SHOP, Sort.NAME, Sort.PRICE_LOW, Sort.PRICE_HIGH, Sort.MOD };
    private static final Sort[] MARKET_SORTS = { Sort.NEWEST, Sort.OLDEST, Sort.NAME, Sort.PRICE_LOW, Sort.PRICE_HIGH, Sort.MOD };

    // kept while the game runs
    private static Mode mode = Mode.BUY;
    private static Sort serverSort = Sort.SHOP, marketSort = Sort.NEWEST;
    private static String query = "", fromText = "", toText = "";

    private boolean editing;
    private ShopDialog dialog;
    private EditBox search, fromBox, toBox;
    private CategoryBar bar;
    private int barRules = -1;
    /** What the top buttons show; they are made again when it changes. */
    private String buttonsKey = "";

    /** One item in the grid: a server shop entry (index in its list) or a market offer. */
    private record Row(ItemStack stack, int index, Payloads.Entry entry, Payloads.Offer offer, long price, long order,
                       String name, String mod) { }

    private final List<Row> shown = new ArrayList<>();
    private String shownKey = "";
    private int scrollRow;
    private boolean draggingScroll;
    // the grid, in screen coordinates
    private int gridX, gridY, columns = 1, rows = 1;

    public ShopScreen(ShopMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, "shop");
    }

    static String key(String name) {
        return "gui." + NekoroShop.MOD_ID + "." + name;
    }

    private static MutableComponent t(String name, Object... args) {
        return Component.translatable(key(name), args);
    }

    // ---- layout

    /** The inventory sits at the bottom of the content, centered; its slots are placed from leftPos and topPos. */
    @Override
    protected void placeWindow() {
        placeInventory(ShopMenu.INVENTORY_X, ShopMenu.HOTBAR_Y, 0);
    }

    private int inventoryTop() {
        return topPos + ShopMenu.INVENTORY_Y;
    }

    @Override
    protected void initMenu() {
        // the switches in the right panel
        addRightButton(new FlatButton(0, 0, 0, 0, t("sort", t("sort." + name(sort()))), b -> cycleSort()));
        if (operator() && (mode == Mode.BUY || mode == Mode.SELL)) {
            FlatButton edit = addRightButton(new FlatButton(0, 0, 0, 0, t("edit"), b -> {
                editing = !editing;
                b.selected = editing;
            }));
            edit.setTooltip(net.minecraft.client.gui.components.Tooltip.create(t("edit.tooltip")));
            edit.selected = editing;
        }
        // top buttons, right to left after the X: the parts of the shop (Buy leftmost)
        Mode[] modes = Mode.values();
        for (int i = modes.length - 1; i >= 0; i--) {
            Mode m = modes[i];
            if (!(m == Mode.BUY || m == Mode.SELL || marketOn())) continue;
            FlatButton b = addTopButton(topIcon(MODE_ICONS[i], modeTooltip(m), button -> switchMode(m)));
            b.selected = m == mode;
        }
        buttonsKey = buttonsKey();

        int x = contentLeft(), y = contentTop();
        fromBox = textBox(x, y, 40, 12, fromText, "from", text -> fromText = text);
        toBox = textBox(x + 50, y, 40, 12, toText, "to", text -> toText = text);
        fromBox.setFilter(text -> text.chars().allMatch(Character::isDigit));
        toBox.setFilter(text -> text.chars().allMatch(Character::isDigit));
        search = textBox(x + 100, y, Math.min(160, contentWidth() - 100), 50, query, "search", text -> query = text);

        bar = new CategoryBar(t("category.all"), NekoroShop.id("textures/gui/category_all.png"));
        bar.init(x, y + FIELD_H + 4, contentWidth(), this::addRenderableWidget);
        bar.onSelect(() -> scrollRow = 0);
        barRules = -1;
        shownKey = "";

        gridX = x + 1;
        gridY = y + FIELD_H + 4 + CategoryBar.SIZE + 5;
        columns = Math.max(1, (contentWidth() - SCROLL_W - 4) / 18);
        rows = Math.max(1, (inventoryTop() - 14 - gridY) / 18);
        if (dialog != null) layoutDialog();
    }

    @Override
    protected boolean rightPanel() {
        return true;
    }

    private static FlatButton topIcon(ItemStack icon, Component text, Consumer<FlatButton> action) {
        return FlatButton.icon(0, 0, BUTTON, icon, text, action);
    }

    private Component modeTooltip(Mode m) {
        Payloads.Rules rules = ClientShop.rules();
        if (m == Mode.MY_SHOP && rules != null) return t("mode.my_shop.tooltip", ClientShop.ownOffers(), rules.maxOffers());
        return t("mode." + name(m) + ".tooltip");
    }

    private String buttonsKey() {
        Payloads.Rules rules = ClientShop.rules();
        return mode + "|" + sort() + "|" + editing + "|" + marketOn() + "|" + operator() + "|"
                + (rules == null ? -1 : ClientShop.ownOffers());
    }

    private EditBox textBox(int x, int y, int width, int maxLength, String value, String hint, Consumer<String> responder) {
        EditBox box = new EditBox(font, x + 3, y + 3, width - 6, 10, t(hint));
        box.setBordered(false);
        box.setMaxLength(maxLength);
        box.setTextColor(0xFFFFFF);
        box.setHint(t(hint).withStyle(ChatFormatting.GRAY));
        box.setValue(value);
        box.setResponder(responder);
        return addRenderableWidget(box);
    }

    @Override
    protected Component header() {
        Component notice = ClientShop.notice();
        if (notice != null) {
            return notice.copy().withStyle(style -> style.withColor(ClientShop.noticeOk() ? 0x55FF55 : 0xFF6060));
        }
        return t("balance", ShopDialog.money(ClientShop.balance()));
    }

    private static boolean marketMode() {
        return mode == Mode.MARKET || mode == Mode.MY_SHOP;
    }

    private static Sort sort() {
        return marketMode() ? marketSort : serverSort;
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private void cycleSort() {
        Sort[] all = marketMode() ? MARKET_SORTS : SERVER_SORTS;
        int at = java.util.Arrays.asList(all).indexOf(sort());
        Sort next = all[Math.floorMod(at + 1, all.length)];
        if (marketMode()) marketSort = next;
        else serverSort = next;
    }

    private void switchMode(Mode next) {
        mode = next;
        scrollRow = 0;
    }

    private boolean marketOn() {
        Payloads.Rules rules = ClientShop.rules();
        return rules == null || rules.market();
    }

    private boolean operator() {
        Payloads.Rules rules = ClientShop.rules();
        return rules != null && rules.operator();
    }

    /** Edit applies to the server shop only. */
    private boolean editingShop() {
        return editing && operator() && (mode == Mode.BUY || mode == Mode.SELL);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        // the shop may arrive after the window opened, and the market changes while it is open
        if (!marketOn() && marketMode()) mode = Mode.BUY;
        if (!buttonsKey.equals(buttonsKey())) rebuildWidgets();
    }

    void closeDialog() {
        dialog = null;
    }

    private void layoutDialog() {
        dialog.layout(contentLeft(), contentTop(), contentWidth(), inventoryTop() - 14 - contentTop());
    }

    private void openDialog(ShopDialog next) {
        dialog = next;
        layoutDialog();
        for (EditBox box : List.of(search, fromBox, toBox)) box.setFocused(false);
    }

    // ---- the grid

    private static long parse(String text) {
        if (text.isEmpty()) return 0;
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    private void refresh() {
        Payloads.Rules rules = ClientShop.rules();
        String text = query.trim().toLowerCase(Locale.ROOT);
        // on the market, offers run out while the window is open, so it is checked again every second
        long second = marketMode() ? System.currentTimeMillis() / 1000 : 0;
        if (rules != null && barRules != ClientShop.rulesVersion()) {
            barRules = ClientShop.rulesVersion();
            List<CategoryBar.Category> custom = new ArrayList<>();
            for (int i = 0; i < rules.categories().size(); i++) {
                int index = i;
                Payloads.Category c = rules.categories().get(i);
                custom.add(new CategoryBar.Category("custom:" + i, Component.literal(c.name()), c.icon(), item -> ClientShop.inCategory(index, item)));
            }
            bar.setCategories(custom, rules.creativeTabs());
            shownKey = "";
        }
        String key = ClientShop.version() + "|" + mode + "|" + sort() + "|" + bar.selectedKey() + "|" + text + "|" + fromText + "|" + toText + "|" + second;
        if (key.equals(shownKey)) return;
        shownKey = key;
        shown.clear();
        if (rules == null) return;
        List<Row> all = new ArrayList<>();
        switch (mode) {
            case BUY, SELL -> {
                List<Payloads.Entry> list = mode == Mode.BUY ? rules.buy() : rules.sell();
                for (int i = 0; i < list.size(); i++) all.add(row(list.get(i).stack(), i, list.get(i), null, list.get(i).price(), i));
            }
            case MARKET, MY_SHOP -> {
                for (Payloads.Offer o : ClientShop.offers()) {
                    // other players' offers leave when their time runs out; own ones stay to be taken back
                    if (!o.own() && ClientShop.expired(o)) continue;
                    if (mode == Mode.MARKET || o.own()) all.add(row(o.stack(), -1, null, o, o.price(), ClientShop.age(o)));
                }
            }
        }
        long from = parse(fromText), to = parse(toText);
        // categories with nothing in this part of the shop (after the search and the price range) are hidden
        java.util.Set<net.minecraft.world.item.Item> items = new java.util.HashSet<>();
        for (Row r : all) {
            if ((from > 0 && r.price() < from) || (to > 0 && r.price() > to) || !matches(r, text)) continue;
            items.add(r.stack().getItem());
        }
        bar.update(items);
        for (Row r : all) {
            if (!bar.test(r.stack().getItem())) continue;
            if (from > 0 && r.price() < from) continue;
            if (to > 0 && r.price() > to) continue;
            if (!matches(r, text)) continue;
            shown.add(r);
        }
        // order is the index in the server shop, or how long ago an offer was listed
        Comparator<Row> order = switch (sort()) {
            case SHOP, NEWEST -> Comparator.comparingLong(Row::order);
            case OLDEST -> Comparator.comparingLong(Row::order).reversed();
            case NAME -> Comparator.comparing(Row::name).thenComparingLong(Row::order);
            case PRICE_LOW -> Comparator.comparingLong(Row::price).thenComparing(Row::name).thenComparingLong(Row::order);
            case PRICE_HIGH -> Comparator.comparingLong(Row::price).reversed().thenComparing(Row::name).thenComparingLong(Row::order);
            case MOD -> Comparator.comparing(Row::mod).thenComparing(Row::name).thenComparingLong(Row::order);
        };
        shown.sort(order);
        scrollRow = Mth.clamp(scrollRow, 0, maxScroll());
    }

    private static Row row(ItemStack stack, int index, Payloads.Entry entry, Payloads.Offer offer, long price, long order) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return new Row(stack, index, entry, offer, price, order, stack.getHoverName().getString().toLowerCase(Locale.ROOT), id.getNamespace());
    }

    /** By name, or "@mod" by the mod's id (as in JEI). */
    private static boolean matches(Row row, String text) {
        if (text.isEmpty()) return true;
        if (text.startsWith("@")) return row.mod().contains(text.substring(1));
        return row.name().contains(text);
    }

    private int maxScroll() {
        return Math.max(0, (shown.size() + columns - 1) / columns - rows);
    }

    private int rowAt(double mouseX, double mouseY) {
        int x = (int) Math.floor(mouseX) - gridX + 1;
        int y = (int) Math.floor(mouseY) - gridY + 1;
        if (x < 0 || y < 0 || x >= columns * 18 || y >= rows * 18) return -1;
        int index = (scrollRow + y / 18) * columns + x / 18;
        return index < shown.size() ? index : -1;
    }

    private int scrollX() {
        return contentRight() - SCROLL_W;
    }

    private boolean overScrollBar(double mouseX, double mouseY) {
        return mouseX >= scrollX() && mouseX < scrollX() + SCROLL_W && mouseY >= gridY - 1 && mouseY < gridY - 1 + rows * 18;
    }

    private boolean overGrid(double mouseX, double mouseY) {
        return mouseX >= gridX - 1 && mouseX < contentRight() && mouseY >= gridY - 1 && mouseY < gridY - 1 + rows * 18;
    }

    /**
     * The frame of an offer. Own offers on the Market are purple; otherwise the color shows the part of the time left,
     * from light blue (just listed) to dark red (nearly gone), and black once it ran out.
     */
    private static int frameColor(Payloads.Offer offer) {
        if (ClientShop.expired(offer)) return EXPIRED_COLOR;
        if (mode == Mode.MARKET && offer.own()) return OWN_COLOR;
        if (offer.duration() <= 0) return 0;
        double left = ClientShop.timeLeft(offer);
        if (left <= 0.10) return 0xFF9B0000;
        if (left <= 0.25) return 0xFFFF4D4D;
        if (left <= 0.50) return 0xFFFF9A1F;
        if (left <= 0.75) return 0xFFFFE135;
        if (left <= 0.90) return 0xFF7CF05C;
        return 0xFF5CC8FF;
    }

    /** "6d 23h", "5h 12m" or "40m". */
    static String timeText(long ms) {
        long minutes = Math.max(1, ms / 60000);
        long days = minutes / 1440, hours = minutes / 60 % 24, mins = minutes % 60;
        if (days > 0) return days + "d " + hours + "h";
        if (hours > 0) return hours + "h " + mins + "m";
        return mins + "m";
    }

    /** "12,345" up to 99,999, then "123K", "1.2M", "12M" and so on. */
    static String shortNumber(long value) {
        if (value < 100_000) return ShopService.format(value);
        String[] units = { "K", "M", "B", "T", "Q" };
        double v = value;
        int unit = -1;
        while (v >= 1000 && unit < units.length - 1) {
            v /= 1000;
            unit++;
        }
        String number = v < 10 ? String.format(Locale.ROOT, "%.1f", Math.floor(v * 10) / 10) : Long.toString((long) v);
        return number + units[unit];
    }

    // ---- drawing

    @Override
    protected void renderContent(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        refresh();
        int x = contentLeft(), y = contentTop();
        inset(graphics, x, y, 40, FIELD_H);
        graphics.drawString(font, "-", x + 45 - font.width("-") / 2, y + 3, 0xC0C0C0);
        inset(graphics, x + 50, y, 40, FIELD_H);
        inset(graphics, x + 100, y, search.getWidth() + 6, FIELD_H);
        bar.render(graphics, mouseX, mouseY);

        // the grid's empty places, then the items
        int hovered = dialog == null ? rowAt(mouseX, mouseY) : -1;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                int index = (scrollRow + row) * columns + col;
                int sx = gridX + col * 18, sy = gridY + row * 18;
                FlatButton.box(graphics, FlatButton.ICON_BOX, sx - 1, sy - 1, 18, 18);
                if (index >= shown.size()) continue;
                Row r = shown.get(index);
                int frame = r.offer() == null ? 0 : frameColor(r.offer());
                if (frame != 0) graphics.renderOutline(sx - 1, sy - 1, 18, 18, frame);
                graphics.renderItem(r.stack(), sx, sy);
                if (index == hovered) renderSlotHighlight(graphics, sx, sy, 0);
            }
        }

        // a thin scroll bar right of the grid
        int max = maxScroll(), h = rows * 18;
        FlatButton.box(graphics, FlatButton.ICON_BOX, scrollX(), gridY - 1, SCROLL_W, h);
        if (max > 0) {
            int thumb = Math.max(12, h * rows / (rows + max));
            int ty = gridY - 1 + (h - thumb) * scrollRow / max;
            FlatButton.box(graphics, FlatButton.BUTTON, scrollX() + 1, ty, SCROLL_W - 2, thumb);
        }

        graphics.drawString(font, playerInventoryTitle, leftPos + ShopMenu.INVENTORY_X - 1, inventoryTop() - 11, 0xC0C0C0);
        renderSlotBoxes(graphics);
    }

    /** Sell: what the server does not buy is dimmed. My Shop: what cannot be offered. */
    @Override
    protected void renderSlot(GuiGraphics graphics, Slot slot) {
        super.renderSlot(graphics, slot);
        if (dialog != null || !(slot.container instanceof Inventory) || !slot.hasItem()) return;
        boolean dim = false;
        if (mode == Mode.SELL && !editingShop()) dim = sellIndex(slot.getItem()) < 0;
        else if (mode == Mode.MY_SHOP) dim = ClientShop.blocked(slot.getItem().getItem());
        if (dim) graphics.fillGradient(RenderType.guiOverlay(), slot.x, slot.y, slot.x + 16, slot.y + 16, DIM_COLOR, DIM_COLOR, 0);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // with the small window open nothing under it reacts to the mouse
        int mx = dialog == null ? mouseX : -10000, my = dialog == null ? mouseY : -10000;
        super.render(graphics, mx, my, partialTick);
        if (dialog != null) {
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 400);
            graphics.fill(0, 0, width, height, 0x60000000);
            dialog.render(graphics, mouseX, mouseY, partialTick);
            graphics.pose().popPose();
            return;
        }
        int hovered = rowAt(mouseX, mouseY);
        Component category = bar.tooltip(mouseX, mouseY);
        if (hovered >= 0 && menu.getCarried().isEmpty()) {
            Row r = shown.get(hovered);
            List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, r.stack()));
            lines.add(t("tooltip.price", ShopDialog.money(r.price())).withStyle(ChatFormatting.GOLD));
            if (r.offer() != null) {
                lines.add(t("tooltip.stock", ShopService.format(r.offer().amount())).withStyle(ChatFormatting.GRAY));
                lines.add(r.offer().own() ? t("tooltip.own").withStyle(ChatFormatting.LIGHT_PURPLE)
                        : t("tooltip.seller", r.offer().seller()).withStyle(ChatFormatting.GRAY));
                if (ClientShop.expired(r.offer())) lines.add(t("tooltip.expired").withStyle(ChatFormatting.DARK_RED));
                else if (r.offer().duration() > 0) {
                    lines.add(t("tooltip.expires", timeText(ClientShop.remaining(r.offer()))).withStyle(ChatFormatting.GRAY));
                }
            }
            if (r.entry() != null && r.entry().limited()) {
                lines.add(t("tooltip.left_today", ShopService.format(r.entry().left())).withStyle(ChatFormatting.GRAY));
            }
            graphics.renderTooltip(font, lines, r.stack().getTooltipImage(), mouseX, mouseY);
        } else if (category != null) {
            graphics.renderTooltip(font, category, mouseX, mouseY);
        } else {
            renderTooltip(graphics, mouseX, mouseY);
        }
    }

    // ---- clicks

    private int sellIndex(ItemStack stack) {
        Payloads.Rules rules = ClientShop.rules();
        if (rules == null) return -1;
        for (int i = 0; i < rules.sell().size(); i++) {
            if (Inventories.same(rules.sell().get(i).stack(), stack)) return i;
        }
        return -1;
    }

    private static Payloads.Entry find(List<Payloads.Entry> list, ItemStack stack) {
        for (Payloads.Entry e : list) {
            if (Inventories.same(e.stack(), stack)) return e;
        }
        return null;
    }

    private void clickRow(Row r) {
        Payloads.Rules rules = ClientShop.rules();
        if (rules == null) return;
        switch (mode) {
            case BUY -> openDialog(editingShop() ? ShopDialog.edit(this, r.index(), r.entry(), false) : ShopDialog.buy(this, r.index(), r.entry()));
            case SELL -> openDialog(editingShop() ? ShopDialog.edit(this, r.index(), r.entry(), true) : ShopDialog.sell(this, r.index(), r.entry()));
            case MARKET -> openDialog(r.offer().own() ? ShopDialog.ownOffer(this, r.offer()) : ShopDialog.buyOffer(this, r.offer()));
            case MY_SHOP -> openDialog(ShopDialog.ownOffer(this, r.offer()));
        }
    }

    /** A click on the inventory in Sell, My Shop and Edit opens the small window instead of picking the item up. */
    private boolean clickInventory(Slot slot) {
        Payloads.Rules rules = ClientShop.rules();
        if (rules == null) return false;
        ItemStack stack = slot.getItem();
        int index = slot.getContainerSlot();
        if (editingShop()) {
            boolean sellList = mode == Mode.SELL;
            openDialog(ShopDialog.add(this, index, stack, sellList, find(sellList ? rules.sell() : rules.buy(), stack)));
            return true;
        }
        if (mode == Mode.SELL) {
            int i = sellIndex(stack);
            if (i >= 0) openDialog(ShopDialog.sell(this, i, rules.sell().get(i)));
            else ClientShop.notice(t("error.not_bought"), false);
            return true;
        }
        if (mode == Mode.MY_SHOP) {
            if (ClientShop.blocked(stack.getItem())) {
                ClientShop.notice(t("error.blocked"), false);
                return true;
            }
            openDialog(ShopDialog.newOffer(this, index, stack, Inventories.count(minecraft.player, stack), suggestedPrice(stack)));
            return true;
        }
        return false;
    }

    /** The cheapest price of the same item on the market (own offers first), so a new offer starts near it. */
    private static long suggestedPrice(ItemStack stack) {
        long own = 0, other = 0;
        for (Payloads.Offer o : ClientShop.offers()) {
            if (!Inventories.same(o.stack(), stack)) continue;
            if (o.own()) own = own == 0 ? o.price() : Math.min(own, o.price());
            else other = other == 0 ? o.price() : Math.min(other, o.price());
        }
        return own > 0 ? own : other;
    }

    @Override
    protected void slotClicked(Slot slot, int slotId, int mouseButton, ClickType type) {
        if (slot != null && slot.container instanceof Inventory && slot.hasItem() && menu.getCarried().isEmpty()
                && (type == ClickType.PICKUP || type == ClickType.QUICK_MOVE) && clickInventory(slot)) {
            return;
        }
        super.slotClicked(slot, slotId, mouseButton, type);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (dialog != null) return dialog.mouseClicked(mouseX, mouseY, button);
        for (EditBox box : List.of(search, fromBox, toBox)) {
            if (!box.isMouseOver(mouseX, mouseY)) box.setFocused(false);
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && bar.click(mouseX, mouseY)) {
            scrollRow = 0;
            return true;
        }
        int index = rowAt(mouseX, mouseY);
        if (index >= 0 && (button == GLFW.GLFW_MOUSE_BUTTON_LEFT || button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) && menu.getCarried().isEmpty()) {
            clickRow(shown.get(index));
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && overScrollBar(mouseX, mouseY)) {
            draggingScroll = true;
            scrollTo(mouseY);
            return true;
        }
        for (EditBox box : List.of(search, fromBox, toBox)) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && box.isMouseOver(mouseX, mouseY)) {
                box.setValue("");
                box.setFocused(true);
                setFocused(box);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dialog != null) return true;
        if (draggingScroll) {
            scrollTo(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingScroll = false;
        if (dialog != null) return true;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void scrollTo(double mouseY) {
        int max = maxScroll();
        if (max == 0) return;
        double part = (mouseY - gridY - 7.5) / (rows * 18 - 15);
        scrollRow = Mth.clamp((int) Math.round(part * max), 0, max);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (dialog != null) return true;
        if (scrollY != 0 && bar.scroll(mouseX, mouseY, scrollY)) return true;
        // over the inventory, scrolling is left to other mods (e.g. moving items)
        if (overGrid(mouseX, mouseY) && maxScroll() > 0 && scrollY != 0) {
            scrollRow = Mth.clamp(scrollRow - (int) Math.signum(scrollY), 0, maxScroll());
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (dialog != null) return dialog.keyPressed(keyCode, scanCode, modifiers);
        // while typing, letters must not close the window or press hotbar keys
        for (EditBox box : List.of(search, fromBox, toBox)) {
            if (box.isFocused() && keyCode != GLFW.GLFW_KEY_ESCAPE) {
                box.keyPressed(keyCode, scanCode, modifiers);
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        if (dialog != null) return dialog.charTyped(c, modifiers);
        return super.charTyped(c, modifiers);
    }

    // ---- drawing helpers, also used by the small window

    /** A sunken box for typing in (a sprite, so resource packs can restyle it). */
    static void inset(GuiGraphics g, int x, int y, int w, int h) {
        g.blitSprite(FIELD, x, y, w, h);
    }
}
