package com.muoniumplayer.core.rendering;

/** 转码指示只接受当前操作的进度，停滞计时仅在进度前进时更新。 */
record TranscodeProgress(String channel, boolean running, double progress, long advancedAt) {
    static final TranscodeProgress IDLE = new TranscodeProgress("TRANSCODING", false, 0, 0);

    static TranscodeProgress start(String channel, long now) {
        return new TranscodeProgress(channel, true, 0, now);
    }

    TranscodeProgress advance(String owner, double value, long now) {
        if (!running || !channel.equals(owner) || !Double.isFinite(value)) return this;
        double next = DynamicIslandMath.clamp01(value);
        if (next == progress) return this;
        return new TranscodeProgress(channel, true, next, next > progress ? now : advancedAt);
    }

    TranscodeProgress end(String owner, boolean completed) {
        if (!channel.equals(owner)) return this;
        return new TranscodeProgress(channel, false, completed ? 1 : 0, 0);
    }

    double progressFor(String owner) {
        return channel.equals(owner) ? progress : 0;
    }
}
