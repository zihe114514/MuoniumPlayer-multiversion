package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.function.Consumer;

/** 只在客户端线程更新。采样使用独立身份令牌，不把存档、玩家或世界交给后台。 */
public final class SpeakerSession {
    private final SpeakerStore store;
    private final ConcertStage concert = new ConcertStage();
    private Object level;
    private String key;
    private String dimension;
    private SpeakerState.Status status, rightStatus;
    private volatile SpeakerLayout layout = SpeakerLayout.EMPTY;
    private SpeakerLayout undo;
    private boolean undoWorld;
    private int selected = -1;
    // 路由身份只在换源时改变。校准切换只发布成对的参数，不清空传播历史。
    static final class Route {
        volatile SpeakerSeat.Correction trim;
        volatile ConcertStage.Playback stage;
        Route(SpeakerLayout layout) { trim = layout.correction(); }
    }
    private Route token = new Route(layout);
    private SpeakerPlacement placement;
    private SpeakerLayout preview = SpeakerLayout.EMPTY;
    private double eyeX, eyeY, eyeZ;
    private boolean eyeReady;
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
        eyeReady = false;
        status = null;
        undo = null;
        refresh();
    }

    private void refresh() {
        clearStage();
        cancelPreview();
        selected = -1;
        status = rightStatus = null;
        layout = key == null ? SpeakerLayout.EMPTY : store.layout(key, dimension);
        // 空布局也要区分世界，避免上一维度的工作台点击落到新世界。
        if (key != null && layout == SpeakerLayout.EMPTY) layout = new SpeakerLayout(null, null);
        SpeakerState.set(layout.first());
        token = new Route(layout);
    }

    public Object token() {
        return token;
    }

    public ConcertStage concert() { return concert; }

    public void clearStage() {
        token.stage = null;
        concert.clear();
    }

    static ConcertStage.Playback playback(Object key) {
        return key instanceof Route route ? route.stage : null;
    }

    public String armStage(SpeakerLayout expected, int slot) {
        if (layout != expected || !concert.loaded() || concert.controls().mode() != ConcertStage.Mode.FOUR)
            return "请先启用多箱舞台";
        if (hidden()) return "请先关闭隐藏音响标记";
        cancelPreview();
        selected = -1;
        concert.arm(concert.armed() == slot ? -1 : slot);
        return concert.armed() < 0 ? "已取消摆位" : "回到世界，瞄准方块按音响键放置" + concert.rack().label(slot) + "，朝空处按键取消";
    }

    public String alignStage(SpeakerLayout expected) {
        if (layout != expected || !eyeReady || !concert.loaded()) return "请回到世界选择听音位";
        StageRack next = concert.rack().align(layout, eyeX, eyeY, eyeZ);
        if (next == null) return "请离各箱至少 0.7 格，最远和最近箱的距离差不能超过 34.3 格";
        concert.publish(next);
        return "已按当前位置对齐舞台各箱的直达声";
    }

    public String faceStage(SpeakerLayout expected, int slot) {
        if (layout != expected || !eyeReady || !concert.loaded()) return "请回到世界再调整朝向";
        SpeakerState box = concert.rack().box(layout, slot);
        if (box == null || slot == StageRack.SUB && !concert.rack().six()) return "请先放置有方向的音响";
        if (box.distanceTo(eyeX, eyeY, eyeZ) < .4) return "请稍微离开音响";
        SpeakerState next = box.facing(eyeX - box.x(), eyeY - box.y(), eyeZ - box.z());
        if (slot < 2) {
            updateMain(slot, next, true);
            SpeakerStore.save(store);
        } else concert.publish(concert.rack().position(slot, next));
        return concert.rack().label(slot) + "已朝向当前位置";
    }

    private void updateMain(int slot, SpeakerState next, boolean rotation) {
        undo = layout;
        undoWorld = worldOutput();
        layout = layout.replace(slot, next).withSeat(rotation ? layout.seat() : null);
        store.replace(key, dimension, layout, undoWorld);
        SpeakerState.set(layout.first());
        token.trim = layout.correction();
        SceneAcoustics.audition(token, -1);
        selected = -1;
    }

    private boolean placeStage(SpeakerState anchor, Consumer<String> notify) {
        int slot = concert.armed();
        StageRack rack = concert.rack();
        if (anchor == null || rack == null || hidden()) {
            concert.arm(-1);
            notify.accept("[舞台] 已取消摆位。");
            return false;
        }
        for (int i = 0; i < 6; i++) {
            SpeakerState other = rack.box(layout, i);
            if (i != slot && other != null && !separated(other, anchor, notify)) return false;
        }
        SpeakerState old = rack.box(layout, slot);
        SpeakerState next = old == null ? anchor : old.movedTo(anchor);
        if ((slot != StageRack.SUB || rack.six()) && old == null) {
            next = next.facing(eyeX - next.x(), eyeY - next.y(), eyeZ - next.z());
        }
        if (slot < 2) updateMain(slot, next, false);
        else rack = rack.position(slot, next);
        concert.publish(rack.clearDelays());
        concert.arm(-1);
        notify.accept("[舞台] " + concert.rack().label(slot) + "已就位。位置已变，请重做延时校准。");
        return slot < 2;
    }

    static SpeakerSeat.Correction correction(Object key) {
        return key instanceof Route route ? route.trim : SpeakerSeat.PHYSICAL;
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
        token.stage = null;
        status = null;
        token = new Route(layout);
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
            if (!layout.paired() || wasAudible != audible) {
                token.stage = null;
                token = new Route(layout);
            }
            if (enabled) {
                if (left != status) announce(0, left, notify);
                if (right != null && right != rightStatus) announce(1, right, notify);
            }
            status = left;
            rightStatus = right;
        }
        token.stage = concert.tick(layout, active && layout.paired());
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

    public void updateEye(double x, double y, double z) {
        eyeX = x;
        eyeY = y;
        eyeZ = z;
        eyeReady = true;
    }

    public boolean hidden() {
        return ready() && store.hidden(key);
    }

    public enum Action { OUTPUT, HIDE, CALIBRATE, COMPARE, RESET }

    /** 工作台在客户端调用。用绘制按钮时的布局身份拦截切维度或挪位后的旧点击。 */
    public void control(SpeakerLayout expected, Action action, Consumer<String> notify) {
        if (change(expected, action, notify)) SpeakerStore.save(store);
    }

    boolean change(SpeakerLayout expected, Action action, Consumer<String> notify) {
        if (!ready() || expected != layout || !hasLayout()) return false;
        switch (action) {
            case OUTPUT -> {
                return toggleOutput(notify);
            }
            case HIDE -> {
                store.toggleHidden(key);
                selected = -1;
                notify.accept(hidden() ? "已隐藏本世界的音响标记，声音继续播放" : "已显示音响和正面箭头");
            }
            case CALIBRATE, COMPARE, RESET -> {
                if (!layout.paired()) return false;
                SpeakerSeat seat = layout.seat();
                if (action == Action.CALIBRATE) {
                    if (!eyeReady || status != SpeakerState.Status.ACTIVE || rightStatus != SpeakerState.Status.ACTIVE) {
                        notify.accept("请等两台音响都在范围内并已加载后再校准");
                        return false;
                    }
                    seat = SpeakerSeat.at(layout, eyeX, eyeY, eyeZ, true);
                    if (seat == null) {
                        notify.accept("请离箱体至少 0.7 格，并向两箱中间靠近后再校准");
                        return false;
                    }
                } else if (seat == null) return false;
                else if (action == Action.RESET) seat = null;
                else seat = new SpeakerSeat(seat.x(), seat.y(), seat.z(), !seat.enabled());
                layout = layout.withSeat(seat);
                store.replace(key, dimension, layout, worldOutput());
                SceneAcoustics.audition(token, -1);
                token.trim = layout.correction();
                notify.accept(seat == null ? "已清除听音位，恢复物理模式"
                        : seat.enabled() ? "已按固定听音位校准" : "已切回物理模式，听音位已保留");
            }
        }
        return true;
    }

    public SpeakerPlacement.Preset preset() {
        return placement == null ? null : placement.preset;
    }

    public void preview(SpeakerLayout expected, SpeakerPlacement.Preset preset) {
        if (!ready() || expected != layout) return;
        concert.arm(-1);
        cancelPreview();
        if (preset != null) {
            placement = new SpeakerPlacement(preset, layout);
            selected = -1;
            SceneAcoustics.audition(token, -1);
        }
    }

    private void cancelPreview() {
        placement = null;
        preview = SpeakerLayout.EMPTY;
    }

    public void clearAim() { preview = SpeakerLayout.EMPTY; }

    public void aim(double x, double y, double z, double nx, double nz) {
        preview = placement == null || !eyeReady ? SpeakerLayout.EMPTY
                : placement.project(dimension, x, y, z, nx, nz, eyeX, eyeY, eyeZ);
    }

    public boolean placePreview(Consumer<String> notify) {
        if (placement == null) return false;
        if (!preview.paired()) {
            notify.accept("[声源] 请退后一点，瞄准两箱之间的墙面或地面。");
            return false;
        }
        String name = placement.preset.title;
        commit(preview, true);
        notify.accept("[声源] 已布置" + name + "双箱。" + (hidden() ? "标记仍隐藏。" : "蓝左红右。")
                + "潜行朝空处按键可撤销。");
        if (!AcousticsSettings.isEnabled()) notify.accept("[声源] 开启场景声学后可听到定位效果。");
        return true;
    }

    public SpeakerMarkers markers() {
        SpeakerLayout visible = hidden() ? SpeakerLayout.EMPTY : layout;
        if (visible.first() == null && !preview.paired()) return null;
        StageRack rack = visible.paired() && concert.controls().mode() == ConcertStage.Mode.FOUR
                ? concert.rack() : null;
        return new SpeakerMarkers(visible, preview, color(0), color(1), selected, rack);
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
        if (concert.armed() >= 0) return placeStage(null, notify);
        if (placement != null) {
            cancelPreview();
            notify.accept("[声源] 已取消双箱预览。");
            return false;
        }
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
        if (concert.armed() >= 0) return placeStage(anchor, notify);
        if (hidden() && layout.first() != null) {
            if (anchor == null) return emptyAction(sneak, notify);
            notify.accept("[声源] 请先在场景声学里显示音响，再调整位置。");
            return false;
        }
        int hit = layout.pick(x, y, z, hitX, hitY, hitZ);
        if (hit >= 0) {
            if (!sneak && selected == hit) {
                SpeakerState box = layout.at(hit);
                if (box.distanceTo(x, y, z) < .4) {
                    notify.accept("[声源] 离音响稍远一点再调整朝向。");
                    return false;
                }
                // 旋转只改变辐射方向，保留当前路由和传播中的声音。
                updateMain(hit, box.facing(x - box.x(), y - box.y(), z - box.z()), true);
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
                commit(new SpeakerLayout(layout.second(), layout.first(), layout.seat()), true);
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
            if (concert.loaded()) {
                concert.arm(move);
                return placeStage(anchor, notify);
            }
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
