package com.muoniumplayer.core.rendering;

/** 下载服务写入单个前台任务。渲染线程每帧取一次快照，完成停留的可见时间由岛实例管理。 */
final class IslandDownload {
    record Snapshot(boolean running, double progress, String speed, long startedAt, long completedAt) {
        boolean awaitingReceipt(long acknowledgedAt) {
            return completedAt > 0 && completedAt != acknowledgedAt;
        }

        boolean stillComplete(long expectedAt) {
            return !running && completedAt == expectedAt;
        }
    }

    private volatile Snapshot current = new Snapshot(false, 0, "0 b/s", 0, 0);

    Snapshot snapshot() { return current; }

    synchronized void begin(long now) {
        current = new Snapshot(true, 0, "0 b/s", now, 0);
    }

    synchronized void update(double progress, long now) {
        boolean done = progress >= 1;
        current = new Snapshot(!done && current.running(), DynamicIslandMath.clamp01(progress),
                current.speed(), current.startedAt(), done ? now : current.completedAt());
    }

    synchronized void speed(String speed) {
        current = new Snapshot(current.running(), current.progress(), speed == null ? "" : speed,
                current.startedAt(), current.completedAt());
    }

    synchronized void cancel() {
        current = new Snapshot(false, 0, current.speed(), 0, 0);
    }
}
