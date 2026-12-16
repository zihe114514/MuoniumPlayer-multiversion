package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.rendering.DownloadDynamicIsland.IslandNoticeType;
import com.muoniumplayer.core.rendering.IslandNoticeBacklog.QueuedNotice;

import java.util.ArrayList;
import java.util.List;

/** 每个岛实例保存自己的行入场时间。调用方持有队列锁，本层只读等待项。 */
final class BounceNoticeStack {
    private final List<BounceRow> bounceRows = new ArrayList<>();

    List<BounceRow> collect(long now, boolean noticeMode, IslandNoticeType type,
                            String title, String value, boolean preview,
                            long activeExpiry, Iterable<QueuedNotice> waiting) {
        List<BounceRow> fresh = new ArrayList<>(BounceIslandMath.MAX_ROWS);
        if (preview) {
            fresh.add(new BounceRow(IslandNoticeType.STYLE, "回弹胶囊", "弹簧尺寸 + 逐行堆叠", now, 0L));
            fresh.add(new BounceRow(IslandNoticeType.REFRESH_SUCCESS, "音源刷新完成",
                    "已更新 12 首", now, now + 2_600L));
            fresh.add(new BounceRow(IslandNoticeType.VOLUME, "音量", "62%", now, 0L));
            return bounceSwapRows(fresh);
        }
        if (noticeMode && type != IslandNoticeType.NONE) {
            fresh.add(new BounceRow(type, title, value,
                    bounceRowArrivedAt(now, type, title, value), activeExpiry));
        }
        for (QueuedNotice queued : waiting) {
            if (fresh.size() >= BounceIslandMath.MAX_ROWS) break;
            if (queued.expiresAt > 0L && now >= queued.expiresAt) continue;
            fresh.add(new BounceRow(queued.type, queued.title, queued.value,
                    bounceRowArrivedAt(now, queued.type, queued.title, queued.value),
                    queued.expiresAt));
        }
        return bounceSwapRows(fresh);
    }

    /** 上一帧同一行文案的到达时刻；没对上就当作本帧新到。 */
    private long bounceRowArrivedAt(long now, IslandNoticeType type, String title, String value) {
        String key = BounceRow.key(type, title, value);
        for (int i = 0; i < bounceRows.size(); i++) {
            BounceRow previous = bounceRows.get(i);
            if (key.equals(previous.key)) return previous.arrivedAt;
        }
        return now;
    }

    private List<BounceRow> bounceSwapRows(List<BounceRow> fresh) {
        bounceRows.clear();
        bounceRows.addAll(fresh);
        return fresh;
    }

    /** 堆叠通知的一行。到达时刻跨帧保留，用于逐行淡入淡出。 */
    static final class BounceRow {
        final IslandNoticeType type;
        final String title;
        final String value;
        final long arrivedAt;
        /** 到期时刻；{@code <= 0} 表示这条没有时效（常驻卡片、音量这类）。 */
        final long expiresAt;
        final String key;

        BounceRow(IslandNoticeType type, String title, String value, long arrivedAt, long expiresAt) {
            this.type = type;
            this.title = title;
            this.value = value;
            this.arrivedAt = arrivedAt;
            this.expiresAt = expiresAt;
            this.key = key(type, title, value);
        }

        static String key(IslandNoticeType type, String title, String value) {
            return type.name() + '\u0000' + title + '\u0000' + value;
        }
    }

    /** 事件语义 -> 底色分类。参考稿是「内容决定整座岛的气质」，不是只染一个图标。 */
    static int bounceTintCategory(boolean noticeMode, IslandNoticeType type,
                                          boolean progressMode, boolean completed) {
        if (completed) return BounceIslandMath.TINT_CATEGORY_SUCCESS;
        if (progressMode) return BounceIslandMath.TINT_CATEGORY_PROGRESS;
        if (!noticeMode || type == null) return BounceIslandMath.TINT_CATEGORY_NEUTRAL;
        switch (type) {
            case REFRESH_SUCCESS:
            case PLAYLIST_TRACK_ADD_SUCCESS:
            case PLAYLIST_TRACK_ALREADY_EXISTS:
            case TRANSCODE_SUCCESS:
            case NETWORK_SUCCESS:
            case RECENT_PLAY_SUCCESS:
            case LISTENING_DURATION_SUCCESS:
            case GD_SOURCE_SUCCESS:
            case GD_SOURCE_HEALTHY:
            case MODEL_INFERENCE_SUCCESS:
            case FONT_ASSET_SUCCESS:
            case LX_TRANSPILER_SUCCESS:
            case ZSTD_NATIVE_SUCCESS:
                return BounceIslandMath.TINT_CATEGORY_SUCCESS;
            case REFRESH_ERROR:
            case PLAYLIST_TRACK_ADD_ERROR:
            case PLAYBACK_ERROR:
            case NETWORK_ERROR:
            case RECENT_PLAY_ERROR:
            case LISTENING_DURATION_ERROR:
            case GD_SOURCE_ERROR:
            case MODEL_INFERENCE_FAILURE:
            case FONT_ASSET_ERROR:
            case LX_TRANSPILER_ERROR:
            case ZSTD_NATIVE_ERROR:
                return BounceIslandMath.TINT_CATEGORY_DANGER;
            case REFRESHING:
            case PLAYLIST_TRACK_ADDING:
            case TRANSCODING:
            case NETEASE_UPLOADING:
            case GD_SOURCE_LOADING:
            case MODEL_INFERENCE:
            case AUTOMIX_BLENDING:
            case VOLUME:
            case FONT_ASSET:
            case LX_TRANSPILER:
            case ZSTD_NATIVE:
                return BounceIslandMath.TINT_CATEGORY_PROGRESS;
            default:
                return BounceIslandMath.TINT_CATEGORY_NEUTRAL;
        }
    }

    /** 这一行的开关状态：+1 成功/开，-1 失败/关，0 不画开关而画类型字形。 */
    static int bounceRowState(IslandNoticeType type) {
        switch (type) {
            case REFRESH_SUCCESS:
            case PLAYLIST_TRACK_ADD_SUCCESS:
            case TRANSCODE_SUCCESS:
            case NETWORK_SUCCESS:
            case RECENT_PLAY_SUCCESS:
            case LISTENING_DURATION_SUCCESS:
            case GD_SOURCE_SUCCESS:
            case GD_SOURCE_HEALTHY:
            case MODEL_INFERENCE_SUCCESS:
            case FONT_ASSET_SUCCESS:
            case LX_TRANSPILER_SUCCESS:
            case ZSTD_NATIVE_SUCCESS:
            case PLAY_NEXT:
                return 1;
            case REFRESH_ERROR:
            case PLAYLIST_TRACK_ADD_ERROR:
            case PLAYLIST_TRACK_ALREADY_EXISTS:
            case PLAYBACK_ERROR:
            case NETWORK_ERROR:
            case RECENT_PLAY_ERROR:
            case LISTENING_DURATION_ERROR:
            case GD_SOURCE_ERROR:
            case MODEL_INFERENCE_FAILURE:
            case FONT_ASSET_ERROR:
            case LX_TRANSPILER_ERROR:
            case ZSTD_NATIVE_ERROR:
                return -1;
            default:
                return 0;
        }
    }
}
