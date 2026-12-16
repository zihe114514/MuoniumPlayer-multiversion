package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.UUID;

/** 两只临时点声源。只携带几何和传播参数，后台采样和世界标记均不持有音频素材。 */
record StagePlan(SpeakerLayout rig, RoomPlan a, RoomPlan b, RoomPlan fill, RoomPlan sub) {
    StagePlan(SpeakerLayout rig, RoomPlan a, RoomPlan b) {
        this(rig, a, b, null, null);
    }
    static SpeakerLayout arrange(SpeakerLayout pair, boolean stems) {
        if (!pair.paired()) return null;
        SpeakerState l = pair.first(), r = pair.second();
        double dx = r.x() - l.x(), dz = r.z() - l.z();
        double width = Math.hypot(dx, dz);
        if (width < 1.6 || width > 24 || Math.abs(l.y() - r.y()) > 3) return null;
        double x = (l.x() + r.x()) / 2, y = (l.y() + r.y()) / 2, z = (l.z() + r.z()) / 2;
        double fx = -dz / width, fz = dx / width;
        if (fx * (l.frontX() + r.frontX()) + fz * (l.frontZ() + r.frontZ()) < 0) {
            fx = -fx;
            fz = -fz;
        }
        double depth = Math.max(3, Math.min(14, width * 1.25));
        double aimX = x + fx * depth / 2, aimZ = z + fz * depth / 2;
        double back = Math.min(3, depth * .45);
        SpeakerState a = SpeakerState.candidate(UUID.randomUUID(), stems ? x : l.x() + fx * depth, y,
                stems ? z : l.z() + fz * depth, l.dimension(), aimX, y, aimZ);
        SpeakerState b = SpeakerState.candidate(UUID.randomUUID(), stems ? x - fx * back : r.x() + fx * depth,
                y, stems ? z - fz * back : r.z() + fz * depth, l.dimension(), aimX, y, aimZ);
        return a == null || b == null ? null : new SpeakerLayout(a, b);
    }

    static StageRack geometry(Object key) {
        var playback = SpeakerSession.playback(key);
        if (playback == null || (playback.controls.mode() != ConcertStage.Mode.FOUR
                && !playback.mix.renderingExtras)) return null;
        return playback.mix.rack;
    }

    static StagePlan capture(AcousticsRuntime.ListenerSampler left, AcousticsRuntime.ListenerSampler right,
                             StereoPlan pair) {
        StageRack rack = geometry(left.contextKey());
        if (rack == null || !pair.left().hasSpeakerAnchor || !pair.right().hasSpeakerAnchor) return null;
        SpeakerLayout rig = rack.rig;
        RoomPlan a = direct(rig.first(), left.stagePath(rig.first()), pair.room());
        RoomPlan b = direct(rig.second(), right.stagePath(rig.second()), pair.room());
        if (a == null || b == null) return null;
        // 只有已放置的辅助箱才增加直达测量，不复制新区段，不追加反射采样。
        RoomPlan fill = rack.fill == null ? null : direct(rack.fill, left.stagePath(rack.fill), pair.room());
        RoomPlan sub = rack.sub == null ? null : direct(rack.sub, right.stagePath(rack.sub), pair.room());
        return new StagePlan(rig, a, b, fill, sub);
    }

    static RoomPlan direct(SpeakerState source, AcousticPassage path, RoomPlan room) {
        if (path == null || path.meters() > SpeakerState.RANGE_METERS) return null;
        float meters = (float) path.meters();
        var transmission = path.transmission();
        float gain = (float) (DirectPath.distanceAttenuation(meters) * transmission.amplitude());
        double cutoff = Math.min(DirectPath.airAbsorptionFc(meters), transmission.cutoff());
        return new RoomPlan(20000, room.wet * gain, room.dryGain, 1, 0, 0, .28f, 0, 0, 1,
                null, null, null, null, gain, cutoff, 0, meters, false, 1, .5f,
                true, source.x(), source.y(), source.z(), 0, false, meters, source);
    }
}
