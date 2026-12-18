package cn.lccuc.mixin;

import cn.lccuc.mtr.SplitService;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "org.mtr.core.data.Depot", remap = false)
abstract class MtrDepotMixin {
    @Unique private Object lccuc$normal;
    @Inject(method = "writeRouteCache", at = @At("HEAD"))
    private void lccuc$choose(CallbackInfo ci) { lccuc$normal = SplitService.select(this); }
    @Inject(method = "writeRouteCache", at = @At("RETURN"))
    private void lccuc$restore(CallbackInfo ci) { SplitService.restore(this, lccuc$normal); lccuc$normal = null; }
    @Inject(method = "generateMainRoute", at = @At("HEAD"))
    private void lccuc$refresh(CallbackInfo ci) { SplitService.refresh(this); }
}
