package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.Locale;

/** 只补偿指定眼位的自由场距离差。墙、绕射、指向性和耳间差仍由实时路径决定。 */
public record SpeakerSeat(double x, double y, double z, boolean enabled) {
    static final double MAX_EXTRA_METERS = 12;
    static final double SPEED = 343;
    record Trim(double extraMeters, double gain) { }
    record Correction(Trim left, Trim right) { }
    private static final Trim UNITY = new Trim(0, 1);
    static final Correction PHYSICAL = new Correction(UNITY, UNITY);

    static SpeakerSeat at(SpeakerLayout layout, double x, double y, double z, boolean enabled) {
        if (!layout.paired()) return null;
        double left = layout.first().distanceTo(x, y, z);
        double right = layout.second().distanceTo(x, y, z);
        if (!(Math.min(left, right) >= .7 && Math.max(left, right) <= SpeakerState.RANGE_METERS)
                || Math.abs(left - right) > MAX_EXTRA_METERS) return null;
        // 过于偏侧时不强行放大远箱。保留原来的总直达声能量，单侧最多约 +3 dB。
        double a = DirectPath.distanceAttenuation(left), b = DirectPath.distanceAttenuation(right);
        if (Math.max(a, b) > Math.sqrt(3) * Math.min(a, b)) return null;
        return new SpeakerSeat(x, y, z, enabled);
    }

    Correction correction(SpeakerLayout layout) {
        double l = layout.first().distanceTo(x, y, z), r = layout.second().distanceTo(x, y, z);
        double a = DirectPath.distanceAttenuation(l), b = DirectPath.distanceAttenuation(r);
        double rms = Math.sqrt(.5 * (a * a + b * b));
        return new Correction(new Trim(Math.max(0, r - l), rms / a),
                new Trim(Math.max(0, l - r), rms / b));
    }

    public String describe(SpeakerLayout layout) {
        Correction c = correction(layout);
        if (Math.max(c.left.extraMeters, c.right.extraMeters) < .003) {
            return String.format(Locale.ROOT, "听音位 (%.1f, %.1f, %.1f)%n两箱到这里几乎等距，无需明显补偿。", x, y, z);
        }
        return String.format(Locale.ROOT, "听音位 (%.1f, %.1f, %.1f)%n左箱 %s · 右箱 %s",
                x, y, z, describe(c.left), describe(c.right));
    }

    private static String describe(Trim trim) {
        return String.format(Locale.ROOT, "%.2f ms / %+.1f dB", trim.extraMeters * 1000 / SPEED,
                20 * Math.log10(trim.gain));
    }
}
