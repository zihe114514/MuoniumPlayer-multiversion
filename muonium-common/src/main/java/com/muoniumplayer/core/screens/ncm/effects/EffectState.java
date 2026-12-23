package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.viper.ViperPresetEditor;
import com.muoniumplayer.core.viper.ViperRuntime;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog;

/** 效果卡和详情共享同一判断顺序，包括资源缺失、旁路和混响静音。 */
record EffectState(String label, int color) {
    static String resourceField(String key) {
        return switch (key) {
            case "convolver" -> "kernelFile";
            case "ddc" -> "device";
            default -> null;
        };
    }

    static EffectState describe(ViperPresetEditor draft, int group, boolean on, boolean enabled,
                                boolean selected, EffectsEdits edits, EffectsPalette palette) {
        String key = draft.groupKey(group);
        String field = resourceField(key);
        boolean kernel = "convolver".equals(key);
        String file = field == null ? "" : draft.getString(group, draft.fieldIndex(group, field), "").trim();
        if (field != null && file.isEmpty()) {
            return new EffectState(kernel ? "需选择卷积文件" : "需选择耳机校正文件", on ? palette.warning() : palette.muted());
        }
        if (!on) return new EffectState(file.isEmpty() ? "已关闭" : "已关闭 · " + file, palette.muted());
        if (!enabled) return new EffectState("ViPER 总开关已关", palette.warning());
        if (edits.error() != null) return new EffectState("保存失败，当前修改未确认", palette.warning());
        if (edits.saving()) return new EffectState("正在保存…", palette.muted());
        if (!selected) return new EffectState("尚未选用预设", palette.muted());
        if (field != null) {
            var resources = ViperRuntime.preparedResources();
            if (!file.equals(kernel ? resources.kernel() : resources.device())) {
                return new EffectState("尚未加载 · " + file, palette.warning());
            }
            boolean loaded = kernel ? resources.kernelLoaded() : resources.deviceLoaded();
            if (loaded && kernel && draft.getNumber(group, draft.fieldIndex(group, "wet"), 1) == 0) {
                return new EffectState("混合比例为 0%，只听到卷积前的声音", palette.warning());
            }
            return loaded ? new EffectState("已加载 · " + file, palette.success()) : new EffectState("文件不可用，已跳过 · " + file, palette.warning());
        }
        if ("reverb".equals(key) && draft.getNumber(group, draft.fieldIndex(group, "wet"), 0) == 0) {
            return new EffectState(silentMix(draft, group) ? "干声、湿声均为零，输出静音" : "湿声为零，只有原声", palette.warning());
        }
        if ("masterLimiter".equals(key)) return new EffectState("固定输出段", palette.muted());
        String notice = ViperWorkbenchCatalog.settingNotice(draft, group);
        if (notice != null) return new EffectState(notice, palette.warning());
        return new EffectState("已开启", palette.success());
    }

    static boolean silentMix(ViperPresetEditor draft, int group) {
        return draft.getNumber(group, draft.fieldIndex(group, "wet"), 0) == 0
                && draft.getNumber(group, draft.fieldIndex(group, "dry"), 0) == 0;
    }
}
