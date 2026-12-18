package cn.lccuc.client.mixin;

import cn.lccuc.client.builder.BuildPanel;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class StudioCameraMixin {
    @Shadow protected abstract void setRotation(float yaw,float pitch);
    @Shadow protected abstract void setPos(double x,double y,double z);
    @Shadow private boolean thirdPerson;

    @Inject(method="update",at=@At("TAIL"))
    private void studio$orbit(BlockView world, Entity entity, boolean third, boolean reverse, float delta, CallbackInfo ci) {
        var view=BuildPanel.camera();
        if (view==null) return;
        thirdPerson=true;
        setRotation(view.yaw(),view.pitch());
        var p=view.position();
        setPos(p.x,p.y,p.z);
    }
}
