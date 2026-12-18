package cn.lccuc.mixin;

import cn.lccuc.mtr.MtrOperations;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "org.mtr.core.generated.data.VehicleSchema", remap = false)
abstract class MtrVehicleSaveMixin {
    @Inject(method = "serializeData", at = @At("RETURN"))
    private void lccuc$writeMovement(@Coerce Object writer, CallbackInfo callback) {
        cn.lccuc.mtr.SplitRun.save(this,writer);
        MtrOperations.saveMovement(this, writer);
    }
}
