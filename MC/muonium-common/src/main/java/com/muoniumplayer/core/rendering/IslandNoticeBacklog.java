package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.rendering.DownloadDynamicIsland.IslandNoticeType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 调用方持有通知锁。队列只管待显示项，活动卡片和可见时钟仍归岛屿。 */
final class IslandNoticeBacklog {
    private final Deque<QueuedNotice> waitingNotices = new ArrayDeque<>();

    enum NoticePriority {
        LOW(0), NORMAL(1), INSTANT(2), HIGH(3);
        final int rank;
        NoticePriority(int rank) { this.rank = rank; }
    }

    static final class QueuedNotice {
        final IslandNoticeType type;
        final String title;
        final String value;
        final boolean persistent;
        final NoticePriority priority;
        boolean useQueueInterval;
        /** 出队后仍然有效的截止时刻；{@code <= 0} 表示永不过期。 */
        final long expiresAt;
        final long remainingVisibleMillis;
        final long deadlineAt;
        String channelKey;

        QueuedNotice(IslandNoticeType type, String title, String value,
                             boolean persistent, boolean useQueueInterval, long expiresAt) {
            this(type,title,value,persistent,useQueueInterval,expiresAt,-1L,0L);
        }

        QueuedNotice(IslandNoticeType type,String title,String value,boolean persistent,
                             boolean useQueueInterval,long expiresAt,long remainingVisibleMillis,long deadlineAt) {
            this.channelKey=type.name();
            this.remainingVisibleMillis=remainingVisibleMillis;
            this.deadlineAt=deadlineAt;
            this.type = type;
            this.title = title;
            this.value = value;
            this.persistent = persistent;
            this.priority = noticePriority(type, persistent);
            this.useQueueInterval = useQueueInterval;
            this.expiresAt = expiresAt;
        }
    }

    static NoticePriority noticePriority(IslandNoticeType type, boolean persistent) {
        if (isLowestPriorityNotice(type)) return NoticePriority.LOW;
        if (isHighPriorityNotice(type)) return NoticePriority.HIGH;
        if (isInstantStateChannel(type)) return NoticePriority.INSTANT;
        return NoticePriority.NORMAL;
    }

    static boolean isHighPriorityNotice(IslandNoticeType type) {
        return type == IslandNoticeType.PLAYBACK_ERROR
                || type == IslandNoticeType.NETWORK_ERROR
                || type == IslandNoticeType.REFRESH_ERROR
                || type == IslandNoticeType.PLAYLIST_TRACK_ADD_ERROR
                || type == IslandNoticeType.GD_SOURCE_ERROR
                || type == IslandNoticeType.MODEL_INFERENCE_FAILURE
                ;
    }

    static boolean isLowestPriorityNotice(IslandNoticeType type) {
        return type == IslandNoticeType.LISTENING_DURATION_SUCCESS
                || type == IslandNoticeType.LISTENING_DURATION_ERROR
                // 上报进行中与上报结果是同一条遥测链路，优先级必须一致，否则"上报中"会插到
                // 用户触发的反馈前面，而它的结果卡片还老实排在后面。
                || type == IslandNoticeType.NETEASE_UPLOADING
                || type == IslandNoticeType.RECENT_PLAY_SUCCESS || type == IslandNoticeType.RECENT_PLAY_ERROR;
    }

    /**
     * 状态镜像通道：这条通知报的是「某样东西<b>现在</b>是什么」，不是「刚刚发生了什么」。
     *
     * <p>判据只有一条：同一通道永远只有一份真相，旧值不是「已经播过了的历史」，而是「已经
     * 不成立了的假消息」。主题、灵动岛样式、播放器大小、当前音质、暂停/继续全是这一类 ——
     * 它们原先走的是普通事件通道，于是连点五次主题就是 5 × 2.1 秒把五个早已作废的主题名挨个
     * 放给人看（回弹胶囊那款还会把它们叠成五行一起显示）。这里把它们改成：顶掉当前那张卡，
     * 并且队列里同类的过期副本当场作废。</p>
     *
     * <p>反面清单：一次下载、一次上报、一次加入歌单、一次播放失败都是<b>事件</b>，发生了 N 件
     * 就该看见 N 件，不许进这个集合。</p>
     */
    static boolean isInstantStateChannel(IslandNoticeType type) {
        return type == IslandNoticeType.THEME
                || type == IslandNoticeType.STYLE
                || type == IslandNoticeType.SCALE
                || type == IslandNoticeType.VOLUME
                || type == IslandNoticeType.QUALITY
                || type == IslandNoticeType.PLAYBACK_TOGGLE;
    }

    void enqueueQueuedNoticeLocked(QueuedNotice notice) {
        enqueueQueuedNoticeLocked(notice,false);
    }

    void enqueueQueuedNoticeLocked(QueuedNotice notice,boolean resumeBeforePeers) {
        if (notice == null) return;
        if (waitingNotices.isEmpty() || (resumeBeforePeers ? waitingNotices.peekLast().priority.rank > notice.priority.rank
                : waitingNotices.peekLast().priority.rank >= notice.priority.rank)) {
            waitingNotices.addLast(notice);
            return;
        }
        Deque<QueuedNotice> reordered = new ArrayDeque<QueuedNotice>(waitingNotices.size() + 1);
        boolean inserted = false;
        for (QueuedNotice current : waitingNotices) {
            if (!inserted && (current.priority.rank < notice.priority.rank
                    || resumeBeforePeers && current.priority.rank == notice.priority.rank)) {
                reordered.addLast(notice);
                inserted = true;
            }
            reordered.addLast(current);
        }
        if (!inserted) reordered.addLast(notice);
        waitingNotices.clear();
        waitingNotices.addAll(reordered);
    }

    void dropQueuedOperationLocked(String channelKey) {
        java.util.Iterator<QueuedNotice> iterator=waitingNotices.iterator();
        while (iterator.hasNext()) {
            QueuedNotice waiting=iterator.next();
            if (waiting.persistent && waiting.channelKey.equals(channelKey)) iterator.remove();
        }
    }

    /** 丢掉队列里所有同类通知。用于「同一件事只保留最新那一张卡」。 */
    void dropQueuedNoticesOfTypeLocked(IslandNoticeType type) {
        java.util.Iterator<QueuedNotice> iterator = waitingNotices.iterator();
        while (iterator.hasNext()) {
            if (iterator.next().type == type) iterator.remove();
        }
    }

    /**
     * 取下一条<b>仍然有效</b>的排队通知。
     *
     * <p>带时效的通知（目前只有智能过渡）过期就直接丢弃：它描述的是一件正在发生的事，等它排到时
     * 事情已经结束了，弹出来只会误导。丢弃发生在出队这一刻，所以它既不会抢别人的位置，也不会
     * 因为前面排了几张卡就把自己变成一张过期卡。</p>
     *
     * @return 下一条可显示的通知，队列里已经没有有效通知时返回 {@code null}
     */
    QueuedNotice pollNextNoticeLocked(long now) {
        while (!waitingNotices.isEmpty()) {
            QueuedNotice next = waitingNotices.removeFirst();
            if (next.expiresAt <= 0L || now < next.expiresAt) return next;
        }
        return null;
    }

    void markQueuedNoticesUseQueueIntervalLocked() {
        for (QueuedNotice notice : waitingNotices) {
            notice.useQueueInterval = true;
        }
    }

    boolean isEmpty() { return waitingNotices.isEmpty(); }

    Iterable<QueuedNotice> rows() { return waitingNotices; }

    long replaceOperation(String channel) {
        long deadline = 0;
        for (QueuedNotice item : waitingNotices) {
            if (item.persistent && item.channelKey.equals(channel)) deadline = item.deadlineAt;
        }
        dropQueuedOperationLocked(channel);
        return deadline;
    }

    void dropTelemetry(String channel) {
        waitingNotices.removeIf(item -> isLowestPriorityNotice(item.type) && item.channelKey.equals(channel));
    }

    List<QueuedNotice> removeExpired(long now, TranscodeProgress progress, long stallTimeout) {
        List<QueuedNotice> timedOut=new ArrayList<QueuedNotice>();
        java.util.Iterator<QueuedNotice> waitingIterator=waitingNotices.iterator();
        while (waitingIterator.hasNext()) {
            QueuedNotice waiting=waitingIterator.next();
            boolean stalled=waiting.type == IslandNoticeType.TRANSCODING && waiting.persistent
                    && waiting.channelKey.equals(progress.channel()) && progress.advancedAt() > 0L
                    ? now - progress.advancedAt() >= stallTimeout
                    : waiting.persistent && waiting.deadlineAt > 0L && now >= waiting.deadlineAt;
            if (stalled) { waitingIterator.remove(); timedOut.add(waiting); }
        }
        return timedOut;
    }
}
