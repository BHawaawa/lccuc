package cn.lccuc.mixin;

import cn.lccuc.mtr.MtrOperations;
import cn.lccuc.mtr.SplitRun;
import cn.lccuc.mtr.MtrTuning;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "org.mtr.core.data.Vehicle", remap = false)
abstract class MtrVehicleMixin implements SplitRun.Member {
    @org.spongepowered.asm.mixin.Unique private SplitRun.Part lccuc$split;
    public SplitRun.Part lccuc$part() { return lccuc$split; }
    public void lccuc$part(SplitRun.Part value) { lccuc$split = value; }

    @Inject(method = "startUp", at = @At("HEAD"), cancellable = true)
    private void lccuc$start(CallbackInfo ci) { if (SplitRun.startup(this)) ci.cancel(); }

    @Inject(method = "<init>(Lorg/mtr/core/data/VehicleExtraData;Lorg/mtr/core/data/Siding;Lorg/mtr/core/serializer/ReaderBase;Lorg/mtr/core/data/Data;)V", at = @At("RETURN"))
    private void lccuc$restoreMovement(@Coerce Object extra, @Coerce Object siding, @Coerce Object reader, @Coerce Object data, CallbackInfo callback) {
        SplitRun.restore(this,reader);
        MtrOperations.restoreMovement(this, reader);
    }

    @Inject(method = "simulate", at = @At("HEAD"))
    private void lccuc$tickShunt(long millis, @Coerce Object positions, @Coerce Object times, CallbackInfo callback) {
        MtrOperations.tickShunt(this, millis);
    }

    @ModifyConstant(method = "lambda$updateRidingEntities$1", constant = @Constant(intValue = 7))
    private int lccuc$morePowerNotches(int original) { return 9; }
    @Inject(method = "getPathStoppingPoint", at = @At("RETURN"), cancellable = true)
    private void lccuc$temporaryEndpoint(CallbackInfoReturnable<Double> callback) {
        callback.setReturnValue(SplitRun.destination(this, MtrOperations.limit(this, callback.getReturnValue())));
    }

    @Inject(method = "simulateStopped", at = @At("HEAD"), cancellable = true)
    private void lccuc$holdAtDestination(long millis, @Coerce Object positions, int index, CallbackInfo callback) {
        if (SplitRun.hold(this,positions,index,millis) || MtrOperations.holdStopped(this) || MtrTuning.holdAtPlatform(this, index, millis)) callback.cancel();
    }

    @Inject(method = "simulateMoving", at = @At("HEAD"))
    private void lccuc$beforeMoving(CallbackInfo callback) {
        MtrOperations.beforeMoving(this);
        MtrTuning.clearHold(this);
    }

    @Inject(method = "isCurrentlyManual", at = @At("HEAD"), cancellable = true)
    private void lccuc$temporaryMode(CallbackInfoReturnable<Boolean> callback) {
        Boolean manual = MtrOperations.manualOverride(this);
        if (manual != null) callback.setReturnValue(manual);
    }
}
