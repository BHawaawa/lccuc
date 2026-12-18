package cn.lccuc.mixin;

import cn.lccuc.content.CityModCompat;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractBlock.AbstractBlockState.class)
abstract class BlockStateMixin {
    @Shadow public abstract Block getBlock();

    @Inject(method = "hasBlockEntity", at = @At("HEAD"), cancellable = true)
    private void lccuc$filterCityEntities(CallbackInfoReturnable<Boolean> cir) {
        if (getBlock() instanceof CityModCompat.Provider) {
            cir.setReturnValue(CityModCompat.supportsDevice((BlockState)(Object)this));
        }
    }

    @Inject(method = "onStateReplaced", at = @At("HEAD"))
    private void lccuc$detachCityDevice(World world, BlockPos pos, BlockState replacement, boolean moved, CallbackInfo ci) {
        if (world instanceof ServerWorld server && replacement.getBlock() != getBlock()
                && CityModCompat.supportsDevice((BlockState)(Object)this)) CityModCompat.removed(server, pos);
    }
}
