package cn.lccuc.client.mtr;

import cn.lccuc.mtr.MtrCommands;
import cn.lccuc.mtr.MtrLiftSettings;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.util.math.Vec3d;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.Locale;

public final class MtrDriverHud {
    private record Reading(double speed, double meters, int power, String target, String secondaryTarget, String mode,
                           String routeName, String currentStation, String nextStation, long timestamp) { }
    private static final CabAudio audio = new CabAudio();
    private record Option(String destination, double angle, int speed, double remaining, int signal) {
        String aspect() { return switch (signal) { case 0 -> "绿·开放"; case 1 -> "黄·注意"; case 2 -> "红·占用"; default -> "无信号"; }; }
        String label() { return angle == 0 ? "直线" : angle < 0 ? "左切" : "右切"; }
    }
    private record Preview(double distance, int signal, String label) { }
    private static java.util.List<Preview> preview = java.util.List.of();
    private static java.util.List<Vec3d> guide = java.util.List.of();
    private static net.minecraft.client.world.ClientWorld guideWorld;
    private static java.util.List<Option> options = java.util.List.of();
    private static int selected, maximum = 120, limit, doors, doorSide;
    private static long menuChanged, confirmed, presenceChanged, selectionChanged;
    private static boolean visible;
    private static int lastSelected;
    private static java.util.List<Option> closingOptions = java.util.List.of();
    private static String toast = "";
    private static Reading lastShunt;
    private static int lastDoorTarget;
    private static long doorChanged;
    private static double initialDoor;
    static final int DOOR_TRAVEL_MS = 700;
    private static double doorPercent(long now) {
        return initialDoor + (doors - initialDoor) * Math.min(1, (now-doorChanged)/(double) DOOR_TRAVEL_MS);
    }
    private static KeyBinding toggle, reverse, confirm, panel, nextRoute;
    private static Reading current;
    private static final Identifier TEX_SIGNAL_BASE = new Identifier("lccuc", "textures/gui/mtr_signal_hud_base.png");
    private static final Identifier TEX_LAMP_RED = new Identifier("lccuc", "textures/gui/mtr_signal_hud_lamp_red.png");
    private static final Identifier TEX_LAMP_YELLOW = new Identifier("lccuc", "textures/gui/mtr_signal_hud_lamp_yellow.png");
    private static final Identifier TEX_LAMP_GREEN = new Identifier("lccuc", "textures/gui/mtr_signal_hud_lamp_green.png");
    private static final Identifier TEX_LAMP_STOP = new Identifier("lccuc", "textures/gui/mtr_signal_hud_lamp_stop.png");
    private static final Identifier TEX_LAMP_ERROR = new Identifier("lccuc", "textures/gui/mtr_signal_hud_lamp_error.png");
    private static final Identifier TEX_INFO_PLATE = new Identifier("lccuc", "textures/gui/mtr_signal_hud_plate.png");
    private static final Identifier FONT_MISANS = new Identifier("lccuc", "misans");
    private static final Identifier FONT_MISANS_BOLD = new Identifier("lccuc", "misans_bold");
    // Geometry of the reference graphic (1111 x 175). Lamp sprites are centred on these holes.
    private static final int SIGNAL_HUD_WIDTH = 1111, SIGNAL_HUD_HEIGHT = 175, SIGNAL_TOP = 4;
    private static final int[] SIGNAL_LAMP_X = {95, 252, 408, 565, 722};
    private static final int SIGNAL_LAMP_Y = 87;
    private static final int SIGNAL_PLATE_X = 818, SIGNAL_PLATE_Y = 22, SIGNAL_PLATE_WIDTH = 241, SIGNAL_PLATE_HEIGHT = 130;
    // MiSans logical size in assets/lccuc/font/misans*.json; the drawing scale is derived from it.
    private static final float MISANS_SIZE = 24f;
    // Optical centre of a MiSans glyph line relative to the text origin: ((1044 - 384) / 1326) * size - 3.
    private static final float MISANS_CENTER_Y = 0.497f * MISANS_SIZE - 3f;
    // Effective MiSans size for the big bold readings (54 px cap height) and for Chinese fault text.
    private static final float DIGIT_DRAW_SIZE = 86f, ERROR_DRAW_SIZE = 50f;
    private static final String ERROR_TIMEOUT = "信号数据超时", ERROR_INVALID = "信号数据异常";
    private static long previewReceivedAt, serverErrorAt, mtrStopLampAt;
    private static String serverError = "";
    private static boolean mtrStopLamp;

    private static boolean driving() {
        return MinecraftClient.getInstance().currentScreen == null && hasReading();
    }

    private static boolean hasReading() {
        return current != null && System.nanoTime() - current.timestamp() < 1_500_000_000L;
    }

    /** The custom driver HUD owns the speed and ATP presentation. */
    public static int doorSide() { return doorSide; }

    /** Mirrors the small yellow stop-prompt lamp (ATS ring) of MTR's manual driving dashboard. */
    public static void observeMtrStopLamp(boolean lit) {
        mtrStopLamp = lit;
        mtrStopLampAt = now();
    }

    public static boolean shouldConsumeDoorInput(boolean attack) {
        return driving() && current.speed() == 0;
    }

    public static boolean shouldSuppressMtrSpeedometer() {
        if (!hasReading()) return false;
        return !current.mode().equals("手动驾驶") && !current.mode().equals("手动调车")
                && !current.mode().equals("调车") && !current.mode().equals("调车冻结");
    }
    public static boolean scroll(double delta) {
        if (!driving() || !current.mode().equals("手动调车") || options.isEmpty() || delta == 0) return false;
        lastSelected = selected; selectionChanged = now();
        selected = Math.max(0, Math.min(options.size()-1, selected + (delta > 0 ? -1 : 1)));
        return true;
    }
    private static KeyBinding key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding("key.lccuc."+name, InputUtil.Type.KEYSYM, code, "key.categories.lccuc.mtr"));
    }

    private MtrDriverHud() { }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(MtrCommands.ROUTE_OK, (client, connection, buffer, sender) ->
                client.execute(() -> {
                    if (client.getNetworkHandler() == connection && hasReading() && current.mode().equals("手动调车"))
                        audio.confirm();
                }));
        ClientPlayNetworking.registerGlobalReceiver(MtrCommands.HUD, (client, connection, buffer, sender) -> {
            final Reading reading;
            if (buffer.readBoolean()) {
                double speed = buffer.readDouble(), meters = buffer.readDouble(); int power = buffer.readInt();
                String target = buffer.readString(), secondary = buffer.readString(), mode = buffer.readString();
                // Older servers stop after the mode; the line fields are optional trailing strings.
                String routeName = buffer.isReadable() ? buffer.readString(96) : "";
                String currentStation = buffer.isReadable() ? buffer.readString(96) : "";
                String nextStation = buffer.isReadable() ? buffer.readString(96) : "";
                reading = new Reading(speed, meters, power, target, secondary, mode, routeName, currentStation, nextStation, System.nanoTime());
            } else { reading = null; }
            String error = buffer.isReadable() ? buffer.readString(64) : "";
            client.execute(() -> {
                if (client.getNetworkHandler() != connection) return;
                if (reading != null || error.isEmpty() || current == null) {
                    current = reading;
                } else {
                    // Keep the last reading on screen while the server reports a fault.
                    current = new Reading(current.speed(), current.meters(), current.power(), current.target(),
                            current.secondaryTarget(), current.mode(), current.routeName(), current.currentStation(),
                            current.nextStation(), System.nanoTime());
                }
                serverError = error; serverErrorAt = now();
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(MtrLiftSettings.CHANNEL, (client, connection, buffer, sender) -> {
            String profile = buffer.readString();
            client.execute(() -> { if (client.getNetworkHandler() == connection) MtrLiftSettings.receive(profile); });
        });
        ClientPlayNetworking.registerGlobalReceiver(MtrLiftSettings.EDITOR, (client, connection, buffer, sender) -> {
            String entry = buffer.readString(2048);
            client.execute(() -> { if (client.getNetworkHandler() == connection) client.setScreen(new MtrLiftEditor(entry)); });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> {
            guide = java.util.List.of(); guideWorld = null;
            current = null; options = java.util.List.of(); preview = java.util.List.of(); doorSide = 0;
            audio.reset(client);
            previewReceivedAt = 0; serverError = ""; serverErrorAt = 0; mtrStopLamp = false; mtrStopLampAt = 0;
            MtrLiftSettings.disconnect();
        });
        ClientPlayNetworking.registerGlobalReceiver(MtrCommands.SHUNT, (client, connection, buffer, sender) -> {
            int count = buffer.readVarInt();
            var next = new java.util.ArrayList<Option>();
            for (int i=0; i<count; i++) next.add(new Option(buffer.readString(),buffer.readDouble(),buffer.readVarInt(),buffer.readDouble(),buffer.readUnsignedByte()));
            int max = buffer.isReadable() ? buffer.readVarInt() : 120;
            int rail = buffer.isReadable() ? buffer.readVarInt() : 0;
            int door = buffer.isReadable() ? buffer.readVarInt() : 0;
            int side = buffer.isReadable() ? buffer.readVarInt() : 0;
            int previewCount = buffer.isReadable() ? buffer.readVarInt() : 0;
            var nextPreview = new java.util.ArrayList<Preview>();
            for (int i = 0; i < previewCount; i++) nextPreview.add(new Preview(buffer.readDouble(), buffer.readUnsignedByte(), buffer.readString()));
            int pointCount = buffer.isReadable() ? buffer.readVarInt() : 0;
            if (pointCount < 0 || pointCount > 192 || buffer.readableBytes() < pointCount * 24) return;
            var points = new java.util.ArrayList<Vec3d>(pointCount);
            for (int i = 0; i < pointCount; i++) points.add(new Vec3d(buffer.readDouble(), buffer.readDouble() + 0.55, buffer.readDouble()));
            boolean extended = buffer.isReadable();
            String trainId = extended ? buffer.readString() : "legacy";
            var tracks = new java.util.ArrayList<CabAudio.Track>();
            if (extended) for (var item : nextPreview) {
                tracks.add(new CabAudio.Track(item.distance(), item.signal(), buffer.readLong(), buffer.readLong(),
                        buffer.readVarInt(), buffer.readUnsignedByte()));
            }
            client.execute(() -> {
                if (client.getNetworkHandler() != connection) return;
                previewReceivedAt = now();
                guide = points; guideWorld = points.isEmpty() ? null : client.world;
                maximum = Math.max(120, ((max + 19) / 20) * 20); limit = rail; preview = nextPreview; doorSide = side == 1 || side == 2 ? side : 0;
                if (door != lastDoorTarget) { initialDoor = doorPercent(now()); doorChanged = now(); doors = door; lastDoorTarget = door; }
                if (hasReading()) audio.update(client, trainId, current.mode(), current.speed(), current.power(),
                        limit, doors, tracks, now());
                else audio.reset(client);
                if (options.size() == next.size() && java.util.stream.IntStream.range(0, next.size())
                        .allMatch(i -> options.get(i).destination().equals(next.get(i).destination())
                                && options.get(i).speed() == next.get(i).speed())) {
                    options = next;
                    return;
                }
                if (!options.isEmpty()) closingOptions = options;
                menuChanged = now();
                options = next;
                if (next.isEmpty()) return;
                selected = 0; lastSelected = 0;
                for (int i=1; i<next.size(); i++) if (Math.abs(next.get(i).angle()) < Math.abs(next.get(selected).angle())) selected=i;
            });
        });
        toggle = key("mtr_shunt", GLFW.GLFW_KEY_G);
        reverse = key("shunt_reverse", GLFW.GLFW_KEY_X);
        confirm = key("shunt_confirm", GLFW.GLFW_KEY_C);
        nextRoute = key("shunt_next_route", GLFW.GLFW_KEY_R);
        panel = key("driver_panel", GLFW.GLFW_KEY_B);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!hasReading() || now() - previewReceivedAt > 1500 || !serverError.isEmpty()) audio.reset(client);
            else audio.tick(client, now());
            while (panel.wasPressed()) if (driving()) client.setScreen(new DriverControls());
            while (toggle.wasPressed()) if (driving()) sendDrive(0, 0, "");
            while (reverse.wasPressed()) if (driving() && current.mode().equals("手动调车")) sendDrive(1, 0, "");
            while (client.options.attackKey.wasPressed()) if (driving() && current.speed() == 0) sendDrive(4, 0, "");
            while (client.options.useKey.wasPressed()) if (driving() && current.speed() == 0) sendDrive(5, 0, "");
            while (nextRoute.wasPressed()) if (driving() && current.mode().equals("手动调车") && options.size() > 1) {
                lastSelected = selected; selectionChanged = now();
                selected = (selected + 1) % options.size();
            }
            while (confirm.wasPressed()) if (driving() && current.mode().equals("手动调车") && !options.isEmpty()) {
                confirmSelection();
            }
        });
        SidingDrivingScreen.register();
        MtrLiftScreenButton.register();
        HudRenderCallback.EVENT.register((context, tickDelta) -> draw(context));
        WorldRenderEvents.LAST.register(context -> {
            var client = MinecraftClient.getInstance();
            if (guide.size() < 2 || guideWorld != client.world || client.options.hudHidden || !hasReading()
                    || !current.mode().equals("手动调车")) return;
            var camera = context.camera().getPos();
            var matrix = context.matrixStack().peek().getPositionMatrix();
            var buffer = Tessellator.getInstance().getBuffer();
            var previous = RenderSystem.getShader();
            RenderSystem.setShader(GameRenderer::getPositionColorProgram);
            RenderSystem.enableDepthTest();
            RenderSystem.disableCull();
            try {
                buffer.begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
                for (int i = 0; i < guide.size(); i++) {
                    Vec3d p = guide.get(i).subtract(camera);
                    Vec3d tangent = guide.get(Math.min(i + 1, guide.size() - 1)).subtract(guide.get(Math.max(i - 1, 0)));
                    Vec3d side = new Vec3d(-tangent.z, 0, tangent.x).normalize().multiply(Math.min(.36, .095 + p.length() * .003));
                    for (int sign = -1; sign <= 1; sign += 2) {
                        buffer.vertex(matrix, (float)(p.x + sign * side.x), (float)p.y, (float)(p.z + sign * side.z))
                                .color(55, 255, 12, 255).next();
                    }
                }
                BufferRenderer.drawWithGlobalProgram(buffer.end());
            } finally {
                RenderSystem.enableCull();
                RenderSystem.setShader(() -> previous);
            }
        });
    }

    private static void confirmSelection() {
        if (options.isEmpty() || !hasReading() || !current.mode().equals("手动调车")) return;
        Option option = options.get(selected);
        confirmed = now();
        toast = "已提交：" + option.label();
        sendDrive(2, selected + 1, option.destination());
    }

    private static final class DriverControls extends Screen {
        private ButtonWidget toggleButton, reverseButton, routeButton, nextButton, applyButton;

        DriverControls() { super(Text.literal("列车驾驶控制")); }

        @Override protected void init() {
            toggleButton = button(64, "调车", () -> sendDrive(0, 0, ""));
            reverseButton = button(88, "停车后换向", () -> sendDrive(1, 0, ""));
            routeButton = button(112, "恢复按线路驾驶", () -> sendDrive(3, 0, ""));
            nextButton = button(136, "选择前方进路", () -> { if (!options.isEmpty()) selected = (selected + 1) % options.size(); });
            applyButton = button(160, "确认进路", () -> { confirmSelection(); close(); });
            tick();
        }

        private ButtonWidget button(int y, String label, Runnable action) {
            return addDrawableChild(ButtonWidget.builder(Text.literal(label), button -> action.run())
                    .dimensions(width / 2 - 104, y, 208, 20).build());
        }

        @Override public boolean shouldPause() { return false; }

        @Override public void tick() {
            if (!hasReading()) { close(); return; }
            boolean shunting = current.mode().equals("手动调车");
            boolean frozen = current.mode().equals("调车冻结");
            boolean stopped = current.speed() == 0;
            toggleButton.setMessage(Text.literal(shunting ? "冻结调车" : frozen ? "恢复调车" : "进入调车"));
            toggleButton.active = stopped;
            reverseButton.active = shunting && stopped;
            routeButton.active = (shunting || frozen) && stopped;
            nextButton.active = shunting && options.size() > 1;
            applyButton.active = shunting && !options.isEmpty();
            nextButton.setMessage(Text.literal(applyButton.active ? selectionLabel() : "前方无可选进路"));
        }

        private String selectionLabel() {
            Option option = options.get(selected);
            return "%d/%d %s · %d m · %d km/h".formatted(selected + 1, options.size(), option.label(), Math.round(option.remaining()), option.speed());
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            renderBackground(context);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 26, 0xffffff);
            if (hasReading()) context.drawCenteredTextWithShadow(textRenderer,
                    String.format(Locale.ROOT, "%s · %.1f km/h", current.mode(), current.speed()), width / 2, 43, 0xcdd6ea);
            super.render(context, mouseX, mouseY, delta);
        }
    }

    private static void sendDrive(int action, int option, String junction) {
        if (!ClientPlayNetworking.canSend(MtrCommands.DRIVE)) return;
        var packet = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        packet.writeByte(action);
        if (action == 2) {
            packet.writeVarInt(option);
            packet.writeString(junction);
        }
        ClientPlayNetworking.send(MtrCommands.DRIVE, packet);
    }

    private static long now() { return System.nanoTime() / 1_000_000; }
    private static double ease(double value) {
        double t = Math.max(0, Math.min(1, value));
        return t*t*(3-2*t);
    }
    private static int alpha(int color, double amount) {
        return (Math.round((color >>> 24)*(float)Math.min(1, Math.max(0, amount))) << 24) | (color & 0xffffff);
    }
    private static void draw(DrawContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.options.hudHidden) return;
        long now = now();
        Reading reading = current;
        boolean fresh = reading != null && System.nanoTime()-reading.timestamp()<1_500_000_000L;
        boolean shunting = fresh && (reading.mode().startsWith("调车") || reading.mode().equals("手动调车"));
        if (shunting != visible) { visible = shunting; presenceChanged = now; }
        if (shunting) lastShunt = reading;
        if (fresh && !reading.mode().equals("时刻表")) {
            drawSimpleDisplay(context, client, reading, now);
            drawSignalPanel(context, client, reading);
        }
        double progress = ease((now-presenceChanged)/(shunting ? 420.0 : 300.0));
        double presence = shunting ? progress : 1-progress;
        if (lastShunt != null && presence > .01) drawShunt(context, client, lastShunt, now, presence);
        if (fresh) drawRoutePreview(context, client, reading, lastShunt != null && presence > .01);
    }

    private static void centered(DrawContext ctx, MinecraftClient client, String text, int x, int y, int color) {
        ctx.drawText(client.textRenderer, text, x-client.textRenderer.getWidth(text)/2, y, color, false);
    }
    private static void circle(DrawContext ctx, int x, int y, int radius, int color) {
        for (int row=-radius; row<=radius; row++) {
            int half = (int)Math.sqrt(radius*radius-row*row);
            ctx.fill(x-half,y+row,x+half+1,y+row+1,color);
        }
    }
    // Bottom-left driver control screen, traced from the 552 x 304 reference graphic.
    private static final Identifier TEX_DRIVE_HUD_BASE = new Identifier("lccuc", "textures/gui/mtr_drive_hud_base.png");
    private static final int DRIVE_HUD_WIDTH = 552, DRIVE_HUD_HEIGHT = 304, DRIVE_TEX_WIDTH = 1104, DRIVE_TEX_HEIGHT = 608;
    private static final int DRIVE_WHITE = 0xffffffff, DRIVE_BLUE = 0xff4773cb, DRIVE_ORANGE = 0xffee822f,
            DRIVE_YELLOW = 0xffffc000, DRIVE_RED = 0xffbf0000, DRIVE_LIMIT_RED = 0xffff0000,
            DRIVE_GREEN = 0xff00ac47, DRIVE_DOOR_GREEN = 0xff07b254, DRIVE_GRAY = 0xffbfbfbf, DRIVE_TEMP_YELLOW = 0xffffbe00;

    private static void drawSimpleDisplay(DrawContext ctx, MinecraftClient client, Reading reading, long now) {
        int screenWidth = ctx.getScaledWindowWidth();
        int screenHeight = ctx.getScaledWindowHeight();
        int width = Math.min(screenWidth - 16, Math.max(200, Math.min(420, Math.round(screenWidth * 0.5f))));
        if (width < 120) return;
        float scale = width / (float) DRIVE_HUD_WIDTH;
        int left = 8;
        int top = screenHeight - Math.round(DRIVE_HUD_HEIGHT * scale) - 8;

        int limitValue = limit > 0 ? limit : maximum;
        double speed = Math.max(0, reading.speed());
        boolean overspeed = limitValue > 0 && speed > limitValue + 1.0;
        boolean severe = overspeed && speed > limitValue * 1.2;
        boolean stopping = reading.mode().contains("停车") || (speed < 0.5 && doors > 0);
        boolean braking = reading.power() < 0 && !stopping;
        boolean automatic = reading.mode().contains("自动") || reading.mode().contains("ATO");
        boolean shunting = reading.mode().startsWith("调车") || reading.mode().equals("手动调车");
        boolean manual = reading.mode().contains("手动") || shunting;
        boolean temporaryStop = stopping && reading.meters() < 0;

        String status = overspeed ? "超速" : stopping ? "停车" : braking ? "制动" : "运行";
        int statusColor = severe ? DRIVE_RED : overspeed ? DRIVE_YELLOW : stopping || braking ? DRIVE_ORANGE : DRIVE_BLUE;
        int speedColor = severe ? DRIVE_RED : overspeed ? DRIVE_YELLOW : DRIVE_WHITE;

        var matrices = ctx.getMatrices();
        matrices.push();
        matrices.translate(left, top, 0);
        matrices.scale(scale, scale, 1);

        // Base panel: rounded dark screen sampled from the reference, drawn at half texture size.
        matrices.push();
        matrices.scale(0.5f, 0.5f, 1);
        ctx.drawTexture(TEX_DRIVE_HUD_BASE, 0, 0, 0f, 0f, DRIVE_TEX_WIDTH, DRIVE_TEX_HEIGHT, DRIVE_TEX_WIDTH, DRIVE_TEX_HEIGHT);
        matrices.pop();

        // Live speed reading and the red-framed track speed limit badge.
        drawMiSansFitted(ctx, client, FONT_MISANS, formatSpeed(speed), 18, 48.5f, 67, speedColor, 82);
        drivePill(ctx, 103, 23, 64, 36, 8, DRIVE_LIMIT_RED);
        drivePill(ctx, 107, 27, 56, 28, 5, DRIVE_WHITE);
        drawMiSans(ctx, client, FONT_MISANS_BOLD, Integer.toString(limitValue), 135, 41, 27, DRIVE_LIMIT_RED, 52);
        drawMiSansLeft(ctx, client, FONT_MISANS, "KM/H", 113, 67, 16, DRIVE_WHITE, 56);

        // Top-right: running state and traction/brake notch.
        drivePill(ctx, 332, 16, 111, 64, 14, DRIVE_WHITE);
        drawMiSans(ctx, client, FONT_MISANS, status, 387.5f, 48, 46, statusColor, 101);
        if (stopping) {
            drivePill(ctx, 451, 16, 80, 64, 14, DRIVE_RED);
            drivePill(ctx, 455, 20, 72, 56, 10, DRIVE_GRAY);
        } else {
            drivePill(ctx, 451, 16, 80, 64, 14, DRIVE_WHITE);
            int power = reading.power();
            String notch = power > 0 ? "P" + power : power < 0 ? (power <= -8 ? "EB" : "B" + (-power)) : "N";
            drawMiSans(ctx, client, FONT_MISANS, notch, 491, 48, 46, power < 0 ? DRIVE_ORANGE : DRIVE_BLUE, 74);
        }

        // Driving mode badges under the notch; non-platform stops add the temporary-stop badge.
        if (temporaryStop) {
            drivePill(ctx, 333, 91, 110, 27, 8, DRIVE_WHITE);
            drawMiSans(ctx, client, FONT_MISANS, "临时停车", 388, 104, 20, DRIVE_TEMP_YELLOW, 102);
        }
        if (automatic) {
            drivePill(ctx, 451, 90, 80, 28, 8, DRIVE_WHITE);
            drawMiSans(ctx, client, FONT_MISANS, "ATO", 491, 103.5f, 26, DRIVE_GREEN, 74);
        } else if (manual) {
            drivePill(ctx, 451, 125, 80, 29, 8, DRIVE_WHITE);
            drawMiSans(ctx, client, FONT_MISANS, "手动驾驶", 491, 139, 16, DRIVE_YELLOW, 74);
        }

        // Door badges: closed doors list both sides, open doors keep the side that opened.
        boolean showLeft = doors <= 0 || doorSide != 2;
        boolean showRight = doors <= 0 || doorSide != 1;
        if (showLeft) {
            drivePill(ctx, 21, 147, 81, 29, 8, DRIVE_WHITE);
            drawMiSans(ctx, client, FONT_MISANS, "左门开", 61.5f, 160, 19, DRIVE_DOOR_GREEN, 75);
        }
        if (showRight) {
            drivePill(ctx, 105, 147, 81, 29, 8, DRIVE_WHITE);
            drawMiSans(ctx, client, FONT_MISANS, "右门开", 145.5f, 160, 19, DRIVE_DOOR_GREEN, 75);
        }

        // Line information: line, destination (station ahead while shunting), current and next station.
        String route = reading.routeName();
        String currentStation = reading.currentStation();
        String nextStation = reading.nextStation();
        String destination = reading.target();
        String[] labels = {"线路名", shunting ? "前方车站" : "开往", "本站", "下一站"};
        String[] values = {route.isBlank() ? "—" : route,
                shunting ? (nextStation.isBlank() ? "—" : nextStation) : (destination.isBlank() ? "—" : destination),
                currentStation.isBlank() ? "—" : currentStation, nextStation.isBlank() ? "—" : nextStation};
        for (int i = 0; i < 4; i++) {
            float rowY = 191 + i * 28;
            drawMiSansLeft(ctx, client, FONT_MISANS, labels[i], 24, rowY, 24, DRIVE_WHITE, i == 0 ? 80 : 116);
            drawMiSansLeft(ctx, client, FONT_MISANS, values[i], i == 0 ? 107 : 144, rowY, 24, DRIVE_WHITE, i == 0 ? 430 : 392);
        }
        matrices.pop();
    }

    private static void drivePill(DrawContext ctx, int left, int top, int width, int height, int radius, int color) {
        drawRoundedRect(ctx, left, top, left + width, top + height, color, radius);
    }

    /** Left-aligned MiSans text on a fixed centre line; shrinks uniformly when wider than maxWidth. */
    private static void drawMiSansLeft(DrawContext ctx, MinecraftClient client, Identifier font, String text,
                                       float left, float centerY, float size, int color, int maxWidth) {
        Text label = Text.literal(text).setStyle(Style.EMPTY.withFont(font));
        int textWidth = client.textRenderer.getWidth(label);
        if (textWidth <= 0) return;
        float factor = size / MISANS_SIZE;
        if (textWidth * factor > maxWidth) factor = maxWidth / (float) textWidth;
        var matrices = ctx.getMatrices();
        matrices.push();
        matrices.translate(left, centerY, 0);
        matrices.scale(factor, factor, 1);
        ctx.drawText(client.textRenderer, label, 0, -Math.round(MISANS_CENTER_Y), color, false);
        matrices.pop();
    }

    /** Left-aligned MiSans text squeezed horizontally to maxWidth, keeping the reference digit height. */
    private static void drawMiSansFitted(DrawContext ctx, MinecraftClient client, Identifier font, String text,
                                         float left, float centerY, float size, int color, int maxWidth) {
        Text label = Text.literal(text).setStyle(Style.EMPTY.withFont(font));
        int textWidth = client.textRenderer.getWidth(label);
        if (textWidth <= 0) return;
        float factor = size / MISANS_SIZE;
        float squeeze = Math.min(1f, maxWidth / (textWidth * factor));
        var matrices = ctx.getMatrices();
        matrices.push();
        matrices.translate(left, centerY, 0);
        matrices.scale(factor * squeeze, factor, 1);
        ctx.drawText(client.textRenderer, label, 0, -Math.round(MISANS_CENTER_Y), color, false);
        matrices.pop();
    }

    /**
     * Top-of-screen signal warning panel built from the reference graphic: five round lamp holes and a
     * rounded information plate. The first three holes are dedicated to red, yellow and green
     * aspects of the next signal ahead; only the active one is lit, the fourth mirrors MTR's stop-prompt lamp
     * and the fifth reports faults. The plate shows fault text, the stop distance, or the speed limit.
     */
    private static int signalWidth(int screenWidth) {
        return Math.min(screenWidth - 16, 360);
    }

    private static int shuntTop(int screenWidth) {
        int width = signalWidth(screenWidth);
        int bottom = width < 120 ? 0 : SIGNAL_TOP + (int) Math.ceil(width * (double) SIGNAL_HUD_HEIGHT / SIGNAL_HUD_WIDTH);
        return bottom + 6 + 14; // gap and the hint above the cards
    }

    private static void drawSignalPanel(DrawContext ctx, MinecraftClient client, Reading reading) {
        int screenWidth = ctx.getScaledWindowWidth();
        int width = signalWidth(screenWidth);
        if (width < 120) return;
        float scale = width / (float) SIGNAL_HUD_WIDTH;
        int left = (screenWidth - width) / 2;
        int top = SIGNAL_TOP;

        long now = now();
        int aspect = frontSignalAspect();
        boolean stopLamp = mtrStopLamp && now - mtrStopLampAt < 500;
        String error = signalError(now);
        String info = error.isEmpty() ? panelInfo(reading) : error;

        var matrices = ctx.getMatrices();
        matrices.push();
        matrices.translate(left, top, 0);
        matrices.scale(scale, scale, 1);

        ctx.drawTexture(TEX_SIGNAL_BASE, 0, 0, 0f, 0f, SIGNAL_HUD_WIDTH, SIGNAL_HUD_HEIGHT, SIGNAL_HUD_WIDTH, SIGNAL_HUD_HEIGHT);
        // Red, yellow and green each have their own fixed hole; only the active aspect is lit.
        switch (aspect) {
            case 2 -> drawSignalLamp(ctx, TEX_LAMP_RED, 0, 124);
            case 1 -> drawSignalLamp(ctx, TEX_LAMP_YELLOW, 1, 124);
            case 0 -> drawSignalLamp(ctx, TEX_LAMP_GREEN, 2, 124);
            default -> { }
        }
        if (stopLamp) drawSignalLamp(ctx, TEX_LAMP_STOP, 3, 224);
        if (!error.isEmpty()) drawSignalLamp(ctx, TEX_LAMP_ERROR, 4, 124);

        if (!info.isEmpty()) {
            ctx.drawTexture(TEX_INFO_PLATE, SIGNAL_PLATE_X, SIGNAL_PLATE_Y, 0f, 0f, SIGNAL_PLATE_WIDTH, SIGNAL_PLATE_HEIGHT, SIGNAL_PLATE_WIDTH, SIGNAL_PLATE_HEIGHT);
            drawMiSans(ctx, client, error.isEmpty() ? FONT_MISANS_BOLD : FONT_MISANS, info,
                    SIGNAL_PLATE_X + SIGNAL_PLATE_WIDTH / 2f, SIGNAL_PLATE_Y + SIGNAL_PLATE_HEIGHT / 2f,
                    error.isEmpty() ? DIGIT_DRAW_SIZE : ERROR_DRAW_SIZE, 0xff101010, SIGNAL_PLATE_WIDTH - 18);
        }
        matrices.pop();
    }

    private static void drawSignalLamp(DrawContext ctx, Identifier texture, int slot, int width) {
        ctx.drawTexture(texture, SIGNAL_LAMP_X[slot] - width / 2, SIGNAL_LAMP_Y - 130 / 2, 0f, 0f, width, 130, width, 130);
    }

    /** Nearest real aspect ahead: 0 green, 1 yellow, 2 red, or -1 when no signal is in preview range. */
    private static int frontSignalAspect() {
        for (Preview item : preview) {
            int state = item.signal();
            if (state >= 0 && state <= 2) return state;
        }
        return -1;
    }

    private static String signalError(long now) {
        if (!serverError.isEmpty() && now - serverErrorAt < 3_000) return serverError;
        if (now - previewReceivedAt > 2_500) return ERROR_TIMEOUT;
        double last = -1;
        for (Preview item : preview) {
            if (item.signal() < 0 || item.signal() > 3 || item.distance() < 0 || item.distance() + 1e-6 < last) return ERROR_INVALID;
            last = item.distance();
        }
        return "";
    }

    private static String panelInfo(Reading reading) {
        if (reading.meters() >= 0) return Math.max(0, Math.round(reading.meters())) + "M";
        if (limit > 0) return Integer.toString(limit);
        return "";
    }

    /** Draws text with a MiSans font provider, optically centred on the given point. */
    private static void drawMiSans(DrawContext ctx, MinecraftClient client, Identifier font, String text,
                                   float centerX, float centerY, float size, int color, int maxWidth) {
        Text label = Text.literal(text).setStyle(Style.EMPTY.withFont(font));
        int textWidth = client.textRenderer.getWidth(label);
        if (textWidth <= 0) return;
        float factor = size / MISANS_SIZE;
        if (textWidth * factor > maxWidth) factor = maxWidth / (float) textWidth;
        var matrices = ctx.getMatrices();
        matrices.push();
        matrices.translate(centerX, centerY, 0);
        matrices.scale(factor, factor, 1);
        ctx.drawText(client.textRenderer, label, -textWidth / 2, -Math.round(MISANS_CENTER_Y), color, false);
        matrices.pop();
    }

    private static String formatSpeed(double speed) {
        return Math.abs(speed - Math.rint(speed)) < .05 ? Integer.toString((int)Math.rint(speed))
                : String.format(Locale.ROOT, "%.1f", speed);
    }

    private static void drawInfoRow(DrawContext ctx, MinecraftClient client, int x, int y, String label,
                                    String value, int valueX) {
        drawText(ctx, client, label, x, y, 11, COLOR_WHITE, false);
        String clipped = client.textRenderer.trimToWidth(value, 86);
        drawText(ctx, client, clipped, valueX, y, 11, COLOR_WHITE, false);
    }

    private static void drawText(DrawContext ctx, MinecraftClient client, String text, int x, int y,
                                 int size, int color, boolean shadow) {
        ctx.getMatrices().push();
        float scale = size / 9.0f;
        ctx.getMatrices().scale(scale, scale, 1);
        ctx.drawText(client.textRenderer, text, Math.round(x / scale), Math.round(y / scale), color, shadow);
        ctx.getMatrices().pop();
    }

    private static void drawPill(DrawContext ctx, MinecraftClient client, int left, int top, int right, int bottom, int background,
                                 int foreground, String text, int size, boolean bold) {
        drawRoundedRect(ctx, left, top, right, bottom, background, 5);
        int textWidth = Math.round(client.textRenderer.getWidth(text) * size / 9.0f);
        int x = left + Math.max(3, (right - left - textWidth) / 2);
        int y = top + Math.max(1, (bottom - top - size) / 2);
        drawText(ctx, client, text, x, y, size, foreground, bold);
    }

    private static void drawRoundedRect(DrawContext ctx, int left, int top, int right, int bottom, int color, int radius) {
        int r = Math.min(radius, Math.min((right-left)/2, (bottom-top)/2));
        ctx.fill(left+r, top, right-r, bottom, color);
        ctx.fill(left, top+r, right, bottom-r, color);
        circle(ctx, left+r, top+r, r, color);
        circle(ctx, right-r-1, top+r, r, color);
        circle(ctx, left+r, bottom-r-1, r, color);
        circle(ctx, right-r-1, bottom-r-1, r, color);
    }

    private static final int COLOR_PANEL = 0xe6424242;
    private static final int COLOR_WHITE = 0xfff5f5f5;
    private static final int COLOR_SUBTLE = 0xffd0d0d0;
    private static final int COLOR_MUTED = 0xff9fa3a6;
    private static final int COLOR_BLUE = 0xff4e7bd4;
    private static final int COLOR_GREEN = 0xff13a65a;
    private static final int COLOR_ORANGE = 0xffed7d22;
    private static final int COLOR_YELLOW = 0xffffb900;
    private static final int COLOR_RED = 0xffd20b0b;

    private static int signalColor(int state) {
        return switch (state) { case 0 -> 0xff27e467; case 1 -> 0xffffcc33; case 2 -> 0xffff4545; default -> 0xffa0a7ae; };
    }

    private static void drawRoutePreview(DrawContext ctx, MinecraftClient client, Reading reading, boolean shuntVisible) {
        if (preview.isEmpty()) return;
        int screenHeight = ctx.getScaledWindowHeight();
        // Keep the route strip clear of the speed dial at bottom-left.
        int header = shuntVisible ? shuntTop(ctx.getScaledWindowWidth()) + 28 : 70;
        int top = header + 22, bottom = screenHeight - 86;
        if (bottom < top + 20) return;
        int railX = 26, railWidth = 7;
        double maxDistance = Math.max(1, preview.get(preview.size() - 1).distance());
        int white = 0xffffffff;
        int dark = 0xff202329;
        ctx.drawTextWithShadow(client.textRenderer, "前方进路 · " + formatDistance(maxDistance), 8, header, white);
        String train = reading.target().isBlank() ? reading.mode() : reading.target() + " · " + reading.mode();
        ctx.drawTextWithShadow(client.textRenderer, client.textRenderer.trimToWidth(train, 120), 8, header + 12, 0xffcbd2dc);

        // The colored spine is a distance-scaled preview: green/yellow/red are aspects;
        // gray ticks identify junction/unsignalled sections. Consecutive identical aspects merge.
        ctx.fill(railX - 2, top - 2, railX + railWidth + 2, bottom + 2, dark);
        var junctionYs = new java.util.ArrayList<Integer>();
        int previousState = preview.get(0).signal();
        double previousDistance = 0;
        for (int i = 0; i <= preview.size(); i++) {
            double distance = i == preview.size() ? maxDistance : preview.get(i).distance();
            int state = i == preview.size() ? -1 : preview.get(i).signal();
            if (state != previousState) {
                int y1 = bottom - (int)Math.round(previousDistance / maxDistance * (bottom - top));
                int y2 = bottom - (int)Math.round(distance / maxDistance * (bottom - top));
                if (y2 < y1) { int swap=y1; y1=y2; y2=swap; }
                ctx.fill(railX, Math.max(top,y1), railX + railWidth, Math.max(top+1,y2), signalColor(previousState));
                if (i < preview.size()) { previousState = state; previousDistance = distance; }
            }
        }
        int lastLabelState = preview.get(0).signal();
        for (int i = 0; i < preview.size(); i++) {
            Preview item = preview.get(i);
            boolean change = i == 0 || item.signal() != lastLabelState || !item.label().isBlank();
            if (!change) continue;
            lastLabelState = item.signal();
            int markerY = bottom - (int)Math.round(item.distance() / maxDistance * (bottom - top));
            if (item.signal() == 3 || !item.label().isBlank()) {
                ctx.fill(railX - 3, markerY - 2, railX + railWidth + 3, markerY + 2, 0xffaeb4bd);
            }
            String distance = formatDistance(item.distance());
            ctx.drawTextWithShadow(client.textRenderer, distance, railX + 18, markerY - 4, white);
            if (!item.label().isBlank()) {
                ctx.drawTextWithShadow(client.textRenderer, client.textRenderer.trimToWidth(item.label(), 90), railX + 18, markerY + 7, 0xffe2e5e9);
            }
        }
        // Preview loop-path branches with compact grey ticks, separate from signal changes.
        if (reading.mode().equals("手動調車") && options.size() > 1) {
            for (Option option : options) {
                int branchY = bottom - (int)Math.round(Math.max(0, option.remaining()) / maxDistance * (bottom - top));
                if (branchY >= top && branchY <= bottom) junctionYs.add(branchY);
            }
        }
        for (int markerY : junctionYs) {
            ctx.fill(railX - 4, markerY - 1, railX + railWidth + 4, markerY + 1, 0xffaeb4bd);
        }
        // A front train marker is intentionally animated so it remains visible on the route strip.
        if (reading.meters() > 1 && reading.meters() <= maxDistance && !reading.target().isBlank()) {
            int frontY = bottom - (int)Math.round(reading.meters() / maxDistance * (bottom - top));
            double pulse = 0.55 + 0.45 * (0.5 + 0.5 * Math.sin(now() / 180.0));
            int frontColor = alpha(0xffffd45a, pulse);
            ctx.fill(railX - 6, frontY - 3, railX + railWidth + 6, frontY + 3, frontColor);
            ctx.drawTextWithShadow(client.textRenderer, client.textRenderer.trimToWidth("前车 " + formatDistance(reading.meters()), 110), railX + 18, frontY - 4, frontColor);
        }
        // White position ring at distance zero, kept visually distinct from signal colors.
        int cy = bottom;
        circle(ctx, railX + railWidth / 2, cy, 7, 0xfff5f6f8);
        circle(ctx, railX + railWidth / 2, cy, 4, 0xff25282e);
        if (options.size() > 1 && reading.mode().equals("手动调车")) {
            Option branch = options.get(Math.min(selected, options.size() - 1));
            String text = "岔道 " + branch.label() + " · " + Math.round(branch.remaining()) + "m · " + branch.aspect() + " · 滚轮/V";
            ctx.drawTextWithShadow(client.textRenderer, client.textRenderer.trimToWidth(text, 180), 8, bottom + 13, signalColor(branch.signal()));
        }
    }

    private static String formatDistance(double meters) {
        return meters < 1000 ? Math.round(meters) + "m" : String.format(Locale.ROOT, "%.1fkm", meters / 1000.0);
    }

    private static String aspectLabel(int state) {
        return switch (state) { case 0 -> "开放"; case 1 -> "注意"; case 2 -> "占用"; default -> "无信号"; };
    }

    private static int choicesSize(java.util.List<Option> choices) { return Math.max(1, choices.size()); }

    private static void drawShunt(DrawContext ctx, MinecraftClient client, Reading reading, long now, double presence) {
        var font = client.textRenderer;
        if (client.currentScreen instanceof net.minecraft.client.gui.screen.ChatScreen) return;
        int center = ctx.getScaledWindowWidth()/2;
        boolean active = !options.isEmpty() && reading.mode().equals("手动调车");
        boolean confirming = now-confirmed<340 && !closingOptions.isEmpty();
        var choices = active ? options : closingOptions;
        int panelWidth = Math.min(ctx.getScaledWindowWidth() - 16, Math.max(182, choicesSize(choices) * 86 + 12));
        int left=center-panelWidth/2;
        int y = shuntTop(ctx.getScaledWindowWidth());
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, 0, 300);
        int half=Math.max(1,(int)(panelWidth/2*presence));
        double transition = ease((now-Math.max(menuChanged, confirmed+340))/200.0);
        double cards = active || confirming ? (confirming ? 1 : ease((now-menuChanged)/200.0)) : 1-transition;
        ctx.enableScissor(left,y,left+panelWidth,y+22);
        ctx.fill(left,y,left+panelWidth,y+22,0xe0101013);
        ctx.fill(left,y,left+2,y+22,0xffffb000);
        double badge = 1-cards;
        if (choices.isEmpty()) badge=1;
        if (badge>.03) {
            int slide=(int)(4*(1-badge));
            ctx.drawTextWithShadow(font,reading.mode()+"  "+Math.round(reading.speed())+" km/h",left+5,y+2+slide,alpha(0xffeeeeee,badge));
            ctx.drawTextWithShadow(font,toggle.getBoundKeyLocalizedText().getString()+" 切换  "+reverse.getBoundKeyLocalizedText().getString()+" 换向  "+panel.getBoundKeyLocalizedText().getString()+" 面板",left+5,y+12+slide,alpha(0xffaaaaaa,badge));
        }
        if (!choices.isEmpty() && cards>.03) {
            int index=Math.min(selected,choices.size()-1);
            double slide=lastSelected+(index-lastSelected)*ease((now-selectionChanged)/160.0);
            for (int i=0;i<choices.size();i++) {
                int x=center-40+(int)((i-slide)*86);
                if(x+80<left || x>left+panelWidth) continue;
                double fade=cards*(active?ease((now-menuChanged-Math.abs(i-index)*24)/100.0):1);
                int top=y+2+(int)(5*(1-fade));
                var choice=choices.get(i);
                int routeColor = i == index && choice.signal()!=2 ? 0xff18bd55 : choice.signal()==2 ? 0xffd73737 : choice.signal()==1 ? 0xffffc12e : 0xff398f55;
                ctx.fill(x,top,x+80,top+18,alpha(routeColor,fade));
                ctx.fill(x+1,top+1,x+79,top+17,alpha(0xff303035,fade));
                ctx.getMatrices().push(); ctx.getMatrices().scale(.75f,.75f,1);
                ctx.drawTextWithShadow(font,choice.label(),(int)((x+12)/.75),(int)((top+1)/.75),alpha(0xffeeeeee,fade));
                ctx.drawTextWithShadow(font,choice.speed()+" km/h · "+choice.aspect(),(int)((x+12)/.75),(int)((top+9)/.75),alpha(signalColor(choice.signal()),fade));
                ctx.getMatrices().pop();
            }
            if (confirming) ctx.drawBorder(left,y,panelWidth,22,alpha(0xffffb000,1-ease((now-confirmed)/340.0)));
            int length=(int)((panelWidth-2)*Math.max(0,Math.min(1,choices.get(index).remaining()/24)));
            ctx.fill(left+1,y,left+1+length,y+1,alpha(0xffffb000,cards));
        }
        ctx.disableScissor();
        boolean showToast=now-confirmed<1450 && !toast.isEmpty();
        if (active || showToast) {
            String hint;
            if (showToast) hint = toast;
            else {
                Option selectedOption = options.get(Math.min(selected, options.size()-1));
                hint = "距道岔 " + Math.round(selectedOption.remaining()) + " m · " + selectedOption.label() + " " + selectedOption.aspect() + " · R 切换 / C 确认";
            }
            double opacity=showToast?ease((now-confirmed)/160.0)*ease((1450-now+confirmed)/220.0):cards;
            hint = font.trimToWidth(hint, ctx.getScaledWindowWidth()-12);
            int x=center-font.getWidth(hint)/2;
            ctx.fill(x-4,y-14,x+font.getWidth(hint)+4,y-2,alpha(0xe0101013,opacity));
            ctx.drawTextWithShadow(font,hint,x,y-12,alpha(0xffeeeeee,opacity));
        }
        ctx.getMatrices().pop();
    }
}












