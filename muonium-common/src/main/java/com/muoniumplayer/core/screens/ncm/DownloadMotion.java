package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.download.DownloadCatalog.Status;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;

/** 进度按组件身份保存。新一轮任务、未知进度和网络等待不继承上一次的完成值。 */
final class DownloadMotion {
    private final Tween progress = new Tween(0, 430, SettingsMotion.CSS_EASE);
    private final Tween bar = new Tween(0, 240, SettingsMotion.EASE_OUT);
    private Status previous;
    private long changed;
    private boolean completed;
    private double last;
    private boolean known;

    static boolean running(Status status) {
        return status == Status.DOWNLOADING || status == Status.INSTALLING || status == Status.WAITING_NETWORK;
    }

    static boolean ready(Status status) {
        return status == Status.INSTALLED || status == Status.RESTART_REQUIRED;
    }

    void sample(Status status, int percent, long now) {
        boolean active = running(status);
        boolean determinate = active && percent >= 0;
        double target = determinate ? Math.min(100, percent) / 100.0 : 0;
        if (previous != status) {
            completed = running(previous) && ready(status);
            changed = now;
            previous = status;
        }
        if (completed) {
            progress.update(1, now);
        } else if (!determinate || !known || target < last) {
            progress.jump(target);
        } else if (status == Status.WAITING_NETWORK) {
            progress.jump(target);
        } else {
            progress.update(target, now);
        }
        last = target;
        known = determinate;
        bar.update(active || completed && now - changed < 430_000_000L ? 1 : 0, now);
    }

    double fraction() { return progress.value(); }
    double visibility() { return bar.value(); }
    boolean indeterminate() { return !known && !completed; }
    double arrival(long now) { return NcmPromptMotion.reveal(changed, now, 215); }
    double flash(long now) {
        return completed ? (1 - NcmPromptMotion.reveal(changed, now, 920)) : 0;
    }

    /** 先收起旧列表，再换过滤条件。连点和反向选择均从当前可见程度接续。 */
    static final class Filter {
        private int selected, visible;
        private final Tween presence = new Tween(1, 140, SettingsMotion.CSS_EASE);

        void select(int next) { selected = next; }
        int target() { return selected; }
        int current() { return visible; }
        double alpha() { return presence.value(); }
        boolean interactive() { return selected == visible && alpha() == 1; }

        boolean tick(long now) {
            if (presence.update(visible == selected ? 1 : 0, now) == 0 && visible != selected) {
                visible = selected;
                presence.update(1, now);
                return true;
            }
            return false;
        }
    }
}
