package cn.lccuc.content;

import cn.lccuc.network.BrowserNetworking;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.PersistentState;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

public final class AudioLayouts extends PersistentState {
    public enum Position {
        FRONT("前", 0, 0, 1), BACK("后", 0, 0, -1), LEFT("左", -1, 0, 0), RIGHT("右", 1, 0, 0),
        TOP("上", 0, 1, 0), BOTTOM("下", 0, -1, 0), FRONT_LEFT("左前", -1, 0, 1), FRONT_RIGHT("右前", 1, 0, 1),
        BACK_LEFT("左后", -1, 0, -1), BACK_RIGHT("右后", 1, 0, -1);

        public final String label;
        final int right, up, forward;
        Position(String label, int right, int up, int forward) {
            this.label = label;
            this.right = right;
            this.up = up;
            this.forward = forward;
        }
    }

    public enum Model {
        STEREO("2.0", Position.FRONT_LEFT, Position.FRONT_RIGHT),
        SURROUND("5.1", Position.FRONT_LEFT, Position.FRONT, Position.FRONT_RIGHT, Position.BACK_LEFT, Position.BACK_RIGHT, Position.BOTTOM),
        EXTENDED("7.1.2", Position.values());

        public final String label;
        final Position[] positions;
        Model(String label, Position... positions) { this.label = label; this.positions = positions; }
    }

    public record Plan(BlockPos processor, BlockPos listener, Model model, boolean automatic, Map<Position, BlockPos> targets) {
        public Plan { targets = Map.copyOf(targets); }
    }

    private final Map<UUID, Plan> plans = new HashMap<>();
    private final Map<BlockPos, UUID> reserved = new HashMap<>();

    public static AudioLayouts get(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(AudioLayouts::read, AudioLayouts::new, "lccuc_audio_layouts");
    }

    public Plan plan(UUID session) { return plans.get(session); }

    public void set(UUID session, Plan plan) {
        Plan previous = plans.put(session, plan);
        if (previous != null) previous.targets.values().forEach(pos -> reserved.remove(pos, session));
        plan.targets.values().forEach(pos -> reserved.put(pos, session));
        markDirty();
    }

    public void remove(UUID session) {
        Plan old = plans.remove(session);
        if (old != null) {
            old.targets.values().forEach(pos -> reserved.remove(pos, session));
            markDirty();
        }
    }

    public Plan automatic(ServerWorld world, ProcessorBlockEntity processor, BlockPos point, Direction forward) {
        UUID session = processor.sessionId();
        return suggest(processor.getPos(), point, forward, pos -> {
            if (!world.isInBuildLimit(pos) || !world.getWorldBorder().contains(pos) || !world.isChunkLoaded(pos)) return false;
            UUID reservation = reserved.get(pos);
            if (reservation != null && !session.equals(reservation)) return false;
            return world.getBlockState(pos).isAir()
                    || world.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker && session.equals(speaker.sessionId());
        });
    }

    static Plan suggest(BlockPos processor, BlockPos point, Direction forward, Predicate<BlockPos> available) {
        Direction right = forward.rotateYClockwise();
        for (int model = Model.values().length - 1; model >= 0; model--) {
            Model candidate = Model.values()[model];
            for (int radius : new int[]{4, 3, 5, 2, 6}) {
                Map<Position, BlockPos> targets = new EnumMap<>(Position.class);
                for (Position position : candidate.positions) {
                    int vertical = position == Position.BACK ? 2 : position.up * 3;
                    BlockPos target = point.offset(right, position.right * radius)
                            .offset(forward, position.forward * radius).up(vertical);
                    if (processor.getSquaredDistance(target) > 128 * 128 || !available.test(target)) break;
                    targets.put(position, target);
                }
                if (targets.size() == candidate.positions.length) return new Plan(processor, point, candidate, true, targets);
            }
        }
        return null;
    }

    public void applyExisting(ServerWorld world, ProcessorBlockEntity processor, Plan plan) {
        plan.targets.forEach((position, target) -> {
            if (world.isChunkLoaded(target) && world.getBlockEntity(target) instanceof SpeakerBlockEntity speaker
                    && processor.sessionId().equals(speaker.sessionId())) {
                speaker.setLayout(plan.model.ordinal(), position.ordinal());
            }
        });
    }

    public void placed(ServerWorld world, SpeakerBlockEntity speaker, ServerPlayerEntity player) {
        UUID session = reserved.get(speaker.getPos());
        Plan plan = plans.get(session);
        if (plan == null || !world.isChunkLoaded(plan.processor)) return;
        var processor = CityModCompat.processor(world.getBlockEntity(plan.processor));
        if (processor == null || !session.equals(processor.sessionId())
                || !BrowserToolItem.mayEdit(player, processor.owner()) || processor.screens().size() >= 64) return;
        for (var target : plan.targets.entrySet()) {
            if (!target.getValue().equals(speaker.getPos())) continue;
            speaker.setLayout(plan.model.ordinal(), target.getKey().ordinal());
            speaker.connect(processor);
            processor.addScreen(speaker.getPos());
            BrowserNetworking.sendAudioPlan(player, processor);
            break;
        }
    }

    @Override public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList list = new NbtList();
        plans.forEach((session, plan) -> {
            NbtCompound entry = new NbtCompound();
            entry.putUuid("Session", session);
            entry.putLong("Processor", plan.processor.asLong());
            entry.putLong("Listener", plan.listener.asLong());
            entry.putInt("Model", plan.model.ordinal());
            entry.putBoolean("Automatic", plan.automatic);
            plan.targets.forEach((slot, pos) -> entry.putLong(slot.name(), pos.asLong()));
            list.add(entry);
        });
        nbt.put("Plans", list);
        return nbt;
    }

    public static AudioLayouts read(NbtCompound nbt) {
        var result = new AudioLayouts();
        for (var raw : nbt.getList("Plans", NbtElement.COMPOUND_TYPE)) {
            var entry = (NbtCompound)raw;
            int model = entry.getInt("Model");
            if (!entry.containsUuid("Session") || model < 0 || model >= Model.values().length) continue;
            var targets = new EnumMap<Position, BlockPos>(Position.class);
            for (Position pos : Position.values()) {
                if (entry.contains(pos.name(), NbtElement.LONG_TYPE)) targets.put(pos, BlockPos.fromLong(entry.getLong(pos.name())));
            }
            result.set(entry.getUuid("Session"), new Plan(BlockPos.fromLong(entry.getLong("Processor")),
                    BlockPos.fromLong(entry.getLong("Listener")), Model.values()[model], entry.getBoolean("Automatic"), targets));
        }
        return result;
    }
}
