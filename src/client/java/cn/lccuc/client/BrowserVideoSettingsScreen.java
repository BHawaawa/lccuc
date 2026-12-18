package cn.lccuc.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

public final class BrowserVideoSettingsScreen extends Screen {
    private final Screen parent;
    private TextFieldWidget fps;
    private boolean local = BrowserVideoSettings.localVideo();
    private String error = "";
    public BrowserVideoSettingsScreen(Screen parent) { super(Text.literal("视频设置")); this.parent = parent; }
    @Override protected void init() {
        fps = new TextFieldWidget(textRenderer, width / 2 - 100, height / 2 - 35, 200, 20, Text.literal("目标帧率 1–60"));
        fps.setMaxLength(2); fps.setText(Integer.toString(BrowserVideoSettings.fps())); addDrawableChild(fps);
        addDrawableChild(ButtonWidget.builder(label(), button -> {
            local = !local; button.setMessage(label());
        }).dimensions(width / 2 - 100, height / 2, 200, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("保存"), button -> {
            try {
                int value = Integer.parseInt(fps.getText());
                if (value < 1 || value > 60) throw new NumberFormatException();
                BrowserVideoSettings.configure(value, local); close();
            } catch (NumberFormatException e) { error = "请输入 1–60 的整数"; }
        }).dimensions(width / 2 - 100, height / 2 + 35, 96, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("取消"), button -> close())
                .dimensions(width / 2 + 4, height / 2 + 35, 96, 20).build());
        setInitialFocus(fps);
    }
    private Text label() { return Text.literal("客户端加载视频：" + (local ? "开" : "关")); }
    @Override public void render(DrawContext context, int x, int y, float delta) {
        renderBackground(context);
        context.drawCenteredTextWithShadow(textRenderer, "目标帧率（1–60 FPS）", width / 2, height / 2 - 55, 0xffffff);
        context.drawCenteredTextWithShadow(textRenderer, "网页串流受服务器上限限制；实际帧率取决于设备", width / 2, height / 2 + 70, 0xb9c7db);
        context.drawCenteredTextWithShadow(textRenderer, error, width / 2, height / 2 + 88, 0xff8888);
        super.render(context, x, y, delta);
    }
    @Override public void tick() { fps.tick(); }
    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
