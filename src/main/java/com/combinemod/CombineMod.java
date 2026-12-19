package com.combinemod;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

public class CombineMod implements ModInitializer {
    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(ActionPayload.ID, ActionPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(StatePayload.ID, StatePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(InvPayload.ID, InvPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ActionPayload.ID,
                (payload, context) -> ComboManager.onAction(context.player(), payload));

        ServerTickEvents.END_SERVER_TICK.register(ComboManager::tick);

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                ComboManager.onDisconnect(server, handler.getPlayer().getUuid()));

        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
                ComboManager.stop(server, "Server stopping, combination ended."));

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(CommandManager.literal("combine")
                        .then(CommandManager.literal("stop").executes(ctx -> {
                            if (!ComboManager.isActive()) {
                                ctx.getSource().sendError(Text.literal("No combination is running."));
                                return 0;
                            }
                            ComboManager.stop(ctx.getSource().getServer(), "Combination stopped.");
                            return 1;
                        }))
                        .then(CommandManager.argument("first", EntityArgumentType.player())
                                .then(CommandManager.argument("second", EntityArgumentType.player())
                                        .executes(ctx -> {
                                            ServerPlayerEntity first = EntityArgumentType.getPlayer(ctx, "first");
                                            ServerPlayerEntity second = EntityArgumentType.getPlayer(ctx, "second");
                                            String error = ComboManager.start(ctx.getSource().getServer(), first, second);
                                            if (error != null) {
                                                ctx.getSource().sendError(Text.literal(error));
                                                return 0;
                                            }
                                            ctx.getSource().getServer().getPlayerManager().broadcast(
                                                    Text.literal(first.getName().getString() + " and "
                                                            + second.getName().getString()
                                                            + " are now ONE player! Roles swap every minute."), false);
                                            return 1;
                                        })))));
    }
}
