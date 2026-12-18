package cn.lccuc.client;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

import java.util.UUID;

public final class BrowserControlScreen extends Screen {
    private final BlockPos pos;
    public final UUID sessionId;
    private int left, top, drawWidth, drawHeight;
    private int age;
    private long lastMove;
    private final boolean[] pressed = new boolean[3];

    public BrowserControlScreen(BlockPos pos, UUID id) {
        super(Text.literal("鼠标 · 操作共享网页")); this.pos = pos; sessionId = id;
    }

    @Override
    protected void init() {
        addDrawableChild(ButtonWidget.builder(Text.literal(BrowserVideoSettings.label()), button -> {
            BrowserVideoSettings.cycle(); button.setMessage(Text.literal(BrowserVideoSettings.label()));
        }).dimensions(width - 314, 5, 74, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal(BrowserAudioPlayer.muted() ? "声音：关" : "声音：开"), button -> {
            BrowserAudioPlayer.toggleMute();
            button.setMessage(Text.literal(BrowserAudioPlayer.muted() ? "声音：关" : "声音：开"));
        }).dimensions(width - 236, 5, 74, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("网页 Esc"), button -> sendKey("Escape")).dimensions(width - 158, 5, 74, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("退出操作"), button -> close()).dimensions(width - 80, 5, 74, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("帧率"), button ->
                client.setScreen(new BrowserVideoSettingsScreen(this))).dimensions(8, width < 390 ? 29 : 5, 44, 20).build());
        layout();
    }

    private void layout() {
        BrowserClient.View view = BrowserClient.view(sessionId);
        int reserved = width < 390 ? 84 : 60;
        double scale = Math.min((width - 16.0) / view.width, (height - (double)reserved) / view.height);
        drawWidth = Math.max(1, (int)(view.width * scale)); drawHeight = Math.max(1, (int)(view.height * scale));
        left = (width - drawWidth) / 2; top = reserved - 28 + (height - reserved - drawHeight) / 2;
    }

    @Override
    public void tick() {
        if (++age % 60 == 0) BrowserClient.action(pos, sessionId, "refreshState");
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, width, height, 0xff0b1220);
        context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth("", Math.max(0, width - 338)), 56, 11, 0xb9e8ff);
        BrowserClient.View view = BrowserClient.view(sessionId); layout();
        context.fill(left - 1, top - 1, left + drawWidth + 1, top + drawHeight + 1, 0xff426078);
        if (view.texture != null) context.drawTexture(view.texture, left, top, drawWidth, drawHeight, 0, 0, view.width, view.height, view.width, view.height);
        else context.fill(left, top, left + drawWidth, top + drawHeight, 0xff152337);
        var local = LocalVideoClient.active(sessionId);
        if (local != null && local.visible()) {
            int x = left + Math.round(drawWidth * local.x()), y = top + Math.round(drawHeight * local.y());
            int w = Math.max(1, Math.round(drawWidth * local.width())), h = Math.max(1, Math.round(drawHeight * local.height()));
            context.enableScissor(x, y, x + w, y + Math.round(h * local.videoFraction()));
            context.drawTexture(local.texture(), x, y, w, h, 0, 0,
                    local.textureWidth(), local.textureHeight(), local.textureWidth(), local.textureHeight());
            context.disableScissor();
        }
        String status = view.error.isEmpty() ? "支持点击、拖动、滚轮、键盘和 Ctrl+V；Esc 退出操作" : view.error;
        if (local != null) status = "客户端视频 · 目标 " + BrowserVideoSettings.fps() + " FPS · 服务器同步进度";
        if (local == null && view.error.isEmpty() && view.state.has("audio")) {
            JsonObject audio = view.state.getAsJsonObject("audio");
            if (audio.has("enabled") && audio.get("enabled").getAsBoolean()
                    && audio.has("ready") && !audio.get("ready").getAsBoolean()) {
                status = audio.has("error") && !audio.get("error").getAsString().isBlank()
                        ? audio.get("error").getAsString() : "网页正常，声音正在连接…";
            }
        }
        if (local == null && view.state.get("media") instanceof JsonObject media && media.has("offloaded")
                && media.get("offloaded").getAsBoolean()) {
            status = BrowserVideoSettings.localVideo() ? "等待客户端加载视频…" : "此视频在客户端播放，请启用本地视频";
        }
        if (view.stateReceived > 0 && System.currentTimeMillis() - view.stateReceived > 6000) status = "画面连接中断，正在重连服务器浏览器…";
        context.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(status, width - 16), 8, height - 16, 0xadc7dc);
        super.render(context, mouseX, mouseY, delta);
    }

    private boolean inside(double x, double y) { return x >= left && x < left + drawWidth && y >= top && y < top + drawHeight; }

    private void pointer(String type, double x, double y, int button) {
        JsonObject action = new JsonObject(); action.addProperty("type", type);
        action.addProperty("x", (x - left) / drawWidth); action.addProperty("y", (y - top) / drawHeight);
        action.addProperty("button", button); BrowserClient.action(pos, sessionId, action);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (inside(x, y) && button >= 0 && button <= 2) { pressed[button] = true; pointer("down", x, y, button); return true; }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button >= 0 && button <= 2 && pressed[button]) {
            pressed[button] = false; pointer("up", x, y, button); return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public void mouseMoved(double x, double y) {
        long now = System.currentTimeMillis();
        if (inside(x, y) && now - lastMove > 40) { pointer("move", x, y, 0); lastMove = now; }
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        mouseMoved(x, y); return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (inside(x, y)) {
            JsonObject action = new JsonObject(); action.addProperty("type", "wheel"); action.addProperty("delta", -amount * 100);
            BrowserClient.action(pos, sessionId, action); return true;
        }
        return false;
    }

    private void sendKey(String key) {
        JsonObject action = new JsonObject(); action.addProperty("type", "key"); action.addProperty("key", key);
        BrowserClient.action(pos, sessionId, action);
    }

    private void sendText(String text) {
        for (int index = 0; index < Math.min(text.length(), 4096); index += 256) {
            JsonObject action = new JsonObject(); action.addProperty("type", "text"); action.addProperty("text", text.substring(index, Math.min(text.length(), index + 256)));
            BrowserClient.action(pos, sessionId, action);
        }
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (!Character.isISOControl(character) && !hasControlDown() && !hasAltDown()) sendText(String.valueOf(character));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) { close(); return true; }
        if (hasControlDown() && key == GLFW.GLFW_KEY_V) {
            sendText(client.keyboard.getClipboard()); return true;
        }
        String name = switch (key) {
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> "Enter";
            case GLFW.GLFW_KEY_TAB -> "Tab";
            case GLFW.GLFW_KEY_BACKSPACE -> "Backspace";
            case GLFW.GLFW_KEY_DELETE -> "Delete";
            case GLFW.GLFW_KEY_HOME -> "Home";
            case GLFW.GLFW_KEY_END -> "End";
            case GLFW.GLFW_KEY_PAGE_UP -> "PageUp";
            case GLFW.GLFW_KEY_PAGE_DOWN -> "PageDown";
            case GLFW.GLFW_KEY_UP -> "ArrowUp";
            case GLFW.GLFW_KEY_DOWN -> "ArrowDown";
            case GLFW.GLFW_KEY_LEFT -> "ArrowLeft";
            case GLFW.GLFW_KEY_RIGHT -> "ArrowRight";
            default -> null;
        };
        if (key >= GLFW.GLFW_KEY_F1 && key <= GLFW.GLFW_KEY_F12) name = "F" + (key - GLFW.GLFW_KEY_F1 + 1);
        if ((hasControlDown() || hasAltDown()) && key >= GLFW.GLFW_KEY_A && key <= GLFW.GLFW_KEY_Z) name = String.valueOf((char)('a' + key - GLFW.GLFW_KEY_A));
        if (name != null) {
            String prefix = (hasControlDown() ? "Control+" : "") + (hasShiftDown() ? "Shift+" : "") + (hasAltDown() ? "Alt+" : "");
            sendKey(prefix + name);
        }
        return true;
    }

    @Override
    public void removed() {
        if (client != null && client.getNetworkHandler() != null) BrowserClient.action(pos, sessionId, "release");
        BrowserInputGuard.arm();
        super.removed();
    }

    @Override public boolean shouldPause() { return false; }
}
