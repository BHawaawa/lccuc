package cn.lccuc.test;

import cn.lccuc.content.AudioLayouts;
import cn.lccuc.content.AudioRoutingState;
import cn.lccuc.content.CityScreenBlockEntity;
import cn.lccuc.content.ModContent;
import cn.lccuc.content.ScreenGeometry;
import cn.lccuc.content.SpeakerBlockEntity;
import cn.lccuc.content.ProcessorBlockEntity;
import cn.lccuc.content.ScreenBlockEntity;
import cn.lccuc.browser.BrowserConfig;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.test.GameTest;
import net.minecraft.test.TestContext;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.UUID;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

public final class BrowserGameTests implements FabricGameTest {
    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void cityModOptionalDevices(TestContext context) {
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("citymod")) {
            context.complete();
            return;
        }
        var registry = net.minecraft.registry.Registries.BLOCK;
        var aioBlock = registry.get(new net.minecraft.util.Identifier("citymod", "all_in_one_pc"));
        var hostBlock = registry.get(new net.minecraft.util.Identifier("citymod", "main_unit_modern"));
        var tvBlock = registry.get(new net.minecraft.util.Identifier("citymod", "television"));
        var aioPos = new BlockPos(1, 1, 1);
        var hostPos = new BlockPos(2, 1, 1);
        var tvPos = new BlockPos(3, 1, 1);
        context.setBlockState(aioPos, aioBlock.getDefaultState());
        context.setBlockState(hostPos, hostBlock.getDefaultState());
        context.setBlockState(tvPos, tvBlock.getDefaultState());
        var world = context.getWorld();
        var absoluteAio = context.getAbsolutePos(aioPos);
        var absoluteHost = context.getAbsolutePos(hostPos);
        var absoluteTv = context.getAbsolutePos(tvPos);
        context.assertTrue(world.getBlockEntity(absoluteAio) instanceof cn.lccuc.content.CityScreenBlockEntity,
                "The real CityMod AIO must create a screen block entity");
        var aio = (cn.lccuc.content.CityScreenBlockEntity)world.getBlockEntity(absoluteAio);
        var processor = aio.processor();
        context.assertTrue(processor != null && processor.sessionId().equals(aio.sessionId()), "AIO screen must be linked to its own processor");
        context.assertTrue(world.getBlockEntity(absoluteHost) instanceof ProcessorBlockEntity, "CityMod tower must expose a processor");
        var television = (cn.lccuc.content.CityScreenBlockEntity)world.getBlockEntity(absoluteTv);
        context.assertTrue(television.processor() == null && television.width() > 2, "TV screen must fit the wider model without adding a host");
        television.connect(processor);
        processor.addScreen(absoluteTv);
        var owner = UUID.randomUUID();
        processor.setOwner(owner);
        var restored = (cn.lccuc.content.CityScreenBlockEntity)net.minecraft.block.entity.BlockEntity.createFromNbt(
                absoluteAio, aio.getCachedState(), aio.createNbtWithId());
        context.assertTrue(restored != null && restored.processor().owner().equals(owner)
                        && restored.processor().sessionId().equals(processor.sessionId())
                        && restored.processor().screens().contains(absoluteTv), "AIO processor data must survive NBT round trips");
        var state = aio.getCachedState();
        var directions = state.contains(net.minecraft.state.property.Properties.FACING)
                ? net.minecraft.state.property.Properties.FACING : net.minecraft.state.property.Properties.HORIZONTAL_FACING;
        for (var direction : net.minecraft.util.math.Direction.Type.HORIZONTAL) {
            world.setBlockState(absoluteAio, state.with(directions, direction));
            var normal = cn.lccuc.content.ScreenGeometry.rotation(aio).transform(new org.joml.Vector3f(0, 0, 1));
            context.assertTrue(normal.distance(new org.joml.Vector3f(direction.getOffsetX(), 0, direction.getOffsetZ())) < .001f,
                    "The screen must face the same direction as each CityMod model variant");
        }
        context.assertTrue(world.getBlockEntity(absoluteAio) == aio, "Rotating a CityMod block must retain its device");
        context.setBlockState(aioPos, net.minecraft.block.Blocks.AIR.getDefaultState());
        context.assertTrue(world.getBlockEntity(absoluteAio) == null && television.sessionId() == null,
                "Breaking the AIO must detach its connected displays");
        context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void cityModSchoolDevices(TestContext context) {
        var registry = Registries.BLOCK;
        // The school blocks are absent on the baseline and older CityMod releases.
        if (!registry.containsId(new Identifier("schoolnext", "electronic_whiteboard"))) {
            context.complete();
            return;
        }
        var world = context.getWorld();
        var local = new BlockPos(1, 1, 1);
        var pos = context.getAbsolutePos(local);
        for (String id : new String[]{"computer", "computer_power_on", "electronic_whiteboard",
                "electronic_whiteboard_power_on", "smartbrand", "smartbrandpoweron"}) {
            var state = registry.get(new Identifier("schoolnext", id)).getDefaultState();
            context.setBlockState(local, state);
            context.assertTrue(world.getBlockEntity(pos) instanceof CityScreenBlockEntity,
                    id + " must create a compatible screen");
            var screen = (CityScreenBlockEntity)world.getBlockEntity(pos);
            var expected = switch (id) {
                case "computer", "computer_power_on" -> new Vec3d(15.15, 9, 9.475);
                case "electronic_whiteboard", "electronic_whiteboard_power_on" -> new Vec3d(46.5, 26.125, 13.13);
                default -> new Vec3d(12, 8, 15);
            };
            context.assertTrue(Math.abs(screen.width() * 16 - expected.x) < .001
                            && Math.abs(screen.height() * 16 - expected.y) < .001,
                    id + " must use its own model's screen dimensions");
            var facing = state.contains(Properties.FACING) ? Properties.FACING : Properties.HORIZONTAL_FACING;
            for (var direction : Direction.Type.HORIZONTAL) {
                world.setBlockState(pos, state.with(facing, direction));
                var normal = new Vec3d(direction.getOffsetX(), 0, direction.getOffsetZ());
                var center = ScreenGeometry.center(screen);
                var hit = ScreenGeometry.intersect(screen, center.add(normal), normal.negate(), 2);
                var rearHit = ScreenGeometry.intersect(screen, center.subtract(normal), normal, 2);
                context.assertTrue(hit != null && hit.squaredDistanceTo(center) < .00001 && rearHit == null,
                        id + " must accept only a front-side hit in every orientation");
                context.assertTrue(Math.abs(center.subtract(Vec3d.ofCenter(pos)).dotProduct(normal)
                                - ((8 - expected.z) / 16 + .001)) < .0001,
                        id + " must draw on the model's screen depth");
            }
            if (state.contains(Properties.POWERED)) world.setBlockState(pos, state.cycle(Properties.POWERED));
            context.assertTrue(world.getBlockEntity(pos) == screen, id + " must retain its entity across state changes");
        }

        for (String id : new String[]{"main_unit", "projector"}) {
            context.setBlockState(local, registry.get(new Identifier("schoolnext", id)).getDefaultState());
            context.assertTrue(world.getBlockEntity(pos) instanceof ProcessorBlockEntity, id + " must create a processor");
        }
        var processor = (ProcessorBlockEntity)world.getBlockEntity(pos);
        var localSpeaker = new BlockPos(2, 1, 1);
        var speakerPos = context.getAbsolutePos(localSpeaker);
        var model = AudioLayouts.Model.EXTENDED;
        var slot = AudioLayouts.Position.FRONT_LEFT;
        for (String id : new String[]{"loud_speaker", "loudspeaker_b"}) {
            var block = registry.get(new Identifier("schoolnext", id));
            var state = block.getDefaultState();
            context.setBlockState(localSpeaker, state);
            context.assertTrue(world.getBlockEntity(speakerPos) instanceof SpeakerBlockEntity,
                    id + " must create a compatible speaker");
            var speaker = (SpeakerBlockEntity)world.getBlockEntity(speakerPos);
            speaker.setLayout(model.ordinal(), slot.ordinal());
            speaker.connect(processor);
            processor.addScreen(speakerPos);
            var restored = (SpeakerBlockEntity)BlockEntity.createFromNbt(speakerPos, state, speaker.createNbtWithId());
            context.assertTrue(restored != null && restored.getType().supports(state)
                            && processor.sessionId().equals(restored.sessionId())
                            && restored.layoutModel() == model.ordinal() && restored.channelPosition() == slot.ordinal(),
                    id + " must retain its session and sound layout through NBT");
            var routing = AudioRoutingState.get(world);
            var routes = routing.activeSources(world, processor.sessionId());
            context.assertTrue(routes.size() == 1 && routes.get(0).speaker() && routes.get(0).position() == slot.ordinal(),
                    id + " must route positional audio through the speaker");
            var tags = routing.writeNbt(new NbtCompound()).getList("Devices", 10);
            var saved = java.util.stream.IntStream.range(0, tags.size()).mapToObj(tags::getCompound)
                    .filter(tag -> tag.getLong("Pos") == speakerPos.asLong()).findFirst();
            context.assertTrue(saved.isPresent() && saved.get().getInt("Model") == model.ordinal()
                            && saved.get().getInt("SoundPosition") == slot.ordinal(),
                    id + " must persist the routing layout for unloaded speakers");
            context.setBlockState(localSpeaker, Blocks.AIR.getDefaultState());
            context.assertTrue(!processor.screens().contains(speakerPos) && routing.activeSources(world, processor.sessionId()).isEmpty(),
                    id + " removal must clear its processor connection and route");
        }
        for (String id : new String[]{"white_board", "bulletin_board", "desk"}) {
            var state = registry.get(new Identifier("schoolnext", id)).getDefaultState();
            context.setBlockState(local, state);
            context.assertTrue(!state.hasBlockEntity() && world.getBlockEntity(pos) == null,
                    id + " must remain a normal decoration");
        }
        context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void speakerRoutingAndSpatialSound(TestContext context) {
        var processorPos = new BlockPos(1, 1, 1);
        var screenPos = new BlockPos(2, 1, 1);
        var speakerPos = new BlockPos(3, 1, 1);
        context.setBlockState(processorPos, ModContent.PROCESSOR.getDefaultState());
        context.setBlockState(screenPos, ModContent.SCREEN.getDefaultState());
        context.setBlockState(speakerPos, ModContent.SPEAKER.getDefaultState());
        var world = context.getWorld();
        var processor = (ProcessorBlockEntity)world.getBlockEntity(context.getAbsolutePos(processorPos));
        var screen = (ScreenBlockEntity)world.getBlockEntity(context.getAbsolutePos(screenPos));
        var speaker = (cn.lccuc.content.SpeakerBlockEntity)world.getBlockEntity(context.getAbsolutePos(speakerPos));
        screen.connect(processor); speaker.connect(processor); speaker.configureAudio(48, .7f, 2, 1);
        processor.addScreen(screen.getPos()); processor.addScreen(speaker.getPos());
        var routing = cn.lccuc.content.AudioRoutingState.get(world);
        var sources = routing.sources(world, processor.sessionId());
        context.assertTrue(sources.size() == 1 && Math.abs(sources.get(0).getAsJsonObject().get("x").getAsDouble() - speaker.getPos().getX() - .5) < .001,
                "Connected speakers must suppress all screen sound sources");
        var restored = new cn.lccuc.content.SpeakerBlockEntity(speaker.getPos(), ModContent.SPEAKER.getDefaultState());
        restored.readNbt(speaker.createNbt());
        context.assertTrue(restored.sessionId().equals(processor.sessionId()) && restored.audioRadius() == 48
                && restored.audioVolume() == .7f && restored.audioCurve() == 2 && restored.audioChannel() == 1,
                "Speaker routing and custom audio settings must survive world reload");
        speaker.disconnect();
        context.assertTrue(routing.sources(world, processor.sessionId()).size() == 1, "Disconnecting the last speaker must restore the screen source");
        var source = new cn.lccuc.browser.SpatialAudio.Source(4, 0, 0, 16, 1, 1, 1);
        var near = cn.lccuc.browser.SpatialAudio.matrix(java.util.List.of(source), 0, 0, 0, 0);
        var turned = cn.lccuc.browser.SpatialAudio.matrix(java.util.List.of(source), 0, 0, 0, 180);
        var far = cn.lccuc.browser.SpatialAudio.matrix(java.util.List.of(source), -8, 0, 0, 0);
        var outside = cn.lccuc.browser.SpatialAudio.matrix(java.util.List.of(source), -20, 0, 0, 0);
        context.assertTrue(near[0] > near[2] && turned[0] < turned[2], "Turning the listener must reverse speaker direction");
        context.assertTrue(far[0] < near[0] && outside[0] == 0 && outside[2] == 0, "Distance must attenuate to silence outside the configured radius");
        context.assertTrue(near[1] == 0 && near[3] == 0, "Left-channel speaker must not mix right-channel input");
        var bass = new cn.lccuc.browser.SpatialAudio.Source(0, -3, 0, 16, 1, 1, 0, 1,
                cn.lccuc.content.AudioLayouts.Position.BOTTOM.ordinal());
        var surround = cn.lccuc.browser.SpatialAudio.matrix(java.util.List.of(bass), 0, 0, 0, 0, 6);
        context.assertTrue(surround.length == 12 && surround[6] > 0 && surround[6] == surround[7] && surround[0] == 0,
                "The bottom slot in a surround layout feeds only the dedicated bass output");
        context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void automaticAudioPlanRestoresAndConfiguresSpeakers(TestContext context) {
        var processorPos = new BlockPos(1, 1, 1);
        var speakerPos = new BlockPos(2, 1, 1);
        context.setBlockState(processorPos, ModContent.PROCESSOR.getDefaultState());
        context.setBlockState(speakerPos, ModContent.SPEAKER.getDefaultState());
        var world = context.getWorld();
        var processor = (ProcessorBlockEntity)world.getBlockEntity(context.getAbsolutePos(processorPos));
        var speaker = (cn.lccuc.content.SpeakerBlockEntity)world.getBlockEntity(context.getAbsolutePos(speakerPos));
        speaker.connect(processor);
        processor.addScreen(speaker.getPos());
        var layouts = new cn.lccuc.content.AudioLayouts();
        var model = cn.lccuc.content.AudioLayouts.Model.EXTENDED;
        var slot = cn.lccuc.content.AudioLayouts.Position.TOP;
        var plan = new cn.lccuc.content.AudioLayouts.Plan(processor.getPos(), processor.getPos().down(2), model,
                true, java.util.Map.of(slot, speaker.getPos()));
        layouts.set(processor.sessionId(), plan);
        var restored = cn.lccuc.content.AudioLayouts.read(layouts.writeNbt(new NbtCompound()));
        context.assertTrue(plan.equals(restored.plan(processor.sessionId())), "Audio layout targets must survive save and load");
        restored.applyExisting(world, processor, plan);
        context.assertTrue(speaker.layoutModel() == model.ordinal() && speaker.channelPosition() == slot.ordinal(),
                "Recomputing a layout must assign the new model and slot to matching linked speakers");
        var restoredSpeaker = new cn.lccuc.content.SpeakerBlockEntity(speaker.getPos(), speaker.getCachedState());
        restoredSpeaker.readNbt(speaker.createNbt());
        context.assertTrue(restoredSpeaker.layoutModel() == model.ordinal() && restoredSpeaker.channelPosition() == slot.ordinal(),
                "Speaker model and slot must survive reload");
        context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void twentyViewerMediaBudget(TestContext context) {
        var budget = new cn.lccuc.network.MediaBandwidth();
        UUID[] viewers = new UUID[20];
        for (int i = 0; i < viewers.length; i++) viewers[i] = new UUID(0, i + 1);
        for (long second = 0; second < 9; second++) {
            long now = second * 1_000_000_000L;
            int sent = 0;
            for (UUID viewer : viewers) {
                if (budget.reserve(viewer, 112_500, now)) sent += 112_500;
            }
            context.assertTrue(sent == 2_250_000 && !budget.reserve(new UUID(1, 1), 1, now),
                    "Twenty viewers share a rolling aggregate 18 Mbps media budget");
            if (second >= 2) context.assertTrue(!budget.reserve(viewers[0], 1, now + 999_999_999L),
                    "Per-viewer cap must apply throughout the rolling window");
        }
        context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void transformedSurfacePicking(TestContext context) {
        var screen = new ScreenBlockEntity(BlockPos.ORIGIN, ModContent.SCREEN.getDefaultState());
        screen.configure(10, 4, 35, 65, 20, 20, -5, 8);
        var center = cn.lccuc.content.ScreenGeometry.center(screen);
        var normal = cn.lccuc.content.ScreenGeometry.rotation(screen).transform(new org.joml.Vector3f(0, 0, 1));
        var direction = new net.minecraft.util.math.Vec3d(normal.x, normal.y, normal.z);
        var eye = center.add(direction.multiply(3));
        var hit = cn.lccuc.content.ScreenGeometry.intersect(screen, eye, direction.negate(), 6);
        context.assertTrue(hit != null && hit.squaredDistanceTo(center) < 0.0001, "Rotated and offset surfaces must be directly clickable");
        context.assertTrue(Math.abs(cn.lccuc.content.ScreenGeometry.distanceSquared(screen, eye) - 9) < 0.001,
                "Server reach must use the visible plane rather than its anchor block");
        context.assertTrue(cn.lccuc.content.ScreenGeometry.intersect(screen, eye, direction, 6) == null,
                "A screen behind the player cannot be targeted");
        context.assertTrue(cn.lccuc.content.ScreenGeometry.intersect(screen, eye, direction.negate(), 2) == null,
                "Remote interaction must respect reach limits");
        context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void localConfigMigratesWithoutManualEditing(TestContext context) {
        try {
            var directory = java.nio.file.Files.createTempDirectory("lccuc-config-test");
            var file = directory.resolve("config.json");
            String token = UUID.randomUUID().toString() + UUID.randomUUID();
            java.nio.file.Files.writeString(file, "{\"token\":\"" + token + "\",\"endpoint\":\"http://127.0.0.1:18766\",\"sshHost\":\"165.99.43.69\",\"autoStart\":false,\"audioEnabled\":false}");
            BrowserConfig config = BrowserConfig.load(file);
            context.assertTrue(config.sshHost.isEmpty() && config.autoStart && config.audioEnabled, "Old HK settings must become local with sound");
            context.assertTrue(config.endpoint.equals("http://127.0.0.1:18765") && config.width == 1280 && config.height == 720, "Local browser must use the full source resolution");
            context.assertTrue(java.nio.file.Files.exists(directory.resolve("config.before-local.json")), "Migration must preserve the old private configuration");
            context.assertTrue(BrowserConfig.load(file).token.equals(token), "Reload must preserve the service token and existing browser profiles");
            String current = java.nio.file.Files.readString(file).replace("\"audioEnabled\": true", "\"audioEnabled\": false");
            java.nio.file.Files.writeString(file, current);
            context.assertTrue(!BrowserConfig.load(file).audioEnabled, "Explicitly disabled audio must survive subsequent config loads");
            try (var entries = java.nio.file.Files.list(directory)) {
                for (var entry : entries.toList()) java.nio.file.Files.delete(entry);
            }
            java.nio.file.Files.delete(directory);
            context.complete();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void independentClientFrameQuality(TestContext context) {
        try {
            var image = new java.awt.image.BufferedImage(1280, 720, java.awt.image.BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 720; y++) for (int x = 0; x < 1280; x++) image.setRGB(x, y, (x * 17 + y * 7) & 0xffffff);
            var output = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "jpeg", output);
            var frames = cn.lccuc.browser.FrameTranscoder.encode(output.toByteArray(), java.util.Set.of(cn.lccuc.browser.BrowserQuality.values()));
            for (var quality : cn.lccuc.browser.BrowserQuality.values()) {
                var decoded = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(frames.get(quality)));
                context.assertTrue(decoded.getWidth() == quality.width && decoded.getHeight() == quality.height, "Each client tier must receive its own resolution");
                context.assertTrue(frames.get(quality).length <= 240000, "Quality tiers must fit the network frame limit");
            }
            context.assertTrue(frames.get(cn.lccuc.browser.BrowserQuality.LOW).length < frames.get(cn.lccuc.browser.BrowserQuality.HIGH).length,
                    "A low quality client must consume less image bandwidth than a high quality client");
            context.complete();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void uplinkCodecsPreserveFrameAndAudioBytes(TestContext context) {
        var random = new java.util.Random(422);
        byte[] base = new byte[120000];
        random.nextBytes(base);
        byte[] next = new byte[120073];
        System.arraycopy(base, 0, next, 0, 17000);
        byte[] edit = new byte[73];
        random.nextBytes(edit);
        System.arraycopy(edit, 0, next, 17000, edit.length);
        System.arraycopy(base, 17000, next, 17073, base.length - 17000);
        byte[] delta = cn.lccuc.network.FrameDelta.encode(base, next);
        context.assertTrue(delta != null && delta.length < 512, "A shifted byte range must remain eligible for a compact delta");
        context.assertTrue(java.util.Arrays.equals(next, cn.lccuc.network.FrameDelta.decode(base, delta)), "Delta must reproduce the exact frame bytes");
        context.assertTrue(cn.lccuc.network.FrameDelta.decode(base, java.util.Arrays.copyOf(delta, delta.length - 1)) == null,
                "A truncated delta must be rejected");
        random.nextBytes(next);
        context.assertTrue(cn.lccuc.network.FrameDelta.encode(base, next) == null, "Unrelated frames must fall back to a full image");

        byte[] pcm = new byte[44100];
        for (int i = 0; i < pcm.length / 4; i++) {
            int left = i * 524 + 124;
            int right = left + random.nextInt(20);
            pcm[i * 4] = (byte)left;
            pcm[i * 4 + 1] = (byte)(left >>> 8);
            pcm[i * 4 + 2] = (byte)right;
            pcm[i * 4 + 3] = (byte)(right >>> 8);
        }
        byte[] compressed = cn.lccuc.network.AudioCompression.encode(pcm);
        context.assertTrue(compressed != null && compressed.length < pcm.length / 2, "Predictable stereo PCM should compress");
        context.assertTrue(java.util.Arrays.equals(pcm, cn.lccuc.network.AudioCompression.decode(pcm.length, compressed)),
                "The audio codec must preserve both channels, including signed sample overflow");
        context.assertTrue(cn.lccuc.network.AudioCompression.decode(44101, compressed) == null
                && cn.lccuc.network.AudioCompression.decode(pcm.length, java.util.Arrays.copyOf(compressed, compressed.length - 1)) == null,
                "Invalid compressed audio must be rejected");
        random.nextBytes(pcm);
        context.assertTrue(cn.lccuc.network.AudioCompression.encode(pcm) == null, "Incompressible PCM must use the original payload");
        context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE, tickLimit = 4000)
    public void multiScreenPersistence(TestContext context) {
        if (Boolean.getBoolean("lccuc.test.localBrowser")) {
            try {
                CompletableFuture.runAsync(() -> {
                    BrowserConfig config = BrowserConfig.load();
                    HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
                    long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(10);
                    while (System.nanoTime() < deadline) {
                        try {
                            var health = HttpRequest.newBuilder(URI.create(config.endpoint + "/health"))
                                    .timeout(Duration.ofSeconds(3)).header("Authorization", "Bearer " + config.token).build();
                            var healthResponse = client.send(health, HttpResponse.BodyHandlers.ofString());
                            if (healthResponse.statusCode() == 200 && healthResponse.body().contains("\"serviceVersion\":\"0.6.1\"")) {
                                if (Boolean.getBoolean("lccuc.test.offlineBrowser")) {
                                    var runtime = BrowserConfig.path().getParent().resolve("runtime");
                                    if (java.nio.file.Files.exists(runtime.resolve("node")) || java.nio.file.Files.exists(runtime.resolve("browsers")))
                                        throw new IllegalStateException("Offline bootstrap must not use the old downloaded runtime");
                                    try (var entries = java.nio.file.Files.list(runtime)) {
                                        if (entries.noneMatch(entry -> entry.getFileName().toString().startsWith("offline-")
                                                && java.nio.file.Files.isRegularFile(entry.resolve(".ready"))))
                                            throw new IllegalStateException("Offline bootstrap must install the bundled archive with a verified marker");
                                    }
                                }
                                UUID id = UUID.randomUUID();
                                var state = HttpRequest.newBuilder(URI.create(config.endpoint + "/session/" + id + "/state"))
                                        .timeout(Duration.ofSeconds(45)).header("Authorization", "Bearer " + config.token).build();
                                var result = client.send(state, HttpResponse.BodyHandlers.ofString());
                                if (result.statusCode() != 200 || !result.body().contains("\"ready\":true"))
                                    throw new IllegalStateException("Bundled Chromium/audio did not become ready: " + result.body());
                                var archive = HttpRequest.newBuilder(URI.create(config.endpoint + "/session/" + id + "/archive"))
                                        .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + config.token)
                                        .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
                                client.send(archive, HttpResponse.BodyHandlers.discarding());
                                return;
                            }
                        } catch (java.io.IOException ignored) { }
                        catch (InterruptedException e) { throw new IllegalStateException(e); }
                        try { Thread.sleep(1000); } catch (InterruptedException e) { throw new IllegalStateException(e); }
                    }
                    throw new IllegalStateException("Automatic local browser installation timed out");
                }).get(11, java.util.concurrent.TimeUnit.MINUTES);
            } catch (Exception e) { throw new IllegalStateException("Zero-config browser bootstrap failed", e); }
        }
        BlockPos processorPos = new BlockPos(1, 1, 1), a = new BlockPos(2, 1, 1), b = new BlockPos(3, 1, 1);
        context.setBlockState(processorPos, ModContent.PROCESSOR.getDefaultState());
        context.setBlockState(a, ModContent.SCREEN.getDefaultState());
        context.setBlockState(b, ModContent.SCREEN.getDefaultState());
        ProcessorBlockEntity processor = (ProcessorBlockEntity)context.getWorld().getBlockEntity(context.getAbsolutePos(processorPos));
        ScreenBlockEntity first = (ScreenBlockEntity)context.getWorld().getBlockEntity(context.getAbsolutePos(a));
        ScreenBlockEntity second = (ScreenBlockEntity)context.getWorld().getBlockEntity(context.getAbsolutePos(b));
        UUID owner = UUID.randomUUID();
        processor.setOwner(owner);
        first.setOwner(owner);
        first.connect(processor); second.connect(processor);
        processor.addScreen(first.getPos()); processor.addScreen(second.getPos());
        first.configure(12, 6.75f, -45, 90, 25, -3.5f, 8, 2.25f);
        context.assertTrue(processor.screens().size() == 2, "A processor must retain two different screens");
        context.assertTrue(first.sessionId().equals(second.sessionId()), "Both screens must use the exact same browser session");

        NbtCompound processorNbt = processor.createNbt(), screenNbt = first.createNbt();
        ProcessorBlockEntity restoredProcessor = new ProcessorBlockEntity(processor.getPos(), processor.getCachedState());
        ScreenBlockEntity restoredScreen = new ScreenBlockEntity(first.getPos(), first.getCachedState());
        restoredProcessor.readNbt(processorNbt); restoredScreen.readNbt(screenNbt);
        context.assertTrue(restoredProcessor.sessionId().equals(processor.sessionId()), "Processor session identity must survive reload");
        context.assertTrue(restoredProcessor.screens().equals(processor.screens()), "Screen links must survive reload");
        context.assertTrue(restoredProcessor.owner().equals(owner), "Processor owner must survive reload");
        context.assertTrue(restoredScreen.owner().equals(owner), "Screen owner must survive reload");
        context.assertTrue(restoredScreen.sessionId().equals(processor.sessionId()), "Screen session must survive reload");
        context.assertTrue(restoredScreen.width() == 12 && restoredScreen.height() == 6.75f, "Dimensions must survive reload");
        context.assertTrue(restoredScreen.rotationX() == 315 && restoredScreen.rotationY() == 90 && restoredScreen.rotationZ() == 25,
                "All three rotation axes must survive reload");
        context.assertTrue(restoredScreen.offsetX() == -3.5f && restoredScreen.offsetY() == 8 && restoredScreen.offsetZ() == 2.25f,
                "All three world-space offsets must survive reload");
        context.assertTrue(ModContent.SCREEN.getDefaultState().getCollisionShape(context.getWorld(), first.getPos()).isEmpty(),
                "A texture-only screen must not create a solid collision box");
        processor.removeScreen(first.getPos()); first.disconnect();
        context.assertTrue(processor.screens().size() == 1 && first.sessionId() == null && second.sessionId() != null,
                "Removing one link must preserve the second screen");
        if (Boolean.getBoolean("lccuc.test.hk")) {
            // Opt-in integration check uses private config in the isolated test instance.
            CompletableFuture<Boolean> remote = CompletableFuture.supplyAsync(() -> {
                BrowserConfig config = BrowserConfig.load();
                HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
                for (int attempt = 0; attempt < 20; attempt++) {
                    try {
                        HttpRequest request = HttpRequest.newBuilder(URI.create(config.endpoint + "/health"))
                                .timeout(Duration.ofSeconds(2)).header("Authorization", "Bearer " + config.token).build();
                        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                        if (response.statusCode() == 200 && response.body().contains("\"audioEnabled\":true")) return true;
                    } catch (Exception ignored) {}
                    try { Thread.sleep(250); } catch (InterruptedException e) { return false; }
                }
                return false;
            });
            // GameTest advances ticks faster than real time; allow the SSH handshake real wall-clock time.
            try {
                context.assertTrue(remote.get(30, java.util.concurrent.TimeUnit.SECONDS),
                        "Minecraft must establish its authenticated HK browser tunnel with audio enabled");
            } catch (Exception e) { throw new IllegalStateException("HK browser connection check failed", e); }
            context.complete();
        } else context.complete();
    }

    @GameTest(templateName = FabricGameTest.EMPTY_STRUCTURE)
    public void brokenNbtCannotCreateInvalidScreen(TestContext context) {
        ScreenBlockEntity screen = new ScreenBlockEntity(BlockPos.ORIGIN, ModContent.SCREEN.getDefaultState());
        NbtCompound nbt = new NbtCompound();
        nbt.putFloat("Width", Float.NaN); nbt.putFloat("Height", -1);
        nbt.putFloat("RotationX", Float.POSITIVE_INFINITY);
        nbt.putFloat("OffsetX", Float.NaN); nbt.putFloat("OffsetY", 9999); nbt.putFloat("OffsetZ", Float.NEGATIVE_INFINITY);
        screen.readNbt(nbt);
        context.assertTrue(Float.isFinite(screen.width()) && screen.width() > 0, "NaN width must be rejected");
        context.assertTrue(Float.isFinite(screen.height()) && screen.height() > 0, "Negative height must be rejected");
        context.assertTrue(Float.isFinite(screen.rotationX()), "Infinite rotation must be rejected");
        context.assertTrue(screen.offsetX() == 0 && screen.offsetY() == 0 && screen.offsetZ() == 0, "Invalid offsets must reset to zero");
        screen.configure(4, 2, 10, 20, 30, 1, 2, 3);
        screen.configure(Float.NaN, 5, 10, 20, 30, 4, 5, 6);
        context.assertTrue(screen.width() == 4 && screen.offsetX() == 1, "Invalid settings must not partially mutate a screen");
        screen.configure(4, 2, -450, 720, 25, -100, 100, 3);
        context.assertTrue(screen.rotationX() == 270 && screen.rotationY() == 0 && screen.offsetX() == -32 && screen.offsetY() == 32,
                "Rotation wraps and offsets are bounded on the authoritative server");
        screen.readNbt(new NbtCompound());
        context.assertTrue(screen.width() == 3 && screen.offsetX() == 0 && screen.offsetY() == 0 && screen.offsetZ() == 0,
                "Legacy screens without offsets must load at their original anchor");
        context.complete();
    }
}
