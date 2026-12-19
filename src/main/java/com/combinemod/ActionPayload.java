package com.combinemod;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * Client -> server, sent by the "inventory/clicks" player.
 * type 0: a = left mouse down (0/1), b = right mouse down (0/1)
 * type 1: a = hotbar slot 0-8
 * type 2: a = scroll direction
 * type 3: inventory click: a = slot, b = button, c = SlotActionType ordinal
 * type 4: inventory screen closed
 */
public record ActionPayload(int type, int a, int b, int c) implements CustomPayload {
    public static final CustomPayload.Id<ActionPayload> ID =
            new CustomPayload.Id<>(Identifier.of("combinemod", "action"));

    public static final PacketCodec<RegistryByteBuf, ActionPayload> CODEC = PacketCodec.tuple(
            PacketCodecs.INTEGER, ActionPayload::type,
            PacketCodecs.INTEGER, ActionPayload::a,
            PacketCodecs.INTEGER, ActionPayload::b,
            PacketCodecs.INTEGER, ActionPayload::c,
            ActionPayload::new);

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
