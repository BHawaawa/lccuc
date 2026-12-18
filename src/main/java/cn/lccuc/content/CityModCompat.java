package cn.lccuc.content;

import cn.lccuc.browser.BrowserRuntime;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

public final class CityModCompat {
    private static final boolean LOADED = FabricLoader.getInstance().isModLoaded("citymod");

    // North variant model coordinates, in sixteenths of a block.
    public record Panel(float left, float bottom, float right, float top, float depth, boolean allInOne) {
        public float width() { return (right - left) / 16; }
        public float height() { return (top - bottom) / 16; }
    }

    private static final Panel AIO = new Panel(.3f, 2.48f, 15.7f, 11.47f, 9.5f, true);
    private static final Panel GAME = new Panel(-2.3f, 4.475f, 24.275f, 19.8f, 8.35f, false);
    private static final Panel GAME_STAND = new Panel(-2.3f, 4.475f, 24.275f, 19.8f, 9.35f, false);
    private static final Panel MODERN = new Panel(-.15f, 2.85f, 16.15f, 11.85f, 9.225f, false);
    private static final Panel LCD_2010 = new Panel(1.5f, 3.68f, 14.5f, 12.27f, 9.5f, false);
    private static final Panel OLD = new Panel(2.5f, 3.68f, 13.5f, 12.02f, 9.5f, false);
    private static final Panel TV = new Panel(-15, 2, 31, 29, 14.25f, false);
    private static final Panel HD = new Panel(-13.5f, 3, 29.5f, 27, 6.3f, false);
    private static final Panel CRT = new Panel(-1, 3, 17, 16.5f, 1, false);
    private static final Panel SMALL = new Panel(-2.25f, 3.75f, 18.25f, 17, 6.95f, false);
    private static final Panel LARGE = new Panel(-3.95f, 3.55f, 20.05f, 16.85f, 7.75f, false);

    private static final Panel SCHOOL_PC = new Panel(.425f, 3.1f, 15.575f, 12.1f, 9.475f, false);
    private static final Panel SCHOOL_WHITEBOARD = new Panel(-15.25f, 1.625f, 31.25f, 27.75f, 13.13f, false);
    private static final Panel SCHOOL_SMARTBOARD = new Panel(2, 3, 14, 11, 15, false);

    private CityModCompat() {}

    public interface Provider extends net.minecraft.block.BlockEntityProvider {
        @Override
        default BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
            Panel panel = panel(state);
            if (panel != null) return new CityScreenBlockEntity(pos, state);
            if (host(state)) return new ProcessorBlockEntity(pos, state);
            return speaker(state) ? new SpeakerBlockEntity(pos, state) : null;
        }
    }

    public static Panel panel(BlockState state) {
        if (!LOADED || !(state.getBlock() instanceof Provider)) return null;
        var id = Registries.BLOCK.getId(state.getBlock());
        if (id.getNamespace().equals("schoolnext")) {
            return switch (id.getPath()) {
                case "computer", "computer_power_on" -> SCHOOL_PC;
                case "electronic_whiteboard", "electronic_whiteboard_power_on" -> SCHOOL_WHITEBOARD;
                case "smartbrand", "smartbrandpoweron" -> SCHOOL_SMARTBOARD;
                default -> null;
            };
        }
        if (!id.getNamespace().equals("citymod")) return null;
        return switch (id.getPath()) {
            case "all_in_one_pc", "all_in_one_pc_on" -> AIO;
            case "game_monitor_black_off", "game_monitor_white_off" -> GAME;
            case "game_monitor_black_std", "game_monitor_white_std" -> GAME_STAND;
            case "modern_monitor_off", "modern_monitor_on" -> MODERN;
            case "monitor_2010off", "monitor_2010_on" -> LCD_2010;
            case "old_monitor_off", "old_monitor_on" -> OLD;
            case "television", "television_power_on" -> TV;
            case "tv_hd" -> HD;
            case "crt_tv", "crt_tv_on" -> CRT;
            case "small_tv" -> SMALL;
            case "large_screen_black", "large_screen_white", "screen_black_on", "screen_white_on" -> LARGE;
            default -> null;
        };
    }

    private static boolean host(BlockState state) {
        if (!LOADED || !(state.getBlock() instanceof Provider)) return false;
        var id = Registries.BLOCK.getId(state.getBlock());
        if (id.getNamespace().equals("schoolnext")) {
            return id.getPath().equals("main_unit") || id.getPath().equals("projector");
        }
        if (!id.getNamespace().equals("citymod")) return false;
        return switch (id.getPath()) {
            case "old_mainunit", "mainunit_2010", "main_unit_modern", "game_pc_black", "game_pc_white",
                    "gaming_pc_white", "gaming_pcblack" -> true;
            default -> false;
        };
    }

    private static boolean speaker(BlockState state) {
        if (!LOADED || !(state.getBlock() instanceof Provider)) return false;
        var id = Registries.BLOCK.getId(state.getBlock());
        return id.getNamespace().equals("schoolnext")
                && (id.getPath().equals("loud_speaker") || id.getPath().equals("loudspeaker_b"));
    }

    public static boolean supportsDevice(BlockState state) {
        return panel(state) != null || host(state) || speaker(state);
    }

    public static boolean supports(BlockEntityType<?> type, BlockState state) {
        if (!LOADED || !(state.getBlock() instanceof Provider)) return false;
        return (type == ModContent.CITY_SCREEN_ENTITY && panel(state) != null)
                || (type == ModContent.PROCESSOR_ENTITY && host(state))
                || (type == ModContent.SPEAKER_ENTITY && speaker(state));
    }

    public static ProcessorBlockEntity processor(BlockEntity device) {
        if (device instanceof ProcessorBlockEntity processor) return processor;
        if (device instanceof CityScreenBlockEntity screen) return screen.processor();
        return null;
    }

    public static BlockEntity toolTarget(World world, BlockPos pos) {
        BlockEntity entity = world.getBlockEntity(pos);
        if (entity != null || world.isClient || !supportsDevice(world.getBlockState(pos))) return entity;
        // Pre-existing decorations may predate this compatibility layer.
        var chunk = world.getWorldChunk(pos);
        entity = chunk.getBlockEntity(pos, net.minecraft.world.chunk.WorldChunk.CreationType.IMMEDIATE);
        if (entity instanceof SyncedBlockEntity device) device.changed();
        return entity;
    }

    public static void removed(ServerWorld world, BlockPos pos) {
        BlockEntity entity = world.getBlockEntity(pos);
        AudioRoutingState.get(world).remove(pos);
        if (entity instanceof ScreenBlockEntity screen && screen.processorPos() != null && !pos.equals(screen.processorPos())) {
            BlockPos sourcePos = screen.processorPos();
            if (world.isChunkLoaded(sourcePos)) {
                ProcessorBlockEntity source = processor(world.getBlockEntity(sourcePos));
                if (source != null && source.sessionId().equals(screen.sessionId())) source.removeScreen(pos);
            }
        }
        ProcessorBlockEntity processor = processor(entity);
        if (processor != null) {
            for (BlockPos screenPos : processor.screens()) {
                if (!screenPos.equals(pos) && world.isChunkLoaded(screenPos)
                        && world.getBlockEntity(screenPos) instanceof ScreenBlockEntity screen
                        && processor.sessionId().equals(screen.sessionId())) screen.disconnect();
            }
            AudioRoutingState.get(world).removeSession(processor.sessionId());
            AudioLayouts.get(world).remove(processor.sessionId());
            BrowserRuntime.archive(processor);
        }
    }
}
