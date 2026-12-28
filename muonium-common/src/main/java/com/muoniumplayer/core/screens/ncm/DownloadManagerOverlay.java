package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.download.DownloadCatalog;
import com.muoniumplayer.core.download.ComponentTransfers;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.download.DownloadCatalog.Group;
import com.muoniumplayer.core.download.DownloadCatalog.Item;
import com.muoniumplayer.core.download.DownloadCatalog.Status;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;
import com.muoniumplayer.render.skija.SkijaShapes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 下载管理只消费后台发布的清单，宿主关闭不取消正在运行的组件任务。 */
public final class DownloadManagerOverlay extends NCMPanel {
    private static final String[] STATES = {"全部", "已安装", "待安装", "任务"};
    private static final String[] CATEGORIES = {"全部", "图形", "字体", "音频", "模型", "工具"};
    private static final Group[] GROUPS = {null, Group.GRAPHICS, Group.FONTS, Group.AUDIO, Group.AUTOMIX, Group.TOOLS};
    private final SheetClock clock = SheetClock.cascade();
    private final NcmExpressiveLayout layout = new NcmExpressiveLayout();
    private final DownloadMotion.Filter filter = new DownloadMotion.Filter();
    private final Map<String, DownloadManagerRow> rows = new HashMap<>();
    private final List<DownloadManagerRow> visible = new ArrayList<>();
    private final Ribbon categories = new Ribbon(true);
    private final Ribbon states = new Ribbon(false);
    private final SPlayerSettingsMotion.Press pulse = new SPlayerSettingsMotion.Press();
    private final NcmPromptMotion readiness = new NcmPromptMotion(0);
    private final AtomicBoolean loading = new AtomicBoolean();
    private List<Item> snapshot = List.of();
    private volatile List<Item> incoming;
    private volatile String pendingId = "";
    private volatile String feedback = "";
    private volatile long feedbackUntil;

    private volatile boolean closing;
    private volatile boolean unavailable;
    private String confirmation = "";
    private long confirmUntil;
    private long now, refreshAt, arrived;
    private boolean polled, received, wide, holding;
    private String displayedMessage = "";
    private long messageStart;
    private double scrollHeight;
    private double presentation, pad;
    private Panel dialog, header, footer, empty;
    private ScrollPanel scroller;
    private AnnouncementButton closeButton;
    private int installed, supported, active;
    private final int[] counts = new int[STATES.length];
    private final int[] totals = new int[GROUPS.length];
    private String summary = "正在读取组件清单…";

    boolean interactive() { return !closing && filter.interactive(); }

    boolean confirming(Item item) {
        return item.id().equals(confirmation) && confirmUntil - System.nanoTime() > 0;
    }

    double confirmRemaining() {
        return Math.max(0, Math.min(1, (confirmUntil - System.nanoTime()) / 5_000_000_000.0));
    }

    String actionText(Item item) {
        if (item == null) return "";
        if (pendingId.equals(item.id())) return "处理中";
        if (ComponentTransfers.active(item.id())) return "取消下载";
        if (item.disabled()) return item.pendingRemoval() ? "撤销卸载" : "重新启用";
        if (item.removable()) return confirming(item) ? "确认卸载" : "卸载";
        if (!item.canStart()) return "";
        return item.status() == Status.FAILED ? "重试" : item.actionLabel();
    }

    void manage(Item item) {
        if (item == null || !interactive()) return;
        if (!pendingId.isEmpty()) { notice("正在处理上一项操作，请稍候"); return; }
        if (ComponentTransfers.active(item.id())) {
            if (ComponentTransfers.cancel(item.id())) notice("正在取消下载，已保留断点");
            return;
        }
        if (!item.disabled() && !item.removable()) { install(item); return; }
        if (!item.disabled() && !confirming(item)) {
            confirmation = item.id();
            confirmUntil = System.nanoTime() + 5_000_000_000L;
            notice("影响共享此组件的实例 · 再次点击确认，全部退出后下次启动卸载");
            return;
        }
        confirmation = "";
        pendingId = item.id();
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            try {
                item.toggleRemoval();
                notice(item.disabled() ? "已安排卸载 · 关闭所有实例后重新启动" : "已重新启用 · 可按需安装");
            } catch (java.io.IOException | RuntimeException failure) {
                notice("操作失败，请检查目录权限");
            } finally { pendingId = ""; refresh(); }
        });
    }

    private void refresh() {
        if (closing || !loading.compareAndSet(false, true)) return;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            try {
                List<Item> next = DownloadCatalog.snapshot();
                if (!closing) { incoming = next; unavailable = false; }
            }
            catch (RuntimeException | LinkageError failure) { unavailable = true; notice("无法读取组件状态，请检查目录权限"); }
            finally { loading.set(false); }
        });
    }

    private void notice(String message) {
        if (closing) return;
        feedback = message;
        feedbackUntil = System.nanoTime() + 3_000_000_000L;
    }

    private void install(Item item) {
        if (closing || item == null || !item.canStart() || !pendingId.isEmpty()) return;
        pendingId = item.id();
        notice("正在准备 · " + item.name());
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            try {
                for (Item current : DownloadCatalog.snapshot()) {
                    if (current.id().equals(item.id()) && current.canStart()) { current.start(); break; }
                }
            } catch (RuntimeException | LinkageError failure) { notice("启动失败 · " + item.name()); }
            finally { pendingId = ""; refresh(); }
        });
    }

    @Override public void onInit() {
        setBeforeRenderCallback(this::frame);
        dialog = NcmExpressive.shell(this, 900, () -> 650, () -> presentation, this::close);
        useClickBounds();
        dialog.useClickBounds();
        dialog.setBeforeRenderCallback(this::measure);
        header = new Panel() {
            @Override public void onRender(double mx, double my) { drawHeader(); }
        };
        dialog.addChild(header);
        header.setClickable(false).setTooltip(() -> summary);
        closeButton = new AnnouncementButton(dialog, NcmExpressive::labelFont, AnnouncementButton.Style.CLOSE,
                SPlayerIcons.CLOSE, () -> "", this::close);
        closeButton.setTooltip("关闭");
        dialog.addChild(categories, states);
        scroller = new ScrollPanel() {
            @Override protected boolean acceptsTouchInput() { return interactive(); }
        };
        dialog.addChild(scroller);
        scroller.setAlignment(ScrollPanel.Alignment.VERTICAL).setSpacing(9).setScrollStrength(48)
                .setIndicatorInsideViewport().setIndexedVerticalLayout();
        empty = new Panel() {
            @Override public void onRender(double mx, double my) {
                var p = NcmExpressivePalette.live();
                boolean wait = !received && !unavailable;
                double cx = getX() + getWidth() / 2, cy = getY() + getHeight() / 2 - 15;
                circle(cx, cy, 27, a(p.primary(), .11, getAlpha()));
                SPlayerIcons.draw(wait ? SPlayerIcons.CLOCK : SPlayerIcons.FOLDER, cx, cy, 24,
                        a(p.primary(), 1, getAlpha()));
                String message = wait ? "正在读取组件清单…" : unavailable ? "暂时无法读取组件清单"
                        : filter.current() % 4 == 3 ? "暂无进行中或失败的任务" : "没有符合筛选条件的组件";
                if (FontManager.pf28bold != null) textCentered(FontManager.pf28bold, message, getX(), cy + 49,
                        getWidth(), a(p.muted(), 1, getAlpha()));
            }
        };
        empty.setClickable(false);
        dialog.addChild(empty);
        footer = new Panel() {
            @Override public void onRender(double mx, double my) { drawFooter(); }
        };
        footer.setClickable(false).setTooltip(this::networkLine);
        dialog.addChild(footer);
    }

    private void frame() {
        now = frameNanos();
        presentation = TransitionCurveCache.MOTION.at(clock.tick());
        if (closing) return;
        List<Item> latest = incoming;
        boolean changed = latest != null && latest != snapshot;
        if (changed) {
            snapshot = latest;
            if (!received) arrived = now;
            received = true;
            updateInventory();
        }
        boolean switched = filter.tick(now);
        if (changed || switched || holding) rebuild(switched);
        if (!polled || now - refreshAt >= 0) {
            polled = true;
            refreshAt = now + 1_000_000_000L;
            refresh();
        }
    }

    private void updateInventory() {
        java.util.Arrays.fill(totals, 0);
        installed = supported = active = 0;
        long bytes = 0;
        for (Item item : snapshot) {
            rows.computeIfAbsent(item.id(), id -> new DownloadManagerRow(this)).bind(item, now);
            totals[0]++;
            totals[groupIndex(item.group())]++;
            if (DownloadMotion.ready(item.status())) installed++;
            if (item.status() != Status.UNSUPPORTED) supported++;
            if (item.running()) active++;
            bytes += item.footprint();
        }
        summary = "已就绪 " + installed + " / " + supported + "   ·   已统计 " + MediaCache.size(bytes)
                + (active > 0 ? "   ·   " + active + " 个任务进行中" : "");
    }

    private void rebuild(boolean switched) {
        Group group = GROUPS[filter.current() / 4];
        java.util.Arrays.fill(counts, 0);
        List<DownloadManagerRow> next = new ArrayList<>();
        holding = false;
        for (Item item : snapshot) {
            if (group != null && group != item.group()) continue;
            for (int i = 0; i < STATES.length; i++) if (matches(item, i)) counts[i]++;
            DownloadManagerRow row = rows.get(item.id());
            boolean finishing = filter.current() % 4 == 3 && row.finishing(now);
            holding |= finishing;
            if (finishing || matches(item, filter.current() % 4)) next.add(row);
        }
        if (switched) scroller.scrollToOffsetImmediately(0);
        if (visible.equals(next)) return;
        visible.clear();
        visible.addAll(next);
        scroller.getChildren().clear();
        for (DownloadManagerRow row : visible) scroller.addChild(row);
        scroller.invalidateLayout();
    }

    private void measure() {
        double width = Math.max(1, Math.min(900, getWidth() - 32));
        double height = Math.max(1, Math.min(650, getHeight() - 30));
        wide = width >= 704 && height >= 436;
        pad = width < 485 ? 14 : 23;
        double inner = width - 2 * pad;
        double rail = wide ? 160 : 0;
        double heading = height < 420 ? 60 : 79;
        double bottom = height < 420 ? 36 : 46;
        double top = heading + (wide ? 49 : 89);
        dialog.setBounds(width, height);
        dialog.center();
        dialog.setPosition(dialog.getRelativeX(), dialog.getRelativeY() + (1 - presentation) * 20);
        dialog.setAlpha((float) presentation);
        header.setBounds(pad, 0, inner - 44, heading);
        closeButton.place(now, width - pad - 34, heading / 2 - 17, 34, 34);
        categories.setBounds(pad, heading, wide ? rail - 16 : inner, wide ? 6 * 45 : 36);
        states.setBounds(pad + rail, heading + (wide ? 0 : 40), inner - rail, 37);
        categories.setAlpha((float) clock.layer(.03, .58));
        states.setAlpha((float) clock.layer(.07, .62));
        scroller.setBounds(pad + rail, top, inner - rail + 9, Math.max(1, height - top - bottom));
        scroller.setAlpha((float) filter.alpha());
        double rowWidth = inner - rail;
        double total = 0;
        for (int i = 0; i < visible.size(); i++) {
            DownloadManagerRow row = visible.get(i);
            row.layout(i, rowWidth, now, filter.current() % 4 == 3);
            total += row.getHeight() + (i == 0 ? 0 : 9);
        }
        if (scrollHeight != total) {
            scrollHeight = total;
            scroller.invalidateLayout();
        }
        empty.setHidden(!visible.isEmpty());
        empty.setAlpha((float) filter.alpha());
        empty.setBounds(pad + rail, top, rowWidth, scroller.getHeight());
        footer.setBounds(pad, height - bottom, inner, bottom);
        footer.setAlpha((float) clock.layer(.12, .79));
    }

    double reveal(int index) {
        double delay = Math.min(index, 4) * .055;
        return clock.layer(.10 + delay, .73 + delay) * NcmPromptMotion.reveal(arrived, now, 175);
    }

    private void drawHeader() {
        var p = NcmExpressivePalette.live();
        double x = header.getX(), y = header.getY(), cy = y + header.getHeight() / 2;
        float alpha = header.getAlpha();
        double beat = pulse.value(now);
        double progress = readiness.update(supported == 0 ? 0 : (double) installed / supported, 130, now);
        double r = (pad < 20 ? 18 : 22) + beat * 1.5;
        fill(x, cy - r, 2 * r, 2 * r, 13, a(p.primary(), .15, alpha));
        SPlayerIcons.draw(SPlayerIcons.DOWNLOAD, x + r, cy - 4 * beat, r * 1.04, a(p.primary(), 1, alpha));
        double start = pad < 20 ? 46 : 58;
        if (FontManager.pf40bold == null) return;
        text(FontManager.pf40bold, "下载管理", x + start, cy - 10, header.getWidth() - start, a(p.text(), 1, alpha));
        text(FontManager.pf25, summary, x + start, cy + 13, header.getWidth() - start - (wide ? 152 : 0),
                a(p.muted(), 1, alpha));
        if (!wide) return;
        for (int i = 0; i < 29; i++) {
            double band = Math.sin((i + 1) * Math.PI / 30);
            double wave = Math.sin(i * .94 + (active > 0 ? now / 310_000_000.0 : 0) + beat * 2);
            double h = 3 + band * (4 + wave * wave * (16 + 11 * beat)) * clock.layer(.04, .72);
            double level = Math.max(0, Math.min(1, progress * 29 - i));
            fill(x + header.getWidth() - 145 + i * 4.8, cy - h / 2, 2.7, h, 1.35,
                    a(p.primary(), .18 + level * .64, alpha));
        }
    }

    private void drawFooter() {
        var p = NcmExpressivePalette.live();
        double x = footer.getX(), y = footer.getY(), w = footer.getWidth(), cy = y + footer.getHeight() / 2;
        float alpha = footer.getAlpha();
        if (!visible.isEmpty()) {
            double overflow = scrollHeight - scroller.getHeight();
            int clear = p.surface() & 0xFFFFFF;
            double offset = scroller.actualScrollOffset;
            if (offset > 0) SkijaShapes.roundedRectGradient(scroller.getX(), scroller.getY(),
                    scroller.getWidth() - 9, 13, 0, a(clear, Math.min(1, offset / 13), alpha), clear, false);
            if (offset < overflow) SkijaShapes.roundedRectGradient(scroller.getX(), y - 21,
                    scroller.getWidth() - 9, 21, 0, clear, a(clear, Math.min(1, (overflow - offset) / 21), alpha), false);
        }
        fill(x, y, w, 1, 0, a(p.text(), .08, alpha));
        String message = networkLine();
        if (!message.equals(displayedMessage)) {
            displayedMessage = message;
            messageStart = now;
        }
        double rise = NcmPromptMotion.reveal(messageStart, now, 155);
        alpha *= (float) rise;
        cy += (1 - rise) * 5;
        boolean recent = System.nanoTime() < feedbackUntil;
        int ink = recent ? p.primary() : DownloadCatalog.waitingTasks() > 0 ? p.warning() : p.muted();
        SPlayerIcons.draw(recent ? SPlayerIcons.INFO : SPlayerIcons.CLOUD, x + 9, cy, 16, a(ink, 1, alpha));
        if (FontManager.pf25 != null) text(FontManager.pf25, displayedMessage, x + 25, cy, w - 25, a(ink, 1, alpha));
    }

    static String icon(Group group) {
        if (group == null) return SPlayerIcons.LAYOUT_GRID;
        return switch (group) {
            case GRAPHICS -> SPlayerIcons.MONITOR;
            case FONTS -> SPlayerIcons.TYPE;
            case AUDIO -> SPlayerIcons.AUDIO_LINES;
            case AUTOMIX -> SPlayerIcons.WAND;
            case TOOLS -> SPlayerIcons.SETTINGS;
        };
    }

    private static int groupIndex(Group group) {
        for (int i = 1; i < GROUPS.length; i++) if (GROUPS[i] == group) return i;
        throw new IllegalArgumentException("Unknown download group " + group);
    }

    /** 两条筛选带共用选中状态，宽窗口左栏与窄窗口横排使用相同的命中坐标。 */
    private final class Ribbon extends Panel {
        private final boolean category;
        private final String[] labels;
        private final Choice[] choices;
        private final EffectsMotion.Spring position = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);

        Ribbon(boolean category) {
            this.category = category;
            labels = category ? CATEGORIES : STATES;
            choices = new Choice[labels.length];
            setClickable(false);
            for (int i = 0; i < labels.length; i++) addChild(choices[i] = new Choice(i));
        }

        private int target() { return category ? filter.target() / 4 : filter.target() % 4; }

        @Override public void onRender(double mx, double my) {
            boolean column = category && wide;
            double stride = (column ? getHeight() : getWidth()) / labels.length;
            double width = column ? getWidth() - 6 : stride;
            double height = column ? stride - 5 : getHeight();
            position.retarget(target(), now, .77);
            double at = position.value(now) * stride;
            var p = NcmExpressivePalette.live();
            if (!category) fill(getX(), getY(), getWidth(), getHeight(), 12, a(p.text(), .038, getAlpha()));
            double x = getX() + (column ? 0 : at), y = getY() + (column ? at : 0);
            fill(x, y, width, height, 12, a(p.primary(), .15, getAlpha()));
            if (column) fill(x, y + 12, 3, height - 24, 1.5, a(p.primary(), 1, getAlpha()));
            for (int i = 0; i < choices.length; i++) {
                choices[i].setBounds(column ? 0 : i * stride, column ? i * stride : 0, width, height);
            }
        }

        private final class Choice extends Panel {
            private final int index;
            private final Tween hover = new Tween(0, 135, SettingsMotion.EASE_OUT);
            private final Tween ink = new Tween(0, 170, SettingsMotion.CSS_EASE);
            private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();

            Choice(int index) {
                this.index = index;
                ink.jump(index == 0 ? 1 : 0);
                useClickBounds();
                setShouldOverrideMouseCursor(true);
                setOnClickCallback((x, y, button) -> {
                    if (button != 0 || closing) return false;
                    press.trigger(frameNanos());
                    pulse.trigger(frameNanos());
                    confirmation = "";
                    filter.select(category ? index * 4 + filter.target() % 4 : filter.target() / 4 * 4 + index);
                    return true;
                });
            }

            @Override public void onRender(double mx, double my) {
                var p = NcmExpressivePalette.live();
                double hot = hover.update(testHovered(mx, my) ? 1 : 0, now);
                double focus = ink.update(index == target() ? 1 : 0, now);
                double d = press.value(now);
                float alpha = getAlpha();
                double x = getX(), y = getY(), w = getWidth(), h = getHeight(), cy = y + h / 2 + d - hot * .6;
                int color = mix(p.muted(), p.primary(), Math.max(focus, hot * .64));
                fill(x + d * 2, y + d, w - d * 4, h - d * 2, 12,
                        a(p.primary(), .07 * hot * (1 - focus) + .11 * d, alpha));
                if (FontManager.pf28bold == null) return;
                if (category && wide) {
                    SPlayerIcons.draw(icon(GROUPS[index]), x + 20, cy, 17 + hot, a(color, 1, alpha));
                    text(FontManager.pf28bold, labels[index], x + 37, cy, w - 74, a(color, 1, alpha));
                    textCentered(FontManager.pf25, Integer.toString(totals[index]), x + w - 34,
                            cy, 27, a(color, .9, alpha));
                } else {
                    String label = labels[index];
                    if (!category && w >= 80) label += "  " + counts[index];
                    textCentered(w < 80 ? FontManager.pf25bold : FontManager.pf28bold,
                            label, x, cy, w, a(color, 1, alpha));
                }
            }
        }
    }

    private static boolean matches(Item item, int slot) {
        return switch (slot) {
            case 1 -> item.status() == Status.INSTALLED || item.status() == Status.RESTART_REQUIRED;
            case 2 -> item.status() == Status.NOT_INSTALLED;
            case 3 -> item.running() || item.status() == Status.FAILED;
            default -> true;
        };
    }

    private String networkLine() {
        if (System.nanoTime() < feedbackUntil) return feedback;
        int queued = ComponentTransfers.queued();
        if (queued > 0) return queued + " 个组件排队中";
        int waiting = DownloadCatalog.waitingTasks();
        if (waiting > 0) return waiting + " 个任务等待网络恢复 · 部分数据已保留，可继续下载";
        String failure = DownloadCatalog.lastNetworkFailure();
        return failure == null || failure.isEmpty() ? "共享组件只需安装一次 · 悬停查看位置"
                : "最近网络异常：" + failure;
    }

    private void close() {
        if (closing) return;
        closing = true;
        clock.requestDismiss();
    }

    @Override
    protected boolean isDismissing() {
        return closing;
    }

    public boolean shouldClose() {
        return clock.isGone();
    }

    public void handleEscape() {
        close();
    }

    @Override
    public void renderWidget(double mouseX, double mouseY, int dWheel) {
        layout.render(this, mouseX, mouseY, dWheel, (x, y, wheel) -> {
            super.renderWidget(x, y, 0);
            if (wheel != 0 && interactive()) super.onDWheelReceived(x, y, wheel);
        });
    }

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int button) {
        layout.dispatch(this, mouseX, mouseY, button,
                (x, y, input) -> super.onMouseClickReceived(x, y, input));
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        if (!interactive()) return;
        layout.dispatch(this, mouseX, mouseY, dWheel,
                (x, y, input) -> super.onDWheelReceived(x, y, input));
    }
}
