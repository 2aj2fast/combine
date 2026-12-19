package com.combinemod;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.s2c.play.UpdateSelectedSlotS2CPacket;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

/**
 * How it works:
 *  - The "mover" is a normal player: their client moves and looks around, and their body IS the shared body.
 *  - The "controller" is put in spectator mode with the camera glued to the mover, so they see through the mover's eyes.
 *    Their keys (hotbar, E, left click, right click) are turned into packets and applied to the mover on the server.
 *  - Every 60 seconds the roles swap: the shared inventory/health/hunger move to the other player's body.
 */
public final class ComboManager {
    public static final int SWITCH_TICKS = 20 * 60;
    private static Combo current;

    private ComboManager() {}

    private static final class Combo {
        final UUID id1;
        final UUID id2;
        boolean moverIsFirst = true;
        int ticksLeft = SWITCH_TICKS;
        int tickCounter = 0;
        GameMode mode1;
        GameMode mode2;
        // second player's original state (restored when the combination ends)
        ItemStack[] saved2;
        float health2;
        float sat2;
        int food2;
        // controller input state
        boolean attackHeld, useHeld, prevUseHeld, mineBlocked;
        int attackClicks, useClicks, useRepeat, mineCooldown, swingTick;
        BlockPos miningPos;
        float miningProgress;

        Combo(UUID a, UUID b) {
            id1 = a;
            id2 = b;
        }
    }

    public static boolean isActive() {
        return current != null;
    }

    // ------------------------------------------------------------------ start / stop

    public static String start(MinecraftServer server, ServerPlayerEntity first, ServerPlayerEntity second) {
        if (current != null) return "A combination is already running. Use /combine stop first.";
        if (first.getUuid().equals(second.getUuid())) return "Pick two different players.";
        if (first.isSpectator() || second.isSpectator()) return "Neither player can be in spectator mode.";
        if (!first.isAlive() || !second.isAlive()) return "Both players must be alive.";

        Combo c = new Combo(first.getUuid(), second.getUuid());
        c.mode1 = first.interactionManager.getGameMode();
        c.mode2 = second.interactionManager.getGameMode();
        c.saved2 = snapshot(second.getInventory());
        c.health2 = second.getHealth();
        c.food2 = second.getHungerManager().getFoodLevel();
        c.sat2 = second.getHungerManager().getSaturationLevel();

        second.closeHandledScreen();
        second.getInventory().clear();
        second.changeGameMode(GameMode.SPECTATOR);
        second.teleport(first.getServerWorld(), first.getX(), first.getY(), first.getZ(), first.getYaw(), first.getPitch());
        second.setCameraEntity(first);

        current = c;
        sendState(c, first, second);
        return null;
    }

    public static void onDisconnect(MinecraftServer server, UUID who) {
        Combo c = current;
        if (c != null && (c.id1.equals(who) || c.id2.equals(who))) {
            stop(server, "A player left, combination ended.");
        }
    }

    public static void stop(MinecraftServer server, String reason) {
        Combo c = current;
        if (c == null) return;
        current = null;

        ServerPlayerEntity p1 = server.getPlayerManager().getPlayer(c.id1);
        ServerPlayerEntity p2 = server.getPlayerManager().getPlayer(c.id2);

        if (p1 != null && p2 != null) {
            ServerPlayerEntity m = c.moverIsFirst ? p1 : p2;
            ServerPlayerEntity b = c.moverIsFirst ? p2 : p1;
            releaseActions(c, m);
            m.closeHandledScreen();

            // controller goes back to their own body
            b.setCameraEntity(b);
            b.changeGameMode(c.moverIsFirst ? c.mode2 : c.mode1);
            b.teleport(m.getServerWorld(), m.getX(), m.getY(), m.getZ(), m.getYaw(), m.getPitch());

            // the shared inventory always ends up with the FIRST player
            if (!c.moverIsFirst && m.isAlive()) {
                moveInventory(m, p1);
                copyVitals(m, p1);
            }

            // the second player gets their original stuff back
            restore(p2.getInventory(), c.saved2);
            if (p2.isAlive()) {
                p2.setHealth(c.health2);
                p2.getHungerManager().setFoodLevel(c.food2);
                p2.getHungerManager().setSaturationLevel(c.sat2);
            }
            sendSlot(p1);
            sendSlot(p2);
            safeSend(p1, new StatePayload(0, 0, 0, 0f, 0));
            safeSend(p2, new StatePayload(0, 0, 0, 0f, 0));
        }
        server.getPlayerManager().broadcast(Text.literal(reason), false);
    }

    // ------------------------------------------------------------------ tick

    public static void tick(MinecraftServer server) {
        Combo c = current;
        if (c == null) return;

        ServerPlayerEntity p1 = server.getPlayerManager().getPlayer(c.id1);
        ServerPlayerEntity p2 = server.getPlayerManager().getPlayer(c.id2);
        if (p1 == null || p2 == null) {
            stop(server, "A player left, combination ended.");
            return;
        }
        ServerPlayerEntity m = c.moverIsFirst ? p1 : p2;
        ServerPlayerEntity b = c.moverIsFirst ? p2 : p1;
        if (!m.isAlive() || !b.isAlive()) {
            stop(server, "A player died, combination ended.");
            return;
        }

        // keep the controller glued to the mover (also across dimensions)
        if (b.getServerWorld() != m.getServerWorld()) {
            b.setCameraEntity(b);
            b.teleport(m.getServerWorld(), m.getX(), m.getY(), m.getZ(), m.getYaw(), m.getPitch());
            b.setCameraEntity(m);
        }
        if (b.getCameraEntity() != m) b.setCameraEntity(m);

        applyInputs(c, m);

        if (--c.ticksLeft <= 0) {
            swap(c, p1, p2);
        }

        ServerPlayerEntity m2 = c.moverIsFirst ? p1 : p2;
        ServerPlayerEntity b2 = c.moverIsFirst ? p2 : p1;
        List<ItemStack> stacks = new ArrayList<>();
        for (Slot s : m2.playerScreenHandler.slots) stacks.add(s.getStack().copy());
        safeSend(b2, new InvPayload(stacks, m2.playerScreenHandler.getCursorStack().copy()));

        if (c.tickCounter++ % 5 == 0) sendState(c, p1, p2);
    }

    private static void swap(Combo c, ServerPlayerEntity p1, ServerPlayerEntity p2) {
        boolean moverFirst = c.moverIsFirst;
        ServerPlayerEntity oldM = moverFirst ? p1 : p2;
        ServerPlayerEntity newM = moverFirst ? p2 : p1;

        releaseActions(c, oldM);
        oldM.closeHandledScreen(); // returns cursor item + crafting grid to the inventory

        newM.setCameraEntity(newM);
        newM.changeGameMode(moverFirst ? c.mode2 : c.mode1);
        newM.teleport(oldM.getServerWorld(), oldM.getX(), oldM.getY(), oldM.getZ(), oldM.getYaw(), oldM.getPitch());
        moveInventory(oldM, newM);
        copyVitals(oldM, newM);
        sendSlot(newM);

        oldM.changeGameMode(GameMode.SPECTATOR);
        oldM.setCameraEntity(newM);

        c.moverIsFirst = !moverFirst;
        c.ticksLeft = SWITCH_TICKS;
        sendState(c, p1, p2);
    }

    // ------------------------------------------------------------------ input from the controller

    public static void onAction(ServerPlayerEntity sender, ActionPayload p) {
        Combo c = current;
        if (c == null) return;
        MinecraftServer server = sender.getServer();
        if (server == null) return;
        UUID controllerId = c.moverIsFirst ? c.id2 : c.id1;
        if (!sender.getUuid().equals(controllerId)) return;
        ServerPlayerEntity m = server.getPlayerManager().getPlayer(c.moverIsFirst ? c.id1 : c.id2);
        if (m == null) return;

        switch (p.type()) {
            case 0 -> {
                boolean atk = p.a() == 1;
                boolean use = p.b() == 1;
                if (atk && !c.attackHeld) c.attackClicks++;
                if (use && !c.useHeld) c.useClicks++;
                c.attackHeld = atk;
                c.useHeld = use;
            }
            case 1 -> setSlot(m, p.a());
            case 2 -> setSlot(m, Math.floorMod(m.getInventory().selectedSlot - Integer.signum(p.a()), 9));
            case 3 -> click(m, p);
            case 4 -> m.playerScreenHandler.onClosed(m);
            default -> { }
        }
    }

    private static void click(ServerPlayerEntity m, ActionPayload p) {
        int slot = p.a();
        int size = m.playerScreenHandler.slots.size();
        if (slot != -1 && slot != -999 && (slot < 0 || slot >= size)) return;
        SlotActionType[] types = SlotActionType.values();
        if (p.c() < 0 || p.c() >= types.length) return;
        m.playerScreenHandler.onSlotClick(slot, p.b(), types[p.c()], m);
    }

    private static void setSlot(ServerPlayerEntity m, int slot) {
        if (slot < 0 || slot > 8) return;
        if (m.getInventory().selectedSlot != slot) {
            if (m.isUsingItem()) m.clearActiveItem();
            m.getInventory().selectedSlot = slot;
        }
        sendSlot(m);
    }

    private static void sendSlot(ServerPlayerEntity p) {
        try {
            p.networkHandler.sendPacket(new UpdateSelectedSlotS2CPacket(p.getInventory().selectedSlot));
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ left / right click on behalf of the mover

    private static void applyInputs(Combo c, ServerPlayerEntity m) {
        ServerWorld world = m.getServerWorld();
        GameMode gm = m.interactionManager.getGameMode();

        // ---- left click
        int clicks = c.attackClicks;
        c.attackClicks = 0;
        if (clicks > 0) {
            m.swingHand(Hand.MAIN_HAND, true);
            Entity e = entityTarget(m);
            if (e != null) {
                m.attack(e);
                stopMining(c, m);
                c.mineBlocked = true;
            }
        }
        if (!c.attackHeld) {
            c.mineBlocked = false;
            stopMining(c, m);
        } else if (!c.mineBlocked) {
            mine(c, m, world, gm);
        }

        // ---- right click
        int uc = c.useClicks;
        c.useClicks = 0;
        if (c.useHeld && c.useRepeat > 0) c.useRepeat--;
        boolean fire = uc > 0 || (c.useHeld && c.useRepeat <= 0 && !m.isUsingItem());
        if (fire) {
            doUse(m);
            c.useRepeat = 4;
        }
        if (!c.useHeld && (c.prevUseHeld || uc > 0) && m.isUsingItem()) {
            m.stopUsingItem();
        }
        c.prevUseHeld = c.useHeld;
    }

    private static void mine(Combo c, ServerPlayerEntity m, ServerWorld world, GameMode gm) {
        if (c.mineCooldown > 0) {
            c.mineCooldown--;
            return;
        }
        BlockHitResult hit = blockTarget(m);
        if (hit == null) {
            stopMining(c, m);
            return;
        }
        BlockPos pos = hit.getBlockPos();
        BlockState state = world.getBlockState(pos);
        if (state.isAir()) {
            stopMining(c, m);
            return;
        }
        if (!pos.equals(c.miningPos)) {
            stopMining(c, m);
            c.miningPos = pos;
            c.miningProgress = 0f;
        }
        if (c.swingTick++ % 6 == 0) m.swingHand(Hand.MAIN_HAND, true);

        c.miningProgress += gm.isCreative() ? 1f : state.calcBlockBreakingDelta(m, world, pos);
        if (c.miningProgress >= 1f) {
            if (!m.isBlockBreakingRestricted(world, pos, gm) && world.canPlayerModifyAt(m, pos)) {
                m.interactionManager.tryBreakBlock(pos);
            }
            stopMining(c, m);
            c.mineCooldown = 5;
        } else {
            world.setBlockBreakingInfo(m.getId(), pos, (int) (c.miningProgress * 10f));
        }
    }

    private static void stopMining(Combo c, ServerPlayerEntity m) {
        if (c.miningPos != null) {
            m.getServerWorld().setBlockBreakingInfo(m.getId(), c.miningPos, -1);
        }
        c.miningPos = null;
        c.miningProgress = 0f;
    }

    private static void doUse(ServerPlayerEntity m) {
        Hand hand = Hand.MAIN_HAND;
        ServerWorld world = m.getServerWorld();

        Entity e = entityTarget(m);
        if (e != null) {
            ActionResult r = m.interact(e, hand);
            if (r.isAccepted()) {
                m.swingHand(hand, true);
                return;
            }
        }

        ItemStack stack = m.getStackInHand(hand);
        BlockHitResult bhr = blockTarget(m);
        if (bhr != null) {
            ActionResult r = m.interactionManager.interactBlock(m, world, stack, hand, bhr);
            if (r.isAccepted()) {
                if (r.shouldSwingHand()) m.swingHand(hand, true);
                return;
            }
            if (r == ActionResult.FAIL) return;
        }
        if (!stack.isEmpty()) {
            ActionResult r = m.interactionManager.interactItem(m, world, stack, hand);
            if (r.shouldSwingHand()) m.swingHand(hand, true);
        }
    }

    private static BlockHitResult blockTarget(ServerPlayerEntity m) {
        HitResult hr = m.raycast(4.5, 1.0F, false);
        if (hr.getType() == HitResult.Type.BLOCK) return (BlockHitResult) hr;
        return null;
    }

    private static Entity entityTarget(ServerPlayerEntity m) {
        double reach = 3.0;
        Vec3d eye = m.getEyePos();
        Vec3d look = m.getRotationVec(1.0F);
        Vec3d end = eye.add(look.multiply(reach));
        Box box = m.getBoundingBox().stretch(look.multiply(reach)).expand(1.0);
        double max = reach * reach;
        HitResult blockHit = m.raycast(reach, 1.0F, false);
        if (blockHit.getType() != HitResult.Type.MISS) {
            max = Math.min(max, blockHit.getPos().squaredDistanceTo(eye));
        }
        EntityHitResult r = ProjectileUtil.raycast(m, eye, end, box, e -> !e.isSpectator() && e.canHit(), max);
        return r == null ? null : r.getEntity();
    }

    private static void releaseActions(Combo c, ServerPlayerEntity m) {
        stopMining(c, m);
        if (m.isUsingItem()) m.stopUsingItem();
        c.attackHeld = false;
        c.useHeld = false;
        c.prevUseHeld = false;
        c.attackClicks = 0;
        c.useClicks = 0;
        c.mineBlocked = false;
    }

    // ------------------------------------------------------------------ shared state helpers

    private static ItemStack[] snapshot(PlayerInventory inv) {
        ItemStack[] a = new ItemStack[inv.size()];
        for (int i = 0; i < a.length; i++) a[i] = inv.getStack(i).copy();
        return a;
    }

    private static void restore(PlayerInventory inv, ItemStack[] a) {
        for (int i = 0; i < a.length && i < inv.size(); i++) inv.setStack(i, a[i].copy());
    }

    private static void moveInventory(ServerPlayerEntity from, ServerPlayerEntity to) {
        ItemStack[] s = snapshot(from.getInventory());
        int slot = from.getInventory().selectedSlot;
        from.getInventory().clear();
        restore(to.getInventory(), s);
        to.getInventory().selectedSlot = slot;
    }

    private static void copyVitals(ServerPlayerEntity from, ServerPlayerEntity to) {
        if (!from.isAlive() || !to.isAlive()) return;
        to.setHealth(from.getHealth());
        to.getHungerManager().setFoodLevel(from.getHungerManager().getFoodLevel());
        to.getHungerManager().setSaturationLevel(from.getHungerManager().getSaturationLevel());
    }

    private static void sendState(Combo c, ServerPlayerEntity p1, ServerPlayerEntity p2) {
        ServerPlayerEntity m = c.moverIsFirst ? p1 : p2;
        ServerPlayerEntity b = c.moverIsFirst ? p2 : p1;
        int sel = m.getInventory().selectedSlot;
        float hp = m.getHealth();
        int food = m.getHungerManager().getFoodLevel();
        safeSend(m, new StatePayload(1, c.ticksLeft, sel, hp, food));
        safeSend(b, new StatePayload(2, c.ticksLeft, sel, hp, food));
    }

    private static void safeSend(ServerPlayerEntity p, CustomPayload payload) {
        try {
            ServerPlayNetworking.send(p, payload);
        } catch (Exception ignored) {
        }
    }
}
