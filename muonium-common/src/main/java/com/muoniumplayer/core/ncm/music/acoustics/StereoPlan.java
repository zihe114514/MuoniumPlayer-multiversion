package com.muoniumplayer.core.ncm.music.acoustics;

/** 两路在同一个调度周期生成。无效的一路使用 idle 占位，不能回退成单箱混音。 */
record StereoPlan(RoomPlan left, RoomPlan right, RoomPlan room, StagePlan stage) {
    StereoPlan(RoomPlan left, RoomPlan right, RoomPlan room) {
        this(left, right, room, null);
    }
    static StereoPlan of(RoomPlan left, RoomPlan right) {
        // 共用一套扩散尾，以较强的湿声为基准。各路保留自己的直达声和早反射。
        RoomPlan room = !left.hasSpeakerAnchor || (right.hasSpeakerAnchor && right.wet > left.wet)
                ? right : left;
        return new StereoPlan(left, right, room);
    }
}
