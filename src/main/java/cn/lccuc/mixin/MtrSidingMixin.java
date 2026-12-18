package cn.lccuc.mixin;

import cn.lccuc.mtr.MtrOperations;
import cn.lccuc.mtr.SplitRun;
import cn.lccuc.mtr.MtrTuning;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "org.mtr.core.data.Siding", remap = false)
abstract class MtrSidingMixin {
    @Inject(method = "simulateTrain", at = @At("HEAD"), cancellable = true)
    private void lccuc$prepare(long millis, @Coerce Object positions, org.spongepowered.asm.mixin.injection.callback.CallbackInfo callback) {
        if (SplitRun.before(this)) callback.cancel();
    }

    @Inject(method = "simulateTrain", at = @At("RETURN"))
    private void lccuc$reclaimShunts(long millis, @Coerce Object positions, org.spongepowered.asm.mixin.injection.callback.CallbackInfo callback) {
        SplitRun.after(this,millis,positions);
        MtrOperations.reclaimShunts(this);
    }

    @Inject(method = "roundAcceleration", at = @At("HEAD"), cancellable = true)
    private static void lccuc$finerAcceleration(double acceleration, CallbackInfoReturnable<Double> result) {
        result.setReturnValue(MtrTuning.roundedAcceleration(acceleration));
    }

    @Inject(method = "getUpcomingSlowerSpeed", at = @At("HEAD"), cancellable = true)
    private static void lccuc$enableEarlyBraking(@Coerce Object path, int index, double progress, double speed,
                                                 double deceleration, CallbackInfoReturnable<Double> result) {
        if (!MtrTuning.earlyBraking()) result.setReturnValue(-1.0);
    }
}
