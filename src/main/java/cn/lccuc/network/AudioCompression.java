package cn.lccuc.network;

import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Reversible stereo sample prediction followed by fast DEFLATE. Each packet is independent. */
public final class AudioCompression {
    public static final int MAX_PCM = 44100;
    private static final int CHUNK_PCM = 8820;

    public static byte[] encode(byte[] pcm) {
        if (!validSize(pcm.length)) return null;
        int samples = pcm.length / 2;
        byte[] difference = new byte[pcm.length];
        int left = 0, right = 0;
        for (int i = 0; i < samples; i += 2) {
            int nextLeft = sample(pcm, i);
            int nextRight = sample(pcm, i + 1) - nextLeft;
            int dl = nextLeft - left, dr = nextRight - right;
            difference[i] = (byte)dl;
            difference[i + 1] = (byte)dr;
            difference[i + samples] = (byte)(dl >>> 8);
            difference[i + samples + 1] = (byte)(dr >>> 8);
            left = nextLeft;
            right = nextRight;
        }
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(difference);
            deflater.finish();
            byte[] compressed = new byte[pcm.length - 64];
            int length = deflater.deflate(compressed);
            return deflater.finished() ? java.util.Arrays.copyOf(compressed, length) : null;
        } finally { deflater.end(); }
    }

    public static byte[] decode(int size, byte[] compressed) {
        if (!validSize(size) || compressed.length >= size) return null;
        byte[] difference = new byte[size];
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            int length = inflater.inflate(difference);
            if (length != size || !inflater.finished() || inflater.getRemaining() != 0) return null;
        } catch (DataFormatException e) {
            return null;
        } finally { inflater.end(); }
        byte[] pcm = new byte[size];
        int left = 0, right = 0;
        int samples = size / 2;
        for (int i = 0; i < samples; i += 2) {
            left = (left + ((difference[i] & 255) | ((difference[i + samples] & 255) << 8))) & 65535;
            right = (right + ((difference[i + 1] & 255) | ((difference[i + samples + 1] & 255) << 8))) & 65535;
            int nextRight = right + left;
            pcm[i * 2] = (byte)left;
            pcm[i * 2 + 1] = (byte)(left >>> 8);
            pcm[i * 2 + 2] = (byte)nextRight;
            pcm[i * 2 + 3] = (byte)(nextRight >>> 8);
        }
        return pcm;
    }

    private static int sample(byte[] pcm, int index) {
        return (pcm[index * 2] & 255) | ((pcm[index * 2 + 1] & 255) << 8);
    }

    private static boolean validSize(int size) { return size > 0 && size <= MAX_PCM && size % CHUNK_PCM == 0; }
    private AudioCompression() {}
}
