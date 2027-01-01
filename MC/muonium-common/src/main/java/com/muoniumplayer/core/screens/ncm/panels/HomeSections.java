package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.motion.WidgetFeedback;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.DailyRecommendService;
import com.muoniumplayer.core.ncm.music.ListeningStats;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.Location;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * SPlayer 主页（{@code pages/Home.vue}）的各个板块。它们都是主页网格里<b>占满一整行</b>的子项：
 * 网格是横向填充的 {@link ScrollPanel}，宽度等于视口宽的子项自己占一行，后面的歌单卡片自动换行。
 * 所以这些板块和卡片一起滚动，与 SPlayer 整页滚动一致。
 *
 * <p>板块高度会随数据变化（每日推荐到货、反复聆听从空变满），变化时让网格的布局签名失效。</p>
 */
final class HomeSections {

    /** 板块之间的竖向留白（SPlayer {@code gap-6} 减去网格自己的行距）。 */
    static final double SECTION_GAP = SPlayerStyle.px(8);

    private HomeSections() {
    }

    /** 所有板块的共同骨架：宽度跟视口走，高度变了就让网格重排。 */
    abstract static class Section extends Panel {
        private final ScrollPanel container;
        private double lastHeight = -1;

        Section(ScrollPanel container) {
            this.container = container;
            this.setBeforeRenderCallback(() -> {
                double width = Math.max(1.0, container.getWidth());
                double height = this.measure(width);
                if (Math.abs(height - this.lastHeight) > .01 || Math.abs(width - this.getWidth()) > .01) {
                    this.setBounds(width, height);
                    this.lastHeight = height;
                    container.invalidateLayout();
                }
            });
        }

        /** 这一帧的高度（含板块下方的留白）。 */
        abstract double measure(double width);

        boolean neutral() {
            return false;
        }

        boolean needsPointer(double x, double y) {
            return isClickable() && testHovered(x, y);
        }

        static boolean resting(float[] levels) {
            for (float level : levels) if (level > 0) return false;
            return true;
        }

        /** 首帧前就给出尺寸，网格第一次排版就不错位。 */
        Section primeSize() {
            double width = Math.max(1.0, this.container.getWidth());
            this.setBounds(width, this.measure(width));
            this.lastHeight = this.getHeight();
            return this;
        }
    }

    // ------------------------------------------------------------------
    // 问候 + 收听统计
    // ------------------------------------------------------------------

    /**
     * 页头：左侧 {@code text-3xl font-bold} 的标题与 {@code text-sm text-on-surface-variant/70} 的副标题；
     * 默认主页右侧是三个数（本周时长、新增收藏、连续收听），各自 {@code text-2xl font-bold} 数值 +
     * {@code text-sm} 单位 + {@code text-xs /50} 说明，右对齐。
     */
    static final class Greeting extends Section {
        @Override boolean neutral() {
            return entrance.complete() && (!stats || getWidth() < SPlayerStyle.px(510)
                    || SPlayerStyle.frameNanos() < refreshStatsAt);
        }

        private final PlayerEntrance entrance;
        private final Supplier<String> title;
        private final Supplier<String> subtitle;
        private final boolean stats;
        private final String[][] items = {{"", "h", "本周时长"}, {"", "首", "新增收藏"}, {"", "天", "连续收听"}};
        private long refreshStatsAt;

        Greeting(ScrollPanel container, PlayerEntrance entrance, Supplier<String> title,
                 Supplier<String> subtitle, boolean stats) {
            super(container);
            this.entrance = entrance;
            this.title = title;
            this.subtitle = subtitle;
            this.stats = stats;
            this.setClickable(false);
        }

        @Override
        double measure(double width) {
            double height = SPlayerStyle.px(8) + SPlayerStyle.px(36);
            if (this.subtitle != null) height += SPlayerStyle.px(8) + SPlayerStyle.px(20);
            return height + SECTION_GAP;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            double x = this.getX();
            double top = this.getY() + SPlayerStyle.px(8);
            double statsWidth = 0;
            if (this.stats && getWidth() >= SPlayerStyle.px(510)) statsWidth = this.renderStats(x + this.getWidth(), top, alpha);
            double available = Math.max(1, getWidth() - statsWidth - SPlayerStyle.px(24));
            entrance.heading(SPlayerStyle.pageTitle(), title.get(), x, top + SPlayerStyle.px(18),
                    available, alpha, 0, .62);
            if (subtitle != null) {
                entrance.line(SPlayerStyle.textSm(false), subtitle.get(), x, top + SPlayerStyle.px(54),
                        available, SPlayerStyle.onSurfaceVariant(), .84f * alpha, .19, .78);
            }
        }

        /** 从右往左画三个统计，返回占掉的宽度。 */
        private double renderStats(double right, double top, float alpha) {
            long now = SPlayerStyle.frameNanos();
            if (refreshStatsAt == 0 || now >= refreshStatsAt) {
                items[0][0] = formatHours(ListeningStats.weekListenHours());
                items[1][0] = String.valueOf(ListeningStats.weekNewLikes());
                items[2][0] = String.valueOf(ListeningStats.streakDays());
                refreshStatsAt = now + 1_000_000_000L;
            }
            CFontRenderer valueFont = SPlayerStyle.text2xl();
            CFontRenderer unitFont = SPlayerStyle.textSm(false);
            CFontRenderer labelFont = SPlayerStyle.textXs(false);
            double gap = SPlayerStyle.px(24);
            double cursor = right;
            for (int index = items.length - 1; index >= 0; index--) {
                String[] item = items[index];
                double valueWidth = valueFont.getStringWidthD(item[0]);
                double unitWidth = unitFont.getStringWidthD(item[1]);
                double labelWidth = labelFont.getStringWidthD(item[2]);
                double blockWidth = Math.max(valueWidth + SPlayerStyle.px(2) + unitWidth, labelWidth);
                double blockRight = cursor;
                double delay = .11 * index;
                float level = entrance.phase(.08 + delay, .62 + delay);
                double row = top + PlayerEntrance.lift(level);
                double valueCenter = row + SPlayerStyle.px(16);
                SPlayerStyle.text(unitFont, item[1], blockRight - unitWidth, valueCenter + SPlayerStyle.px(3), 0,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), 1.0, alpha * level));
                SPlayerStyle.text(valueFont, item[0], blockRight - unitWidth - SPlayerStyle.px(2) - valueWidth,
                        valueCenter, 0, SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha * level));
                entrance.line(labelFont, item[2], blockRight - labelWidth, top + SPlayerStyle.px(42), 0,
                        SPlayerStyle.onSurfaceVariant(), .74f * alpha, .24 + delay, .78 + delay);
                cursor -= blockWidth + gap;
            }
            return right - cursor - gap;
        }

        private static String formatHours(double hours) {
            return String.format(Locale.ROOT, "%.1f", hours);
        }
    }

    /** SPlayer 的问候语：按当前时段 + 账号昵称。 */
    static String greeting(MusicPlatform platform) {
        int hour = LocalTime.now().getHour();
        String period = hour < 5 ? "夜深了" : hour < 11 ? "早上好" : hour < 13 ? "中午好" : hour < 18 ? "下午好" : "晚上好";
        String name = MusicServices.isLoggedIn(platform) ? MusicServices.getAccountName(platform) : null;
        return name == null || name.trim().isEmpty() ? period : period + "，" + name;
    }

    // ------------------------------------------------------------------
    // 每日推荐大卡
    // ------------------------------------------------------------------

    /**
     * 每日推荐（SPlayer 主页 Hero）：{@code SCard radius=xl p-4}，左侧 {@code size-32 rounded-lg} 封面，
     * 中间标签/标题/副标题/两颗按钮，宽面板时右侧一列 {@code w-80 border-l} 的前四首预览。
     * 没有数据（音源不支持、没登录、还没取到）时整块收成 0 高，不占位。
     */
    static final class DailyHero extends Section {
        private final MusicPlatform platform;
        private DailyRecommendService.Mix current;
        private final PlayerEntrance copy = new PlayerEntrance();
        private final SPlayerButton play;
        private final SPlayerButton queue;
        private static final String[] PREVIEW_NUMBERS = {"01", "02", "03", "04"};
        private final RoundedImageWidget cover;

        @Override boolean neutral() {
            return current != null && copy.complete()
                    && !play.hasPointerFeedback() && !queue.hasPointerFeedback();
        }

        @Override boolean needsPointer(double x, double y) {
            return isHovered(x, y, play.getX(), play.getY(), play.getWidth(), play.getHeight())
                    || isHovered(x, y, queue.getX(), queue.getY(), queue.getWidth(), queue.getHeight());
        }

        DailyHero(ScrollPanel container, MusicPlatform platform) {
            super(container);
            this.platform = platform;
            current = DailyRecommendService.peek(platform);
            this.cover = new RoundedImageWidget(() -> {
                Music first = current == null ? null : current.coverTrack();
                return first == null ? null : first.getCoverLocation();
            }, 0, 0, 0, 0);
            this.cover.fadeIn();
            this.cover.setLinearFilter(true);
            this.cover.setClickable(false);
            this.addChild(this.cover);

            this.play = SPlayerButton.pill(SPlayerIcons.PLAY, "立即播放", SPlayerButton.Variant.PRIMARY)
                    .iconSize(SPlayerStyle.px(14)).font(SPlayerStyle.textSm(false));
            this.play.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                DailyRecommendService.Mix mix = DailyRecommendService.peek(this.platform);
                if (mix != null && !mix.getTracks().isEmpty()) CloudMusic.play(new ArrayList<>(mix.getTracks()), 0);
                return true;
            });
            this.queue = SPlayerButton.pill(SPlayerIcons.PLUS, "添加到队列", SPlayerButton.Variant.SECONDARY)
                    .iconSize(SPlayerStyle.px(14)).font(SPlayerStyle.textSm(false));
            this.queue.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                DailyRecommendService.Mix mix = DailyRecommendService.peek(this.platform);
                if (mix == null) return true;
                CloudMusic.playNextBatch(mix.getTracks());
                return true;
            });
            this.addChild(this.play, this.queue);
        }

        /** The host samples once before layout, even when the page will reuse pixels. */
        boolean refresh() {
            DailyRecommendService.Mix next = DailyRecommendService.peek(platform);
            if (next == current) return false;
            current = next;
            copy.restart();
            return true;
        }

        boolean available() {
            return current != null;
        }

        private double cardHeight() {
            return SPlayerStyle.px(16) * 2 + SPlayerStyle.px(128);
        }

        @Override
        double measure(double width) {
            return current == null ? 0.0 : this.cardHeight() + SECTION_GAP;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            DailyRecommendService.Mix mix = current;
            boolean visible = mix != null;
            this.cover.setHidden(!visible);
            this.play.setHidden(!visible);
            this.queue.setHidden(!visible);
            if (!visible) return;
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            double width = this.getWidth();
            double height = this.cardHeight();
            SPlayerStyle.card(x, y, width, height, SPlayerStyle.RADIUS_XL, 0f, alpha);

            double pad = SPlayerStyle.px(16);
            double coverSize = SPlayerStyle.px(128);
            Music first = mix.coverTrack();
            requestCover(first, true);
            if (TextureManager.getInstance().getTexture(first.getCoverLocation()) == null) {
                SPlayerStyle.fill(x + pad, y + pad, coverSize, coverSize, SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
            }
            this.cover.setBounds(pad, pad, coverSize, coverSize);
            this.cover.setRadius(SPlayerStyle.RADIUS_LG);

            boolean preview = width >= SPlayerStyle.px(900);
            double previewWidth = preview ? SPlayerStyle.px(320) : 0;
            double infoX = x + pad + coverSize + SPlayerStyle.px(16);
            double infoWidth = width - (infoX - x) - pad - (preview ? previewWidth + SPlayerStyle.px(16) : 0);
            double centerY = y + height * .5;

            // STag（small round default）：「每日推荐」。
            CFontRenderer tagFont = SPlayerStyle.textXs(false);
            String tag = "每日推荐";
            double tagHeight = SPlayerStyle.px(20);
            double tagWidth = tagFont.getStringWidthD(tag) + SPlayerStyle.px(14);
            double tagY = centerY - SPlayerStyle.px(48);
            SPlayerStyle.fill(infoX, tagY, tagWidth, tagHeight, tagHeight * .5,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .10, alpha));
            SPlayerStyle.text(tagFont, tag, infoX + SPlayerStyle.px(7), tagY + tagHeight * .5, 0,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .85, alpha));

            copy.advance();
            copy.heading(SPlayerStyle.textXl(), mix.title(), infoX, centerY - SPlayerStyle.px(12), infoWidth,
                    alpha, .04, .71);
            copy.line(SPlayerStyle.textSm(false), mix.subtitle(), infoX, centerY + SPlayerStyle.px(14), infoWidth,
                    SPlayerStyle.onSurfaceVariant(), .70f * alpha, .25, .92);

            double buttonHeight = SPlayerStyle.px(30);
            double buttonY = centerY + SPlayerStyle.px(30) - y;
            double playWidth = this.play.preferredWidth(buttonHeight);
            this.play.setBounds(infoX - x, buttonY, playWidth, buttonHeight);
            this.queue.setBounds(infoX - x + playWidth + SPlayerStyle.px(8), buttonY,
                    this.queue.preferredWidth(buttonHeight), buttonHeight);

            if (preview) {
                double listX = x + width - pad - previewWidth;
                SPlayerStyle.line(listX, y + pad, listX, y + height - pad, SPlayerStyle.px(1),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
                List<Music> tracks = mix.getTracks();
                int rows = Math.min(PREVIEW_NUMBERS.length, tracks.size());
                double rowHeight = (height - pad * 2) / 4.0;
                CFontRenderer noFont = SPlayerStyle.textXs(false);
                CFontRenderer nameFont = SPlayerStyle.textSm(false);
                for (int index = 0; index < rows; index++) {
                    Music track = tracks.get(index);
                    float row = copy.phase(.16 + index * .10, .70 + index * .10);
                    float rowAlpha = alpha * row;
                    double rowCenter = y + pad + rowHeight * (index + .5) + PlayerEntrance.lift(row);
                    double cursor = listX + SPlayerStyle.px(16);
                    SPlayerStyle.text(noFont, PREVIEW_NUMBERS[index], cursor, rowCenter, 0,
                            SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .35, rowAlpha));
                    cursor += SPlayerStyle.px(20) + SPlayerStyle.px(10);
                    String artist = track.getArtistsName();
                    double artistWidth = Math.min(SPlayerStyle.px(96), noFont.getStringWidthD(artist == null ? "" : artist));
                    double right = listX + previewWidth;
                    SPlayerStyle.text(noFont, artist, right - artistWidth, rowCenter, artistWidth + .5,
                            SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .45, rowAlpha));
                    SPlayerStyle.text(nameFont, track.getName(), cursor, rowCenter,
                            right - artistWidth - SPlayerStyle.px(10) - cursor,
                            SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, rowAlpha));
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 快捷入口
    // ------------------------------------------------------------------

    /** 一个快捷入口。 */
    private static final class QuickAction {
        final String icon;
        final String title;
        final String desc;
        final Runnable run;
        final IconGesture gesture = new IconGesture();

        QuickAction(String icon, String title, String desc, Runnable run) {
            this.icon = icon;
            this.title = title;
            this.desc = desc;
            this.run = run;
        }
    }

    /** 两排首页卡片共用布局口径。间距、标题区和末行未占用的格子不响应点击。 */
    static int cardAt(double x, double y, double width, double height, int columns, int count) {
        if (x < 0 || y < 0 || x >= width || columns <= 0 || count <= 0) return -1;
        double gap = SPlayerStyle.px(12);
        double stride = (width + gap) / columns;
        int column = (int) (x / stride);
        int row = (int) (y / (height + gap));
        int slot = row * columns + column;
        if (column >= columns || slot < 0 || slot >= count || x - column * stride >= stride - gap
                || y - row * (height + gap) >= height) return -1;
        return slot;
    }

    /** 卡片尺寸始终用排版值；短按只改变底板和图标。 */
    private static final class CardPress {
        private final WidgetFeedback.Pulse pulse = new WidgetFeedback.Pulse();
        private int slot = -1;

        void fire(int index) {
            slot = index;
            pulse.click();
        }

        void update() {
            pulse.update(false);
            if (pulse.press() == 0) slot = -1;
        }

        float level(int index) {
            return index == slot ? pulse.press() : 0;
        }

        boolean resting() {
            return slot < 0;
        }
    }

    /**
     * 快捷入口（按可用宽度排成四列、两列或单列）：每张 {@code SCard radius=xl hoverable}，
     * 左边 {@code size-9 rounded-lg bg-primary/10 text-primary} 的图标块，右边标题 + 一句说明。
     *
     * <p>入口按音源能力取舍：每日推荐只在有每日推荐接口的音源出现，私人 FM / 最近播放同理；
     * 「试试手气」始终在。SPlayer 的「心动模式」本播放器没有对应功能，这一格换成「最近播放」。</p>
     */
    static final class QuickActions extends Section {
        @Override boolean neutral() {
            for (QuickAction action : actions) if (action.gesture.moving()) return false;
            return entrance.complete() && press.resting() && !isHovering() && hovered == -1 && resting(hover);
        }

        private final List<QuickAction> actions = new ArrayList<>();
        private final float[] hover;
        private final CardPress press = new CardPress();
        private int hovered = -1;

        private final PlayerEntrance entrance;

        QuickActions(ScrollPanel container, MusicPlatform platform, PlayerEntrance entrance) {
            super(container);
            this.entrance = entrance;
            this.setShouldOverrideMouseCursor(true);
            this.actions.add(new QuickAction(SPlayerIcons.DICES, "试试手气", "随机播放一首", () -> playLucky(platform)));
            if (DailyRecommendService.supports(platform)) {
                this.actions.add(new QuickAction(SPlayerIcons.CALENDAR_DAYS, "每日推荐", "每天为你精选",
                        () -> openDaily(platform)));
            }
            Supplier<PlayList> recent = recentLoader(platform);
            this.actions.add(new QuickAction(SPlayerIcons.HISTORY, "最近播放", "本机收听记录",
                    () -> openRecent(platform, recent)));
            if (platform == MusicPlatform.NETEASE || platform == MusicPlatform.QQ
                    || platform == MusicPlatform.KUGOU || platform == MusicPlatform.QISHUI) {
                this.actions.add(new QuickAction(SPlayerIcons.RADIO, "私人 FM", "为你不停推荐",
                        () -> NCMScreen.getInstance().setCurrentPanel(new PersonalFmPanel())));
            }
            this.hover = new float[this.actions.size()];
            useClickBounds();
            this.setOnClickCallback((x, y, button) -> {
                int slot = cardAt(x, y, getWidth(), cardHeight(), columns(getWidth()), actions.size());
                if (button != 0 || slot < 0) return false;
                press.fire(slot);
                QuickAction action = actions.get(slot);
                if (SPlayerIcons.DICES.equals(action.icon)) action.gesture.fire();
                else action.gesture.fireBriefly();
                boolean qishui = platform == MusicPlatform.QISHUI;
                String row = switch (action.icon) {
                    case SPlayerIcons.HISTORY -> qishui ? "nav:qishui-recent" : "nav:recent";
                    case SPlayerIcons.RADIO -> qishui ? "nav:qishui-fm" : "nav:fm";
                    case SPlayerIcons.CALENDAR_DAYS -> "nav:daily";
                    default -> null;
                };
                NavigateBar bar = NCMScreen.getInstance().getPlaylistsPanel();
                if (bar != null && row != null) bar.openShortcut(row, action.run);
                else action.run.run();
                return true;
            });
        }

        @Override
        public void finishTransientAnimations() {
            for (QuickAction action : actions) action.gesture.reset();
            super.finishTransientAnimations();
        }

        private double cardHeight() {
            return SPlayerStyle.px(12) * 2 + SPlayerStyle.px(36);
        }

        @Override
        double measure(double width) {
            int columns = columns(width);
            int rows = (actions.size() + columns - 1) / columns;
            return rows * cardHeight() + (rows - 1) * SPlayerStyle.px(12) + SECTION_GAP;
        }

        private int columns(double width) {
            return width >= SPlayerStyle.px(656) ? 4 : width >= SPlayerStyle.px(320) ? 2 : 1;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            int count = this.actions.size();
            double gap = SPlayerStyle.px(12);
            int columns = columns(getWidth());
            double cardWidth = (this.getWidth() - gap * (columns - 1)) / columns;
            double height = this.cardHeight();
            press.update();
            hovered = cardAt(mouseX - getX(), mouseY - getY(), getWidth(), height, columns, count);
            for (int index = 0; index < count; index++) {
                QuickAction action = this.actions.get(index);
                double delay = .10 + .21 * index / Math.max(1, count - 1);
                float reveal = entrance.phase(delay, delay + .46);
                float alpha = getAlpha() * (.25f + .75f * reveal);
                double x = this.getX() + (index % columns) * (cardWidth + gap);
                double y = this.getY() + (index / columns) * (height + gap);
                boolean over = hovered == index;
                this.hover[index] = SPlayerStyle.approach(this.hover[index], over ? 1f : 0f);
                float down = press.level(index);
                double inset = SPlayerStyle.px(1.6) * down;
                SPlayerStyle.card(x + inset, y + inset, cardWidth - inset * 2, height - inset * 2,
                        SPlayerStyle.RADIUS_XL, this.hover[index], alpha);
                // 底板和命中区固定；图标与两行文字依次上浮。
                y += PlayerEntrance.lift(reveal) * .7;
                double box = SPlayerStyle.px(32 + 4 * reveal + 2 * hover[index] - 4 * down);
                double boxX = x + SPlayerStyle.px(34) - box * .5;
                double boxY = y + (height - box) * .5;
                SPlayerStyle.fill(boxX, boxY, box, box, SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.a(SPlayerStyle.primary(), .10 + .08 * hover[index] + .12 * down, alpha));
                action.gesture.draw(action.icon, boxX + box * .5, boxY + box * .5, box * (20.0 / 36),
                        SPlayerStyle.a(SPlayerStyle.primary(), 1, alpha), hover[index], down);
                double textX = x + SPlayerStyle.px(64 + 2 * hover[index] - down);
                double textWidth = Math.max(1, x + cardWidth - SPlayerStyle.px(12) - textX);
                double center = getY() + (index / columns) * (height + gap) + height * .5;
                entrance.line(SPlayerStyle.textSm(true), action.title, textX, center - SPlayerStyle.px(9),
                        textWidth, SPlayerStyle.onSurface(), getAlpha(), delay + .06, delay + .55);
                entrance.line(SPlayerStyle.textXs(false), action.desc, textX, center + SPlayerStyle.px(10),
                        textWidth, SPlayerStyle.onSurfaceVariant(), .72f * getAlpha(), delay + .18, delay + .69);
            }
        }

        /** 试试手气：从「反复聆听」与今天的每日推荐里随机挑一首。两边都空时给一句提示，不静默。 */
        private static void playLucky(MusicPlatform platform) {
            List<Music> pool = new ArrayList<>();
            for (ListeningStats.TrackRecord record : ListeningStats.topTracks(60)) pool.add(record.getMusic());
            DailyRecommendService.Mix mix = DailyRecommendService.peek(platform);
            if (mix != null) pool.addAll(mix.getTracks());
            if (pool.isEmpty()) {
                DownloadDynamicIsland.showModelOperationResult("试试手气", "还没有可以随机的歌曲，先去听几首吧", false);
                return;
            }
            Music pick = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
            List<Music> single = new ArrayList<>();
            single.add(pick);
            CloudMusic.play(single, 0);
        }

        /** 每日推荐：有现成的就直接开歌曲列表页，没有就先取再开（酷狗走它自己的每日推荐页）。 */
        private static void openDaily(MusicPlatform platform) {
            if (platform == MusicPlatform.KUGOU) {
                NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                        "每日推荐", SPlayerIcons.MUSIC, "酷狗每日推荐暂无内容",
                        NeteaseDiscoveryPanel::loadKuGouDailyPlaylist));
                return;
            }
            DailyRecommendService.Mix mix = DailyRecommendService.peek(platform);
            if (mix != null) {
                NeteaseDiscoveryPanel.openSongs("每日推荐", new ArrayList<>(mix.getTracks()));
                return;
            }
            if (!MusicServices.isLoggedIn(platform)) {
                DownloadDynamicIsland.showModelOperationResult("每日推荐", "登录后才有每日推荐", false);
                NCMScreen.getInstance().openAccountManager();
                return;
            }
            DailyRecommendService.ensureLoaded(platform, () -> {
                DailyRecommendService.Mix ready = DailyRecommendService.peek(platform);
                if (ready != null) NeteaseDiscoveryPanel.openSongs("每日推荐", new ArrayList<>(ready.getTracks()));
            });
        }

        private static void openRecent(MusicPlatform platform,
                                       Supplier<PlayList> remoteFallback) {
            List<ListeningStats.TrackRecord> local = ListeningStats.recentTracks(platform, 30);
            if (!local.isEmpty()) {
                List<Music> tracks = new ArrayList<>(local.size());
                for (ListeningStats.TrackRecord record : local) tracks.add(record.getMusic());
                NeteaseDiscoveryPanel.openSongs("本机最近播放", tracks);
                return;
            }
            if (remoteFallback != null) {
                NCMScreen.getInstance().setCurrentPanel(PlaylistPanel.async(
                        "最近播放", SPlayerIcons.HISTORY, "暂无最近播放记录或登录状态已失效", remoteFallback));
            }
        }

        private static Supplier<PlayList> recentLoader(MusicPlatform platform) {
            if (platform == MusicPlatform.NETEASE) return NeteaseDiscoveryPanel::loadRecentSongsPlaylist;
            if (platform == MusicPlatform.KUGOU) return NeteaseDiscoveryPanel::loadKuGouRecentSongsPlaylist;
            if (platform == MusicPlatform.QISHUI) return NeteaseDiscoveryPanel::loadQishuiRecentSongsPlaylist;
            return null;
        }
    }

    // ------------------------------------------------------------------
    // 反复聆听
    // ------------------------------------------------------------------

    /**
     * 反复聆听（{@code grid-cols-3 gap-3}）：播放次数最多的六首。每张 {@code SCard size=small radius=xl}：
     * 序号、{@code size-12 rounded-lg} 封面（悬停压暗出播放键）、歌名/歌手、右侧「播放 N 次」。
     * 一首都没有时是一块虚线框空状态。点哪张就从那一首开始播这六首。
     */
    static final class RepeatListening extends Section {
        @Override boolean neutral() {
            return entrance.complete() && press.resting() && !isHovering() && hovered == -1 && resting(hover) && System.currentTimeMillis() - refreshedAt <= 5_000L;
        }

        private static final int LIMIT = 6;

        private int columns(double width) {
            return width >= SPlayerStyle.px(636) ? 3 : width >= SPlayerStyle.px(420) ? 2 : 1;
        }

        private final DashedBorder emptyBorder = new DashedBorder();
        private final RoundedImageWidget[] covers = new RoundedImageWidget[LIMIT];
        private final float[] hover = new float[LIMIT];
        private List<ListeningStats.TrackRecord> records = new ArrayList<>();
        private final CardPress press = new CardPress();
        private int hovered = -1;
        private long refreshedAt;

        private final PlayerEntrance entrance;

        RepeatListening(ScrollPanel container, PlayerEntrance entrance) {
            super(container);
            this.entrance = entrance;
            this.setShouldOverrideMouseCursor(true);
            for (int index = 0; index < LIMIT; index++) {
                final int slot = index;
                RoundedImageWidget cover = new RoundedImageWidget(() -> {
                    List<ListeningStats.TrackRecord> current = this.records;
                    return slot < current.size() ? current.get(slot).getMusic().getSmallCoverLocation() : null;
                }, 0, 0, 0, 0);
                cover.fadeIn();
                cover.setLinearFilter(true);
                cover.setClickable(false);
                this.covers[index] = cover;
                this.addChild(cover);
            }
            useClickBounds();
            this.setOnClickCallback((x, y, button) -> {
                int slot = cardAt(x, y - headerHeight(), getWidth(), cardHeight(), columns(getWidth()), records.size());
                if (button != 0 || slot < 0) return false;
                List<Music> tracks = new ArrayList<>();
                for (ListeningStats.TrackRecord record : this.records) tracks.add(record.getMusic());
                press.fire(slot);
                CloudMusic.play(tracks, slot);
                return true;
            });
            this.refresh();
        }

        /** 每隔几秒重读一次统计：听完一首回到主页，计数会自己涨上去。 */
        private void refresh() {
            this.refreshedAt = System.currentTimeMillis();
            this.records = ListeningStats.topTracks(LIMIT);
        }

        private double headerHeight() {
            return SPlayerStyle.px(28) + SPlayerStyle.px(2) + SPlayerStyle.px(16) + SPlayerStyle.px(12);
        }

        private double cardHeight() {
            return SPlayerStyle.px(8) * 2 + SPlayerStyle.px(48);
        }

        @Override
        double measure(double width) {
            if (System.currentTimeMillis() - this.refreshedAt > 5_000L) this.refresh();
            int count = this.records.size();
            int rows = (count + columns(width) - 1) / columns(width);
            double body = count == 0 ? SPlayerStyle.px(120)
                    : rows * this.cardHeight() + (rows - 1) * SPlayerStyle.px(12);
            return this.headerHeight() + body + SECTION_GAP;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            double x = this.getX();
            double y = this.getY();
            List<ListeningStats.TrackRecord> current = this.records;
            sectionTitle(entrance, .25, x, y, "反复聆听",
                    current.isEmpty() ? "听得越多，这里越懂你" : "你最常听的 " + current.size() + " 首歌", alpha);
            double top = y + this.headerHeight();
            press.update();
            this.hovered = -1;
            if (current.isEmpty()) {
                for (RoundedImageWidget cover : this.covers) cover.setHidden(true);
                double height = SPlayerStyle.px(120);
                this.emptyBorder.draw(x, top, this.getWidth(), height, SPlayerStyle.RADIUS_XL,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .12, alpha));
                float mark = entrance.phase(.34, .83);
                SPlayerIcons.draw(SPlayerIcons.HEADPHONES, x + getWidth() * .5,
                        top + height * .5 - SPlayerStyle.px(12) + PlayerEntrance.lift(mark),
                        SPlayerStyle.px(23 + 5 * mark), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .70 * mark, alpha));
                CFontRenderer font = SPlayerStyle.textSm(false);
                String hint = "开始听歌后，这里会出现你最常听的歌";
                entrance.line(font, hint, x + (getWidth() - font.getStringWidthD(hint)) * .5,
                        top + height * .5 + SPlayerStyle.px(16), 0, SPlayerStyle.onSurfaceVariant(), .70f * alpha, .46, 1);
                return;
            }
            double gap = SPlayerStyle.px(12);
            int columns = columns(getWidth());
            double cardWidth = (this.getWidth() - gap * (columns - 1)) / columns;
            double cardHeight = this.cardHeight();
            hovered = cardAt(mouseX - x, mouseY - top, getWidth(), cardHeight, columns, current.size());
            for (int index = 0; index < LIMIT; index++) {
                RoundedImageWidget cover = this.covers[index];
                if (index >= current.size()) {
                    cover.setHidden(true);
                    continue;
                }
                cover.setHidden(false);
                Music music = current.get(index).getMusic();
                int column = index % columns;
                int row = index / columns;
                double cx = x + column * (cardWidth + gap);
                double cy = top + row * (cardHeight + gap);
                boolean over = hovered == index;
                this.hover[index] = SPlayerStyle.approach(this.hover[index], over ? 1f : 0f);
                SPlayerStyle.card(cx, cy, cardWidth, cardHeight, SPlayerStyle.RADIUS_XL, this.hover[index], alpha);
                if (press.level(index) > 0) {
                    SPlayerStyle.fill(cx, cy, cardWidth, cardHeight, SPlayerStyle.RADIUS_XL,
                            SPlayerStyle.a(SPlayerStyle.primary(), .16 * press.level(index), alpha));
                }

                double cursor = cx + SPlayerStyle.px(12);
                double centerY = cy + cardHeight * .5;
                CFontRenderer noFont = SPlayerStyle.textSm(true);
                String no = String.format(Locale.ROOT, "%02d", index + 1);
                SPlayerStyle.text(noFont, no, cursor + (SPlayerStyle.px(20) - noFont.getStringWidthD(no)) * .5, centerY, 0,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .56, alpha));
                cursor += SPlayerStyle.px(20) + SPlayerStyle.px(12);

                double coverSize = SPlayerStyle.px(48);
                requestCover(music, false);
                if (TextureManager.getInstance().getTexture(music.getSmallCoverLocation()) == null) {
                    SPlayerStyle.fill(cursor, centerY - coverSize * .5, coverSize, coverSize, SPlayerStyle.RADIUS_LG,
                            SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
                }
                cover.setBounds(cursor - x, centerY - coverSize * .5 - y, coverSize, coverSize);
                cover.setRadius(SPlayerStyle.RADIUS_LG);
                double coverX = cursor;
                cursor += coverSize + SPlayerStyle.px(12);

                CFontRenderer countFont = SPlayerStyle.textXs(false);
                String count = "播放 " + current.get(index).getCount() + " 次";
                boolean showCount = cardWidth > SPlayerStyle.px(260);
                double countWidth = showCount ? countFont.getStringWidthD(count) : 0;
                double right = cx + cardWidth - SPlayerStyle.px(12);
                if (showCount) {
                    SPlayerStyle.text(countFont, count, right - countWidth, centerY, 0,
                            SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .45, alpha));
                }
                double textWidth = right - countWidth - (showCount ? SPlayerStyle.px(12) : 0) - cursor;
                double delay = .30 + .03 * index;
                entrance.line(SPlayerStyle.textSm(false), music.getName(), cursor, centerY - SPlayerStyle.px(9),
                        textWidth, SPlayerStyle.onSurface(), alpha, delay, delay + .44);
                entrance.line(SPlayerStyle.textXs(false), music.getArtistsName(), cursor, centerY + SPlayerStyle.px(10),
                        textWidth, SPlayerStyle.onSurfaceVariant(), .72f * alpha, delay + .11, delay + .55);
                // 悬停播放遮罩画在封面之上：交给 afterRenderChildren，这里只记下位置。
                this.overlayX[index] = coverX;
                this.overlayY[index] = centerY - coverSize * .5;
            }
        }

        private final double[] overlayX = new double[LIMIT];
        private final double[] overlayY = new double[LIMIT];

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            float alpha = this.getAlpha();
            double coverSize = SPlayerStyle.px(48);
            for (int index = 0; index < Math.min(LIMIT, this.records.size()); index++) {
                if (this.hover[index] <= .01f) continue;
                SPlayerStyle.fill(this.overlayX[index], this.overlayY[index], coverSize, coverSize, SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.a(0x000000, .45 * this.hover[index], alpha));
                SPlayerIcons.draw(SPlayerIcons.PLAY, this.overlayX[index] + coverSize * .5, this.overlayY[index] + coverSize * .5,
                        SPlayerStyle.px(16 + 4 * hover[index] - 3 * press.level(index)),
                        SPlayerStyle.a(0xFFFFFF, this.hover[index], alpha), true);
            }
        }
    }

    // ------------------------------------------------------------------
    // 歌单网格的标题
    // ------------------------------------------------------------------

    /** 歌单网格上方的标题行（{@code text-lg font-semibold} + {@code text-xs /50} 副标题）。 */
    static final class GridTitle extends Section {
        private final PlayerEntrance entrance;
        @Override boolean neutral() { return entrance.complete(); }

        private final Supplier<String> title;
        private final Supplier<String> subtitle;

        GridTitle(ScrollPanel container, PlayerEntrance entrance, Supplier<String> title, Supplier<String> subtitle) {
            super(container);
            this.entrance = entrance;
            this.title = title;
            this.subtitle = subtitle;
            this.setClickable(false);
        }

        @Override
        double measure(double width) {
            return SPlayerStyle.px(28) + SPlayerStyle.px(2) + SPlayerStyle.px(16);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            sectionTitle(entrance, .38, this.getX(), this.getY(), this.title.get(), this.subtitle.get(), this.getAlpha());
        }
    }

    // ------------------------------------------------------------------
    // 共用画法
    // ------------------------------------------------------------------

    /** 板块标题：{@code text-lg font-semibold} 标题 + {@code mt-0.5 text-xs text-on-surface-variant/50} 副标题。 */
    private static void sectionTitle(PlayerEntrance entrance, double delay, double x, double y,
                                     String title, String subtitle, float alpha) {
        entrance.heading(SPlayerStyle.sectionHeading(), title, x, y + SPlayerStyle.px(14), 0,
                alpha, delay, delay + .47);
        entrance.line(SPlayerStyle.textXs(false), subtitle, x, y + SPlayerStyle.px(38), 0,
                SPlayerStyle.onSurfaceVariant(), .72f * alpha, delay + .13, delay + .62);
    }

    /** 空状态只保留当前一组坐标。每四个 float 是一条独立线段，边与边之间不连线。 */
    static final class DashedBorder {
        private double x, y, width, height, radius;
        private float[] segments;

        void draw(double x, double y, double width, double height, double radius, int argb) {
            SPlayerStyle.drawSegments(geometry(x, y, width, height, radius), SPlayerStyle.px(1), argb);
        }

        float[] geometry(double x, double y, double width, double height, double radius) {
            if (segments != null && this.x == x && this.y == y && this.width == width
                    && this.height == height && this.radius == radius) return segments;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.radius = radius;
            double dash = SPlayerStyle.px(6);
            double step = dash + SPlayerStyle.px(4);
            double inset = SPlayerStyle.px(1) * .5;
            int columns = Math.max(0, (int) Math.ceil((width - radius * 2) / step));
            int rows = Math.max(0, (int) Math.ceil((height - radius * 2) / step));
            int length = (columns + rows) * 8;
            if (segments == null || segments.length != length) segments = new float[length];
            for (int i = 0; i < columns; i++) {
                double start = x + radius + i * step;
                double end = Math.min(start + dash, x + width - radius);
                line(i * 8, start, y + inset, end, y + inset);
                line(i * 8 + 4, start, y + height - inset, end, y + height - inset);
            }
            for (int i = 0; i < rows; i++) {
                double start = y + radius + i * step;
                double end = Math.min(start + dash, y + height - radius);
                line((columns + i) * 8, x + inset, start, x + inset, end);
                line((columns + i) * 8 + 4, x + width - inset, start, x + width - inset, end);
            }
            return segments;
        }

        private void line(int offset, double x1, double y1, double x2, double y2) {
            segments[offset] = (float) x1;
            segments[offset + 1] = (float) y1;
            segments[offset + 2] = (float) x2;
            segments[offset + 3] = (float) y2;
        }
    }

    /** 封面请求的重试间隔：下载失败后闸门会放开，不节流的话每帧都会重发一次请求。 */
    private static final long COVER_RETRY_MILLIS = 20_000L;
    private static final int COVER_REQUEST_MEMORY = 256;
    private static final java.util.LinkedHashMap<Location, Long> COVER_REQUESTS = new java.util.LinkedHashMap<>();

    /** 曲目封面按需请求（大图走 256、小图走 64，与曲目行、正在播放的口径一致）；同一张 20 秒内只发一次。 */
    static void requestCover(Music music, boolean large) {
        if (music == null) return;
        Location location = large ? music.getCoverLocation() : music.getSmallCoverLocation();
        if (TextureManager.getInstance().getTexture(location) != null) return;
        long now = System.currentTimeMillis();
        Long last = COVER_REQUESTS.get(location);
        if (last != null && now - last < COVER_RETRY_MILLIS) return;
        String url = music.getCoverUrl(large ? 256 : 64);
        if (url == null || url.trim().isEmpty()) return;
        COVER_REQUESTS.remove(location);
        COVER_REQUESTS.put(location, now);
        if (COVER_REQUESTS.size() > COVER_REQUEST_MEMORY) {
            COVER_REQUESTS.remove(COVER_REQUESTS.keySet().iterator().next());
        }
        if (large) {
            // 大图就是「正在播放」用的那张纹理（同一个 Location），必须交给封面服务：
            // 自己下载只会装纹理、不提取封面色，之后点这首歌时 loadMusicCover 见纹理已在
            // 就整条跳过 —— 3D 歌词渐变与频谱会整首沿用上一首的取色。
            CloudMusic.loadMusicCover(music);
            return;
        }
        Textures.downloadTextureAndLoadAsync(url, location);
    }
}
