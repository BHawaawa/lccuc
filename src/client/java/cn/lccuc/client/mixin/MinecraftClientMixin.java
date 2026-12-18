package cn.lccuc.client.mixin;

import cn.lccuc.content.ModContent;
import cn.lccuc.client.BrowserClient;
import cn.lccuc.network.BrowserNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.hit.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Presentation pen left click must also work when aimed at the air. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void lccuc$useSurface(CallbackInfo callback) {
        if (cn.lccuc.client.mtr.MtrDriverHud.shouldConsumeDoorInput(false)) { callback.cancel(); return; }
        if (cn.lccuc.client.BrowserInputGuard.blockUse() || BrowserClient.useSurface(false)) callback.cancel();
    }

    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void lccuc$pageUp(CallbackInfoReturnable<Boolean> callback) {
        if (cn.lccuc.client.mtr.MtrDriverHud.shouldConsumeDoorInput(true)) { callback.setReturnValue(false); return; }
        if (cn.lccuc.client.BrowserInputGuard.blockAttack() || BrowserClient.useSurface(true)) { callback.setReturnValue(false); return; }
        MinecraftClient client = (MinecraftClient)(Object)this;
        if (client.player == null || !client.player.getMainHandStack().isOf(ModContent.PAGE_PEN)) return;
        PacketByteBuf buffer = PacketByteBufs.create();
        boolean block = client.crosshairTarget instanceof BlockHitResult;
        buffer.writeBoolean(block);
        if (block) buffer.writeBlockPos(((BlockHitResult)client.crosshairTarget).getBlockPos());
        ClientPlayNetworking.send(BrowserNetworking.PAGE, buffer);
        callback.setReturnValue(false);
    }
}
