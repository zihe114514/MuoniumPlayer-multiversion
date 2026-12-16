package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.function.Consumer;

/** 只在客户端线程更新。采样使用独立身份令牌，不把存档、玩家或世界交给后台。 */
public final class SpeakerSession {
    private final SpeakerStore store;
    private Object level;
    private String key;
    private String dimension;
    private SpeakerState.Status status, rightStatus;
    private volatile SpeakerLayout layout = SpeakerLayout.EMPTY;
    private SpeakerLayout undo;
    private boolean undoWorld;
    private int selected = -1;
    private Object token = new Object();
    private boolean prompted;
    private boolean enabled;

    public SpeakerSession(SpeakerStore store) {
        this.store = store;
    }

    public boolean matches(Object world) {
        return level == world;
    }

    public void enter(Object world, String identity, String dimension) {
        level = world;
        key = identity == null ? null : SpeakerStore.worldKey(identity);
        this.dimension = dimension;
        prompted = false;
        status = null;
        undo = null;
        refresh();
    }

    private void refresh() {
        selected = -1;
        status = rightStatus = null;
        layout = key == null ? SpeakerLayout.EMPTY : store.layout(key, dimension);
        SpeakerState.set(layout.first());
        token = new Object();
    }

    public Object token() {
        return token;
    }

    public boolean hasLayout() {
        return key != null && store.hasLayout(key);
    }

    public boolean worldOutput() {
        return key != null && store.worldOutput(key);
    }

    public boolean toggleOutput(Consumer<String> notify) {
        if (!AcousticsSettings.isEnabled()) {
            notify.accept("§e[声源] 请先在音效工作台开启场景声学。");
            return false;
        }
        store.toggleOutput(key);
        status = null;
        token = new Object();
        notify.accept(worldOutput() ? "§a[声源] 已切换到世界音响。"
                : "§a[声源] 已切回随身播放，音响位置已保留。");
        return true;
    }

    public SpeakerLayout layout() {
        return layout;
    }

    public SpeakerState.Status status(int channel) {
        SpeakerState.Status value = channel == 0 ? status : rightStatus;
        return value == null ? SpeakerState.Status.ACTIVE : value;
    }

    public int color(int channel) {
        if (status(channel) != SpeakerState.Status.ACTIVE) return 0xF0C440;
        if (!layout.paired()) return 0x3CE86A;
        return channel == 0 ? 0x45C9FF : 0xFF7869;
    }

    public void update(SpeakerState.Status left, SpeakerState.Status right, Consumer<String> notify) {
        boolean active = worldOutput() && AcousticsSettings.isEnabled();
        if (active != enabled) {
            enabled = active;
            status = rightStatus = null;
        }
        if (left != status || right != rightStatus) {
            boolean wasAudible = status == SpeakerState.Status.ACTIVE || rightStatus == SpeakerState.Status.ACTIVE;
            boolean audible = left == SpeakerState.Status.ACTIVE || right == SpeakerState.Status.ACTIVE;
            // 一侧离开可听范围时保留另一侧的传播历史，整组不可听才撤销路由。
            if (!layout.paired() || wasAudible != audible) token = new Object();
            if (enabled) {
                if (left != status) announce(0, left, notify);
                if (right != null && right != rightStatus) announce(1, right, notify);
            }
            status = left;
            rightStatus = right;
        }
        if (!prompted && key != null && !SpeakerState.active() && store.legacy(dimension) != null) {
            prompted = true;
            SpeakerState old = store.legacy(dimension);
            notify.accept(String.format("§e[声源] 旧音响 (%.1f, %.1f, %.1f) 未绑定世界。"
                    + "如属本世界，潜行并朝空处按音响键认领。", old.x(), old.y(), old.z()));
        }
    }

    public boolean ready() {
        return key != null;
    }

    private void announce(int channel, SpeakerState.Status next, Consumer<String> notify) {
        if (next == SpeakerState.Status.ACTIVE && (channel == 0 ? status : rightStatus) == null) return;
        String label = layout.paired() ? (channel == 0 ? "左箱" : "右箱") : "声源";
        notify.accept("[" + label + "] " + switch (next) {
            case ACTIVE -> "已恢复播放。";
            case OUT_OF_RANGE -> "超出范围，走近自动恢复。朝空处按音响键切回随身。";
            case DIMENSION_MISMATCH -> "音响在其他维度。朝空处按音响键切回随身。";
            case CHUNK_UNLOADED -> "区块未加载，加载后自动恢复。";
        });
    }

    /** true 表示布局或播放方式发生改变，需要写回。 */
    public boolean emptyAction(boolean sneak, Consumer<String> notify) {
        if (!sneak && hasLayout()) return toggleOutput(notify);
        if (sneak && undo != null) {
            store.replace(key, dimension, undo, undoWorld);
            undo = null;
            refresh();
            notify.accept("§a[声源] 已撤销上一次音响布置。");
            return true;
        }
        SpeakerState old = store.legacy(dimension);
        if (sneak && layout.first() == null && old != null) {
            store.replace(key, dimension, new SpeakerLayout(old, null), true);
            refresh();
            notify.accept("§a[声源] 已将旧音响绑定到当前世界。");
            return true;
        }
        notify.accept(sneak ? "[声源] 本维度没有可撤销的布置。" : "[声源] 瞄准方块放置第一台音响。");
        return false;
    }

    public boolean edit(boolean sneak, SpeakerState anchor, double x, double y, double z,
                        double hitX, double hitY, double hitZ, Consumer<String> notify) {
        int hit = layout.pick(x, y, z, hitX, hitY, hitZ);
        if (hit >= 0) {
            if (!sneak && selected == hit) {
                SpeakerState box = layout.at(hit);
                if (box.distanceTo(x, y, z) < .4) {
                    notify.accept("[声源] 离音响稍远一点再调整朝向。");
                    return false;
                }
                undo = layout;
                undoWorld = worldOutput();
                layout = layout.replace(hit, box.facing(x - box.x(), y - box.y(), z - box.z()));
                store.replace(key, dimension, layout, undoWorld);
                SpeakerState.set(layout.first());
                selected = -1;
                // 旋转只改变辐射方向，保留当前路由和传播中的声音。
                SceneAcoustics.audition(token, -1);
                notify.accept("[声源] 音响已朝向你的位置。潜行朝空处按键可撤销。");
                return true;
            }
            if (!sneak) {
                commit(layout.remove(hit), worldOutput());
                notify.accept(layout.first() == null ? "[声源] 已移除，潜行朝空处按键可撤销。"
                        : "[声源] 已移除一台，剩余音响恢复整曲。潜行朝空处按键可撤销。");
                return true;
            }
            if (layout.paired() && selected == hit) {
                commit(new SpeakerLayout(layout.second(), layout.first()), true);
                notify.accept("[声源] 已交换左右声道。潜行朝空处按键可撤销。");
                return true;
            }
            selected = hit;
            boolean preview = layout.paired() && worldOutput() && AcousticsSettings.isEnabled()
                    && status(hit) == SpeakerState.Status.ACTIVE;
            if (preview) {
                SceneAcoustics.audition(token, hit);
            }
            notify.accept(layout.paired() ? "[声源] 已选中" + (hit == 0 ? "左箱" : "右箱")
                    + (preview ? "，单箱试听 2 秒" : "")
                    + "。松开潜行，点本箱朝向你，点别处挪位。潜行再选交换左右。"
                    : "[声源] 已选中。松开潜行再点本箱，使它朝向你。潜行点别处放右箱。");
            return false;
        }
        // 标记是虚拟的，瞄准它时原版准星可能落在天空。
        if (anchor == null) return emptyAction(sneak, notify);
        anchor = anchor.facing(x - anchor.x(), y - anchor.y(), z - anchor.z());
        if (layout.first() == null) {
            commit(new SpeakerLayout(anchor, null), true);
            notify.accept("[声源] 音响已朝向你。潜行点本箱调整朝向，点另一处组成双箱。");
        } else if (sneak && !layout.paired()) {
            if (!separated(layout.first(), anchor, notify)) return false;
            commit(new SpeakerLayout(layout.first(), anchor), true);
            notify.accept("[声源] 已配对，蓝色左箱、红色右箱。潜行选中试听，潜行朝空处撤销。");
        } else if (layout.paired() && (selected < 0 || sneak)) {
            notify.accept("[声源] 潜行瞄准要移动的音响按键，再瞄准新位置按键。");
            return false;
        } else {
            int move = layout.paired() ? selected : 0;
            if (layout.paired() && !separated(layout.at(1 - move), anchor, notify)) return false;
            commit(layout.replace(move, layout.at(move).movedTo(anchor)), true);
            notify.accept("[声源] 音响已挪位。潜行朝空处按键可撤销。");
        }
        if (!AcousticsSettings.isEnabled()) notify.accept("[声源] 开启场景声学后可听到定位效果。");
        return true;
    }

    private static boolean separated(SpeakerState a, SpeakerState b, Consumer<String> notify) {
        if (a.distanceTo(b.x(), b.y(), b.z()) >= .8) return true;
        notify.accept("[声源] 两台音响太近，请再分开一些。");
        return false;
    }

    private void commit(SpeakerLayout next, boolean world) {
        undo = layout;
        undoWorld = worldOutput();
        store.replace(key, dimension, next, world);
        refresh();
    }
}
