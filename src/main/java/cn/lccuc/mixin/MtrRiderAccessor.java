package cn.lccuc.mixin;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets="org.mtr.mod.client.VehicleRidingMovement",remap=false)
public interface MtrRiderAccessor {
    @Accessor("ridingVehicleId") static void lccuc$vehicle(long id) { throw new AssertionError(); }
    @Accessor("ridingVehicleCarNumber") static int lccuc$car() { throw new AssertionError(); }
    @Accessor("ridingVehicleCarNumber") static void lccuc$car(int index) { throw new AssertionError(); }
}
