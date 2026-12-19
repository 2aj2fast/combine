package com.combinemod;

import java.util.List;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Server -> controller: the mover's inventory screen contents + cursor item. */
public record InvPayload(List<ItemStack> stacks, ItemStack cursor) implements CustomPayload {
    public static final CustomPayload.Id<InvPayload> ID =
            new CustomPayload.Id<>(Identifier.of("combinemod", "inv"));

    public static final PacketCodec<RegistryByteBuf, InvPayload> CODEC = PacketCodec.tuple(
            ItemStack.OPTIONAL_LIST_PACKET_CODEC, InvPayload::stacks,
            ItemStack.OPTIONAL_PACKET_CODEC, InvPayload::cursor,
            InvPayload::new);

    @Override
    public CustomPayload.Id<? extends CustomPayload> getId() {
        return ID;
    }
}
