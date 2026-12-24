package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.download.DownloadCatalog;
import com.muoniumplayer.core.download.ComponentTransfers;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.download.DownloadCatalog.Group;
import com.muoniumplayer.core.download.DownloadCatalog.Item;
import com.muoniumplayer.core.download.DownloadCatalog.Status;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.party.ui.PartyIcons;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;

import java.util.ArrayList;
import java.util.List;

/** Download inventory and controls for managed runtime components. */
public final class DownloadManagerOverlay extends NCMPanel {
    private static final double SIDE = 24.0;
    private static final double MAX_WIDTH = 700.0;
    private static final double MAX_HEIGHT = 680.0;
    private static final double HEADER = 122.0;
    private static final double FILTERS_HEIGHT = 92.0;
    private static final double ROW_HEIGHT = 88.0;
    private static final String[] FILTER_LABELS = {"全部", "已安装", "待安装", "任务"};

    private final SheetClock clock = new SheetClock();
    private final NcmExpressiveLayout layout = new NcmExpressiveLayout();
    private boolean closing;
    private double presentation;
    private int filter;
    private Group selectedGroup;
    private long refreshAt;
    private String renderedSignature = "";
    private ScrollPanel rowsHost;
    private ScrollPanel scroller;
    private List<Item> snapshot = List.of();
    private volatile List<Item> incoming;
    private final java.util.concurrent.atomic.AtomicBoolean loading = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile String pendingId = "";
    private String confirmation = "";
    private long confirmUntil;

    private String actionText(Item item) {
        if (item == null) return "";
        if (pendingId.equals(item.id())) return "处理中";
        if (ComponentTransfers.active(item.id())) return "取消下载";
        if (item.disabled()) return item.pendingRemoval() ? "撤销卸载" : "重新启用";
        if (item.removable()) return item.id().equals(confirmation) && System.nanoTime() < confirmUntil ? "确认卸载" : "卸载";
        return item.canStart() ? item.actionLabel() : "";
    }

    private void manage(Item item) {
        if (item == null || closing || !pendingId.isEmpty()) return;
        if (ComponentTransfers.cancel(item.id())) { notice("正在取消，已保留下载断点"); return; }
        if (!item.disabled() && !item.removable()) { install(item); return; }
        if (!item.disabled() && (!item.id().equals(confirmation) || System.nanoTime() >= confirmUntil)) {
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
    private volatile String feedback = "";
    private volatile long feedbackUntil;
    private final NcmPromptMotion installedShare = new NcmPromptMotion(0);
    private final NcmPromptMotion statusTab = new NcmPromptMotion(0);
    private final NcmPromptMotion groupTab = new NcmPromptMotion(0);

    private void refresh() {
        if (!loading.compareAndSet(false, true)) return;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            try { incoming = DownloadCatalog.snapshot(); }
            catch (RuntimeException | LinkageError failure) { notice("无法读取组件状态，请检查目录权限"); }
            finally { loading.set(false); }
        });
    }

    private void notice(String message) {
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

    private double readyFraction() {
        int available = 0, installed = 0;
        for (Item item : snapshot) {
            if (item.status() == Status.UNSUPPORTED) continue;
            available++;
            if (item.status() == Status.INSTALLED || item.status() == Status.RESTART_REQUIRED) installed++;
        }
        return installedShare.update(available == 0 ? 0 : (double) installed / available, 145, SPlayerStyle.frameNanos());
    }

    @Override
    public void onInit() {
        RoundedRectWidget scrim = new RoundedRectWidget();
        addChild(scrim);
        scrim.setClickable(false).setColor(0x000000);
        scrim.setBeforeRenderCallback(() -> {
            scrim.setMargin(0);
            scrim.setAlpha((float) (presentation * .46));
        });
        setBeforeRenderCallback(() -> {
            presentation = TransitionCurveCache.MOTION.at(clock.tick());
            if (incoming != null && !closing) snapshot = incoming;
            if (System.currentTimeMillis() >= refreshAt) {
                refresh();
                refreshAt = System.currentTimeMillis() + 1000L;
            }
        });
        setOnClickCallback((x, y, button) -> {
            if (button == 0) close();
            return true;
        });

        Panel dialog = new Panel();
        addChild(dialog);
        dialog.setOnClickCallback((x, y, button) -> true);
        dialog.setBeforeRenderCallback(() -> layoutDialog(dialog));
        RoundedRectWidget surface = NcmExpressive.surface(dialog, 0, 0, dialog::getWidth, dialog::getHeight,
                NcmExpressive.DIALOG_RADIUS, () -> NcmExpressivePalette.live().surface());
        surface.setGlassSheet(GlassLook.Surface.PLAYER);
        surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1));

        NcmExpressive.medallion(dialog, PartyIcons.FOLDER_OPEN, () -> 54, () -> 40, () -> 48,
                () -> NcmExpressivePalette.live().primaryContainer(), () -> NcmExpressivePalette.live().primary());
        NcmExpressive.label(dialog, () -> "Muonium  /  组件中心", FontManager.pf25,
                () -> 92, () -> 24, () -> Math.max(1, dialog.getWidth() - 160),
                () -> NcmExpressivePalette.live().muted());
        NcmExpressive.label(dialog, () -> "下载管理", FontManager.pf40bold,
                () -> 92, () -> 60, () -> Math.max(1, dialog.getWidth() - SIDE * 2 - 54),
                () -> NcmExpressivePalette.live().text());
        NcmExpressive.hitSurface(dialog, () -> dialog.getWidth() - 66, () -> 16, () -> 42, () -> 42, 21,
                () -> NcmExpressivePalette.live().container(), this::close);
        NcmExpressive.icon(dialog, PartyIcons.CLOSE, NcmSheet.ICON_M,
                () -> dialog.getWidth() - 45, () -> 37, () -> NcmExpressivePalette.live().muted());

        LabelWidget summary = new LabelWidget(this::summaryText, FontManager.pf25);
        dialog.addChild(summary);
        summary.setClickable(false).setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        summary.setBeforeRenderCallback(() -> summary
                .setColor(NcmExpressivePalette.live().muted())
                .setMaxWidth(Math.max(1, dialog.getWidth() - SIDE * 2))
                .setPosition(SIDE, HEADER - 14));

        NcmExpressive.progress(dialog, () -> SIDE, () -> 79, () -> dialog.getWidth() - 2 * SIDE,
                this::readyFraction, () -> false);
        addFilters(dialog);
        scroller = new ScrollPanel();
        dialog.addChild(scroller);
        scroller.setSpacing(7).setScrollStrength(32).setIndicatorInsideViewport();
        scroller.setBeforeRenderCallback(() -> {
            scroller.setBounds(dialog.getWidth() - SIDE * 2,
                    Math.max(1, dialog.getHeight() - HEADER - FILTERS_HEIGHT - 43));
            scroller.setPosition(SIDE, HEADER + FILTERS_HEIGHT);
            rebuildRowsIfNeeded(scroller);
        });
        NcmExpressive.label(dialog, () -> networkLine(), FontManager.pf25,
                () -> SIDE, () -> dialog.getHeight() - 23,
                () -> Math.max(1, dialog.getWidth() - SIDE * 2),
                () -> DownloadCatalog.waitingTasks() > 0
                        ? NcmExpressivePalette.live().warning() : NcmExpressivePalette.live().muted());
    }

    private void addFilters(Panel dialog) {
        for (int index = 0; index < FILTER_LABELS.length; index++) {
            final int slot = index;
            NcmExpressive.action(dialog, "", () -> FILTER_LABELS[slot] + "  " + count(slot), NcmExpressive.ActionStyle.TONAL,
                    () -> SIDE + slot * ((dialog.getWidth() - SIDE * 2) / FILTER_LABELS.length),
                    () -> HEADER + 4,
                    () -> Math.max(1, (dialog.getWidth() - SIDE * 2) / FILTER_LABELS.length - 4),
                    () -> 34.0, () -> { filter = slot; scroller.scrollToOffsetImmediately(0); });
        }

        NcmExpressive.surface(dialog, () -> SIDE + statusTab.update(filter, 80, SPlayerStyle.frameNanos())
                * ((dialog.getWidth() - SIDE * 2) / FILTER_LABELS.length) + 12, () -> HEADER + 39,
                () -> Math.max(2, (dialog.getWidth() - SIDE * 2) / FILTER_LABELS.length - 28), () -> 3, 1.5,
                () -> NcmExpressivePalette.live().primary());
        String[] labels = {"全部", "图形", "字体", "音频", "模型", "工具"};
        Group[] groups = {null, Group.GRAPHICS, Group.FONTS, Group.AUDIO, Group.AUTOMIX, Group.TOOLS};
        for (int index = 0; index < labels.length; index++) {
            final int slot = index;
            int column = slot;
            NcmExpressive.action(dialog, "", () -> labels[slot], NcmExpressive.ActionStyle.NEUTRAL,
                    () -> SIDE + column * ((dialog.getWidth() - SIDE * 2) / labels.length),
                    () -> HEADER + 51,
                    () -> Math.max(1, (dialog.getWidth() - SIDE * 2) / labels.length - 4),
                    () -> 30.0, () -> { selectedGroup = groups[slot]; scroller.scrollToOffsetImmediately(0); });
        }
        NcmExpressive.surface(dialog, () -> SIDE + groupTab.update(java.util.Arrays.asList(groups).indexOf(selectedGroup),
                80, SPlayerStyle.frameNanos()) * ((dialog.getWidth() - SIDE * 2) / labels.length) + 14,
                () -> HEADER + 82, () -> Math.max(2, (dialog.getWidth() - SIDE * 2) / labels.length - 32),
                () -> 2.5, 1.25, () -> NcmExpressivePalette.live().primary());
    }

    private void rebuildRowsIfNeeded(ScrollPanel host) {
        StringBuilder signature = new StringBuilder().append(filter).append(':').append(selectedGroup).append('|');
        for (Item item : snapshot) signature.append(item.id()).append('=').append(item.status()).append(';');
        String next = signature.toString();
        if (next.equals(renderedSignature) && rowsHost == host) return;
        renderedSignature = next;
        rowsHost = host;
        double offset = host.targetScrollOffset;
        host.getChildren().clear();
        List<Item> visible = filteredItems();
        if (visible.isEmpty()) {
            Panel empty = new Panel();
            host.addChild(empty);
            empty.setBounds(Math.max(1, host.getWidth()), 70);
            NcmExpressive.label(empty, () -> snapshot.isEmpty() ? "正在读取组件清单…" : "没有符合筛选条件的组件", FontManager.pf32,
                    () -> 12, () -> 35, () -> Math.max(1, empty.getWidth() - 24),
                    () -> NcmExpressivePalette.live().muted());
        } else {
            for (Item item : visible) addRow(host, item);
        }
        host.scrollToOffsetImmediately(offset);
    }

    private void addRow(ScrollPanel host, Item item) {
        Panel row = new Panel();
        host.addChild(row);
        row.setBounds(Math.max(1, host.getWidth()), ROW_HEIGHT);
        RoundedRectWidget card = new RoundedRectWidget();
        row.addChild(card);
        card.setClickable(false).setRadius(NcmExpressive.CARD_RADIUS);
        card.setBeforeRenderCallback(() -> {
            card.setMargin(0);
            card.setBounds(row.getWidth(), row.getHeight());
            card.setColor(NcmExpressivePalette.live().container());
        });

        NcmExpressive.medallion(row, statusGlyph(item.status()),
                () -> 30, () -> 39, () -> 30,
                () -> NcmExpressivePalette.live().primaryContainer(),
                () -> statusColor(currentStatus(item)));
        LabelWidget title = new LabelWidget(item.name(), FontManager.pf28bold);
        row.addChild(title);
        title.setClickable(false).setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        title.setBeforeRenderCallback(() -> title
                .setColor(NcmExpressivePalette.live().containerInk())
                .setMaxWidth(Math.max(1, row.getWidth() - (item.canStart() ? 210 : 92)))
                .setPosition(54, 17));

        LabelWidget detail = new LabelWidget(() -> {
            Item current = currentItem(item.id());
            Item value = current == null ? item : current;
            return value.pendingRemoval() ? "等待全部实例退出后卸载" : value.disabled() ? "已停用 · 不再自动下载" : value.detail();
        }, FontManager.pf25);
        row.addChild(detail);
        detail.setClickable(false).setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
        detail.setBeforeRenderCallback(() -> {
            Item current = currentItem(item.id());
            detail.setColor(NcmExpressivePalette.live().muted())
                    .setMaxWidth(Math.max(1, row.getWidth() - 176)).setPosition(54, 42);
        });
        detail.setTooltip(() -> {
            Item current = currentItem(item.id());
            if (current != null && current.status() == Status.FAILED && !current.message().isBlank())
                return com.muoniumplayer.core.utils.logging.PrivateData.redact(current.message());
            return item.location() == null ? "" : item.location();
        });

        NcmExpressive.label(row, () -> {
            Item current = currentItem(item.id());
            Item value = current == null ? item : current;
            String percent = value.running() && value.progress() >= 0 ? "  " + value.progress() + "%" : "";
            return statusText(value.status()) + percent + (value.footprint() > 0 ? "  ·  " + MediaCache.size(value.footprint()) : detailSuffix(value))
                    + (value.scope().isEmpty() ? "" : "  ·  " + value.scope());
        }, FontManager.pf25, () -> 54, () -> 65, () -> Math.max(1, row.getWidth() - 176),
                () -> statusColor(currentStatus(item)));
        NcmExpressive.progress(row, () -> 54, () -> row.getHeight() - 5,
                () -> currentStatus(item) == Status.DOWNLOADING || currentStatus(item) == Status.WAITING_NETWORK
                        || currentStatus(item) == Status.INSTALLING ? Math.max(1, row.getWidth() - 70) : 0,
                () -> {
                    Item current = currentItem(item.id());
                    int progress = current == null ? item.progress() : current.progress();
                    return progress < 0 ? -1 : progress / 100.0;
                }, () -> currentStatus(item) == Status.DOWNLOADING || currentStatus(item) == Status.WAITING_NETWORK);

        NcmExpressive.action(row, "", () -> {
                    Item current = currentItem(item.id());
                    return actionText(current);
                }, NcmExpressive.ActionStyle.TONAL,
                () -> row.getWidth() - 112, () -> 19,
                () -> {
                    Item current = currentItem(item.id());
                    return actionText(current).isEmpty() ? 0.0 : 96.0;
                }, () -> 40.0, () -> {
                    Item current = currentItem(item.id());
                    manage(current);
                });
    }

    private Item currentItem(String id) {
        for (Item item : snapshot) if (item.id().equals(id)) return item;
        return null;
    }

    private Status currentStatus(Item item) {
        Item current = currentItem(item.id());
        return current == null ? item.status() : current.status();
    }

    private static String detailSuffix(Item item) {
        return item.optional() ? "  ·  按需" : "  ·  基础";
    }

    private static boolean matches(Item item, int slot) {
        return switch (slot) {
            case 1 -> item.status() == Status.INSTALLED || item.status() == Status.RESTART_REQUIRED;
            case 2 -> item.status() == Status.NOT_INSTALLED;
            case 3 -> item.running() || item.status() == Status.FAILED;
            default -> true;
        };
    }

    private int count(int slot) {
        int count = 0;
        for (Item item : snapshot) if ((selectedGroup == null || item.group() == selectedGroup) && matches(item, slot)) count++;
        return count;
    }

    private List<Item> filteredItems() {
        List<Item> visible = new ArrayList<Item>();
        for (Item item : snapshot) {
            if (selectedGroup != null && selectedGroup != item.group()) continue;
            if (matches(item, filter)) visible.add(item);
        }
        return visible;
    }

    private void layoutDialog(Panel dialog) {
        double width = NcmExpressive.dialogWidth(this, MAX_WIDTH);
        double height = NcmExpressive.dialogHeight(this, MAX_HEIGHT);
        dialog.setBounds(width, height);
        dialog.center();
        dialog.setPosition(dialog.getRelativeX(), dialog.getRelativeY() + (1 - presentation) * 12);
        dialog.setAlpha((float) presentation);
    }

    private String summaryText() {
        int installed = 0, active = 0;
        for (Item item : snapshot) {
            if (item.status() == Status.INSTALLED || item.status() == Status.RESTART_REQUIRED) installed++;

            if (item.status() == Status.DOWNLOADING || item.status() == Status.WAITING_NETWORK
                    || item.status() == Status.INSTALLING) active++;
        }
        if (snapshot.isEmpty()) return "正在读取组件清单…";
        long bytes = 0;
        for (Item item : snapshot) bytes += item.footprint();
        int supported = 0;
        for (Item item : snapshot) if (item.status() != Status.UNSUPPORTED) supported++;
        return "已就绪 " + installed + " / " + supported + "    ·    已统计 " + MediaCache.size(bytes)
                + (active == 0 ? "    ·    按需安装" : "    ·    " + active + " 个任务进行中");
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

    private static String statusText(Status status) {
        switch (status) {
            case INSTALLED: return "已就绪";
            case DOWNLOADING: return "正在下载";
            case WAITING_NETWORK: return "等待网络";
            case INSTALLING: return "校验 / 安装中";
            case RESTART_REQUIRED: return "重启生效";
            case FAILED: return "需要处理";
            case UNSUPPORTED: return "平台不支持";
            default: return "未安装";
        }
    }

    private static String statusGlyph(Status status) {
        if (status == Status.INSTALLED) return PartyIcons.CHECK;
        if (status == Status.FAILED) return PartyIcons.WARNING;
        if (status == Status.RESTART_REQUIRED) return PartyIcons.SYNC;
        if (status == Status.DOWNLOADING || status == Status.WAITING_NETWORK || status == Status.INSTALLING) {
            return PartyIcons.SYNC;
        }
        return PartyIcons.INFO;
    }

    private static int statusColor(Status status) {
        if (status == Status.INSTALLED) return NcmExpressivePalette.live().success();
        if (status == Status.FAILED) return NcmExpressivePalette.live().error();
        if (status == Status.RESTART_REQUIRED || status == Status.WAITING_NETWORK) {
            return NcmExpressivePalette.live().warning();
        }
        return NcmExpressivePalette.live().muted();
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
            if (wheel != 0 && !isDismissing()) super.onDWheelReceived(x, y, wheel);
        });
    }

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int button) {
        layout.dispatch(this, mouseX, mouseY, button,
                (x, y, input) -> super.onMouseClickReceived(x, y, input));
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        layout.dispatch(this, mouseX, mouseY, dWheel,
                (x, y, input) -> super.onDWheelReceived(x, y, input));
    }
}
