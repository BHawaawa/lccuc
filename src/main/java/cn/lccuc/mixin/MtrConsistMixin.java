package cn.lccuc.mixin;

import cn.lccuc.mtr.SplitRun;
import java.util.Arrays;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.core.data.Vehicle;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.client.VehicleRidingMovement;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="org.mtr.mod.data.VehicleExtension",remap=false)
abstract class MtrConsistMixin {
    @Unique private boolean lccuc$warmVisibility;

    @Inject(method="<init>",at=@At(value="INVOKE",target="Lorg/mtr/mod/client/MinecraftClientData;getInstance()Lorg/mtr/mod/client/MinecraftClientData;",ordinal=0))
    private void lccuc$resize(CallbackInfo ci) {
        Vehicle vehicle=(Vehicle)(Object)this;
        var cache=MinecraftClientData.getInstance().vehicleIdToPersistentVehicleData;
        var old=cache.get(vehicle.getId());
        int size=vehicle.vehicleExtraData.immutableVehicleCars.size();
        if (old!=null && old.rayTracing.length!=size) {
            cache.remove(vehicle.getId());
            old.dispose();
            lccuc$warmVisibility=true;
        } else if (old==null && vehicle instanceof SplitRun.Member member && member.lccuc$part()!=null) {
            lccuc$warmVisibility=true;
        }
        var player=MinecraftClient.getInstance().getPlayerMapped();
        if (player==null) return;
        if (VehicleRidingMovement.isRiding(vehicle.getId()) && MtrRiderAccessor.lccuc$car()>=size) MtrRiderAccessor.lccuc$car(0);
        vehicle.vehicleExtraData.iterateRidingEntities(r -> {
            if (r.uuid.equals(player.getUuid()) && r.getRidingCar()>=0 && r.getRidingCar()<size) {
                MtrRiderAccessor.lccuc$vehicle(vehicle.getId());
                MtrRiderAccessor.lccuc$car((int)r.getRidingCar());
            }
        });
    }

    @Inject(method="<init>",at=@At("RETURN"))
    private void lccuc$firstFrame(CallbackInfo ci) {
        // MTR queues the occlusion test but reads the previous result in this frame.
        // Seed only a new consist cache. Subsequent packets must retain culling results.
        if (lccuc$warmVisibility) {
            Arrays.fill(((VehicleExtension)(Object)this).persistentVehicleData.rayTracing,true);
        }
    }
}


