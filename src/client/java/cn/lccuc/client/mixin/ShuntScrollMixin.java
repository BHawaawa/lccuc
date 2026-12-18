package cn.lccuc.client.mixin;

import cn.lccuc.client.mtr.MtrDriverHud;
import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mouse.class)
public abstract class ShuntScrollMixin {
    @Inject(method="onMouseScroll", at=@At("HEAD"), cancellable=true)
    private void lccuc$scroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (MtrDriverHud.scroll(vertical)) ci.cancel();
    }
}
