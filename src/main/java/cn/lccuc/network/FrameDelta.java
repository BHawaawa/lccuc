package cn.lccuc.network;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Copies matching byte ranges from an earlier JPEG and carries the remaining bytes verbatim. */
public final class FrameDelta {
    public static final int MAX_FRAME = 240000;
    public static final int PART_SIZE = 24000;
    private static final int MATCH_SIZE = 16;
    private static final int TABLE_SIZE = 1 << 15;

    public static byte[] encode(byte[] base, byte[] frame) {
        if (base.length < MATCH_SIZE || frame.length < 256 || frame.length > MAX_FRAME) return null;
        int[] offsets = new int[TABLE_SIZE];
        for (int i = 0; i <= base.length - MATCH_SIZE; i += MATCH_SIZE) {
            offsets[slot(word(base, i))] = i + 1;
        }
        var delta = new ByteArrayOutputStream();
        putInt(delta, frame.length);
        int limit = frame.length - Math.max(64, frame.length / 20);
        int literal = 0;
        int cursor = 0;
        long window = word(frame, cursor);
        while (cursor <= frame.length - MATCH_SIZE) {
            int from = offsets[slot(window)] - 1;
            if (from >= 0 && Arrays.equals(base, from, from + MATCH_SIZE, frame, cursor, cursor + MATCH_SIZE)) {
                // Extend backwards into pending literals and forwards to the first difference.
                int start = cursor;
                while (start > literal && from > 0 && base[from - 1] == frame[start - 1]) {
                    start--;
                    from--;
                }
                int matchingStart = cursor + MATCH_SIZE;
                int baseStart = from + matchingStart - start;
                int available = Math.min(base.length - baseStart, frame.length - matchingStart);
                int mismatch = Arrays.mismatch(base, baseStart, baseStart + available,
                        frame, matchingStart, matchingStart + available);
                int end = matchingStart + (mismatch < 0 ? available : mismatch);
                if (delta.size() + (start == literal ? 0 : 4 + start - literal) + 8 > limit) return null;
                literals(delta, frame, literal, start);
                putInt(delta, start - end);
                putInt(delta, from);
                literal = cursor = end;
                if (cursor <= frame.length - MATCH_SIZE) window = word(frame, cursor);
            } else {
                cursor++;
                if (cursor <= frame.length - MATCH_SIZE) window = (window << 8) | (frame[cursor + 7] & 255L);
            }
        }
        if (delta.size() + (literal == frame.length ? 0 : 4 + frame.length - literal) > limit) return null;
        literals(delta, frame, literal, frame.length);
        return delta.toByteArray();
    }

    public static byte[] decode(byte[] base, byte[] delta) {
        if (delta.length < 4 || delta.length > MAX_FRAME) return null;
        ByteBuffer input = ByteBuffer.wrap(delta);
        int size = input.getInt();
        if (size < 1 || size > MAX_FRAME) return null;
        byte[] result = new byte[size];
        int cursor = 0;
        while (cursor < size) {
            if (input.remaining() < 4) return null;
            int length = input.getInt();
            if (length > 0 && length <= size - cursor && length <= input.remaining()) {
                input.get(result, cursor, length);
                cursor += length;
            } else if (length < 0 && length >= cursor - size && input.remaining() >= 4) {
                int from = input.getInt();
                if (from < 0 || from > base.length + length) return null;
                System.arraycopy(base, from, result, cursor, -length);
                cursor -= length;
            } else return null;
        }
        return input.hasRemaining() ? null : result;
    }

    private static void literals(ByteArrayOutputStream out, byte[] frame, int start, int end) {
        if (end == start) return;
        putInt(out, end - start);
        out.write(frame, start, end - start);
    }

    private static void putInt(ByteArrayOutputStream out, int value) {
        out.write(value >>> 24);
        out.write(value >>> 16);
        out.write(value >>> 8);
        out.write(value);
    }

    private static long word(byte[] bytes, int index) {
        long value = 0;
        for (int i = 0; i < 8; i++) value = (value << 8) | (bytes[index + i] & 255L);
        return value;
    }

    private static int slot(long value) {
        value ^= value >>> 32;
        return (int)((value * 0x9E3779B97F4A7C15L) >>> 49);
    }

    private FrameDelta() {}
}
