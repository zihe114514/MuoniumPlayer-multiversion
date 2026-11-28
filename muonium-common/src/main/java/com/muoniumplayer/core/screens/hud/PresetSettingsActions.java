package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.preset.PresetConfigBridge;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

/** Shared HUD-only entry points. The version-local model supplies screen opening and parent navigation. */
public final class PresetSettingsActions {
    /** RESTORE_DEFAULTS 打开内置「默认」模板的套用页（有预览与撤销），不是一键套用。 */
    public enum Mode { MANAGE, SAVE, UNDO, IMPORT, RESTORE_DEFAULTS }

    /** 内置「恢复出厂」模板的稳定 id（见 resources/muonium/presets/builtin/default.mpreset.json）。按 id 找，不按名字。 */
    public static final String DEFAULTS_PRESET_ID = "builtin:default";

    private PresetSettingsActions() { }

    public static void manage() { open(Mode.MANAGE); }
    public static void save() { open(Mode.SAVE); }
    public static void undo() { open(Mode.UNDO); }
    public static void importPreset() { open(Mode.IMPORT); }
    public static void restoreDefaults() { open(Mode.RESTORE_DEFAULTS); }

    /**
     * 一键备份：把当前全部外观与音效设置存成一个带时间的模板，不用命名也不用选分面。
     *
     * <p>走的是预设系统那一条路，存档格式、分享码、导入、撤销全是现成的 ——「备份」就是一份名字叫
     * 「备份 某月某日某时」的「我的模板」，在模板管理页里套用、导出、删除。不另造一套导出格式。</p>
     *
     * <p>分面取「当前版本可用、且不是默认不勾的那类」：位置与画质跟机器有关，不算进备份，
     * 这与预设页「恢复默认」时的默认勾选是同一个口径（{@code Facet.withoutOptIn}）。</p>
     *
     * @return 已保存的模板
     * @throws IllegalStateException 存盘失败时，带原因 —— 调用方要把它显示给用户，不能吞掉
     */
    public static com.muoniumplayer.core.preset.model.StylePreset backupCurrent() {
        try {
            com.muoniumplayer.core.preset.PresetService service = com.muoniumplayer.core.preset.PresetService.get();
            java.util.Set<com.muoniumplayer.core.preset.model.Facet> facets =
                    com.muoniumplayer.core.preset.model.Facet.withoutOptIn(service.engine().availableFacets());
            String name = "备份 " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
                    .format(new java.util.Date());
            return service.saveCurrent(name, facets);
        } catch (java.io.IOException | RuntimeException failure) {
            throw new IllegalStateException("备份没有写成：" + failure, failure);
        }
    }

    public static void open(Mode mode) {
        if (mode == null) return;
        MultiThreadingUtil.runOnMainThread(() -> {
            if (!PresetConfigBridge.tryOpenUi(mode.name().toLowerCase(java.util.Locale.ROOT)))
                HudSettingsModel.openPresetSettings(mode);
        });
    }
}
