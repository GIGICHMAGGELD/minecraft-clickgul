package dev.clickgui;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

public final class ClickGuiClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ModConfig config = ModConfig.load();
        KeyMapping open = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.clickgui.open", GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));
        OutlineRenderer.register(config);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (open.consumeClick()) {
                if (client.level != null && client.screen == null) {
                    client.setScreen(new ClickGuiScreen(config));
                }
            }
        });
    }
}
