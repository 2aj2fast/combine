package com.combinemod.mixin;

import com.combinemod.ActionPayload;
import com.combinemod.CombineClient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.screen.slot.SlotActionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerInteractionManager.class)
public class ClientInteractionManagerMixin {
    /** The controller's inventory clicks are sent to the server and applied to the mover's inventory. */
    @Inject(method = "clickSlot", at = @At("HEAD"), cancellable = true)
    private void combinemod$click(int syncId, int slotId, int button, SlotActionType actionType,
                                  PlayerEntity player, CallbackInfo ci) {
        if (CombineClient.role == 2 && syncId == 0) {
            ClientPlayNetworking.send(new ActionPayload(3, slotId, button, actionType.ordinal()));
            ci.cancel();
        }
    }
}
