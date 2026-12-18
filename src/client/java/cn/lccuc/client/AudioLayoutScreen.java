package cn.lccuc.client;

import cn.lccuc.content.AudioLayouts;
import cn.lccuc.content.CityModCompat;
import net.minecraft.client.world.ClientWorld;
import cn.lccuc.content.SpeakerBlockEntity;
import cn.lccuc.network.BrowserNetworking;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class AudioLayoutScreen extends Screen {
    private record Marker(AudioLayouts.Position position, BlockPos pos) {}
    private record Layout(UUID session, String dimension, BlockPos processor, String message, BlockPos listener, int model, List<Marker> markers) {}
    private static final DustParticleEffect GUIDE = new DustParticleEffect(new Vector3f(.65f, 1, .68f), .97f);
    private static Layout active;
    private static int ticks;
    private final Screen parent;
    private final BlockPos processor;
    private final UUID session;
    private TextFieldWidget coordinates;
    private String status = "";

    AudioLayoutScreen(Screen parent, BlockPos processor, UUID session) {
        super(Text.literal("音响布置"));
        this.parent = parent;
        this.processor = processor;
        this.session = session;
    }

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(BrowserNetworking.AUDIO_LAYOUT, (client, handler, buffer, responseSender) -> {
            UUID session = buffer.readUuid();
            String dimension = buffer.readString(256);
            BlockPos processor = buffer.readBlockPos();
            String message = buffer.readString(256);
            BlockPos listener = null;
            int model = -1;
            List<Marker> markers = new ArrayList<>();
            if (buffer.readBoolean()) {
                listener = buffer.readBlockPos();
                model = buffer.readVarInt();
                int count = buffer.readVarInt();
                if (model < 0 || model >= AudioLayouts.Model.values().length || count < 0 || count > AudioLayouts.Position.values().length) return;
                for (int i = 0; i < count; i++) {
                    int position = buffer.readVarInt();
                    if (position < 0 || position >= AudioLayouts.Position.values().length) return;
                    markers.add(new Marker(AudioLayouts.Position.values()[position], buffer.readBlockPos()));
                }
            }
            Layout layout = new Layout(session, dimension, processor, message, listener, model, List.copyOf(markers));
            client.execute(() -> {
                active = layout;
                if (client.currentScreen instanceof AudioLayoutScreen screen && session.equals(screen.session)) screen.refresh(layout);
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> active = null);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++ticks % 7 != 0 || active == null || client.world == null || client.player == null
                    || !active.dimension.equals(client.world.getRegistryKey().getValue().toString())) return;
            if (client.world.isChunkLoaded(active.processor.getX() >> 4, active.processor.getZ() >> 4)) {
                var processor = CityModCompat.processor(client.world.getBlockEntity(active.processor));
                if (processor == null || !active.session.equals(processor.sessionId())) {
                    active = null;
                    return;
                }
            }
            for (Marker marker : active.markers) {
                BlockPos pos = marker.pos;
                if (!pos.isWithinDistance(client.player.getPos(), 56) || connected(client.world, active.session, pos)) continue;
                for (int i = 0; i < 16; i++) {
                    double angle = i * (Math.PI / 8);
                    client.world.addParticle(GUIDE, pos.getX() + .5 + .48 * Math.cos(angle), pos.getY() + .16,
                            pos.getZ() + .5 + .48 * Math.sin(angle), 0, 0, 0);
                }
            }
        });
    }

    private static boolean connected(ClientWorld world, UUID session, BlockPos pos) {
        return world != null && world.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker
                && session.equals(speaker.sessionId());
    }

    @Override protected void init() {
        int x = width / 2 - 115;
        int y = height / 2;
        String previous = coordinates == null ? "" : coordinates.getText();
        coordinates = new TextFieldWidget(textRenderer, x, y - 18, 230, 20, Text.literal("收听点 X Y Z"));
        coordinates.setMaxLength(50);
        coordinates.setText(previous);
        if (previous.isEmpty() && client.player != null) coordinates.setText(format(client.player.getBlockPos()));
        addDrawableChild(coordinates);
        addDrawableChild(ButtonWidget.builder(Text.literal("手动布置"), b -> send(1, null)).dimensions(x, y + 12, 112, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("自动布置"), b -> automatic()).dimensions(x + 118, y + 12, 112, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("返回"), b -> close()).dimensions(x + 57, y + 57, 116, 20).build());
        send(0, null);
    }

    private static String format(BlockPos pos) { return pos.getX() + " " + pos.getY() + " " + pos.getZ(); }

    private void refresh(Layout layout) {
        if (!layout.message.isEmpty()) {
            status = layout.message;
        } else if (layout.listener == null) {
            status = "手动模式 · 在各音箱设置中指定声道和方位";
        } else {
            coordinates.setText(format(layout.listener));
            long pending = layout.markers.stream().filter(marker -> !connected(client.world, layout.session, marker.pos)).count();
            status = "推荐 " + AudioLayouts.Model.values()[layout.model].label + " · 待放置 " + pending + " 个音箱";
        }
    }

    private void automatic() {
        try {
            String[] values = coordinates.getText().trim().split("[\\s,，]+");
            if (values.length != 3) throw new NumberFormatException();
            int x = Integer.parseInt(values[0]), y = Integer.parseInt(values[1]), z = Integer.parseInt(values[2]);
            if (Math.abs((long)x) > 30000000 || Math.abs((long)z) > 30000000 || y < -2048 || y > 2047) throw new NumberFormatException();
            send(2, new BlockPos(x, y, z));
        } catch (NumberFormatException e) { status = "请输入三个整数坐标 X Y Z"; }
    }

    private void send(int mode, BlockPos point) {
        if (!ClientPlayNetworking.canSend(BrowserNetworking.AUDIO_LAYOUT)) return;
        var buffer = PacketByteBufs.create();
        buffer.writeBlockPos(processor);
        buffer.writeUuid(session);
        buffer.writeByte(mode);
        if (point != null) buffer.writeBlockPos(point);
        ClientPlayNetworking.send(BrowserNetworking.AUDIO_LAYOUT, buffer);
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderBackground(context);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, height / 2 - 57, 0xffffff);
        context.drawCenteredTextWithShadow(textRenderer, "最佳收听点 X Y Z · 以当前朝向为前", width / 2, height / 2 - 37, 0xc6dcff);
        context.drawCenteredTextWithShadow(textRenderer, status, width / 2, height / 2 + 41, 0xaaffbb);
        super.render(context, mouseX, mouseY, delta);
    }

    @Override public void close() { client.setScreen(parent); }
    @Override public boolean shouldPause() { return false; }
}
