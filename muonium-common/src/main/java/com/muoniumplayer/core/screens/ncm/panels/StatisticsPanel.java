package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ListeningStats;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Listening history rendered with the SPlayer semantic palette and local-only data. */
public final class StatisticsPanel extends NCMPanel {
    private static final int DAYS = 90;
    private static final int RANK_LIMIT = 10;
    private static final double PAGE_MARGIN = SPlayerStyle.px(20);
    private static final double SECTION_GAP = SPlayerStyle.px(16);

    private final ScrollPanel scroll = new ScrollPanel();
    private ListeningStats.StatisticsSnapshot snapshot;
    private long lastRefresh;
    private boolean requested;

    @Override
    public void onInit() {
        this.setNavigationKey("nav:stats");
        this.getChildren().clear();
        this.addChild(this.scroll);
        this.scroll.setSpacing(SECTION_GAP);
        this.scroll.setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);
        OverviewSection overview = new OverviewSection();
        ChartSection charts = new ChartSection();
        RankingSection rankings = new RankingSection();
        this.scroll.addChild(overview.primeSize(), charts.primeSize(), rankings.primeSize());
        this.scroll.setBeforeRenderCallback(() -> {
            double width = Math.max(1.0, this.getWidth() - PAGE_MARGIN * 2.0);
            double height = Math.max(1.0, this.getHeight() - SPlayerStyle.px(12) - SPlayerStyle.px(14));
            this.scroll.setBounds(PAGE_MARGIN, SPlayerStyle.px(12), width, height);
        });
        this.requestSnapshot();
        this.setBeforeRenderCallback(() -> {
            long now = System.currentTimeMillis();
            if (now - this.lastRefresh >= 5_000L) this.requestSnapshot();
        });
    }

    private void requestSnapshot() {
        if (this.requested) return;
        this.requested = true;
        ListeningStats.requestLoad(() -> MultiThreadingUtil.runAsync(() -> {
            ListeningStats.StatisticsSnapshot next = ListeningStats.snapshot(DAYS);
            MultiThreadingUtil.runOnMainThread(() -> {
                this.snapshot = next;
                this.lastRefresh = System.currentTimeMillis();
                this.requested = false;
                this.scroll.invalidateLayout();
            });
        }));
    }

    private abstract class Section extends Panel {
        private double measuredWidth = -1.0;
        private double measuredHeight;

        Section() {
            this.setClickable(false);
            this.setBeforeRenderCallback(() -> {
                double width = Math.max(1.0, scroll.getWidth());
                double height = measure(width);
                if (Math.abs(width - measuredWidth) > .5 || Math.abs(height - measuredHeight) > .5) {
                    measuredWidth = width;
                    measuredHeight = height;
                    this.setBounds(width, height);
                    scroll.invalidateLayout();
                }
            });
        }

        abstract double measure(double width);

        Section primeSize() {
            double width = Math.max(1.0, scroll.getWidth());
            this.setBounds(width, measure(width));
            measuredWidth = width;
            measuredHeight = this.getHeight();
            return this;
        }

        int alpha(int color) {
            return SPlayerStyle.a(color, 1.0, this.getAlpha());
        }
    }

    private final class OverviewSection extends Section {
        private final String[] icons = {
                SPlayerIcons.MUSIC, SPlayerIcons.DISC, SPlayerIcons.USER,
                SPlayerIcons.CLOCK, SPlayerIcons.PLAY
        };
        private final String[] labels = {
                "留存歌曲", "留存专辑", "留存歌手", "留存收听时长", "有效播放"
        };

        @Override
        double measure(double width) {
            int columns = StatisticsGeometry.overviewColumns(width);
            int rows = StatisticsGeometry.rowsFor(5, columns);
            return StatisticsGeometry.gridHeight(rows, SPlayerStyle.px(82), SPlayerStyle.px(12));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            int columns = StatisticsGeometry.overviewColumns(this.getWidth());
            double gap = SPlayerStyle.px(12);
            double cardWidth = StatisticsGeometry.cellWidth(this.getWidth(), columns, gap);
            double cardHeight = SPlayerStyle.px(82);
            ListeningStats.StatisticsSnapshot data = snapshot;
            String[] values = {
                    data == null ? "…" : Integer.toString(data.retainedTrackCount),
                    data == null ? "…" : Integer.toString(data.retainedAlbumCount),
                    data == null ? "…" : Integer.toString(data.retainedArtistCount),
                    data == null ? "…" : formatDuration(data.retainedListenSeconds),
                    data == null ? "…" : Long.toString(data.retainedPlayCount)
            };
            for (int index = 0; index < values.length; index++) {
                int col = index % columns;
                int row = index / columns;
                double x = this.getX() + col * (cardWidth + gap);
                double y = this.getY() + row * (cardHeight + gap);
                SPlayerStyle.card(x, y, cardWidth, cardHeight, SPlayerStyle.RADIUS_XL, 0f, this.getAlpha());
                SPlayerStyle.text(SPlayerStyle.text2xl(), values[index], x + SPlayerStyle.px(12),
                        y + cardHeight * .42, cardWidth - SPlayerStyle.px(24), alpha(SPlayerStyle.onSurface()));
                SPlayerStyle.text(SPlayerStyle.textXs(false), labels[index], x + SPlayerStyle.px(12),
                        y + cardHeight - SPlayerStyle.px(16), cardWidth - SPlayerStyle.px(24),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .70, this.getAlpha()));
                SPlayerIcons.draw(icons[index], x + cardWidth - SPlayerStyle.px(22),
                        y + cardHeight - SPlayerStyle.px(18), SPlayerStyle.px(36),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .14, this.getAlpha()));
            }
        }
    }

    private final class ChartSection extends Section {
        private static final int GRID = 13;
        private static final int GRID_GAP = 3;

        @Override
        double measure(double width) {
            double cardHeight = SPlayerStyle.px(218);
            int rows = StatisticsGeometry.rowsFor(3, StatisticsGeometry.chartColumns(width));
            return StatisticsGeometry.gridHeight(rows, cardHeight, SECTION_GAP);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double gap = SECTION_GAP;
            int columns = StatisticsGeometry.chartColumns(this.getWidth());
            double cardWidth = StatisticsGeometry.cellWidth(this.getWidth(), columns, gap);
            double cardHeight = SPlayerStyle.px(218);
            double[] xs = new double[3];
            double[] ys = new double[3];
            for (int index = 0; index < 3; index++) {
                int col = index % columns;
                int row = index / columns;
                xs[index] = this.getX() + col * (cardWidth + gap);
                ys[index] = this.getY() + row * (cardHeight + gap);
                SPlayerStyle.card(xs[index], ys[index], cardWidth, cardHeight,
                        SPlayerStyle.RADIUS_XL, 0f, this.getAlpha());
            }
            drawHeatmap(xs[0], ys[0], cardWidth, cardHeight);
            drawHours(xs[1], ys[1], cardWidth, cardHeight);
            drawFormats(xs[2], ys[2], cardWidth, cardHeight);
        }

        private void drawTitle(double x, double y, double width, String title, String trailing) {
            SPlayerStyle.text(SPlayerStyle.textBase(true), title, x + SPlayerStyle.px(14),
                    y + SPlayerStyle.px(20), width * .68, alpha(SPlayerStyle.onSurface()));
            if (trailing != null) {
                SPlayerStyle.text(SPlayerStyle.textXs(false), trailing,
                        x + width - SPlayerStyle.px(14) - SPlayerStyle.px(90), y + SPlayerStyle.px(20),
                        SPlayerStyle.px(90), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .58, this.getAlpha()));
            }
        }

        private void drawHeatmap(double x, double y, double width, double height) {
            drawTitle(x, y, width, "聆听足迹", "近 90 天");
            ListeningStats.StatisticsSnapshot data = snapshot;
            if (data == null) {
                centered(SPlayerIcons.CLOCK, "正在读取本机记录", x, y, width, height);
                return;
            }
            int max = 0;
            for (ListeningStats.DailyListen day : data.daily) max = Math.max(max, (int) Math.min(Integer.MAX_VALUE, day.listenedSeconds));
            double labelWidth = SPlayerStyle.px(28);
            double top = y + SPlayerStyle.px(48);
            double bottom = y + height - SPlayerStyle.px(32);
            LocalDate first = LocalDate.now().minusDays(DAYS - 1L);
            int leading = first.getDayOfWeek().getValue() % 7;
            int weekCount = (leading + DAYS + 6) / 7;
            double cell = Math.min(SPlayerStyle.px(12), Math.min((width - labelWidth - SPlayerStyle.px(28)) / weekCount,
                    (bottom - top - SPlayerStyle.px(16)) / 7.0));
            cell = Math.max(SPlayerStyle.px(5), cell);
            double gap = SPlayerStyle.px(3);
            CFontRenderer tiny = SPlayerStyle.textXs(false);
            String[] weekday = {"日", "一", "二", "三", "四", "五", "六"};
            for (int dow : new int[] {1, 3, 5}) {
                SPlayerStyle.text(tiny, weekday[dow], x + SPlayerStyle.px(6), top + (dow + .5) * (cell + gap),
                        labelWidth - SPlayerStyle.px(5), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .48, this.getAlpha()));
            }
            int previousMonth = -1;
            for (int index = 0; index < data.daily.size(); index++) {
                ListeningStats.DailyListen day = data.daily.get(index);
                int position = leading + index;
                int week = position / 7;
                int dow = position % 7;
                LocalDate date = first.plusDays(index);
                if (date.getMonthValue() != previousMonth) {
                    SPlayerStyle.text(tiny, date.getMonthValue() + "月", x + labelWidth + week * (cell + gap),
                            y + SPlayerStyle.px(39), SPlayerStyle.px(42),
                            SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .48, this.getAlpha()));
                    previousMonth = date.getMonthValue();
                }
                double ratio = max == 0 ? 0 : Math.min(1.0, day.listenedSeconds / (double) max);
                double opacity = day.listenedSeconds == 0 ? .055 : .14 + ratio * .72;
                SPlayerStyle.fill(x + labelWidth + week * (cell + gap), top + dow * (cell + gap), cell, cell,
                        SPlayerStyle.px(2), SPlayerStyle.a(SPlayerStyle.primary(), opacity, this.getAlpha()));
            }
            SPlayerStyle.text(tiny, "少", x + labelWidth + SPlayerStyle.px(34), y + height - SPlayerStyle.px(13),
                    SPlayerStyle.px(20), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, this.getAlpha()));
            double swatch = SPlayerStyle.px(9);
            double swatchGap = SPlayerStyle.px(4);
            double legendWidth = swatch * 5 + swatchGap * 4;
            double legendX = x + width * .5 - legendWidth * .5;
            for (int level = 0; level < 5; level++) {
                double opacity = max == 0 ? .055 : .14 + ((level + 1) / 5.0) * .72;
                SPlayerStyle.fill(legendX + level * (swatch + swatchGap), y + height - SPlayerStyle.px(17),
                        swatch, swatch, SPlayerStyle.px(2),
                        SPlayerStyle.a(SPlayerStyle.primary(), opacity, this.getAlpha()));
            }
            SPlayerStyle.text(tiny, "多", x + width - SPlayerStyle.px(32), y + height - SPlayerStyle.px(13),
                    SPlayerStyle.px(20), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, this.getAlpha()));
        }

        private void drawHours(double x, double y, double width, double height) {
            drawTitle(x, y, width, "播放时段", null);
            ListeningStats.StatisticsSnapshot data = snapshot;
            if (data == null) {
                centered(SPlayerIcons.CLOCK, "正在读取本机记录", x, y, width, height);
                return;
            }
            int max = 0;
            int total = 0;
            int peak = -1;
            for (int hour = 0; hour < data.hourlyPlayCounts.length; hour++) {
                int value = data.hourlyPlayCounts[hour];
                total += value;
                if (value > max) {
                    max = value;
                    peak = hour;
                }
            }
            if (total == 0) {
                centered(SPlayerIcons.CLOCK, "新记录会从现在开始累计", x, y, width, height);
                return;
            }
            double left = x + SPlayerStyle.px(16);
            double right = x + width - SPlayerStyle.px(16);
            double top = y + SPlayerStyle.px(54);
            double bottom = y + height - SPlayerStyle.px(40);
            double plotWidth = right - left;
            double plotHeight = bottom - top;
            double peakX = left;
            double peakY = bottom;
            double[] pointX = new double[24];
            double[] pointY = new double[24];
            for (int hour = 0; hour < 24; hour++) {
                pointX[hour] = left + plotWidth * hour / 23.0;
                double ratio = max == 0 ? 0 : data.hourlyPlayCounts[hour] / (double) max;
                pointY[hour] = bottom - ratio * (plotHeight - SPlayerStyle.px(8));
                if (hour == peak) {
                    peakX = pointX[hour];
                    peakY = pointY[hour];
                }
            }
            try (PathBuilder builder = new PathBuilder()) {
                builder.moveTo((float) pointX[0], (float) pointY[0]);
                for (int index = 0; index < pointX.length - 1; index++) {
                    int p0 = Math.max(0, index - 1);
                    int p1 = index;
                    int p2 = index + 1;
                    int p3 = Math.min(pointX.length - 1, index + 2);
                    float c1x = (float) (pointX[p1] + (pointX[p2] - pointX[p0]) / 6.0);
                    float c2x = (float) (pointX[p2] - (pointX[p3] - pointX[p1]) / 6.0);
                    float c1y = clampY(pointY[p1] + (pointY[p2] - pointY[p0]) / 6.0, top, bottom);
                    float c2y = clampY(pointY[p2] - (pointY[p3] - pointY[p1]) / 6.0, top, bottom);
                    builder.cubicTo(c1x, c1y, c2x, c2y, (float) pointX[p2], (float) pointY[p2]);
                }
                try (Path path = builder.detach()) {
                    Canvas canvas = com.muoniumplayer.render.skija.SkijaGfx.canvas();
                    if (canvas != null) {
                        canvas.drawPath(path, com.muoniumplayer.render.skija.SkijaGfx.stroke(
                                alpha(SPlayerStyle.primary()), SPlayerStyle.px(2)));
                    }
                }
            }
            SPlayerStyle.circle(peakX, peakY, SPlayerStyle.px(4), alpha(SPlayerStyle.primary()));
            if (peak >= 0) {
                String label = String.format(Locale.ROOT, "%02d:00 · %d 次", peak, data.hourlyPlayCounts[peak]);
                SPlayerStyle.text(SPlayerStyle.textXs(true), label,
                        Math.max(x + SPlayerStyle.px(8), Math.min(x + width - SPlayerStyle.px(112), peakX - SPlayerStyle.px(42))),
                        Math.max(y + SPlayerStyle.px(48), peakY - SPlayerStyle.px(15)), SPlayerStyle.px(104),
                        alpha(SPlayerStyle.onSurface()));
            }
            for (int hour : new int[] {0, 6, 12, 18, 23}) {
                String label = hour == 23 ? "24" : String.format(Locale.ROOT, "%02d", hour);
                SPlayerStyle.text(SPlayerStyle.textXs(false), label, left + plotWidth * hour / 23.0 - SPlayerStyle.px(8),
                        y + height - SPlayerStyle.px(15), SPlayerStyle.px(18),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .52, this.getAlpha()));
            }
        }

        private static float clampY(double value, double top, double bottom) {
            return (float) Math.max(top, Math.min(bottom, value));
        }

        private void drawFormats(double x, double y, double width, double height) {
            drawTitle(x, y, width, "音频格式", "无可靠格式记录");
            centered(SPlayerIcons.MUSIC, "当前播放历史没有保存编码信息", x, y, width, height);
        }

        private void centered(String icon, String text, double x, double y, double width, double height) {
            double centerX = x + width * .5;
            double centerY = y + height * .57;
            SPlayerIcons.draw(icon, centerX, centerY - SPlayerStyle.px(12), SPlayerStyle.px(26),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .35, this.getAlpha()));
            SPlayerStyle.text(SPlayerStyle.textXs(false), text, centerX - width * .40,
                    centerY + SPlayerStyle.px(12), width * .80,
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .58, this.getAlpha()));
        }
    }

    private final class RankingSection extends Section {
        private final RankCard[] cards = {
                new RankCard("最常听的歌曲", SPlayerIcons.MUSIC, 0),
                new RankCard("最常听的专辑", SPlayerIcons.DISC, 1),
                new RankCard("最常听的歌手", SPlayerIcons.USER, 2)
        };

        RankingSection() {
            this.setClickable(false);
            this.addChild(this.cards);
        }

        @Override
        double measure(double width) {
            int rows = StatisticsGeometry.rowsFor(3, StatisticsGeometry.rankingColumns(width));
            return StatisticsGeometry.gridHeight(rows, SPlayerStyle.px(430), SECTION_GAP);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            int columns = StatisticsGeometry.rankingColumns(this.getWidth());
            double gap = SECTION_GAP;
            double cardWidth = StatisticsGeometry.cellWidth(this.getWidth(), columns, gap);
            double cardHeight = SPlayerStyle.px(430);
            for (int index = 0; index < this.cards.length; index++) {
                int col = index % columns;
                int row = index / columns;
                this.cards[index].setBounds(col * (cardWidth + gap), row * (cardHeight + gap), cardWidth, cardHeight);
            }
        }
    }

    private final class RankCard extends Panel {
        private final String title;
        private final String icon;
        private final int kind;
        private final RoundedImageWidget[] covers = new RoundedImageWidget[RANK_LIMIT];
        private int hovered = -1;

        RankCard(String title, String icon, int kind) {
            this.title = title;
            this.icon = icon;
            this.kind = kind;
            for (int index = 0; index < RANK_LIMIT; index++) {
                final int slot = index;
                RoundedImageWidget cover = new RoundedImageWidget(() -> {
                    ListeningStats.RankedItem item = this.item(slot);
                    return item == null || item.music == null ? null : item.music.getSmallCoverLocation();
                }, 0, 0, 0, 0);
                cover.fadeIn();
                cover.setLinearFilter(true);
                cover.setClickable(false);
                this.covers[index] = cover;
                this.addChild(cover);
            }
            this.setShouldOverrideMouseCursor(true);
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0 || hovered < 0) return false;
                ListeningStats.RankedItem item = this.item(hovered);
                if (item == null) return false;
                if (kind == 2) {
                    return ArtistSearchPanel.openFromHistory(item.music, item.title);
                }
                if (item.music != null) {
                    CloudMusic.play(singleton(item.music), 0);
                    return true;
                }
                return false;
            });
        }

        private List<ListeningStats.RankedItem> items() {
            if (snapshot == null) return java.util.Collections.emptyList();
            return kind == 0 ? snapshot.topSongs : kind == 1 ? snapshot.topAlbums : snapshot.topArtists;
        }

        private ListeningStats.RankedItem item(int index) {
            List<ListeningStats.RankedItem> items = this.items();
            return index >= 0 && index < items.size() ? items.get(index) : null;
        }

        private List<Music> singleton(Music music) {
            List<Music> result = new ArrayList<>(1);
            result.add(music);
            return result;
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double x = this.getX(), y = this.getY(), width = this.getWidth(), height = this.getHeight();
            SPlayerStyle.card(x, y, width, height, SPlayerStyle.RADIUS_XL, 0f, this.getAlpha());
            SPlayerStyle.fill(x + SPlayerStyle.px(12), y + SPlayerStyle.px(10), SPlayerStyle.px(38), SPlayerStyle.px(38),
                    SPlayerStyle.RADIUS_LG, SPlayerStyle.a(SPlayerStyle.primary(), .12, this.getAlpha()));
            SPlayerIcons.draw(icon, x + SPlayerStyle.px(31), y + SPlayerStyle.px(29), SPlayerStyle.px(19),
                    alpha(SPlayerStyle.primary()));
            SPlayerStyle.text(SPlayerStyle.textSm(true), title, x + SPlayerStyle.px(58), y + SPlayerStyle.px(20),
                    width - SPlayerStyle.px(72), alpha(SPlayerStyle.onSurface()));
            SPlayerStyle.text(SPlayerStyle.textXs(false), snapshot == null ? "读取中" : "TOP " + items().size(),
                    x + SPlayerStyle.px(58), y + SPlayerStyle.px(37), width - SPlayerStyle.px(72),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .55, this.getAlpha()));

            List<ListeningStats.RankedItem> items = this.items();
            double top = y + SPlayerStyle.px(56);
            double featuredHeight = SPlayerStyle.px(72);
            double rowHeight = SPlayerStyle.px(32);
            this.hovered = -1;
            for (int index = 0; index < RANK_LIMIT; index++) {
                ListeningStats.RankedItem item = this.item(index);
                RoundedImageWidget cover = this.covers[index];
                if (item == null || item.music == null) {
                    cover.setHidden(true);
                    continue;
                }
                cover.setHidden(false);
                Music music = item.music;
                HomeSections.requestCover(music, false);
                double rowY = index == 0 ? top : top + featuredHeight + (index - 1) * rowHeight;
                double coverSize = index == 0 ? SPlayerStyle.px(48) : SPlayerStyle.px(30);
                double rowActualHeight = index == 0 ? featuredHeight : rowHeight;
                double rowX = x + SPlayerStyle.px(index == 0 ? 10 : 12);
                double rowW = width - SPlayerStyle.px(index == 0 ? 20 : 24);
                boolean over = mouseX >= rowX && mouseX <= rowX + rowW && mouseY >= rowY && mouseY <= rowY + rowActualHeight;
                if (over) this.hovered = index;
                if (over) SPlayerStyle.fill(rowX, rowY, rowW, rowActualHeight, SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.a(SPlayerStyle.primary(), .08, this.getAlpha()));
                if (index == 0) SPlayerStyle.fill(rowX, rowY, rowW, rowActualHeight, SPlayerStyle.RADIUS_XL,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .055, this.getAlpha()));
                cover.setBounds(rowX - x + SPlayerStyle.px(index == 0 ? 8 : 24), rowY - y + (rowActualHeight - coverSize) * .5,
                        coverSize, coverSize);
                cover.setRadius(kind == 2 ? coverSize * .5 : SPlayerStyle.RADIUS_MD);
                int textAlpha = index == 0 ? 100 : 85;
                double textX = rowX + SPlayerStyle.px(index == 0 ? 70 : 60);
                double textWidth = rowW - (textX - rowX) - SPlayerStyle.px(48);
                SPlayerStyle.text(index == 0 ? SPlayerStyle.textBase(true) : SPlayerStyle.textSm(false),
                        item.title, textX, rowY + (index == 0 ? SPlayerStyle.px(22) : SPlayerStyle.px(12)),
                        textWidth, SPlayerStyle.a(SPlayerStyle.onSurface(), textAlpha / 100.0, this.getAlpha()));
                if (item.subtitle != null && !item.subtitle.isEmpty()) {
                    SPlayerStyle.text(SPlayerStyle.textXs(false), item.subtitle, textX,
                            rowY + (index == 0 ? SPlayerStyle.px(40) : SPlayerStyle.px(25)), textWidth,
                            SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .62, this.getAlpha()));
                }
                String count = item.playCount + " 次";
                SPlayerStyle.text(index == 0 ? SPlayerStyle.textBase(true) : SPlayerStyle.textSm(true), count,
                        rowX + rowW - SPlayerStyle.px(48), rowY + (index == 0 ? SPlayerStyle.px(50) : SPlayerStyle.px(16)),
                        SPlayerStyle.px(42), alpha(SPlayerStyle.onSurface()));
            }
            if (items.isEmpty() && snapshot != null) {
                SPlayerIcons.draw(icon, x + width * .5, y + height * .60, SPlayerStyle.px(26),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .35, this.getAlpha()));
                SPlayerStyle.text(SPlayerStyle.textXs(false), "暂无收听记录", x + SPlayerStyle.px(18), y + height * .68,
                        width - SPlayerStyle.px(36), SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .55, this.getAlpha()));
            }
        }

        private int alpha(int color) {
            return SPlayerStyle.a(color, 1.0, this.getAlpha());
        }
    }

    private static String formatDuration(long seconds) {
        long hours = Math.max(0L, seconds) / 3600L;
        long minutes = Math.max(0L, seconds) / 60L % 60L;
        return hours + "h " + minutes + "m";
    }
}
