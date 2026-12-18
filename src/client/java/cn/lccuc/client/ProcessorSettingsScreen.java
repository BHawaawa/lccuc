package cn.lccuc.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.net.URI;
import java.util.UUID;

/** One processor owns one shared active page; saving waits for its persisted server acknowledgement. */
public final class ProcessorSettingsScreen extends Screen {
    private final BlockPos pos;
    public final UUID sessionId;
    private TextFieldWidget address;
    private ButtonWidget save;
    private UUID pending;
    private boolean initializedAddress;
    private int age;
    private int sentAt;
    private String message = "";

    public ProcessorSettingsScreen(BlockPos pos, UUID id) {
        super(Text.literal("处理器 · 网页设置")); this.pos = pos; sessionId = id;
    }

    @Override
    protected void init() {
        String previous = address == null ? "" : address.getText();
        int left = width / 2 - Math.min(220, width / 2 - 16);
        int fieldWidth = width - left * 2;
        int top = height / 2 - 20;
        address = new TextFieldWidget(textRenderer, left, top, fieldWidth, 20, Text.literal("网页地址"));
        address.setMaxLength(2048); address.setText(previous);
        address.setChangedListener(value -> initializedAddress = true);
        addDrawableChild(address);
        save = addDrawableChild(ButtonWidget.builder(Text.literal("保存"), button -> save())
                .dimensions(left, top + 32, (fieldWidth - 8) / 2, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("取消"), button -> close())
                .dimensions(left + (fieldWidth + 8) / 2, top + 32, (fieldWidth - 8) / 2, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("音响布置"), button -> client.setScreen(new AudioLayoutScreen(this, pos, sessionId)))
                .dimensions(left, top - 27, 106, 20).build());
        save.active = pending == null;
        address.setEditable(pending == null);
        loadAddress();
        setInitialFocus(address);
    }

    private void loadAddress() {
        if (initializedAddress) return;
        JsonObject state = BrowserClient.view(sessionId).state;
        if (!state.has("tabs")) return;
        JsonArray tabs = state.getAsJsonArray("tabs");
        int active = state.has("active") ? state.get("active").getAsInt() : 0;
        if (active < 0 || active >= tabs.size()) return;
        String url = tabs.get(active).getAsJsonObject().get("url").getAsString();
        address.setText(url.equals("about:blank") ? "" : url);
        initializedAddress = true;
    }

    private void save() {
        if (pending != null) return;
        String url = address.getText().trim();
        if (url.isEmpty()) url = "about:blank";
        else {
            if (!url.contains("://")) url = "https://" + url;
            try {
                URI uri = URI.create(url);
                if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                        || uri.getHost() == null || uri.getUserInfo() != null) throw new IllegalArgumentException();
            } catch (RuntimeException e) { message = "请输入有效的 HTTP / HTTPS 网址"; return; }
        }
        pending = UUID.randomUUID();
        JsonObject action = new JsonObject();
        action.addProperty("type", "navigate"); action.addProperty("url", url);
        action.addProperty("requestId", pending.toString());
        save.active = false; address.setEditable(false); sentAt = age;
        message = "正在加载并保存，成功后自动退出…";
        BrowserClient.action(pos, sessionId, action);
    }

    public void saved(UUID request) {
        if (request.equals(pending)) close();
    }

    public void failed(String reason) {
        pending = null; message = reason;
        if (save != null) save.active = true;
        if (address != null) address.setEditable(true);
    }

    @Override
    public void tick() {
        address.tick(); age++; loadAddress();
        if (pending != null && age - sentAt > 700) failed("保存确认超时，请检查服务后重试");
        if (pending == null && age % 60 == 0) BrowserClient.action(pos, sessionId, "refreshState");
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 257 || keyCode == 335) { save(); return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderBackground(context);
        int top = height / 2 - 20;
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, top - 48, 0xffffff);
        context.drawCenteredTextWithShadow(textRenderer, "输入网址；留空保存可恢复黑屏", width / 2, top - 22, 0xb9d6ec);
        context.drawCenteredTextWithShadow(textRenderer, textRenderer.trimToWidth(message, width - 24), width / 2, top + 66, 0xffcc88);
        super.render(context, mouseX, mouseY, delta);
    }

    @Override public boolean shouldPause() { return false; }
}
