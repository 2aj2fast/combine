package com.combinemod;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

public class CombineClient implements ClientModInitializer {
    /** 0 = not combined, 1 = mover (moves + looks), 2 = controller (inventory + clicks) */
    public static int role = 0;
    public static int ticksLeft = 0;
    public static int selected = 0;
    public static float health = 20f;
    public static int food = 20;

    private static boolean lastAtk = false;
    private static boolean lastUse = false;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(StatePayload.ID, (payload, context) -> {
            int old = role;
            role = payload.role();
            ticksLeft = payload.ticksLeft();
            selected = payload.selected();
            health = payload.health();
            food = payload.food();
            if (old != role) {
                lastAtk = false;
                lastUse = false;
                MinecraftClient client = context.client();
                if (client.currentScreen instanceof InventoryScreen) client.setScreen(null);
            }
        });

        ClientPlayNetworking.registerGlobalReceiver(InvPayload.ID, (payload, context) -> {
            MinecraftClient client = context.client();
            if (client.player == null || role != 2) return;
            PlayerScreenHandler h = client.player.playerScreenHandler;
            int n = Math.min(payload.stacks().size(), h.slots.size());
            for (int i = 0; i < n; i++) {
                h.slots.get(i).setStackNoCallbacks(payload.stacks().get(i));
            }
            h.setCursorStack(payload.cursor());
        });

        ClientTickEvents.START_CLIENT_TICK.register(CombineClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> role = 0);

        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof InventoryScreen) {
                ScreenEvents.remove(screen).register(s -> {
                    if (role == 2) ClientPlayNetworking.send(new ActionPayload(4, 0, 0, 0));
                });
            }
        });

        HudRenderCallback.EVENT.register(CombineClient::renderHud);
    }

    private static void drain(KeyBinding k) {
        while (k.wasPressed()) {
            // swallow presses so vanilla never sees them
        }
        k.setPressed(false);
    }

    private static boolean held(MinecraftClient c, KeyBinding kb) {
        InputUtil.Key k = KeyBindingHelper.getBoundKeyOf(kb);
        long w = c.getWindow().getHandle();
        if (k.getCategory() == InputUtil.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(w, k.getCode()) == GLFW.GLFW_PRESS;
        }
        if (k.getCategory() == InputUtil.Type.KEYSYM) {
            return InputUtil.isKeyPressed(w, k.getCode());
        }
        return false;
    }

    private static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null) {
            role = 0;
            return;
        }
        if (role != 0 && ticksLeft > 0) ticksLeft--;
        GameOptions o = client.options;

        if (role == 1) {
            // Mover: only movement + looking. Everything else is disabled.
            drain(o.attackKey);
            drain(o.useKey);
            drain(o.pickItemKey);
            drain(o.inventoryKey);
            drain(o.swapHandsKey);
            drain(o.dropKey);
            for (KeyBinding k : o.hotbarKeys) drain(k);
        } else if (role == 2) {
            // Controller: hotbar, inventory, left click, right click.
            o.sneakKey.setPressed(false);
            drain(o.pickItemKey);
            drain(o.swapHandsKey);
            drain(o.dropKey);

            for (int i = 0; i < 9; i++) {
                while (o.hotbarKeys[i].wasPressed()) {
                    if (client.currentScreen == null) {
                        ClientPlayNetworking.send(new ActionPayload(1, i, 0, 0));
                    }
                }
            }
            while (o.inventoryKey.wasPressed()) {
                if (client.currentScreen == null) {
                    client.setScreen(new InventoryScreen(client.player));
                }
            }

            boolean atk = false;
            boolean use = false;
            while (o.attackKey.wasPressed()) atk = true;
            while (o.useKey.wasPressed()) use = true;
            if (client.currentScreen == null) {
                atk |= held(client, o.attackKey);
                use |= held(client, o.useKey);
            } else {
                atk = false;
                use = false;
            }
            o.attackKey.setPressed(false);
            o.useKey.setPressed(false);

            if (atk != lastAtk || use != lastUse) {
                ClientPlayNetworking.send(new ActionPayload(0, atk ? 1 : 0, use ? 1 : 0, 0));
                lastAtk = atk;
                lastUse = use;
            }
        }
    }

    private static void renderHud(DrawContext ctx, RenderTickCounter tickCounter) {
        MinecraftClient c = MinecraftClient.getInstance();
        if (role == 0 || c.player == null || c.options.hudHidden) return;

        int w = ctx.getScaledWindowWidth();
        int h = ctx.getScaledWindowHeight();
        int secs = (Math.max(ticksLeft, 0) + 19) / 20;
        String time = String.format("%d:%02d", secs / 60, secs % 60);

        Text label = role == 1
                ? Text.literal("YOU: MOVE + LOOK")
                : Text.literal("YOU: INVENTORY + CLICKS");
        ctx.drawCenteredTextWithShadow(c.textRenderer, label, w / 2, 6, role == 1 ? 0x55FF55 : 0x55FFFF);
        ctx.drawCenteredTextWithShadow(c.textRenderer, Text.literal("Switch in " + time), w / 2, 18,
                secs <= 10 ? 0xFF5555 : 0xFFFFFF);

        if (role == 2) {
            // The controller can't see the mover's real HUD, so draw a hotbar + vitals ourselves.
            int x0 = w / 2 - 91;
            int y0 = h - 22;
            ctx.fill(x0 - 1, y0 - 1, x0 + 183, y0 + 23, 0xFF000000);
            ctx.fill(x0, y0, x0 + 182, y0 + 22, 0xFF3A3A3A);
            PlayerScreenHandler handler = c.player.playerScreenHandler;
            for (int i = 0; i < 9; i++) {
                ItemStack s = handler.slots.get(36 + i).getStack();
                int ix = x0 + 3 + i * 20;
                int iy = y0 + 3;
                if (!s.isEmpty()) {
                    ctx.drawItem(s, ix, iy);
                    if (s.getCount() > 1) {
                        String n = String.valueOf(s.getCount());
                        ctx.drawTextWithShadow(c.textRenderer, n, ix + 17 - c.textRenderer.getWidth(n), iy + 9, 0xFFFFFF);
                    }
                }
            }
            ctx.drawBorder(x0 + selected * 20 - 1, y0 - 1, 24, 24, 0xFFFFFFFF);
            ctx.drawCenteredTextWithShadow(c.textRenderer,
                    Text.literal("HP " + Math.round(health) + "   Food " + food), w / 2, h - 36, 0xFF7777);
        }
    }
}
