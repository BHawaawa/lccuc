package cn.lccuc.client;

import cn.lccuc.network.BrowserNetworking;
import cn.lccuc.content.AudioLayouts;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

public final class AudioSettingsScreen extends Screen {
    private final Screen parent;
    private final BlockPos pos;
    private final float[] values;
    private final TextFieldWidget[] fields = new TextFieldWidget[3];
    private static final String[] LABELS = {"可听距离 1–96 格", "音量 0–2", "衰减指数 0.1–4"};
    private int channel;
    private int model;
    private int position;
    private String error = "";
    public AudioSettingsScreen(Screen parent, BlockPos pos, float radius, float volume, float curve, int channel) {
        this(parent, pos, radius, volume, curve, channel, -1, -1);
    }
    public AudioSettingsScreen(Screen parent, BlockPos pos, float radius, float volume, float curve, int channel, int model, int position) {
        super(Text.literal("声音与空间设置")); this.parent = parent; this.pos = pos;
        values = new float[]{radius, volume, curve}; this.channel = channel;
        this.model = model;
        this.position = position;
    }
    @Override protected void init() {
        for (int i = 0; i < 3; i++) {
            fields[i] = new TextFieldWidget(textRenderer, width / 2 + 25, height / 2 - 65 + i * 28, 100, 20, Text.literal(LABELS[i]));
            fields[i].setText(Float.toString(values[i])); fields[i].setMaxLength(10); addDrawableChild(fields[i]);
        }
        addDrawableChild(ButtonWidget.builder(channelLabel(), button -> { channel = (channel + 1) % 3; button.setMessage(channelLabel()); })
                .dimensions(width / 2 - 125, height / 2 + 22, 250, 20).build());
        if (model >= 0) {
            addDrawableChild(ButtonWidget.builder(modelLabel(), button -> {
                model = (model + 1) % AudioLayouts.Model.values().length;
                button.setMessage(modelLabel());
            }).dimensions(width / 2 - 125, height / 2 + 48, 120, 20).build());
            addDrawableChild(ButtonWidget.builder(positionLabel(), button -> {
                position = position >= AudioLayouts.Position.values().length - 1 ? -1 : position + 1;
                button.setMessage(positionLabel());
            }).dimensions(width / 2 + 5, height / 2 + 48, 120, 20).build());
        }
        int buttons = height / 2 + (model >= 0 ? 75 : 52);
        addDrawableChild(ButtonWidget.builder(Text.literal("保存"), button -> save()).dimensions(width / 2 - 125, buttons, 120, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("取消"), button -> close()).dimensions(width / 2 + 5, buttons, 120, 20).build());
    }
    private Text modelLabel() { return Text.literal("声道布局 " + AudioLayouts.Model.values()[model].label); }
    private Text positionLabel() { return Text.literal("方位 " + (position < 0 ? "未指定" : AudioLayouts.Position.values()[position].label)); }
    private Text channelLabel() { return Text.literal("输入声道：" + new String[]{"立体声混合", "左声道", "右声道"}[channel]); }
    private void save() {
        try {
            for (int i = 0; i < 3; i++) { values[i] = Float.parseFloat(fields[i].getText()); if (!Float.isFinite(values[i])) throw new NumberFormatException(); }
            if (values[0] < 1 || values[0] > 96 || values[1] < 0 || values[1] > 2 || values[2] < .1 || values[2] > 4) throw new NumberFormatException();
            var buffer = PacketByteBufs.create(); buffer.writeBlockPos(pos);
            for (float value : values) buffer.writeFloat(value);
            buffer.writeVarInt(channel);
            if (model >= 0) { buffer.writeVarInt(model); buffer.writeVarInt(position + 1); }
            ClientPlayNetworking.send(BrowserNetworking.AUDIO_SETTINGS, buffer); close();
        } catch (NumberFormatException e) { error = "请输入范围内的有效数字"; }
    }
    @Override public void render(DrawContext context, int x, int y, float delta) {
        renderBackground(context);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, height / 2 - 95, 0xffffff);
        for (int i = 0; i < 3; i++) context.drawTextWithShadow(textRenderer, LABELS[i], width / 2 - 125, height / 2 - 60 + i * 28, 0xc6dcff);
        context.drawCenteredTextWithShadow(textRenderer, error, width / 2, height / 2 + (model >= 0 ? 97 : 80), 0xff8888);
        super.render(context, x, y, delta);
    }
    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
