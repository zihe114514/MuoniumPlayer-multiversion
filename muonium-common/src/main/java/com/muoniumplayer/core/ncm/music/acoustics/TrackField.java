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
    public final double speed;
    private final int mute;
    private final double[] x, y, db;

    private TrackField(Preset preset, int solo, int mute, double[] x, double[] y, double[] db, double speed) {
        this.speed = speed;
        this.preset = preset;
        this.solo = solo;
        this.mute = mute;
        this.x = x;
        this.y = y;
        this.db = db;
    }

    public static TrackField initial(int channels) {
        double[] x, y;
        switch (channels) {
            case 2 -> { x = new double[]{-.66,.66}; y = new double[]{.38,.38}; }
            case 4 -> { x = new double[]{-.64,.66,0,.08}; y = new double[]{.35,.32,.77,-.64}; }
            case 6 -> {
                x = new double[]{-.64,.64,0,0,-.67,.67};
                y = new double[]{-.35,-.35,.73,-.8,.39,.39};
            }
            default -> throw new IllegalArgumentException("Unsupported channel layout");
        }
        return new TrackField(Preset.LIVE, -1, 0, x, y, new double[channels], 1);
    }

    public boolean moving() {
        return preset == Preset.CLOCKWISE || preset == Preset.REVERSE || preset == Preset.PULSE
                || preset == Preset.VOCAL;
    }

    TrackField speed(double multiplier) {
        return Double.isFinite(multiplier) ? new TrackField(preset, solo, mute, x, y, db,
                Math.max(.5, Math.min(2, multiplier))) : this;
    }

    public int count() { return x.length; }
    public boolean ai() { return count() > 2; }
    public String name(int i) {
        if (!ai()) return i == 0 ? "左轨" : "右轨";
        return switch (i) { case 0 -> "贝斯"; case 1 -> count() == 6 ? "其他" : "伴奏"; case 2 -> "人声";
            case 3 -> "鼓组"; case 4 -> "吉他"; default -> "钢琴"; };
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
        TrackField base = initial(count());
        if (next == Preset.WIDE) {
            base.x[0] = -.82;
            base.x[1] = .82;
            base.y[0] = base.y[1] = -.32;
            if (count() == 6) { base.x[4] = -.8; base.x[5] = .8; base.y[4] = base.y[5] = .51; }
        } else if (next == Preset.VOCAL && ai()) {
            base.y[2] = .98;
            base.x[0] = -.41;
            base.x[1] = .41;
            base.y[0] = base.y[1] = count() == 6 ? -.21 : .21;
            if (count() == 6) {
                base.x[4] = -.38;
                base.x[5] = .38;
                base.y[4] = base.y[5] = .32;
            }
            base.y[3] = -.45;
        }
        return new TrackField(next, solo, mute, base.x, base.y, db, speed);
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
        return new TrackField(Preset.CUSTOM, solo, mute, nx, ny, db, speed);
    }
    TrackField mute(int i) { return new TrackField(preset, -1, mute ^ (1 << i), x, y, db, speed); }
    TrackField solo(int i) { return new TrackField(preset, solo == i ? -1 : i, mute, x, y, db, speed); }
    TrackField gain(int i, double value) {
        double[] next = db.clone();
        next[i] = Double.isFinite(value) ? Math.max(-24, Math.min(6, Math.rint(value))) : 0;
        return new TrackField(preset, solo, mute, x, y, next, speed);
    }
}
