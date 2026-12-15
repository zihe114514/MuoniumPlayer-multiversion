package com.muoniumplayer.core.viper;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 工作台的用户向分类和配置单位；不改变 ViPER 的参数域或处理顺序。 */
public final class ViperWorkbenchCatalog {

    public enum Category {
        COMMON("常用", "从卷积、均衡器和耳机效果开始"), ENABLED("已开启", "当前预设打开的效果，可逐个关闭对比"),
        TONE("音色", "均衡与清晰度"), BASS("低频", "低音、谐波与模拟染色"),
        SPACE("空间", "环绕、卷积与混响"), DYNAMICS("动态", "增益、响度与压缩"),
        DEVICE("设备校正", "耳机与扬声器补偿");
        public final String title;
        public final String description;
        Category(String title, String description) { this.title = title; this.description = description; }
    }

    /** 两个快捷视图只改变展示顺序，各效果仍归属一个原始类别。 */
    public static final List<String> COMMON_GROUPS = List.of(
            "convolver", "equalizer", "bass", "clarity", "headphoneSurround", "cure");

    private static final Map<String, Category> CATEGORIES = Map.ofEntries(
            Map.entry("equalizer", Category.TONE), Map.entry("dynamicEq", Category.TONE),
            Map.entry("spectrumExtension", Category.TONE), Map.entry("clarity", Category.TONE),
            Map.entry("bass", Category.BASS), Map.entry("bassMono", Category.BASS),
            Map.entry("psychoacousticBass", Category.BASS), Map.entry("dynamicSystem", Category.BASS),
            Map.entry("tubeSimulator", Category.BASS), Map.entry("analogX", Category.BASS),
            Map.entry("convolver", Category.SPACE), Map.entry("fieldSurround", Category.SPACE),
            Map.entry("diffSurround", Category.SPACE), Map.entry("stereoImager", Category.SPACE),
            Map.entry("headphoneSurround", Category.SPACE), Map.entry("reverb", Category.SPACE),
            Map.entry("jdspReverb", Category.SPACE), Map.entry("cure", Category.SPACE),
            Map.entry("masterLimiter", Category.DYNAMICS), Map.entry("playbackGainControl", Category.DYNAMICS),
            Map.entry("lufs", Category.DYNAMICS), Map.entry("fetCompressor", Category.DYNAMICS),
            Map.entry("multibandCompressor", Category.DYNAMICS), Map.entry("ddc", Category.DEVICE),
            Map.entry("speakerCorrection", Category.DEVICE));
    private static final Map<String, String> DESCRIPTIONS = Map.ofEntries(
            Map.entry("equalizer", "想突出人声、增加低音或减轻刺耳感，先试内置音色，再微调频段。"),
            Map.entry("dynamicEq", "只在某个频段变响时调整它，适合压住偶尔突出的齿音或鼓声。"),
            Map.entry("spectrumExtension", "给偏暗的录音增加高频亮度。镲片已经很亮时可少加。"),
            Map.entry("clarity", "让人声咬字、吉他拨弦更清楚。齿音变尖时调低强度。"),
            Map.entry("bass", "增强底鼓和贝斯的分量。低音盖住人声时调低增益。"),
            Map.entry("bassMono", "把增强的低音集中在中间，适合左右低频不均的录音。"),
            Map.entry("psychoacousticBass", "用谐波补足小音箱听不到的低音，让贝斯旋律更容易听清。"),
            Map.entry("dynamicSystem", "分别调整低频和高频的响应，让鼓点更突出。"),
            Map.entry("tubeSimulator", "模拟电子管的音色，适合给偏冷的人声加一点暖意。"),
            Map.entry("analogX", "用三档谐波染色改变音色，适合对比吉他与人声的质感。"),
            Map.entry("convolver", "选择一个卷积文件，让音乐带上录音室、音乐厅或特定设备的音色。"),
            Map.entry("fieldSurround", "把乐器向两侧展开，声音位置不随游戏场景变化。"),
            Map.entry("diffSurround", "让左右声道稍微错开，增加宽度。人声发虚时减小延迟。"),
            Map.entry("stereoImager", "分别调节高中低频的宽度，例如把低音收拢、让弦乐展开。"),
            Map.entry("headphoneSurround", "戴耳机时把声音向头外展开。使用内置效果，无需另选文件。"),
            Map.entry("reverb", "给原声加上房间余音。湿声控制回响，干声控制原声。"),
            Map.entry("jdspReverb", "从 19 种固定空间中选择一种，或切到自定义调整余音。"),
            Map.entry("cure", "让左右耳各听到一点对侧声音，缓解老录音里乐器只在一边的听感。"),
            Map.entry("masterLimiter", "链尾输出电平、声道平衡与限幅；不是 EQ 前级增益"),
            Map.entry("playbackGainControl", "自动调节一首歌里强弱段落的音量差，避免安静处太轻。"),
            Map.entry("lufs", "按目标响度调整音乐。只想平衡不同歌曲时，可直接用「响度均衡」。"),
            Map.entry("fetCompressor", "压住突然突出的鼓点或人声。压得太多会削弱强弱对比。"),
            Map.entry("multibandCompressor", "分别控制不同频段的强弱变化，例如只压低音，保留人声起伏。"),
            Map.entry("ddc", "用匹配耳机型号的 .vdc 文件校正音色。没有对应文件时保持关闭。"),
            Map.entry("speakerCorrection", "给外放扬声器做固定频段补偿，戴耳机时通常用不到。"));
    private static final Set<String> PERCENT = Set.of("masterLimiter.channelPan", "convolver.crossChannel", "convolver.wet",
            "diffSurround.wetDryMix", "stereoImager.lowWidth", "stereoImager.midWidth", "stereoImager.highWidth",
            "reverb.roomSize", "reverb.width", "reverb.damp", "reverb.wet", "reverb.dry", "jdspReverb.ertolate",
            "jdspReverb.width", "jdspReverb.wander", "jdspReverb.bassb", "dynamicSystem.sideGainLow",
            "dynamicSystem.sideGainHigh", "psychoacousticBass.intensity", "psychoacousticBass.originalLevel");
    private static final Set<String> FREQUENCY = Set.of("dynamicEq.freqs", "diffSurround.lpCutoff",
            "stereoImager.lowCrossover", "stereoImager.highCrossover", "psychoacousticBass.cutoff",
            "bass.frequency", "bassMono.frequency", "jdspReverb.inputlpf", "jdspReverb.basslpf",
            "jdspReverb.damplpf", "jdspReverb.outputlpf", "multibandCompressor.crossovers");
    private static final Set<String> ADVANCED = Set.of("presetId", "device", "kneeMulti", "maxAttack",
            "maxRelease", "crest", "adapt", "kneeMultis", "maxAttacks", "maxReleases", "crests", "adapts");
    private static final double LOG_TO_DB = 20 / Math.log(10);

    private ViperWorkbenchCatalog() { }

    public static Category category(String groupKey) {
        Category category = CATEGORIES.get(groupKey);
        if (category == null) throw new IllegalArgumentException("未分类的效果器：" + groupKey);
        return category;
    }

    public static String description(String groupKey) { return DESCRIPTIONS.getOrDefault(groupKey, groupKey); }

    /** 仅在效果开启且预设生效后显示。描述参数状态，不推断实时输入的响度。 */
    public static String settingNotice(ViperPresetEditor draft, int group) {
        return switch (draft.groupKey(group)) {
            case "equalizer" -> draft.hasBandGain(group, "bands") ? null : "各频段均为 0 dB，音色不变";
            case "dynamicEq" -> draft.hasBandGain(group, "gains") ? null : "增益全为零，请先调一个频段";
            case "spectrumExtension" -> draft.getNumber(group, draft.fieldIndex(group, "exciter"), 0) == 0
                    ? "激励量为零，调高才有高频增强" : null;
            case "diffSurround" -> draft.getNumber(group, draft.fieldIndex(group, "wetDryMix"), 1) == 0
                    ? "湿干比为零，听不到延迟" : null;
            case "stereoImager" -> draft.getNumber(group, draft.fieldIndex(group, "lowWidth"), 1) == 1
                    && draft.getNumber(group, draft.fieldIndex(group, "midWidth"), 1) == 1
                    && draft.getNumber(group, draft.fieldIndex(group, "highWidth"), 1) == 1
                    ? "各段均为 100%，宽度不变" : null;
            case "playbackGainControl" -> draft.getNumber(group, draft.fieldIndex(group, "maxGain"), 1) == 1
                    ? "增益上限为 0 dB，不放大弱音" : null;
            default -> null;
        };
    }

    public static String fieldHint(String group, String field) {
        String key = group + "." + field;
        if ("enable".equals(field)) return "只控制此效果器；ViPER 总链开关独立";
        if ("presetId".equals(field)) return "官方数据库引用，仅保留，音频链不消费";
        if ("dynamicSystem.device".equals(key)) return "官方遗留字段，调整不影响声音";
        if ("masterLimiter.outputVolume".equals(key)) return "全链之后的输出补偿；提升频段时可手动降低，不保证前级不失真";
        if ("masterLimiter.threshold".equals(key)) return "双声道限幅器门限，位于输出增益与平衡之后";
        if ("masterLimiter.channelPan".equals(key)) return "左右声道的输出平衡；0% 为居中";
        if ("reverb.dry".equals(key)) return "Freeverb 内部会乘 2；配置 50% 才是 1 倍干声";
        if ("convolver.kernelFile".equals(key)) return "从 viper/kernels 选择 .irs / .wav 文件，也保留导入的现有引用";
        if ("convolver.wet".equals(key)) return "0% 保留卷积前的声音，100% 只听卷积。空间感太重时调低。";
        if ("convolver.crossChannel".equals(key)) return "让两侧混入一部分对侧声音。0% 保持文件原有的左右分离度。";
        if ("bass.frequency".equals(key) || "bassMono.frequency".equals(key)) return "调低偏向深沉的低音，调高会覆盖更多鼓声。低音炮模式使用固定分频。";
        if ("bass.gain".equals(key) || "bassMono.gain".equals(key)) return "Pure Bass+ 从 0.5 开始试听。低音盖过人声时调低。";
        if ("spectrumExtension.exciter".equals(key)) return "控制新增的高频细节。0 时没有增强，齿音突出时调低。";
        if ("fieldSurround.midImage".equals(key)) return "提高会突出中央的人声，也会提高整体音量。声音过响时向 1 调低。";
        if ("diffSurround.delay".equals(key)) return "延迟一侧制造方向感。偏向一边时先调低湿干比。";
        if ("diffSurround.wetDryMix".equals(key)) return "0% 保留原声，100% 让一侧完全延迟。可从 25% 试听。";
        if ("diffSurround.reverse".equals(key)) return "默认延迟右侧，开启后改为延迟左侧。";
        if ("stereoImager".equals(group) && field.endsWith("Width")) return "100% 保持原宽度。调低让乐器靠近中央，调高让两侧更开阔。";
        if ("playbackGainControl.maxGain".equals(key)) return "限制弱音能被放大多少。0 dB 时不会放大弱音。";
        if ("clarity.gain".equals(key)) return "提高后细节更亮，齿音明显时调低。";
        if ("reverb.wet".equals(key)) return "控制余音大小。0% 时听不到混响。";
        if ("reverb.roomSize".equals(key)) return "调大后回声消散得更慢。";
        if ("reverb.damp".equals(key)) return "调大后高频余音消散得更快，回响更柔和。";
        if ("ddc.device".equals(key)) return "从 viper/ddc 选择 .vdc 系数文件";
        if (compressor(group)) {
            if (field.contains("Auto")) return "自动模式开启后，对应手动控制量由算法接管";
            if (field.startsWith("ratio")) return "0% 不压缩，100% 对应 2:1，200% 对应 3:1。百分比不能解释为音量变化。";
            if (field.startsWith("threshold")) return "门限越低，越多声音会被压低。";
            if (field.startsWith("gain")) return "关闭自动增益后，用它补回压缩损失的音量。";
            if (field.startsWith("kneeMulti")) return "自动拐点开启时，调高让门限附近的变化更柔和。";
            if (field.startsWith("knee")) return "关闭自动拐点后，调大可让压缩逐渐介入。";
            if (field.startsWith("attack")) return "关闭自动起音后，调短可压住鼓点，调长保留冲击力。";
            if (field.startsWith("release")) return "关闭自动释放后，调长让音量恢复得更平缓。";
            if (field.startsWith("maxAttack")) return "自动起音的最长时间，调短可更快压住突发强音。";
            if (field.startsWith("maxRelease")) return "自动释放的最长时间，过短容易听到音量起伏。";
        }
        if ("dynamicEq.qs".equals(key)) return "Peak 使用 Q；Shelf 使用坡度，编辑时限制为 0.5–1 以保持系数有限";
        if ("dynamicEq.thresholds".equals(key)) return "输入 RMS 超过门限后逐渐达到设定增益";
        if ("dynamicEq.attacks".equals(key)) return "调短会更快响应鼓点等短促声音。";
        if ("dynamicEq.releases".equals(key)) return "调长会让该频段更缓慢地恢复原音。";
        if ("jdspReverb.custom".equals(key)) return "开启后使用自定义参数；关闭时使用房间预设";
        if ("jdspReverb.preset".equals(key)) return "19 个房间/板式混响预设；自定义模式下不使用";
        if ("jdspReverb.spin".equals(key)) return "混响调制的 LFO 频率";
        if (FREQUENCY.contains(key)) return "频率控制；选择适合当前采样率的值";
        if (PERCENT.contains(key)) return "配置比例；不是监听到的能量百分比";
        return "写入当前预设，松手或确认数值后保存并应用";
    }

    public static String unit(String group, String field) {
        String key = group + "." + field;
        if (FREQUENCY.contains(key) || "jdspReverb.spin".equals(key)) return "Hz";
        if ("masterLimiter.outputVolume".equals(key)) return "dB";
        if ("masterLimiter.threshold".equals(key) || "playbackGainControl.outputThreshold".equals(key)) return "dBFS";
        if ("playbackGainControl.maxGain".equals(key)) return "dB";
        if (compressor(group) && dbField(field)) return "dB 配置";
        if (compressor(group) && timeField(field)) return "ms 配置";
        if (compressor(group) && field.startsWith("ratio")) return "% 控制量";
        if ("dynamicEq".equals(group) && ("gains".equals(field) || "thresholds".equals(field))) return "dB";
        if ("dynamicEq".equals(group) && ("attacks".equals(field) || "releases".equals(field))) return "ms";
        if ("jdspReverb.delay".equals(key)) return "ms";
        if ("jdspReverb.rt60".equals(key)) return "s";
        if ("jdspReverb".equals(group) && Set.of("wet", "dry", "erefwet").contains(field)) return "dB";
        if ("lufs.target".equals(key)) return "LUFS";
        if ("lufs.maxGain".equals(key)) return "dB";
        if ("diffSurround.delay".equals(key)) return "ms";
        if (PERCENT.contains(key)) return "%";
        return "";
    }

    public static double toDisplay(String group, String field, double value) {
        finite(value);
        String key = group + "." + field;
        if (logGain(key)) {
            if (value <= 0) throw new IllegalArgumentException("电平倍率必须大于零");
            return Math.log10(value) * 20;
        }
        if (compressor(group) && dbField(field)) return value * LOG_TO_DB;
        if (compressor(group) && timeField(field) || "jdspReverb.delay".equals(key)) return value * 1000;
        if (compressor(group) && field.startsWith("ratio")) return value * -100;
        if (PERCENT.contains(key)) return value * 100;
        return value;
    }

    public static double fromDisplay(String group, String field, double value) {
        finite(value);
        String key = group + "." + field;
        double stored;
        if (logGain(key)) stored = Math.pow(10, value / 20);
        else if (compressor(group) && dbField(field)) stored = value / LOG_TO_DB;
        else if (compressor(group) && timeField(field) || "jdspReverb.delay".equals(key)) stored = value / 1000;
        else if (compressor(group) && field.startsWith("ratio")) stored = value / -100;
        else if (PERCENT.contains(key)) stored = value / 100;
        else stored = value;
        finite(stored);
        return stored;
    }

    public static boolean logarithmic(String group, String field) {
        return FREQUENCY.contains(group + "." + field) && !"lpCutoff".equals(field);
    }

    public static boolean advanced(String group, String field) {
        if ("ddc".equals(group) && "device".equals(field)) return false;
        if (ADVANCED.contains(field)) return true;
        return "jdspReverb".equals(group) && !Set.of("enable", "preset", "custom", "rt60", "wet", "dry").contains(field);
    }

    private static boolean compressor(String group) { return "fetCompressor".equals(group) || "multibandCompressor".equals(group); }
    private static boolean dbField(String field) { return Set.of("threshold", "thresholds", "gain", "gains", "knee", "knees").contains(field); }
    private static boolean timeField(String field) { return Set.of("attack", "attacks", "maxAttack", "maxAttacks", "release", "releases", "maxRelease", "maxReleases", "crest", "crests").contains(field); }
    private static boolean logGain(String key) { return Set.of("masterLimiter.outputVolume", "masterLimiter.threshold", "playbackGainControl.outputThreshold", "playbackGainControl.maxGain").contains(key); }
    private static void finite(double value) { if (!Double.isFinite(value)) throw new IllegalArgumentException("参数必须是有限数值"); }
}
