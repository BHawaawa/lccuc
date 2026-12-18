package cn.lccuc.mixin;

import cn.lccuc.yunbei.YunbeiTrafficCompat;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.List;

@Pseudo
@Mixin(targets = "com.beigu.yunbeiuc.entity.TrafficLightsBlockEntity", remap = false)
abstract class YunbeiPhaseMixin implements YunbeiTrafficCompat.PhaseMemory {
    @Unique private List<Integer> lccuc$previous;
    @Unique private long lccuc$savedAt;
    @Shadow public abstract List<Integer> getPhaseIndices();
    @Shadow public abstract boolean setPhaseIndices(List<Integer> indices, PlayerEntity player);

    // Yunbei clears the assignments and may auto-assign new ones during a timing update.
    @Inject(method = {"setTimings(I[I[I)V", "setTimings(I[I)V"}, at = @At("HEAD"), require = 0)
    private void lccuc$rememberPhases(CallbackInfo ci) {
        var world = ((BlockEntity)(Object)this).getWorld();
        if (world == null || world.isClient) return;
        lccuc$previous = List.copyOf(getPhaseIndices());
        lccuc$savedAt = world.getTime();
    }

    @Override public void lccuc$restorePhases(int count) {
        var world = ((BlockEntity)(Object)this).getWorld();
        if (lccuc$previous == null || world == null || world.getTime() - lccuc$savedAt > 20) return;
        var valid = lccuc$previous.stream().filter(i -> i >= 0 && i < count).toList();
        lccuc$previous = null;
        if (!valid.isEmpty() && !valid.equals(getPhaseIndices())) setPhaseIndices(valid, null);
    }
}
