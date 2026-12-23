package com.muoniumplayer.core.ncm.music.acoustics;

/** 有序音箱对。声道跟着实体走，不根据听者朝向重排。 */
public record SpeakerLayout(SpeakerState first, SpeakerState second, SpeakerSeat seat) {
    static final SpeakerLayout EMPTY = new SpeakerLayout(null, null);

    public SpeakerLayout(SpeakerState first, SpeakerState second) {
        this(first, second, null);
    }

    public SpeakerLayout {
        if (seat != null && second == null) throw new IllegalArgumentException("听音位需要双箱");
        if (second != null && (first == null || first.id().equals(second.id())
                || !first.dimension().equals(second.dimension()))) {
            throw new IllegalArgumentException("无效的立体声音箱对");
        }
    }

    public boolean paired() {
        return second != null;
    }

    SpeakerLayout withSeat(SpeakerSeat next) {
        return new SpeakerLayout(first, second, next);
    }

    SpeakerSeat.Correction correction() {
        return seat != null && seat.enabled() ? seat.correction(this) : SpeakerSeat.PHYSICAL;
    }

    public SpeakerState at(int index) {
        return index == 0 ? first : second;
    }

    SpeakerLayout remove(int index) {
        if (!paired()) return EMPTY;
        return new SpeakerLayout(index == 0 ? second : first, null);
    }

    SpeakerLayout replace(int index, SpeakerState speaker) {
        return index == 0 ? new SpeakerLayout(speaker, second) : new SpeakerLayout(first, speaker);
    }

    // 在眼位到命中表面的线段上选择最近的标记，避免相邻音箱共用移除范围。
    int pick(double x, double y, double z, double hitX, double hitY, double hitZ) {
        double dx = hitX - x, dy = hitY - y, dz = hitZ - z;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 1e-6) return -1;
        double nearest = length + .01;
        int picked = -1;
        for (int i = 0; i < 2; i++) {
            SpeakerState s = at(i);
            if (s == null) break;
            double along = ((s.x() - x) * dx + (s.y() - y) * dy + (s.z() - z) * dz) / length;
            if (along < 0 || along >= nearest) continue;
            double t = along / length;
            if (s.distanceTo(x + dx * t, y + dy * t, z + dz * t) <= .46) {
                picked = i;
                nearest = along;
            }
        }
        return picked;
    }
}
