package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.function.Consumer;

/** 只在客户端线程更新。采样使用独立身份令牌，不把存档、玩家或世界交给后台。 */
public final class SpeakerSession {
    private final SpeakerStore store;
    private Object level;
    private String key;
    private String dimension;
    private SpeakerState.Status status;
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
        refresh();
    }

    private void refresh() {
        SpeakerState.set(key == null ? null : store.find(key, dimension));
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

    public SpeakerState.Status status() {
        return status == null ? SpeakerState.Status.ACTIVE : status;
    }

    public void update(SpeakerState.Status next, Consumer<String> notify) {
        boolean active = worldOutput() && AcousticsSettings.isEnabled();
        if (active != enabled) {
            enabled = active;
            status = null;
        }
        if (next != status) {
            token = new Object();
            if (enabled && (status != null || next != SpeakerState.Status.ACTIVE)) {
                notify.accept(switch (next) {
                    case ACTIVE -> "§a[声源] 已恢复音响播放。";
                    case OUT_OF_RANGE -> "§e[声源] 超出音响范围，走近自动恢复。朝空处按音响键切回随身。";
                    case DIMENSION_MISMATCH -> "§e[声源] 音响在其他维度。朝空处按音响键切回随身。";
                    case CHUNK_UNLOADED -> "§e[声源] 音响区块未加载，加载后自动恢复。朝空处按音响键切回随身。";
                });
            }
            status = next;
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

    public SpeakerState unclaimed() {
        return key == null || SpeakerState.active() ? null : store.legacy(dimension);
    }

    public void replace(SpeakerState next) {
        if (key == null) throw new IllegalStateException("尚未识别音响所属世界");
        store.replace(key, SpeakerState.get(), next);
        status = null;
        refresh();
    }

    public void describePlacement(Consumer<String> notify) {
        if (!AcousticsSettings.isEnabled()) {
            notify.accept("§e[声源] 音响已放置。在音效工作台开启场景声学后可听到定位效果。");
            return;
        }
        SpeakerState s = SpeakerState.get();
        notify.accept(String.format("§a[声源] 已放置在 (%.1f, %.1f, %.1f)。瞄准音响移除，瞄准方块挪位，朝空处切换随身。",
                s.x(), s.y(), s.z()));
    }
}
