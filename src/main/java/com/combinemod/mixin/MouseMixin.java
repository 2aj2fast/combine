package com.combinemod.mixin;

import com.combinemod.ActionPayload;
import com.combinemod.CombineClient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Mouse;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
public class MouseMixin {
    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void combinemod$scroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (CombineClient.role == 0) return;
        if (MinecraftClient.getInstance().currentScreen != null) return;
        if (CombineClient.role == 2) {
            int dir = vertical > 0 ? 1 : (vertical < 0 ? -1 : 0);
            if (dir != 0) ClientPlayNetworking.send(new ActionPayload(2, dir, 0, 0));
        }
        ci.cancel();
    }
}
