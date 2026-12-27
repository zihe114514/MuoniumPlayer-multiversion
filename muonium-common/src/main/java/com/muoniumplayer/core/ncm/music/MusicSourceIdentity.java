package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.gdstudio.GdStudioSourceSettings;

import java.util.concurrent.atomic.AtomicLongArray;

/** 页面缓存和异步任务的来源。只记录失效次数，不保存账号信息。 */
public record MusicSourceIdentity(MusicPlatform platform, String subSource, long revision) {
    private static final AtomicLongArray REVISIONS = new AtomicLongArray(MusicPlatform.values().length);

    public static MusicSourceIdentity capture(MusicPlatform platform) {
        MusicPlatform resolved = platform == null ? MusicPlatform.NETEASE : platform;
        return new MusicSourceIdentity(resolved,
                resolved == MusicPlatform.GD ? GdStudioSourceSettings.getPlatform() : "",
                REVISIONS.get(resolved.ordinal()));
    }

    public static MusicSourceIdentity current() {
        return capture(MusicServices.getCurrentPlatform());
    }

    public boolean invalidated() {
        return revision != REVISIONS.get(platform.ordinal())
                || platform == MusicPlatform.GD && !subSource.equals(GdStudioSourceSettings.getPlatform());
    }

    public static long revisionOf(MusicPlatform platform) {
        return REVISIONS.get(platform.ordinal());
    }

    static void invalidate(MusicPlatform platform) {
        REVISIONS.incrementAndGet(platform.ordinal());
    }
}
