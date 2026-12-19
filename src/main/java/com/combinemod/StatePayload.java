package com.combinemod;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Server -> client. role: 0 = none, 1 = mover (moves + looks), 2 = controller (inventory + clicks). */
public record StatePayload(int role, int ticksLeft, int selected, float health, int food) implements CustomPayload {
    public static final CustomPayload.Id<StatePayload> ID =
            new CustomPayload.Id<>(Identifier.of("combinemod", "state"));

    public static final PacketCodec<RegistryByteBuf, StatePayload> CODEC = PacketCodec.tuple(
            PacketCodecs.INTEGER, StatePayload::role,
            PacketCodecs.INTEGER, StatePayload::ticksLeft,
            PacketCodecs.INTEGER, StatePayload::selected,
            PacketCodecs.FLOAT, StatePayload::health,
            PacketCodecs.INTEGER, StatePayload::food,
            StatePayload::new);

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
