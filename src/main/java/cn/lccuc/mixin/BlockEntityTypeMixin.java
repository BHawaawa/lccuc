package cn.lccuc.mixin;

import cn.lccuc.content.CityModCompat;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockEntityType.class)
abstract class BlockEntityTypeMixin {
    @Inject(method = "supports", at = @At("RETURN"), cancellable = true)
    private void lccuc$supportCityDevices(BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue() && CityModCompat.supports((BlockEntityType<?>)(Object)this, state)) cir.setReturnValue(true);
    }
}
