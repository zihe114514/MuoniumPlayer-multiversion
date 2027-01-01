package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.DjRadioService;
import com.muoniumplayer.core.ncm.music.LiveStreamSession;
import com.muoniumplayer.core.ncm.music.dto.DjRadio;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.FontelloIcons;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 广播电台：真实 FM 电台的浏览 / 收藏页。
 *
 * <p>左键现取直播地址，交给 LiveStreamSession 通过统一 FFmpeg/OpenAL 流式播放；
 * HTTP(S) 与 HLS 地址不进入整曲下载缓存。右键收藏/取消收藏。</p>
 */
public final class BroadcastPanel extends NCMPanel {

    private static final double MARGIN = 12.0;
    private static final double GRID_TOP = 68.0;

    /** 空串 = 不筛分类（全部电台）；「我的收藏」是独立的一个 chip。 */
    private String selectedCategoryId = "";
    private boolean showCollected;
    private final List<String[]> categories = new ArrayList<>();
    private volatile List<DjRadio> channels = Collections.emptyList();
    private volatile boolean loading = true;
    private volatile boolean failed;
    private volatile String status = "正在获取…";
    private int loadGeneration;
    private boolean categoriesLoaded;

    private ScrollPanel grid;
    private SPlayerContentSlot contentSlot;
    private Panel chipsHost;
    private final List<RadioCardWidget> cardWidgets = new ArrayList<>();
    private List<DjRadio> pendingCards;
    private int pendingCardIndex;
    private static final int CARD_BUILD_BATCH = 32;

    private final PanelItemEntrance.RevealQueue revealQueue = new PanelItemEntrance.RevealQueue();
    private int accentColor, primaryTextColor, secondaryTextColor, hoverColor;

    public BroadcastPanel() {
        setNavigationKey("nav:radio");
    }

    @Override
    public boolean isContentLoading() {
        return this.loading;
    }

    @Override
    public void onInit() {
        this.loading = true;
        this.failed = false;
        this.status = "正在获取…";
        this.buildShell();
        this.rebuildChips();
        this.syncContentSlot();
        this.load();
        this.loadCategories();
    }

    private void buildShell() {
        this.getChildren().clear();
        this.cardWidgets.clear();
        this.pendingCards = null;

        LabelWidget title = new LabelWidget("广播电台", SPlayerStyle.pageTitle());
        this.addChild(title);
        title.setClickable(false);
        title.setBeforeRenderCallback(() -> title.setAlpha(pageEntrance.label(false))
                .setColor(this.primaryTextColor)
                .setMaxWidth(Math.max(1.0, getWidth() - MARGIN * 2.0))
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                .setPosition(MARGIN, SPlayerStyle.centeredTextY(SPlayerStyle.pageTitle(), SPlayerStyle.TITLE_CENTER) + PlayerEntrance.lift(title.getWidgetAlpha())));

        LabelWidget subtitle = new LabelWidget(
                () -> status.isEmpty() ? "左键收听直播 · 右键收藏电台" : status, SPlayerStyle.pageMeta());
        this.addChild(subtitle);
        subtitle.setClickable(false);
        subtitle.setBeforeRenderCallback(() -> subtitle.setAlpha(pageEntrance.label(true))
                .setColor(this.secondaryTextColor)
                .setMaxWidth(Math.max(1.0, getWidth() - MARGIN * 2.0))
                .setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH)
                .setPosition(MARGIN, SPlayerStyle.centeredTextY(SPlayerStyle.pageMeta(), SPlayerStyle.px(57)) + PlayerEntrance.lift(subtitle.getWidgetAlpha())));

        RadioChips.Button btnBack = new RadioChips.Button(FontelloIcons.BACK, FontManager.fontello18);
        this.addChild(btnBack);
        btnBack.setShouldOverrideMouseCursor(true);
        btnBack.setGlassPlate(GlassLook.Surface.PLAYER)
                .setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));
        btnBack.setBeforeRenderCallback(() -> {
            btnBack.setBounds(28, 22);
            btnBack.setPosition(Math.max(8, getWidth() - btnBack.getWidth() - 12), 8);
            btnBack.setRadius(btnBack.getHeight() * .5);
            // SPlayer tertiary 圆钮：bg-on-surface/5，悬停 /10。
            btnBack.setColor(SPlayerStyle.onSurface());
            btnBack.setFillAlpha(btnBack.feedbackAlpha(.05f));
            btnBack.setTextColor(NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT));
        });
        btnBack.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
            if (mouseButton != 0) return false;
            NCMScreen.getInstance().navigateBack();
            return true;
        });

        this.chipsHost = new Panel();
        this.chipsHost.setClickable(false);
        this.addChild(this.chipsHost);
        this.chipsHost.setBeforeRenderCallback(() -> this.chipsHost.setBounds(
                0, 0, Math.max(1.0, getWidth()), GRID_TOP + 28.0));

        this.contentSlot = new SPlayerContentSlot();
        this.addChild(this.contentSlot);
        this.contentSlot.setBeforeRenderCallback(() -> {
            boolean withCategories = !this.showCollected && !this.categories.isEmpty();
            double gridTop = withCategories ? GRID_TOP + 24.0 : GRID_TOP;
            this.contentSlot.setBounds(MARGIN, gridTop,
                    Math.max(1.0, getWidth() - MARGIN * 2.0),
                    Math.max(1.0, getHeight() - gridTop - MARGIN));
        });

        ScrollPanel list = new ScrollPanel();
        this.contentSlot.contentHost().addChild(list);
        this.grid = list;
        list.setSpacing(RadioCardWidget.GRID_SPACING)
                .setScrollStrength(44)
                .setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);
        list.setBeforeRenderCallback(() -> list.setMargin(0));

        final double[] cursor = {MARGIN};
        this.setBeforeRenderCallback(() -> {
            this.accentColor = NCMScreen.getColor(NCMScreen.ColorType.ACCENT);
            this.primaryTextColor = NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT);
            this.secondaryTextColor = NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT);
            this.hoverColor = NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER);
            this.revealQueue.beginFrame();
            this.revealQueue.setAnimationsSuppressed(this.grid != null && this.grid.isScrollActive());
            cursor[0] = MARGIN;
            this.chipsCursor = cursor;
            RadioCardWidget.layoutGrid(Math.max(1.0, getWidth() - MARGIN * 2.0), this.cardWidgets);
        });
        this.chipsCursor = cursor;
    }

    private double[] chipsCursor = {MARGIN};

    private void rebuildChips() {
        if (this.chipsHost == null) return;
        this.chipsHost.getChildren().clear();
        final boolean withCategories = !this.showCollected && !this.categories.isEmpty();
        if (withCategories) {
            RadioChips.Button allChip = new RadioChips.Button("全部");
            this.chipsHost.addChild(allChip);
            allChip.setShouldOverrideMouseCursor(true);
            allChip.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                if (!selectedCategoryId.isEmpty()) {
                    selectedCategoryId = "";
                    load();
                }
                return true;
            });
            allChip.setBeforeRenderCallback(() -> {
                RadioChips.layout(allChip, "全部", this.chipsCursor, RadioChips.CHIP_HEIGHT + 4.0 + MARGIN);
                RadioChips.paint(allChip, selectedCategoryId.isEmpty(), this.accentColor);
            });
            for (final String[] category : this.categories) {
                RadioChips.Button chip = new RadioChips.Button(category[1]);
                this.chipsHost.addChild(chip);
                chip.setShouldOverrideMouseCursor(true);
                chip.setOnClickCallback((x, y, button) -> {
                    if (button != 0) return false;
                    if (!category[0].equals(selectedCategoryId)) {
                        selectedCategoryId = category[0];
                        load();
                    }
                    return true;
                });
                chip.setBeforeRenderCallback(() -> {
                    RadioChips.layout(chip, category[1], this.chipsCursor, RadioChips.CHIP_HEIGHT + 4.0 + MARGIN);
                    RadioChips.paint(chip, category[0].equals(selectedCategoryId),
                            this.accentColor);
                });
            }
        }
        RadioChips.Button collectedChip = new RadioChips.Button("我的收藏");
        this.chipsHost.addChild(collectedChip);
        collectedChip.setShouldOverrideMouseCursor(true);
        collectedChip.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            if (!showCollected) {
                showCollected = true;
                rebuildChips();
                load();
            }
            return true;
        });
        collectedChip.setBeforeRenderCallback(() -> {
            RadioChips.layout(collectedChip, "我的收藏", this.chipsCursor, RadioChips.CHIP_HEIGHT + 4.0 + MARGIN);
            RadioChips.paint(collectedChip, showCollected, this.accentColor);
        });
    }

    private void renderLayout() {
        if (this.contentSlot == null || this.grid == null) {
            this.buildShell();
        }
        this.rebuildChips();
        this.syncContentSlot();
    }

    private void syncContentSlot() {
        if (this.contentSlot == null || this.grid == null) return;
        this.cardWidgets.clear();
        this.pendingCards = null;
        this.grid.getChildren().clear();
        if (this.channels.isEmpty()) {
            if (this.loading) {
                this.contentSlot.showLoading(null);
            } else {
                this.contentSlot.showEmptyOrFailed(SPlayerIcons.RADIO, this.failed,
                        PanelStateWidget.failureDetail(this.status), "暂无可显示内容", this::load);
            }
            return;
        }
        this.revealQueue.restart();
        this.pendingCards = new ArrayList<>(this.channels);
        this.pendingCardIndex = 0;
        this.buildPendingCards();
        this.contentSlot.showContent();
    }

    /** 分类/地区目录只取一次；解析不出分类就不铺 rail，直接展示全部电台。 */
    private void loadCategories() {
        MultiThreadingUtil.runAsync(() -> {
            List<String[]> parsed = Collections.emptyList();
            try {
                JsonObject root = CloudMusicApi.broadcastCategoryRegion().toJsonObject();
                parsed = DjRadioService.parseBroadcastCategoryOrRegion(root, false);
            } catch (Throwable ignored) {
            }
            final List<String[]> result = parsed;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (categoriesLoaded) return;
                categoriesLoaded = true;
                if (result.isEmpty()) return;
                categories.clear();
                categories.addAll(result);
                rebuildChips();
            });
        });
    }

    private void load() {
        final int generation = ++loadGeneration;
        this.loading = true;
        this.failed = false;
        this.channels = Collections.emptyList();
        this.status = "正在获取…";
        syncContentSlot();
        MultiThreadingUtil.runAsync(() -> {
            try {
                List<DjRadio> loaded;
                String statusText;
                if (showCollected) {
                    loaded = DjRadioService.parseBroadcastChannels(
                            CloudMusicApi.broadcastChannelCollectList().toJsonObject());
                    statusText = "我的收藏 · " + (loaded.isEmpty() ? "还没有收藏的电台" : loaded.size() + " 个电台");
                } else {
                    long categoryId = parseLong(selectedCategoryId);
                    loaded = DjRadioService.parseBroadcastChannels(
                            CloudMusicApi.broadcastChannelList(categoryId, 0, 30, 0).toJsonObject());
                    statusText = "广播电台 · " + (loaded.isEmpty() ? "暂无内容" : loaded.size() + " 个电台");
                }
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (generation != loadGeneration) return;
                    this.channels = loaded;
                    this.status = statusText;
                    this.loading = false;
                    renderLayout();
                });
            } catch (Throwable throwable) {
                String message = throwable.getMessage() == null || throwable.getMessage().trim().isEmpty()
                        ? "网络请求失败" : throwable.getMessage().trim();
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (generation != loadGeneration) return;
                    this.channels = Collections.emptyList();
                    this.failed = true;
                    this.status = "获取失败：" + message;
                    this.loading = false;
                    renderLayout();
                });
            }
        });
    }

    /** 每帧推进卡片分帧构建：renderLayout 只铺首屏 32 张，其余由渲染帧补齐。 */
    @Override
    public void onRender(double mouseX, double mouseY) {
        buildPendingCards();
        super.onRender(mouseX, mouseY);
    }

    private void buildPendingCards() {
        if (pendingCards == null) return;
        int total = pendingCards.size();
        int end = Math.min(total, pendingCardIndex + CARD_BUILD_BATCH);
        if (pendingCardIndex < end) {
            List<AbstractWidget<?>> batch = new ArrayList<>(end - pendingCardIndex);
            for (int index = pendingCardIndex; index < end; index++) {
                DjRadio channel = pendingCards.get(index);
                if (channel == null) continue;
                RadioCardWidget card = new RadioCardWidget(channel,
                        () -> showCurrentInfo(channel),
                        () -> toggleCollect(channel));
                card.setGridContainer(this.grid);
                card.setEntranceAnimation(this.revealQueue);
                this.cardWidgets.add(card);
                batch.add(card);
            }
            if (this.grid != null) {
                this.grid.addChild(batch);
                this.grid.invalidateLayout();
            }
            this.pendingCardIndex = end;
        }
        if (this.pendingCardIndex >= total) this.pendingCards = null;
    }

    /**
     * 左键 = 起播直播流。先取 currentinfo 拿 playUrl（带时效签名，每次现取），成功即交给
     * {@link LiveStreamSession}（它负责停掉既有引擎/旧台再拉新流）；拿不到流时保留旧行为
     * ——把能查到的节目信息给岛屿反馈，把失败讲清楚。
     */
    private void showCurrentInfo(DjRadio channel) {
        MultiThreadingUtil.runAsync(() -> {
            DjRadioService.BroadcastLiveInfo info = null;
            boolean requestFailed = false;
            try {
                info = DjRadioService.fetchBroadcastLiveInfo(channel.getId());
            } catch (Throwable ignored) {
                requestFailed = true;
            }
            final DjRadioService.BroadcastLiveInfo live = info;
            final boolean failed = requestFailed;
            MultiThreadingUtil.runOnMainThread(() -> {
                if (failed) {
                    DownloadDynamicIsland.showModelOperationResult("广播电台 · " + channel.displayName(),
                            "查询直播流失败，请稍后重试", false);
                    return;
                }
                if (live == null || live.playUrl.isEmpty()) {
                    DownloadDynamicIsland.showModelOperationResult("广播电台 · " + channel.displayName(),
                            "这个频道暂时没有直播流（未开播或已下线）", false);
                    return;
                }
                // CloudMusic 的快照/底栏要显示频道名：把当前播放模型换成这张卡的替身。
                boolean started = LiveStreamSession.start(channel, channel.displayName(), live.playUrl, null);
                if (started) {
                    CloudMusic.adoptLiveStreamNowPlaying(channel, live);
                    DownloadDynamicIsland.showModelOperationResult("广播电台 · " + channel.displayName(),
                            live.nowPlaying.isEmpty() ? "正在连接直播流…"
                                    : "正在播：" + live.nowPlaying, true);
                }
            });
        });
    }

    private void toggleCollect(DjRadio channel) {
        final boolean collect = !showCollected;
        MultiThreadingUtil.runAsync(() -> {
            boolean ok = false;
            try {
                ok = CloudMusicApi.broadcastCollect(channel.getId(), collect).toJsonObject() != null;
            } catch (Throwable ignored) {
            }
            final boolean success = ok;
            MultiThreadingUtil.runOnMainThread(() -> {
                DownloadDynamicIsland.showModelOperationResult("广播电台收藏",
                        success
                                ? (collect ? "已收藏「" : "已取消收藏「") + channel.displayName() + "」"
                                : "收藏请求失败",
                        success);
                if (success && showCollected) load();
            });
        });
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value == null || value.isEmpty() ? "0" : value.trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
}
