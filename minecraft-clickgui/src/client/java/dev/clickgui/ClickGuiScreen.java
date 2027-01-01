package dev.clickgui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Compact client-side controls. All coordinates are in Minecraft's GUI coordinate space. */
public final class ClickGuiScreen extends Screen {
    private static final int FRAME = 0xFFAB3A3B;
    private static final int HEADER = 0xFF9E3536;
    private static final int PANEL = 0xFF1C1C1C;
    private static final int SETTINGS = 0xFF222222;
    private static final int HOVER = 0xFF303030;
    private static final int RULE = 0xFF393939;
    private static final int TEXT = 0xFFF2F2F2;
    private static final int MUTED = 0xFFAAAAAA;
    private static final int ACTIVE = 0xFFFF5454;
    private static final int MARGIN = 8;
    private static final int GAP = 4;
    private static final int HEADER_H = 13;
    private static final int MODULE_H = 16;
    private static final int ROW_H = 17;
    private static final int EDITOR_H = 105;
    private static final int MIN_RANGE = 8;
    private static final int MAX_RANGE = 128;
    private static final float MIN_LINE_WIDTH = 1;
    private static final float MAX_LINE_WIDTH = 6;
    private static final String FOOTER = "Left: toggle  Right: settings  Scroll: move  Esc: close";
    private static final int[] PRESETS = {
        0xF95757, 0xF5A24B, 0xFFE077, 0x64DC8B,
        0x63DCD9, 0x65A4F4, 0xBF86F5, 0xF2F2F2
    };
    private static final String[] CHANNELS = {"R", "G", "B", "A"};
    private static final int[] SHIFTS = {16, 8, 0, 24};
    private static final ColorTarget[] STORAGE_TARGETS = {
        ColorTarget.CHESTS, ColorTarget.HOPPERS, ColorTarget.SHULKERS
    };
    private static final ColorTarget[] SPAWNER_TARGETS = {ColorTarget.SPAWNERS};

    private final ModConfig config;
    private final List<Hit> hits = new ArrayList<>();
    private final boolean[] expanded = new boolean[2];
    private boolean chunkExpanded;
    private ColorTarget colorTarget;
    private EditBox hexField;
    private Slider activeSlider;
    private int scroll;
    private int maxScroll;
    private int contentBottom;
    private int mouseX;
    private int mouseY;
    private float partialTick;

    public ClickGuiScreen(ModConfig config) {
        super(Component.literal("Outline ClickGUI"));
        this.config = config;
    }

    @Override
    protected void init() {
        hexField = new EditBox(font, 0, 0, 72, 13, Component.literal("Outline hex color"));
        hexField.setBordered(false);
        hexField.setMaxLength(9);
        hexField.setTextColor(TEXT);
        hexField.setFilter(value -> value.matches("#?[0-9a-fA-F]{0,8}"));
        syncHex();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int x, int y, float delta) {
        graphics.fill(0, 0, width, height, 0x9C000000);
    }

    @Override
    public void render(GuiGraphics graphics, int x, int y, float delta) {
        mouseX = x;
        mouseY = y;
        partialTick = delta;
        hits.clear();
        int panelWidth = Math.max(1, Math.min(178, width - MARGIN * 2 - 5));
        boolean stacked = width < 328;
        if (!stacked) {
            panelWidth = Math.min(panelWidth, (width - MARGIN * 2 - GAP - 5) / 2);
        }
        int top = Math.max(12, Math.min(36, height / 11));
        boolean compact = width < font.width(FOOTER) + MARGIN * 2;
        int footerHeight = compact ? 26 : 16;
        contentBottom = Math.max(top + 1, height - footerHeight);
        int renderHeight = panelHeight(0);
        int worldHeight = panelHeight(1);
        int total = stacked ? renderHeight + GAP + worldHeight : Math.max(renderHeight, worldHeight);
        maxScroll = Math.max(0, top + total + 5 - contentBottom);
        scroll = clamp(scroll, 0, maxScroll);
        graphics.enableScissor(0, 0, width, contentBottom);
        panel(graphics, 0, MARGIN, top - scroll, panelWidth, renderHeight);
        panel(graphics, 1, stacked ? MARGIN : MARGIN + panelWidth + GAP,
                top - scroll + (stacked ? renderHeight + GAP : 0), panelWidth, worldHeight);
        graphics.disableScissor();
        if (maxScroll > 0) {
            int visible = contentBottom - top + 5;
            int thumb = Math.min(contentBottom, Math.max(6, contentBottom * visible / (visible + maxScroll)));
            int sy = (contentBottom - thumb) * scroll / maxScroll;
            graphics.fill(width - 4, 0, width - 2, contentBottom, RULE);
            graphics.fill(width - 4, sy, width - 2, sy + thumb, FRAME);
        }
        graphics.fill(0, contentBottom, width, height, 0xE80D0D0D);
        if (compact) {
            text(graphics, "Left: toggle  Right: settings", MARGIN, contentBottom + 3, MUTED);
            text(graphics, "Scroll: move  Esc: close", MARGIN, contentBottom + 14, MUTED);
        } else {
            text(graphics, FOOTER, MARGIN, contentBottom + 4, MUTED);
        }
    }

    private int outlinePanelHeight(int module) {
        int size = HEADER_H + MODULE_H + 2;
        if (expanded[module]) {
            int kinds = module == 0 ? STORAGE_TARGETS.length : SPAWNER_TARGETS.length;
            size += 14 + kinds * ROW_H + 14 + 2 * ROW_H + ROW_H + 4;
            if (colorTarget != null && colorTarget.module == module) size += EDITOR_H;
        }
        return size;
    }

    private int panelHeight(int module) {
        return outlinePanelHeight(module) + (module == 0 ? MODULE_H + (chunkExpanded ? 14 + 3 * ROW_H + 4 : 0) : 0);
    }

    private void panel(GuiGraphics g, int module, int x, int y, int w, int h) {
        Rect outer = new Rect(x, y, w, h);
        fill(g, outer, FRAME);
        fill(g, new Rect(x + 1, y + 1, w - 2, h - 2), PANEL);
        fill(g, new Rect(x + 1, y + 1, w - 2, HEADER_H - 1), HEADER);
        text(g, module == 0 ? "Visuals" : "World", x + 3, y + 3, TEXT);
        rightText(g, module == 0 ? "[2]" : "[1]", x + w - 4, y + 3, TEXT);

        Rect main = new Rect(x + 1, y + HEADER_H, w - 2, MODULE_H);
        if (hover(main)) fill(g, main, HOVER);
        boolean enabled = module == 0 ? config.storage : config.spawners;
        text(g, module == 0 ? "StorageESP" : "SpawnerFinder", x + 6, main.y + 4,
                enabled ? ACTIVE : MUTED);
        rightText(g, expanded[module] ? "-" : "+", x + w - 7, main.y + 4, TEXT);
        hits.add(new Hit(main, (button, mouse) -> {
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT || mouse >= x + w - 20) {
                expanded[module] = !expanded[module];
                if (!expanded[module] && colorTarget != null && colorTarget.module == module) {
                    colorTarget = null;
                    syncHex();
                }
            } else {
                if (module == 0) config.storage = !config.storage;
                else config.spawners = !config.spawners;
                config.save();
            }
        }));
        int nextY = y + outlinePanelHeight(module) - 1;
        if (expanded[module]) outlineSettings(g, module, x, main.y + main.h, w, nextY);
        if (module == 0) chunkPanel(g, x, nextY, w, outer.y + outer.h - 1);
    }

    private void outlineSettings(GuiGraphics g, int module, int x, int yy, int w, int bottom) {
        fill(g, new Rect(x + 1, yy, w - 2, bottom - yy), SETTINGS);
        int ix = x + 6;
        int iw = w - 12;
        label(g, module == 0 ? "TYPE / COLOR" : "SPAWNER COLOR", ix, yy, iw);
        yy += 14;
        for (ColorTarget type : module == 0 ? STORAGE_TARGETS : SPAWNER_TARGETS) {
            colorRow(g, type, ix, yy, iw);
            yy += ROW_H;
            if (colorTarget == type) {
                editor(g, type, ix, yy, iw);
                yy += EDITOR_H;
            }
        }
        label(g, "SHARED OUTLINES", ix, yy, iw);
        yy += 14;
        toggle(g, "Through walls", config.throughWalls, ix, yy, iw,
                () -> config.throughWalls = !config.throughWalls);
        yy += ROW_H;
        slider(g, "Range", config.range + " blk", ix, yy, iw,
                (config.range - MIN_RANGE) / (double) (MAX_RANGE - MIN_RANGE),
                ignored -> FRAME, t -> config.range = (int) Math.round(
                        MIN_RANGE + (MAX_RANGE - MIN_RANGE) * t));
        yy += ROW_H;
        slider(g, "Width", String.format(Locale.ROOT, "%.1f px", config.lineWidth), ix, yy, iw,
                (config.lineWidth - MIN_LINE_WIDTH) / (double) (MAX_LINE_WIDTH - MIN_LINE_WIDTH),
                ignored -> FRAME, t -> config.lineWidth = Math.round(10 * (MIN_LINE_WIDTH
                        + (MAX_LINE_WIDTH - MIN_LINE_WIDTH) * t)) / 10.0f);
    }

    private void chunkPanel(GuiGraphics g, int x, int y, int w, int bottom) {
        Rect main = new Rect(x + 1, y, w - 2, MODULE_H);
        if (hover(main)) fill(g, main, HOVER);
        text(g, "Chunk Finder", x + 6, y + 4, config.chunkFinder ? ACTIVE : MUTED);
        rightText(g, chunkExpanded ? "-" : "+", x + w - 7, y + 4, TEXT);
        hits.add(new Hit(main, (button, mouse) -> {
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT || mouse >= x + w - 20) {
                chunkExpanded = !chunkExpanded;
            } else {
                config.chunkFinder = !config.chunkFinder;
                config.save();
            }
        }));
        if (!chunkExpanded) return;

        int yy = y + MODULE_H;
        int ix = x + 6;
        int iw = w - 12;
        fill(g, new Rect(x + 1, yy, w - 2, bottom - yy), SETTINGS);
        label(g, "SCAN SETTINGS", ix, yy, iw);
        yy += 14;
        scanSlider(g, "Sensitivity", config.chunkSensitivity, ModConfig.MIN_SENSITIVITY,
                ModConfig.MAX_SENSITIVITY, "", ix, yy, iw,
                "Higher includes weaker clues. Matches are not proof of player activity.",
                value -> config.chunkSensitivity = value);
        yy += ROW_H;
        scanSlider(g, iw >= 148 ? "Sim distance" : "Sim dist.", config.chunkScanDistance,
                ModConfig.MIN_SCAN_DISTANCE, ModConfig.MAX_SCAN_DISTANCE, " ch", ix, yy, iw,
                "Simulation distance: scan radius in loaded chunks. Does not change Minecraft settings.",
                value -> config.chunkScanDistance = value);
        yy += ROW_H;
        int l = legend(g, "Geode", ModConfig.GEODE_MARKER, ix, yy);
        l = legend(g, "Activity", ModConfig.ACTIVITY_MARKER, l + 9, yy);
        legend(g, "Both", ModConfig.BOTH_MARKER, l + 9, yy);
    }

    private void scanSlider(GuiGraphics g, String title, int value, int min, int max, String suffix,
                            int x, int y, int w, String tip, IntConsumer onChange) {
        slider(g, title, value + suffix, x, y, w, (value - min) / (double) (max - min),
                ignored -> FRAME, t -> onChange.accept(min + (int) Math.round((max - min) * t)));
        if (hover(new Rect(x, y, font.width(title), ROW_H))) {
            g.setTooltipForNextFrame(Component.literal(tip), mouseX, mouseY);
        }
    }

    private int legend(GuiGraphics g, String label, int color, int x, int y) {
        fill(g, new Rect(x, y + 6, 5, 5), color);
        text(g, label, x + 8, y + 4, MUTED);
        return x + 8 + font.width(label);
    }

    private void label(GuiGraphics g, String label, int x, int y, int width) {
        g.fill(x, y, x + width, y + 1, RULE);
        text(g, label, x, y + 4, MUTED);
    }

    private void colorRow(GuiGraphics g, ColorTarget type, int x, int y, int w) {
        int chipWidth = Math.min(63, w / 2);
        Rect chip = new Rect(x + w - chipWidth, y + 1, chipWidth, 14);
        Rect title = new Rect(x, y, w - chipWidth - 2, ROW_H);
        boolean canToggle = type.module == 0;
        boolean isEnabled = type.isEnabled(config);
        if (canToggle && hover(title)) fill(g, title, HOVER);
        if (canToggle) fill(g, new Rect(x + 1, y + 6, 4, 4), isEnabled ? ACTIVE : MUTED);
        text(g, type.label, x + (canToggle ? 8 : 0), y + 4, isEnabled ? TEXT : MUTED);
        fill(g, chip, colorTarget == type || hover(chip) ? FRAME : RULE);
        fill(g, new Rect(chip.x + 1, chip.y + 1, chip.w - 2, chip.h - 2), PANEL);
        Rect swatch = new Rect(chip.x + 3, chip.y + 3, 12, 8);
        checker(g, swatch);
        fill(g, swatch, type.get(config));
        rightText(g, String.format(Locale.ROOT, "%06X", type.get(config) & 0xFFFFFF),
                chip.x + chip.w - 3, y + 4, TEXT);
        if (canToggle) hits.add(new Hit(title, (button, mouse) -> {
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                openColor(type);
            } else {
                type.toggle(config);
                config.save();
            }
        }));
        hits.add(new Hit(chip, (button, mouse) -> openColor(type)));
    }

    private void editor(GuiGraphics g, ColorTarget target, int x, int y, int w) {
        fill(g, new Rect(x, y, w, EDITOR_H - 2), PANEL);
        int ix = x + 4;
        int iw = w - 8;
        int current = target.get(config);
        int presetY = y + 4;
        for (int i = 0; i < PRESETS.length; i++) {
            int rgb = PRESETS[i];
            int sx = ix + i * iw / PRESETS.length;
            int ex = ix + (i + 1) * iw / PRESETS.length;
            Rect swatch = new Rect(sx, presetY, ex - sx - 2, 10);
            fill(g, swatch, (current & 0xFFFFFF) == rgb || hover(swatch) ? TEXT : RULE);
            fill(g, new Rect(sx + 1, presetY + 1, swatch.w - 2, 8), 0xFF000000 | rgb);
            hits.add(new Hit(swatch, (button, mouse) -> {
                target.set(config, target.get(config) & 0xFF000000 | rgb);
                syncHex();
                config.save();
            }));
        }
        for (int i = 0; i < CHANNELS.length; i++) {
            int shift = SHIFTS[i];
            int value = current >>> shift & 255;
            slider(g, CHANNELS[i], Integer.toString(value), ix, y + 17 + i * ROW_H, iw, value / 255.0,
                    v -> shift == 24 ? withChannel(current, shift, v) : 0xFF000000 | withChannel(current, shift, v),
                    t -> {
                        target.set(config, withChannel(target.get(config), shift, (int) Math.round(t * 255)));
                        syncHex();
                    });
        }
        int hexY = y + 86;
        text(g, "HEX", ix, hexY + 4, MUTED);
        Rect field = new Rect(ix + 23, hexY, iw - 23 - 28, 13);
        Rect apply = new Rect(ix + iw - 25, hexY, 25, 13);
        fill(g, field, hexField.isFocused() ? FRAME : RULE);
        fill(g, new Rect(field.x + 1, field.y + 1, field.w - 2, field.h - 2), 0xFF141414);
        hexField.setRectangle(field.w - 5, field.h, field.x + 3, field.y);
        hexField.render(g, mouseX, mouseY, partialTick);
        if (hover(field)) {
            g.setTooltipForNextFrame(Component.literal("#RRGGBB or #AARRGGBB"), mouseX, mouseY);
        }
        fill(g, apply, hover(apply) ? FRAME : HOVER);
        text(g, "Set", apply.x + 4, apply.y + 3, TEXT);
        hits.add(new Hit(apply, (button, mouse) -> applyHex()));
    }

    private void toggle(GuiGraphics g, String label, boolean enabled, int x, int y, int w, Runnable action) {
        Rect row = new Rect(x, y, w, ROW_H);
        if (hover(row)) fill(g, row, HOVER);
        text(g, label, x, y + 4, TEXT);
        rightText(g, enabled ? "ON" : "OFF", x + w, y + 4, enabled ? ACTIVE : MUTED);
        hits.add(new Hit(row, (button, mouse) -> {
            action.run();
            config.save();
        }));
    }

    private void slider(GuiGraphics g, String label, String value, int x, int y, int w, double fraction,
                        IntUnaryOperator gradient, DoubleConsumer onChange) {
        int trackX = x + Math.max(12, font.width(label) + 6);
        int trackEnd = x + w - font.width(value) - 8;
        // Keep the right edge fixed when a slider changes the number of digits in its value.
        trackEnd = Math.min(trackEnd, x + w - (label.length() == 1 ? 24 : 48));
        Rect track = new Rect(trackX, y + 6, Math.max(1, trackEnd - trackX), 5);
        Rect input = new Rect(track.x, y, track.w, ROW_H);
        text(g, label, x, y + 4, TEXT);
        rightText(g, value, x + w, y + 4, MUTED);
        boolean channel = label.length() == 1;
        if (channel) {
            checker(g, track);
            int stops = Math.min(track.w, 24);
            for (int p = 0; p < stops; p++) {
                int v = p * 255 / Math.max(1, stops - 1);
                int from = track.x + track.w * p / stops;
                int to = track.x + track.w * (p + 1) / stops;
                g.fill(from, track.y, to, track.y + track.h, gradient.applyAsInt(v));
            }
        } else {
            fill(g, track, RULE);
            int length = (int) Math.round(unit(fraction) * track.w);
            if (length > 0) fill(g, new Rect(track.x, track.y, length, track.h), FRAME);
        }
        int handle = track.x + (int) Math.round(unit(fraction) * (track.w - 1));
        fill(g, new Rect(handle, track.y - 1, 1, track.h + 2), hover(input) ? TEXT : MUTED);
        hits.add(new Hit(input, (button, mouse) -> {
            if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return;
            activeSlider = new Slider(track.x, track.w, onChange);
            activeSlider.apply(mouse);
        }));
    }

    private void openColor(ColorTarget type) {
        colorTarget = colorTarget == type ? null : type;
        syncHex();
    }

    private void syncHex() {
        if (hexField != null) {
            hexField.setFocused(false);
            hexField.setTextColor(TEXT);
            hexField.setValue(colorTarget == null ? "" : String.format(Locale.ROOT, "#%08X", colorTarget.get(config)));
        }
    }

    private boolean applyHex() {
        if (colorTarget == null) return false;
        String hex = hexField.getValue();
        if (hex.startsWith("#")) hex = hex.substring(1);
        if (hex.length() != 6 && hex.length() != 8) {
            hexField.setFocused(true);
            hexField.setTextColor(ACTIVE);
            return true;
        }
        int value = (int) Long.parseLong(hex, 16);
        colorTarget.set(config, hex.length() == 6 ? (colorTarget.get(config) & 0xFF000000) | value : value);
        syncHex();
        config.save();
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.y() >= contentBottom) return false;
        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT && event.button() != GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            return super.mouseClicked(event, doubleClick);
        }
        if (colorTarget != null && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && hexField.isMouseOver(event.x(), event.y())) {
            hexField.setFocused(true);
            return hexField.mouseClicked(event, doubleClick);
        }
        if (hexField != null) hexField.setFocused(false);
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit hit = hits.get(i);
            if (hit.bounds.contains(event.x(), event.y())) {
                hit.action.run(event.button(), event.x());
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (activeSlider != null) {
            activeSlider.apply(event.x());
            return true;
        }
        if (hexField != null && hexField.isFocused() && hexField.mouseDragged(event, dx, dy)) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (activeSlider != null && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeSlider.apply(event.x());
            activeSlider = null;
            config.save();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (activeSlider != null) return true;
        if (maxScroll == 0 || vertical == 0) return false;
        scroll = clamp(scroll - (int) Math.round(vertical * ROW_H * 2), 0, maxScroll);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (hexField != null && hexField.isFocused()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) return applyHex();
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                syncHex();
                return true;
            }
            if (hexField.keyPressed(event)) return true;
        } else if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            scroll = clamp(scroll + (key == GLFW.GLFW_KEY_PAGE_UP ? -contentBottom : contentBottom), 0, maxScroll);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (hexField != null && hexField.isFocused() && hexField.charTyped(event)) {
            hexField.setTextColor(TEXT);
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public void removed() {
        if (activeSlider != null) {
            activeSlider = null;
            config.save();
        }
    }

    private boolean hover(Rect rect) {
        return mouseY < contentBottom && rect.contains(mouseX, mouseY);
    }

    private void text(GuiGraphics g, String value, int x, int y, int color) {
        g.drawString(font, value, x, y, color, false);
    }

    private void rightText(GuiGraphics g, String value, int end, int y, int color) {
        text(g, value, end - font.width(value), y, color);
    }

    private static void checker(GuiGraphics g, Rect area) {
        fill(g, area, 0xFF303030);
        for (int row = 0; row < area.h; row += 2) {
            for (int col = row % 4; col < area.w; col += 4) {
                fill(g, new Rect(area.x + col, area.y + row,
                        Math.min(2, area.w - col), Math.min(2, area.h - row)), 0xFF555555);
            }
        }
    }

    private static void fill(GuiGraphics g, Rect r, int color) {
        if (r.w > 0 && r.h > 0) g.fill(r.x, r.y, r.x + r.w, r.y + r.h, color);
    }

    private static int withChannel(int color, int shift, int value) {
        return (color & ~(255 << shift)) | (value << shift);
    }

    private static int clamp(int value, int min, int max) {
        return Math.min(max, Math.max(min, value));
    }

    private static double unit(double value) {
        return Math.min(1, Math.max(0, value));
    }

    private record Rect(int x, int y, int w, int h) {
        boolean contains(double px, double py) {
            return px >= x && py >= y && px < x + w && py < y + h;
        }
    }

    @FunctionalInterface
    private interface Click {
        void run(int button, double mouseX);
    }

    private record Hit(Rect bounds, Click action) {}

    private record Slider(int x, int width, DoubleConsumer onChange) {
        void apply(double mouse) {
            onChange.accept(unit((mouse - x) / Math.max(1, width - 1)));
        }
    }

    private enum ColorTarget {
        CHESTS("Chests", 0), HOPPERS("Hoppers", 0), SHULKERS("Shulkers", 0), SPAWNERS("Spawners", 1);

        final String label;
        final int module;

        ColorTarget(String label, int module) {
            this.label = label;
            this.module = module;
        }

        int get(ModConfig config) {
            return switch (this) {
                case CHESTS -> config.chestColor;
                case HOPPERS -> config.hopperColor;
                case SHULKERS -> config.shulkerColor;
                case SPAWNERS -> config.spawnerColor;
            };
        }

        void set(ModConfig config, int color) {
            switch (this) {
                case CHESTS -> config.chestColor = color;
                case HOPPERS -> config.hopperColor = color;
                case SHULKERS -> config.shulkerColor = color;
                case SPAWNERS -> config.spawnerColor = color;
            }
        }

        boolean isEnabled(ModConfig config) {
            return switch (this) {
                case CHESTS -> config.chests;
                case HOPPERS -> config.hoppers;
                case SHULKERS -> config.shulkers;
                case SPAWNERS -> config.spawners;
            };
        }

        void toggle(ModConfig config) {
            switch (this) {
                case CHESTS -> config.chests = !config.chests;
                case HOPPERS -> config.hoppers = !config.hoppers;
                case SHULKERS -> config.shulkers = !config.shulkers;
                case SPAWNERS -> config.spawners = !config.spawners;
            }
        }
    }
}
