package com.muoniumplayer.core.screens.ncm;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance.Count;
import com.muoniumplayer.core.ncm.music.PlaybackPerformance.Metric;
import com.muoniumplayer.core.ncm.music.audio.OpenALAudioDevice;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;
import repackage.com.jsyn.engine.AudioDiagnostics;
import com.muoniumplayer.core.rendering.font.CFontRenderer;

import java.util.List;
import java.util.Locale;
import java.io.File;
import java.io.IOException;
import static com.muoniumplayer.core.screens.ncm.OutputInfo.*;

/**
 * 参考 SPlayer 的 {@code AudioInfoDialog.vue} 样式的「输出信息」对话框。
 */
public final class OutputInfoOverlay extends SPlayerDialog {

    private static final double DESIGN_WIDTH = 460;
    private static final double TITLE_TOP = SPlayerStyle.px(16);
    private static final double TITLE_LINE = SPlayerStyle.px(28);
    private static final double TITLE_BOTTOM = SPlayerStyle.px(12);
    private static final double GAP = SPlayerStyle.px(16);
    private static final double CARD_GAP = SPlayerStyle.px(8);
    private static final double CARD_PAD_X = SPlayerStyle.px(12);
    private static final double CARD_PAD_Y = SPlayerStyle.px(8);
    private static final double CARD_LABEL = SPlayerStyle.px(16);
    private static final double CARD_VALUE = SPlayerStyle.px(20);
    private static final double SECTION_TITLE = SPlayerStyle.px(20);
    private static final double SECTION_TITLE_GAP = SPlayerStyle.px(8);
    private static final double FIELD_LINE = SPlayerStyle.px(20);
    private static final double FIELD_GAP_Y = SPlayerStyle.px(8);
    private static final double FIELD_GAP_X = SPlayerStyle.px(16);
    private static final double FOOTER_TOP = SPlayerStyle.px(12);
    private static final double FOOTER_BOTTOM = SPlayerStyle.px(16);
    private static final double BUTTON_HEIGHT = SPlayerStyle.px(36);
    private static final double BUTTON_RADIUS = SPlayerStyle.px(6);

    private final Tween reloadHover = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);
    private final Tween closeHover = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);

    private double mouseInX, mouseInY;
    private double reloadLeft, reloadTop, reloadWidth;
    private double closeLeft, closeTop, closeWidth;
    private double debugLeft, debugWidth;
    private double statsLeft, statsWidth;
    private boolean showStats;
    private List<Section> readings;
    private long nextRefresh;
    private AudioPlayer measured;
    private File file;
    private static final class Source {
        volatile int rate;
    }
    private Source source;

    private static Field timing(String label, Metric metric) {
        var s = metric.summary();
        return new Field(label, s.count() == 0 ? "—" :
                String.format(Locale.ROOT, "%.1f / %.1f", s.medianMs(), s.p95Ms()));
    }

    private List<Section> playbackStats() {
        long now = System.nanoTime();
        if (readings != null && now < nextRefresh) return readings;
        nextRefresh = now + 500_000_000L;
        readings = List.of(new Section("近期中位数 / P95 · 毫秒 · 每项最多 128 次", List.of(
                timing("起播到首帧", Metric.START), timing("手动切歌", Metric.SWITCH),
                timing("自然换曲间隔", Metric.GAP), timing(hasGameUi() ? "HUD 帧间隔" : "界面帧间隔", Metric.FRAME),
                timing("普通预备", Metric.PREPARE), timing("自动混音", Metric.ARM),
                timing("缓存准备", Metric.CACHE), timing("取址", Metric.URL),
                timing("整曲下载", Metric.DOWNLOAD), timing("文件解码", Metric.DECODE),
                timing("流式就绪", Metric.STREAM), timing("封面上传", Metric.COVER),
                timing("歌词交付", Metric.LYRICS), new Field("堆峰值", PlaybackPerformance.peakHeapMiB() + " MiB"))),
                new Section("启动与界面 · 中位数 / P95 · 毫秒", List.of(
                timing("本地服务", Metric.SERVICES), timing("播放记忆", Metric.RESTORE),
                timing("冷开首帧", Metric.OPEN), timing("重开首帧", Metric.REOPEN),
                timing("交互就绪", Metric.INTERACTIVE), timing("首页首批", Metric.HOME),
                timing("换页完成", Metric.PAGE), timing("纹理上传批次", Metric.UPLOAD))),
                new Section("搜索与曲库 · 中位数 / P95 · 毫秒", List.of(
                timing("搜索返回", Metric.SEARCH), timing("列表布局", Metric.LIST_LAYOUT),
                timing("歌单首批", Metric.PLAYLIST_FIRST), timing("完整歌单", Metric.PLAYLIST_FULL),
                timing("本地编辑提交", Metric.LIBRARY_EDIT), timing("本地写入", Metric.LIBRARY_SAVE),
                new Field("分页搜索命中 / 查询", Count.SEARCH_HIT.total() + " / " + Count.SEARCH_PROBE.total()),
                new Field("在线歌单命中 / 查询", Count.LIST_HIT.total() + " / " + Count.LIST_PROBE.total()),
                new Field("请求合并 · 搜索 / 歌单", Count.SEARCH_JOIN.total() + " / " + Count.LIST_JOIN.total()))),
                new Section("收藏与歌单 · 中位数 / P95 · 毫秒", List.of(
                timing("收藏索引", Metric.FAVORITE_LOAD), timing("红心操作", Metric.FAVORITE_WRITE),
                timing("歌单操作", Metric.PLAYLIST_WRITE),
                timing("批量排队", Metric.QUEUE_BATCH), timing("待播列表更新", Metric.QUEUE_PANEL),
                timing("队列补齐", Metric.QUEUE_MERGE), timing("私人 FM", Metric.FM_LOAD),
                new Field("批量排队 / 首数", Count.QUEUE_BATCHES.total() + " / " + Count.QUEUE_INSERTED.total()),
                new Field("补齐 / 已跳过", Count.QUEUE_MERGED.total() + " / " + Count.QUEUE_SKIPPED.total()),
                new Field("预加载复用 / 推荐过期", Count.QUEUE_REUSED.total() + " / " + Count.FM_STALE.total()),
                new Field("索引完成 / 待重试", Count.FAVORITE_LOADED.total() + " / " + Count.FAVORITE_RETRY.total()),
                new Field("收藏成功 / 失败", Count.FAVORITE_OK.total() + " / " + Count.FAVORITE_FAILED.total()),
                new Field("歌单成功 / 失败", Count.PLAYLIST_OK.total() + " / " + Count.PLAYLIST_FAILED.total()),
                new Field("重复点击 / 过期回调", Count.FAVORITE_JOINED.total() + " / " + Count.LIBRARY_STALE.total()))),
                new Section("播放记忆 · 中位数 / P95 · 毫秒", List.of(
                timing("捕获进度", Metric.RESUME_CAPTURE), timing("后台存档", Metric.RESUME_WRITE),
                timing("完整队列恢复", Metric.RESTORE_QUEUE), timing("收听历史保存", Metric.HISTORY_SAVE),
                new Field("进度 / 完整队列写入", Count.RESUME_WRITES.total() + " / " + Count.QUEUE_WRITES.total()),
                new Field("跳过 / 写入失败", Count.RESUME_SKIPPED.total() + " / " + Count.RESUME_FAILURES.total()),
                new Field("存档累计写入", Count.RESUME_BYTES.total() / 1024L + " KiB"))),
                new Section("换源与恢复 · 中位数 / P95 · 毫秒", List.of(
                timing("换源全程", Metric.SWITCH_LOOKUP), timing("候选验证", Metric.SWITCH_CHECK),
                new Field("匹配成功 / 未匹配", Count.SWITCH_FOUND.total() + " / " + Count.SWITCH_MISSED.total()),
                new Field("请求合并 / 复用", Count.SWITCH_JOINED.total() + " / " + Count.SWITCH_KNOWN.total()),
                new Field("取消 / 超时 / 繁忙", Count.SWITCH_CANCELLED.total() + " / "
                        + Count.SWITCH_TIMEOUT.total() + " / " + Count.SWITCH_BUSY.total()),
                new Field("权限受限 / 恢复就绪", Count.ACCESS_DENIED.total() + " / " + Count.SOURCE_RECOVERED.total()))),
                new Section("本次运行 · 次数", List.of(
                new Field("缓存命中 / 探测", Count.CACHE_HIT.total() + " / " + Count.CACHE_PROBE.total()),
                new Field("预备 / 直连", Count.PREPARED.total() + " / " + Count.DIRECT.total()),
                new Field("复用 / 接管", Count.REUSED.total() + " / " + Count.JOINED.total()),
                new Field("取消 / 失败", Count.CANCELLED.total() + " / " + Count.FAILED.total()),
                new Field("重缓冲 / 重连成功 / 尝试", Count.REBUFFER.total() + " / "
                        + Count.RECOVERED.total() + " / " + Count.RECONNECT.total()),
                new Field("连切合并 / 跳转加速", Count.MERGED.total() + " / " + Count.RANGE_READY.total()))));
        return readings;
    }

    private List<Section> sections() {
        if (showStats) return playbackStats();
        AudioDiagnostics meter = AudioDiagnostics.current();
        if (meter == null) return OutputInfo.sections();
        AudioPlayer player = CloudMusic.player;
        File current = player == null ? null : player.getSourceFile();
        if (source == null || measured != player || file != current) {
            measured = player;
            file = current;
            readings = null;
            Source lookup = source = new Source();
            // Each request has its own result cell. Late completions cannot update a different deck.
            if (player != null) BackgroundWork.submit(() -> {
                try {
                    lookup.rate = player.diagnosticSourceRate();
                } catch (IOException unavailable) {
                    lookup.rate = 0;
                }
            });
        }
        long now = System.nanoTime();
        if (readings != null && now < nextRefresh) return readings;
        nextRefresh = now + 250_000_000L;
        var dsp = meter.snapshot();
        var device = OpenALAudioDevice.diagnostics();
        String peak = dsp.peak() > 0 ? String.format(Locale.ROOT, "%.2f dBFS", 20 * Math.log10(dsp.peak())) : "—";
        var processing = new java.util.ArrayList<Field>();
        processing.add(new Field("峰值", peak));
        processing.add(new Field("超满幅样本", Long.toString(dsp.over())));
        processing.add(new Field("异常样本", Long.toString(dsp.invalid())));
        processing.add(new Field("超时块", Long.toString(dsp.slow())));
        processing.add(new Field("ViPER", ms(dsp.viperMs())));
        if (hasGameUi()) processing.add(new Field("场景声学", ms(dsp.roomMs())));
        processing.add(new Field("总线处理", ms(dsp.totalMs())));
        processing.add(new Field("已测块", Long.toString(dsp.blocks())));
        readings = List.of(new Section("音乐输出 · 当前设备", List.of(
                new Field("源采样率", hz(source.rate)),
                new Field("DSP", hz(dsp.rate())),
                new Field("OpenAL", device == null ? "—" : hz(device.contextRate())),
                new Field("输出格式", device == null ? "—" : device.float32() ? "Float32" : "PCM16"),
                new Field("队列上界", device == null || dsp.rate() == 0 ? "—" :
                        Math.round(device.queueFrames() * 1000.0 / dsp.rate()) + " ms"),
                new Field("耗尽重启", device == null ? "—" : device.drainedRestarts() + " 次"),
                new Field("设备重开", device == null ? "—" : device.reopens() + " 次"),
                new Field("卷积最慢", meter.convolutionPeakMs() == 0 ? "—" : ms(meter.convolutionPeakMs())))),
                new Section("诊断期间 · 总线峰值与近期 P99", List.copyOf(processing)));
        return readings;
    }

    private static String hz(int rate) { return rate > 0 ? rate + " Hz" : "—"; }
    private static String ms(double value) { return String.format(Locale.ROOT, "%.3f ms", value); }

    public OutputInfoOverlay() {
        super(DESIGN_WIDTH);
    }

    @Override
    protected void build() {
        closeIcon(this::requestClose);
    }

    @Override
    protected double measureHeight() {
        List<OutputInfo.Card> cards = !showStats && AudioDiagnostics.current() == null ? OutputInfo.cards() : List.of();
        List<OutputInfo.Section> sections = sections();
        double title = TITLE_TOP + TITLE_LINE + TITLE_BOTTOM;
        double height = title;
        if (!cards.isEmpty()) height += cardHeight() + GAP;
        for (int i = 0; i < sections.size(); i++) {
            if (i > 0) height += GAP;
            height += sectionHeight(sections.get(i));
        }
        if (sections.isEmpty()) height += FIELD_LINE;
        return height + FOOTER_TOP + BUTTON_HEIGHT + FOOTER_BOTTOM;
    }

    private static double cardHeight() {
        return CARD_PAD_Y * 2 + CARD_LABEL + CARD_VALUE;
    }

    private static double sectionHeight(OutputInfo.Section section) {
        int rows = (section.fields().size() + 1) / 2;
        return SECTION_TITLE + SECTION_TITLE_GAP + rows * FIELD_LINE + Math.max(0, rows - 1) * FIELD_GAP_Y;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        this.mouseInX = mouseX - getX();
        this.mouseInY = mouseY - getY();
        super.onRender(mouseX, mouseY);
    }

    @Override
    protected void clickDialog(double mouseX, double mouseY, int mouseButton) {
        double x = mouseX - getX();
        double y = mouseY - getY();
        if (mouseButton == 0 && statsWidth > 0 && x >= statsLeft && x <= statsLeft + statsWidth
                && y >= reloadTop && y <= reloadTop + BUTTON_HEIGHT) {
            showStats = !showStats;
            readings = null;
            return;
        }
        if (mouseButton == 0 && x >= debugLeft && x <= debugLeft + debugWidth
                && y >= reloadTop && y <= reloadTop + BUTTON_HEIGHT) {
            showStats = false;
            AudioDiagnostics.setEnabled(AudioDiagnostics.current() == null);
            readings = null;
            source = null;
            measured = null;
            file = null;
            return;
        }
        if (mouseButton == 0 && x >= reloadLeft && x <= reloadLeft + reloadWidth
                && y >= reloadTop && y <= reloadTop + BUTTON_HEIGHT) {
            CloudMusic.reloadAudioOutputAsync();
            return;
        }
        if (mouseButton == 0 && x >= closeLeft && x <= closeLeft + closeWidth
                && y >= closeTop && y <= closeTop + BUTTON_HEIGHT) {
            requestClose();
            return;
        }
        super.clickDialog(mouseX, mouseY, mouseButton);
    }

    @Override
    protected void renderDialog(long now, float alpha) {
        NcmExpressivePalette palette = NcmExpressivePalette.live();
        double left = dialogX() + INSET;
        double right = dialogX() + dialogWidth() - INSET;
        double width = right - left;

        boolean debug = AudioDiagnostics.current() != null;
        SPlayerStyle.text(SPlayerStyle.textLg(), showStats ? "播放统计 · 首帧按引擎读头计时" : debug ? "音频诊断 · 关闭窗口后继续计量" : "输出信息", left, dialogY() + TITLE_TOP + TITLE_LINE * .5,
                width - SPlayerStyle.px(32), SPlayerStyle.a(palette.text(), 1.0, alpha));

        double y = dialogY() + TITLE_TOP + TITLE_LINE + TITLE_BOTTOM;

        List<OutputInfo.Card> cards = debug || showStats ? List.of() : OutputInfo.cards();
        if (!cards.isEmpty()) {
            drawCards(palette, alpha, left, right, y, cards);
            y += cardHeight() + GAP;
        }

        List<OutputInfo.Section> sections = sections();
        if (sections.isEmpty()) {
            SPlayerStyle.text(SPlayerStyle.textSm(false), "当前没有正在播放的歌曲", left,
                    y + FIELD_LINE * .5, width, SPlayerStyle.a(palette.muted(), 1.0, alpha));
        } else {
            for (int i = 0; i < sections.size(); i++) {
                if (i > 0) y += GAP;
                y = drawSection(palette, alpha, left, right, y, sections.get(i));
            }
        }

        this.closeTop = dialogY() + dialogHeight() - FOOTER_BOTTOM - BUTTON_HEIGHT;
        this.closeWidth = SPlayerStyle.px(72);
        this.closeLeft = right - this.closeWidth;
        this.reloadTop = this.closeTop;
        this.reloadWidth = SPlayerStyle.px(88);
        this.reloadLeft = this.closeLeft - SPlayerStyle.px(8) - this.reloadWidth;
        debugLeft = left;
        debugWidth = Math.max(0, Math.min(SPlayerStyle.px(88), (reloadLeft - left - SPlayerStyle.px(16)) * .5));
        statsLeft = left + debugWidth + SPlayerStyle.px(8);
        statsWidth = debugWidth;
        SPlayerStyle.fill(statsLeft, reloadTop, statsWidth, BUTTON_HEIGHT, BUTTON_RADIUS,
                SPlayerStyle.a(palette.primary(), showStats ? .24 : .10, alpha));
        SPlayerStyle.textCentered(SPlayerStyle.textSm(false), showStats ? "返回" : "播放统计", statsLeft,
                reloadTop + BUTTON_HEIGHT * .5, statsWidth, SPlayerStyle.a(palette.primary(), 1.0, alpha));
        SPlayerStyle.fill(debugLeft, reloadTop, debugWidth, BUTTON_HEIGHT, BUTTON_RADIUS,
                SPlayerStyle.a(palette.primary(), debug ? .24 : .10, alpha));
        SPlayerStyle.textCentered(SPlayerStyle.textSm(false), debug ? "停止诊断" : "音频诊断", debugLeft,
                reloadTop + BUTTON_HEIGHT * .5, debugWidth, SPlayerStyle.a(palette.primary(), 1.0, alpha));
        boolean reloadHovered = this.mouseInX >= reloadLeft && this.mouseInX <= reloadLeft + reloadWidth
                && this.mouseInY >= reloadTop && this.mouseInY <= reloadTop + BUTTON_HEIGHT;
        double rh = reloadHover.update(reloadHovered ? 1 : 0, now);
        SPlayerStyle.fill(reloadLeft, reloadTop, reloadWidth, BUTTON_HEIGHT, BUTTON_RADIUS,
                SPlayerStyle.a(palette.primary(), .16 + .08 * rh, alpha));
        SPlayerStyle.textCentered(SPlayerStyle.textSm(false), "重载输出", reloadLeft,
                reloadTop + BUTTON_HEIGHT * .5, reloadWidth, SPlayerStyle.a(palette.primary(), 1.0, alpha));

        boolean hover = this.mouseInX >= closeLeft && this.mouseInX <= closeLeft + closeWidth
                && this.mouseInY >= closeTop && this.mouseInY <= closeTop + BUTTON_HEIGHT;
        double h = closeHover.update(hover ? 1 : 0, now);
        SPlayerStyle.fill(closeLeft, closeTop, closeWidth, BUTTON_HEIGHT, BUTTON_RADIUS,
                SPlayerStyle.a(palette.text(), .12 + .06 * h, alpha));
        SPlayerStyle.textCentered(SPlayerStyle.textSm(false), "关闭", closeLeft,
                closeTop + BUTTON_HEIGHT * .5, closeWidth, SPlayerStyle.a(palette.text(), 1.0, alpha));
    }

    /** 参考 SPlayer 的 {@code SCard size=small}：四列等宽卡片，标签在上、数值在下。 */
    private void drawCards(NcmExpressivePalette palette, float alpha, double left, double right, double top,
                           List<OutputInfo.Card> cards) {
        int count = cards.size();
        double width = (right - left - CARD_GAP * (count - 1)) / count;
        for (int i = 0; i < count; i++) {
            OutputInfo.Card card = cards.get(i);
            double x = left + i * (width + CARD_GAP);
            SPlayerStyle.fill(x, top, width, cardHeight(), SPlayerStyle.px(8),
                    SPlayerStyle.a(palette.container(), 1.0, alpha));
            SPlayerStyle.stroke(x, top, width, cardHeight(), SPlayerStyle.px(8), SPlayerStyle.px(1),
                    SPlayerStyle.a(palette.primary(), .20, alpha));
            SPlayerStyle.textCentered(SPlayerStyle.textXs(false), card.label(), x + CARD_PAD_X,
                    top + CARD_PAD_Y + CARD_LABEL * .5, width - CARD_PAD_X * 2,
                    SPlayerStyle.a(palette.muted(), 1.0, alpha));
            SPlayerStyle.textCentered(SPlayerStyle.textSm(true), card.value(), x + CARD_PAD_X,
                    top + CARD_PAD_Y + CARD_LABEL + CARD_VALUE * .5, width - CARD_PAD_X * 2,
                    SPlayerStyle.a(palette.text(), 1.0, alpha));
        }
    }

    /** 参考 SPlayer 的分组：主色小竖条 + 组名，再跟两列字段网格。返回下一个分组的起点。 */
    private double drawSection(NcmExpressivePalette palette, float alpha, double left, double right,
                               double top, OutputInfo.Section section) {
        double barW = SPlayerStyle.px(4);
        double barH = SPlayerStyle.px(12);
        SPlayerStyle.fill(left, top + (SECTION_TITLE - barH) * .5, barW, barH, barW * .5,
                SPlayerStyle.a(palette.primary(), 1.0, alpha));
        SPlayerStyle.text(SPlayerStyle.textSm(true), section.title(), left + barW + SPlayerStyle.px(6),
                top + SECTION_TITLE * .5, right - left - barW - SPlayerStyle.px(6),
                SPlayerStyle.a(palette.text(), 1.0, alpha));

        double y = top + SECTION_TITLE + SECTION_TITLE_GAP;
        double columnWidth = (right - left - FIELD_GAP_X) * .5;
        List<OutputInfo.Field> fields = section.fields();
        for (int i = 0; i < fields.size(); i++) {
            OutputInfo.Field field = fields.get(i);
            int column = i % 2;
            int row = i / 2;
            double x = left + column * (columnWidth + FIELD_GAP_X);
            double lineY = y + row * (FIELD_LINE + FIELD_GAP_Y) + FIELD_LINE * .5;
            CFontRenderer labelFont = SPlayerStyle.textXs(false);
            SPlayerStyle.text(labelFont, field.label(), x, lineY, columnWidth,
                    SPlayerStyle.a(palette.muted(), 1.0, alpha));
            double labelWidth = labelFont.getStringWidthD(field.label()) + SPlayerStyle.px(8);
            SPlayerStyle.text(SPlayerStyle.textXs(false), field.value(), x + labelWidth, lineY,
                    Math.max(0, columnWidth - labelWidth), SPlayerStyle.a(palette.text(), 1.0, alpha));
        }
        int rows = (fields.size() + 1) / 2;
        return y + rows * FIELD_LINE + Math.max(0, rows - 1) * FIELD_GAP_Y;
    }
}
