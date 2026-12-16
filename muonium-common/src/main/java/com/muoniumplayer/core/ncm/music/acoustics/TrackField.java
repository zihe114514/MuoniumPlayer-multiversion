package com.muoniumplayer.core.ncm.music.acoustics;

/** 一次发布整张声场，坐标以听者为原点，向右、向前为正。 */
public final class TrackField {
    public enum Preset {
        LIVE("现场舞台"), WIDE("沉浸全景"), VOCAL("人声环绕"), CLOCKWISE("顺时旋转"),
        REVERSE("反向旋转"), PULSE("动态远近"), CUSTOM("自定义");
        public final String label;
        Preset(String label) { this.label = label; }
    }

    public final Preset preset;
    public final int solo;
    private final int mute;
    private final double[] x, y, db;

    private TrackField(Preset preset, int solo, int mute, double[] x, double[] y, double[] db) {
        this.preset = preset;
        this.solo = solo;
        this.mute = mute;
        this.x = x;
        this.y = y;
        this.db = db;
    }

    public static TrackField initial(boolean ai) {
        return ai ? new TrackField(Preset.LIVE, -1, 0, new double[]{-.64,.66,0,.08},
                new double[]{.35,.32,.77,-.64}, new double[4])
                : new TrackField(Preset.LIVE, -1, 0, new double[]{-.66,.66}, new double[]{.38,.38}, new double[2]);
    }

    public int count() { return x.length; }
    public boolean ai() { return count() == 4; }
    public String name(int i) {
        if (!ai()) return i == 0 ? "左轨" : "右轨";
        return switch (i) { case 0 -> "贝斯"; case 1 -> "伴奏"; case 2 -> "人声"; default -> "鼓组"; };
    }
    public boolean muted(int i) { return (mute & 1 << i) != 0; }
    public boolean audible(int i) { return solo >= 0 ? i == solo : !muted(i); }
    public double gain(int i) { return db[i]; }

    private double angle(int i, double phase) {
        return switch (preset) {
            case CLOCKWISE -> phase;
            case REVERSE -> -phase;
            case VOCAL -> i == 2 ? phase : 0;
            default -> 0;
        };
    }

    private double scale(int i, double phase) {
        return preset == Preset.PULSE ? .88 + .36 * Math.sin(2 * phase + i * 1.57) : 1;
    }

    public double x(int i, double phase) {
        double a = angle(i, phase);
        return a == 0 ? x[i] * scale(i, phase) : x[i] * Math.cos(a) + y[i] * Math.sin(a);
    }
    public double y(int i, double phase) {
        double a = angle(i, phase);
        return a == 0 ? y[i] * scale(i, phase) : y[i] * Math.cos(a) - x[i] * Math.sin(a);
    }

    TrackField preset(Preset next) {
        TrackField base = initial(ai());
        if (next == Preset.WIDE) {
            base.x[0] = -.82;
            base.x[1] = .82;
            base.y[0] = base.y[1] = -.32;
        } else if (next == Preset.VOCAL && ai()) {
            base.y[2] = .98;
            base.x[0] = -.41;
            base.x[1] = .41;
            base.y[0] = base.y[1] = .21;
            base.y[3] = -.45;
        }
        return new TrackField(next, solo, mute, base.x, base.y, db);
    }

    TrackField move(int i, double right, double forward, double phase) {
        if (!Double.isFinite(right) || !Double.isFinite(forward)) return this;
        double[] nx = new double[count()], ny = new double[count()];
        for (int k = 0; k < count(); k++) {
            nx[k] = x(k, phase);
            ny[k] = y(k, phase);
        }
        double r = Math.max(1, Math.hypot(right, forward));
        nx[i] = right / r;
        ny[i] = forward / r;
        return new TrackField(Preset.CUSTOM, solo, mute, nx, ny, db);
    }
    TrackField mute(int i) { return new TrackField(preset, -1, mute ^ (1 << i), x, y, db); }
    TrackField solo(int i) { return new TrackField(preset, solo == i ? -1 : i, mute, x, y, db); }
    TrackField gain(int i, double value) {
        double[] next = db.clone();
        next[i] = Double.isFinite(value) ? Math.max(-24, Math.min(6, Math.rint(value))) : 0;
        return new TrackField(preset, solo, mute, x, y, next);
    }
}
