package cn.lccuc.mixin;

import cn.lccuc.mtr.MtrLiftSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "org.mtr.core.data.Lift", remap = false)
abstract class MtrLiftMixin {
    @ModifyConstant(method = {"tick", "pressButton"}, constant = @Constant(doubleValue = 0.000004))
    private double lccuc$liftAcceleration(double original) { return MtrLiftSettings.state(this).acceleration() / 1_000_000; }

    @Redirect(method = "tick", at = @At(value = "INVOKE", ordinal = 0, target = "Lorg/mtr/core/tool/Utilities;clamp(DDD)D"))
    private double lccuc$limitLiftSpeed(double requested, double min, double max) {
        double limit = MtrLiftSettings.state(this).speed() / 1000;
        return cn.lccuc.mtr.MtrLiftPhysics.limit(this, requested, limit);
    }
}
