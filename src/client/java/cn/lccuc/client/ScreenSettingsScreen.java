package cn.lccuc.client;

import cn.lccuc.network.BrowserNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

public final class ScreenSettingsScreen extends Screen {
    private final BlockPos pos;
    private final boolean modelBound;
    private final float[] values;
    private final TextFieldWidget[] fields = new TextFieldWidget[8];
    private final float radius, volume, curve;
    private final int channel;
    private String error = "";
    private static final String[] LABELS = {"X 轴尺寸（格）", "Y 轴尺寸（格）", "X 轴旋转（度）", "Y 轴旋转（度）", "Z 轴旋转（度）", "X 轴偏移（格）", "Y 轴偏移（格）", "Z 轴偏移（格）"};

    public ScreenSettingsScreen(BlockPos pos, float[] values, float radius, float volume, float curve, int channel, boolean modelBound) {
        super(Text.literal("屏幕设置")); this.modelBound = modelBound; this.pos = pos; this.values = values; this.radius = radius; this.volume = volume; this.curve = curve; this.channel = channel;
    }

    @Override
    protected void init() {
        addDrawableChild(ButtonWidget.builder(Text.literal("声音设置"), button -> client.setScreen(new AudioSettingsScreen(this, pos, radius, volume, curve, channel)))
                .dimensions(width - 86, 5, 80, 20).build());
        if (modelBound) {
            addDrawableChild(ButtonWidget.builder(Text.literal("关闭"), button -> close())
                    .dimensions(width / 2 - 60, height / 2 + 24, 120, 20).build());
            return;
        }
        int left = width / 2 - 130, top = Math.max(28, (height - 216) / 2);
        for (int i = 0; i < fields.length; i++) {
            String existing = fields[i] == null ? Float.toString(values[i]) : fields[i].getText();
            fields[i] = new TextFieldWidget(textRenderer, left + 150, top + i * 21, 100, 20, Text.literal(LABELS[i]));
            fields[i].setMaxLength(14); fields[i].setText(existing); addDrawableChild(fields[i]);
        }
        addDrawableChild(ButtonWidget.builder(Text.literal("保存"), button -> save()).dimensions(left, top + 174, 120, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("取消"), button -> close()).dimensions(left + 130, top + 174, 120, 20).build());
    }

    private void save() {
        float[] parsed = new float[8];
        try {
            for (int i = 0; i < parsed.length; i++) {
                parsed[i] = Float.parseFloat(fields[i].getText());
                if (!Float.isFinite(parsed[i])) throw new NumberFormatException();
            }
            if (parsed[0] < 0.25f || parsed[0] > 32 || parsed[1] < 0.25f || parsed[1] > 32) {
                error = "屏幕宽高范围为 0.25～32 格"; return;
            }
            for (int i = 5; i < 8; i++) {
                if (Math.abs(parsed[i]) > 32) { error = "偏移范围为 -32～32 格"; return; }
            }
            PacketByteBuf buffer = PacketByteBufs.create(); buffer.writeBlockPos(pos);
            for (float value : parsed) buffer.writeFloat(value);
            ClientPlayNetworking.send(BrowserNetworking.SETTINGS, buffer); close();
        } catch (NumberFormatException e) { error = "请输入有效数字；旋转参数使用角度"; }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderBackground(context);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 15, 0xffffff);
        if (modelBound) {
            context.drawCenteredTextWithShadow(textRenderer, "画面尺寸与位置由 CityMod 模型决定", width / 2, height / 2, 0xb9d6ec);
            super.render(context, mouseX, mouseY, delta);
            return;
        }
        int left = width / 2 - 130, top = Math.max(28, (height - 216) / 2);
        for (int i = 0; i < LABELS.length; i++) context.drawTextWithShadow(textRenderer, LABELS[i], left, top + i * 21 + 6, 0xb9d6ec);
        context.drawCenteredTextWithShadow(textRenderer, error, width / 2, top + 198, 0xff8888);
        super.render(context, mouseX, mouseY, delta);
    }

    @Override public boolean shouldPause() { return false; }
}
