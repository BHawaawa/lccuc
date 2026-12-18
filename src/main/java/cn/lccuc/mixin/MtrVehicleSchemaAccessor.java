package cn.lccuc.mixin;

import org.mtr.core.generated.data.VehicleSchema;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Accesses movement state declared by MTR's generated VehicleSchema superclass. */
@Pseudo
@Mixin(VehicleSchema.class)
public interface MtrVehicleSchemaAccessor {
    @Accessor("speed")
    double lccuc$getSpeed();

    @Accessor("speed")
    void lccuc$setSpeed(double speed);
}