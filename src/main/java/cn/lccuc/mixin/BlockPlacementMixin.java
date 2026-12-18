package cn.lccuc.mixin;

import cn.lccuc.content.AudioLayouts;
import cn.lccuc.content.CityModCompat;
import cn.lccuc.content.ProcessorBlockEntity;
import cn.lccuc.content.ScreenBlockEntity;
import cn.lccuc.content.SpeakerBlockEntity;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Block.class)
abstract class BlockPlacementMixin {
    @Inject(method = "onPlaced", at = @At("TAIL"))
    private void lccuc$ownCityDevice(World world, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack, CallbackInfo ci) {
        if (!world.isClient && placer instanceof PlayerEntity player && CityModCompat.supportsDevice(state)) {
            var device = world.getBlockEntity(pos);
            ProcessorBlockEntity processor = CityModCompat.processor(device);
            if (processor != null) processor.setOwner(player.getUuid());
            if (device instanceof ScreenBlockEntity screen) screen.setOwner(player.getUuid());
            if (device instanceof SpeakerBlockEntity speaker && world instanceof ServerWorld server
                    && player instanceof ServerPlayerEntity serverPlayer) {
                AudioLayouts.get(server).placed(server, speaker, serverPlayer);
            }
        }
    }
}
