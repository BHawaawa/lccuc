package cn.lccuc.browser;

import cn.lccuc.content.AudioLayouts;
import java.util.List;

/** Routes the browser stereo feed to virtual speakers and mixes them in listener coordinates. */
public final class SpatialAudio {
    public record Source(double x, double y, double z, double radius, double volume, double curve,
                         int channel, int model, int position) {
        public Source(double x, double y, double z, double radius, double volume, double curve, int channel) {
            this(x, y, z, radius, volume, curve, channel, 0, -1);
        }
    }

    // Interleaved output order follows standard 5.1 or 7.1 PCM speaker order.
    private static final double[] ANGLES_51 = {-30, 30, 0, 0, -110, 110};
    private static final double[] ANGLES_71 = {-30, 30, 0, 0, -145, 145, -90, 90};

    public static float[] matrix(List<Source> sources, double x, double y, double z, double yaw) {
        return matrix(sources, x, y, z, yaw, 2);
    }

    public static float[] matrix(List<Source> sources, double x, double y, double z, double yaw, int outputs) {
        float[] result = new float[outputs * 2];
        double radians = Math.toRadians(yaw);
        int audible = 0;
        for (Source source : sources) {
            double dx = source.x - x, dy = source.y - y, dz = source.z - z;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!Double.isFinite(distance) || !Double.isFinite(source.radius) || source.radius <= 0 || distance >= source.radius
                    || !Double.isFinite(source.volume) || source.volume <= 0 || !Double.isFinite(source.curve)) continue;
            double gain = Math.min(2, source.volume) * Math.pow(1 - distance / source.radius, Math.max(.1, Math.min(4, source.curve)));
            double right = -dx * Math.cos(radians) - dz * Math.sin(radians);
            double forward = -dx * Math.sin(radians) + dz * Math.cos(radians);
            AudioLayouts.Position position = source.position >= 0 && source.position < POSITIONS.length ? POSITIONS[source.position] : null;
            int input = inputChannel(source.channel, position);
            double inLeft = input == 2 ? 0 : input == 1 ? 1 : .5;
            double inRight = input == 1 ? 0 : input == 2 ? 1 : .5;
            if (outputs == 2) {
                double pan = distance < .01 ? 0 : Math.max(-1, Math.min(1, right / distance));
                mix(result, 0, gain * Math.sqrt((1 - pan) / 2), inLeft, inRight);
                mix(result, 1, gain * Math.sqrt((1 + pan) / 2), inLeft, inRight);
            } else if (position == AudioLayouts.Position.BOTTOM && source.model != 0) {
                mix(result, 3, gain, inLeft, inRight);
            } else {
                steer(result, outputs == 8 ? ANGLES_71 : ANGLES_51, Math.toDegrees(Math.atan2(right, forward)), gain, inLeft, inRight);
            }
            audible++;
        }
        float normalizer = (float)Math.sqrt(Math.max(1, audible));
        for (int i = 0; i < result.length; i++) result[i] /= normalizer;
        return result;
    }

    private static final AudioLayouts.Position[] POSITIONS = AudioLayouts.Position.values();

    private static int inputChannel(int configured, AudioLayouts.Position position) {
        if (configured != 0 || position == null) return configured;
        return switch (position) {
            case LEFT, FRONT_LEFT, BACK_LEFT -> 1;
            case RIGHT, FRONT_RIGHT, BACK_RIGHT -> 2;
            default -> 0;
        };
    }

    private static void steer(float[] mix, double[] angles, double angle, double gain, double left, double right) {
        int low = -1, high = -1;
        double lowDistance = 360, highDistance = 360;
        for (int i = 0; i < angles.length; i++) {
            if (i == 3) continue;
            double below = (angle - angles[i] + 360) % 360;
            double above = (angles[i] - angle + 360) % 360;
            if (below < lowDistance) { low = i; lowDistance = below; }
            if (above < highDistance) { high = i; highDistance = above; }
        }
        if (low == high) {
            mix(mix, low, gain, left, right);
        } else {
            double balance = lowDistance / (lowDistance + highDistance);
            mix(mix, low, gain * Math.sqrt(1 - balance), left, right);
            mix(mix, high, gain * Math.sqrt(balance), left, right);
        }
    }

    private static void mix(float[] output, int channel, double gain, double left, double right) {
        output[2 * channel] += (float)(gain * left);
        output[2 * channel + 1] += (float)(gain * right);
    }

    private SpatialAudio() {}
}
