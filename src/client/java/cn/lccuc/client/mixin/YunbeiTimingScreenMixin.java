package cn.lccuc.client.mixin;

import cn.lccuc.yunbei.LinkWandNetworking;
import cn.lccuc.client.yunbei.YunbeiSignalClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.List;

@Environment(EnvType.CLIENT)
@Pseudo
@Mixin(targets = "com.beigu.yunbeiuc.screen.TrafficLightsTimingScreen", remap = false)
abstract class YunbeiTimingScreenMixin extends Screen {
    @Shadow private String groupId;
    @Shadow private List<BlockPos> positions;
    @Unique private boolean lccuc$railway;
    @Unique private boolean lccuc$added;
    protected YunbeiTimingScreenMixin(net.minecraft.text.Text title) { super(title); }

    @Inject(method = "rebuildLayout", at = @At("TAIL"), remap = false, require = 0)
    private void lccuc$addModeButton(CallbackInfo ci) {
        if (positions == null || positions.isEmpty()) return;
        lccuc$railway = YunbeiSignalClient.railwayMode(groupId);
        addDrawableChild(ButtonWidget.builder(net.minecraft.text.Text.literal(lccuc$railway ? "铁路控制" : "信号灯控制"), button -> {
            lccuc$railway = !lccuc$railway;
            YunbeiSignalClient.setRailwayMode(groupId, lccuc$railway);
            button.setMessage(net.minecraft.text.Text.literal(lccuc$railway ? "铁路控制" : "信号灯控制"));
            var buf = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
            buf.writeString(groupId); buf.writeBlockPos(positions.get(0)); buf.writeBoolean(lccuc$railway);
            ClientPlayNetworking.send(LinkWandNetworking.SET_MODE, buf);
        }).dimensions(width / 2 + 75, height / 2 - 62, 100, 20).build());
    }
}

