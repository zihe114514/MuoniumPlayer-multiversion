package com.muoniumplayer.core.ncm.music.acoustics;

/** 客户端编辑，整份发布。音频线程只在块首读取一次，采样线程仅取箱体。 */
public final class StageRack {
    public static final int FILL = 4, SUB = 5;
    public static final int MAX_MS = 100, MUTE_DB = -48;
    private static final String[] NAMES = {"蓝箱", "红箱", "绿箱", "橙箱", "补声", "低音炮"};
    final SpeakerLayout rig;
    final SpeakerState fill, sub;
    private final Channel[] channels;

    private record Channel(int source, int db, double ms, SpeakerSeat.Trim trim) {
        Channel(int source, int db, double ms) {
            this(source, db, ms, new SpeakerSeat.Trim(ms * SpeakerSeat.SPEED / 1000,
                    db == MUTE_DB ? 0 : Math.pow(10, db / 20.0)));
        }
    }

    StageRack(SpeakerLayout rig) {
        this(rig, null, null, new Channel[]{
                new Channel(0, 0, 0), new Channel(1, 0, 0), new Channel(2, 0, 0),
                new Channel(3, 0, 0), new Channel(-1, -9, 0), new Channel(-1, -3, 0)});
    }

    private StageRack(SpeakerLayout rig, SpeakerState fill, SpeakerState sub, Channel[] channels) {
        this.rig = rig;
        this.fill = fill;
        this.sub = sub;
        this.channels = channels;
    }

    public static String name(int i) { return NAMES[i]; }
    public int db(int i) { return channels[i].db; }
    public double ms(int i) { return channels[i].ms; }
    public int source(int i) { return channels[i].source; }
    static boolean sameGeometry(StageRack a, StageRack b) {
        return a == b || a != null && b != null && a.rig == b.rig && a.fill == b.fill && a.sub == b.sub;
    }
    SpeakerSeat.Trim trim(int i) { return channels[i].trim; }

    public SpeakerState box(SpeakerLayout pair, int i) {
        return switch (i) {
            case 0, 1 -> pair.at(i);
            case 2, 3 -> rig.at(i - 2);
            case FILL -> fill;
            case SUB -> sub;
            default -> throw new IllegalArgumentException("未知舞台箱位");
        };
    }

    StageRack position(int slot, SpeakerState next) {
        return switch (slot) {
            case 2, 3 -> new StageRack(rig.replace(slot - 2, next), fill, sub, channels);
            case FILL -> new StageRack(rig, next, sub, channels);
            case SUB -> new StageRack(rig, fill, next, channels);
            default -> throw new IllegalArgumentException("左右主箱由世界布局管理");
        };
    }

    StageRack adjust(int i, int db, double ms) {
        if (!Double.isFinite(ms)) return this;
        db = Math.max(MUTE_DB, Math.min(6, db));
        ms = Math.max(0, Math.min(MAX_MS, ms));
        if (db == db(i) && ms == ms(i)) return this;
        Channel[] next = channels.clone();
        next[i] = new Channel(source(i), db, ms);
        return new StageRack(rig, fill, sub, next);
    }

    /** 四个主路一一对应，改派时互换，保证不会意外丢掉某条分轨。补声可以挑一路或全混。 */
    StageRack route(int i, int source) {
        if (i < 0 || i > FILL || source < (i == FILL ? -1 : 0) || source > 3 || source == source(i)) return this;
        Channel[] next = channels.clone();
        if (i < FILL) {
            for (int j = 0; j < 4; j++) {
                if (source(j) == source) next[j] = new Channel(source(i), db(j), ms(j));
            }
        }
        next[i] = new Channel(source, db(i), ms(i));
        return new StageRack(rig, fill, sub, next);
    }

    StageRack clearDelays() {
        Channel[] next = channels.clone();
        for (int i = 0; i < next.length; i++) next[i] = new Channel(source(i), db(i), 0);
        return new StageRack(rig, fill, sub, next);
    }

    // 只补到最远箱的到达时刻。拒绝超出延迟线的整组设置，不部分截断。
    StageRack align(SpeakerLayout pair, double x, double y, double z) {
        double[] distance = new double[channels.length];
        double far = 0;
        for (int i = 0; i < distance.length; i++) {
            SpeakerState box = box(pair, i);
            if (box == null) continue;
            distance[i] = box.distanceTo(x, y, z);
            if (!(distance[i] >= .7 && distance[i] <= SpeakerState.RANGE_METERS)) return null;
            far = Math.max(far, distance[i]);
        }
        Channel[] next = channels.clone();
        for (int i = 0; i < distance.length; i++) {
            double ms = distance[i] == 0 ? 0 : (far - distance[i]) * 1000 / SpeakerSeat.SPEED;
            if (ms > MAX_MS) return null;
            next[i] = new Channel(source(i), db(i), ms);
        }
        return new StageRack(rig, fill, sub, next);
    }
}
