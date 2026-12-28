package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ListeningStats;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;
import static com.muoniumplayer.core.screens.ncm.panels.StatisticsGeometry.*;

/** Listening history rendered with the SPlayer semantic palette and local-only data. */
public final class StatisticsPanel extends NCMPanel {
    private static final int DAYS = 90;
    private static final int RANK_LIMIT = 10;
    private static final double PAGE_MARGIN = PAGE_INSET;
    private final PlayerEntrance heading = new PlayerEntrance();
    private static final double GAP = px(14);
    private static final double OVERVIEW_HEIGHT = px(80);
    private static final double CHART_HEIGHT = px(218);

    private final ScrollPanel scroll = new ScrollPanel();
    private final StatisticsCharts charts = new StatisticsCharts();
    private final StatisticsMotion motion = new StatisticsMotion();
    private ListeningStats.StatisticsSnapshot snapshot;
    private long lastRefresh;
    private boolean requested;

    @Override
    public void onInit() {
        setNavigationKey("nav:stats");
        heading.restart();
        getChildren().clear();
        addChild(scroll);
        scroll.getChildren().clear();
        scroll.setSpacing(GAP);
        scroll.setAlignment(ScrollPanel.Alignment.VERTICAL);
        Section[] sections = {new OverviewSection(), new ChartSection(), new RankingSection()};
        scroll.addChild(sections);
        scroll.setBeforeRenderCallback(() -> {
            double width = Math.max(1, getWidth() - PAGE_MARGIN * 2);
            scroll.setBounds(PAGE_MARGIN, px(56), width, Math.max(1, getHeight() - px(70)));
            // Measure even offscreen sections before ScrollPanel clamps and positions this frame.
            for (Section section : sections) section.resize(width);
        });
        requestSnapshot();
        setBeforeRenderCallback(() -> {
            motion.sample(frameNanos(), snapshot != null);
            if (System.currentTimeMillis() - lastRefresh >= 5_000L) requestSnapshot();
        });
    }

    @Override public void onRender(double mx, double my) {
        super.onRender(mx, my);
        heading.advance();
        float shown = heading.reveal(0, 1);
        text(pageTitle(), "听歌统计", getX() + PAGE_MARGIN, getY() + TITLE_CENTER + PlayerEntrance.lift(shown),
                Math.max(1, getWidth() - PAGE_MARGIN * 2), a(onSurface(), shown, getAlpha()));
    }

    private void requestSnapshot() {
        if (this.requested) return;
        this.requested = true;
        ListeningStats.requestLoad(() -> MultiThreadingUtil.runAsync(() -> {
            ListeningStats.StatisticsSnapshot next = ListeningStats.snapshot(DAYS);
            MultiThreadingUtil.runOnMainThread(() -> {
                this.snapshot = next;
                charts.update(next);
                this.lastRefresh = System.currentTimeMillis();
                this.requested = false;
            });
        }));
    }

    private abstract class Section extends Panel {
        Section() {
            setClickable(false);
        }

        abstract double measure(double width);

        void resize(double width) {
            double height = measure(width);
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                scroll.invalidateLayout();
            }
        }

        boolean inView(double mx, double my) {
            return scroll.isHovered(mx, my, scroll.getX(), scroll.getY(), scroll.getWidth(), scroll.getHeight());
        }
    }

    private final class OverviewSection extends Section {
        private final String[] icons = {SPlayerIcons.MUSIC, SPlayerIcons.DISC, SPlayerIcons.USER,
                SPlayerIcons.CLOCK, SPlayerIcons.PLAY};
        private final String[] labels = {"留存歌曲", "留存专辑", "留存歌手", "留存收听时长", "有效播放"};
        private final float[] hover = new float[labels.length];

        @Override
        double measure(double width) {
            return gridHeight(rowsFor(labels.length, overviewColumns(width)), OVERVIEW_HEIGHT, GAP);
        }

        @Override
        public void onRender(double mx, double my) {
            int columns = overviewColumns(getWidth());
            double step = cellWidth(getWidth(), columns, GAP) + GAP;
            for (int i = 0; i < labels.length; i++) {
                double x = getX() + i % columns * step;
                double y = getY() + i / columns * (OVERVIEW_HEIGHT + GAP);
                double width = span(getWidth(), columns, GAP, i, labels.length);
                boolean over = inView(mx, my) && isHovered(mx, my, x, y, width, OVERVIEW_HEIGHT);
                float h = hover[i] = approach(hover[i], over ? 1 : 0);
                double reveal = motion.enter(i * 26, 380);
                double pad = px(width < px(150) ? 10 : 16);
                boolean showIcon = width >= px(176);
                double available = width - 2 * pad - (showIcon ? px(44) : 0);
                float alpha = getAlpha();
                card(x, y, width, OVERVIEW_HEIGHT, RADIUS_XL, h, alpha);
                if (showIcon) {
                    double cx = x + width - pad - px(17), cy = y + OVERVIEW_HEIGHT / 2;
                    circle(cx, cy, px(17 + 2 * h), a(primary(), .10 + .06 * h, alpha));
                    SPlayerIcons.draw(icons[i], cx, cy - px(3 * h), px(18 + h), a(primary(), .95, alpha));
                }
                text(textXs(true), labels[i], x + pad, y + px(22), available, a(onSurfaceVariant(), .96, alpha));
                String value = value(i, i == 3 ? 1 : reveal);
                CFontRenderer font = text2xl();
                double scale = Math.min(1, available / Math.max(1, font.getStringWidthD(value)));
                textScaled(font, value, x + pad, y + px(52 + 5 * (1 - reveal)), available,
                        a(onSurface(), snapshot == null ? .5 : .35 + .65 * reveal, alpha), scale);
            }
        }

        private String value(int i, double reveal) {
            if (snapshot == null) return "…";
            long count = switch (i) {
                case 0 -> snapshot.retainedTrackCount;
                case 1 -> snapshot.retainedAlbumCount;
                case 2 -> snapshot.retainedArtistCount;
                case 3 -> snapshot.retainedListenSeconds;
                default -> snapshot.retainedPlayCount;
            };
            long value = reveal == 1 ? count : Math.round(count * reveal);
            return i == 3 ? StatisticsCharts.duration(value) : Long.toString(value);
        }
    }

    private final class ChartSection extends Section {
        @Override
        double measure(double width) {
            return gridHeight(rowsFor(3, chartColumns(width)), CHART_HEIGHT, GAP);
        }

        @Override
        public void onRender(double mx, double my) {
            int columns = chartColumns(getWidth());
            double step = cellWidth(getWidth(), columns, GAP) + GAP;
            for (int i = 0; i < 3; i++) {
                double x = getX() + i % columns * step;
                double y = getY() + i / columns * (CHART_HEIGHT + GAP);
                charts.draw(i, x, y, span(getWidth(), columns, GAP, i, 3), CHART_HEIGHT,
                        inView(mx, my) ? mx : Double.NaN, my, getAlpha(), motion);
            }
        }
    }

    private final class RankingSection extends Section {
        private final RankCard[] cards = {
                new RankCard("最常听的歌曲", SPlayerIcons.MUSIC, 0),
                new RankCard("最常听的专辑", SPlayerIcons.DISC, 1),
                new RankCard("最常听的歌手", SPlayerIcons.USER, 2)
        };

        RankingSection() {
            addChild(cards);
        }

        @Override
        double measure(double width) {
            int columns = rankingColumns(width);
            double step = cellWidth(width, columns, GAP) + GAP;
            double y = 0;
            for (int first = 0; first < cards.length; first += columns) {
                int end = Math.min(cards.length, first + columns);
                int count = 0;
                for (int i = first; i < end; i++) count = Math.max(count, cards[i].items().size());
                double height = rankHeight(Math.min(count, RANK_LIMIT));
                if (first > 0) y += GAP;
                for (int i = first; i < end; i++) {
                    cards[i].setBounds((i - first) * step, y, span(width, columns, GAP, i, cards.length), height);
                }
                y += height;
            }
            return y;
        }
    }

    private final class RankCard extends Panel {
        private final String title;
        private final String icon;
        private final int kind;
        private final RoundedImageWidget[] covers = new RoundedImageWidget[RANK_LIMIT];
        private final float[] hover = new float[RANK_LIMIT];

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
                cover.fadeOnArrival(value -> approach((float) value, 1));
                cover.setLinearFilter(true);
                cover.setClickable(false);
                this.covers[index] = cover;
                this.addChild(cover);
            }
            this.setOnClickCallback((x, y, button) -> {
                if (button != 0) return false;
                ListeningStats.RankedItem item = this.item(rankAt(x, y, getWidth(), items().size()));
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
        public void onRender(double mx, double my) {
            double x = getX(), y = getY(), width = getWidth();
            float alpha = getAlpha();
            card(x, y, width, getHeight(), RADIUS_XL, 0, alpha);
            SPlayerIcons.draw(icon, x + px(25), y + px(24), px(18), a(primary(), 1, alpha));
            text(sectionHeading(), title, x + px(42), y + px(24), width - px(122), a(onSurface(), 1, alpha));
            int count = Math.min(items().size(), RANK_LIMIT);
            if (count > 0) {
                textCentered(textXs(true), "TOP " + count, x + width - px(72), y + px(24), px(62),
                        a(onSurfaceVariant(), .82, alpha));
            } else {
                textCentered(textSm(false), snapshot == null ? "正在读取本机记录" : "暂无收听记录",
                        x, y + px(90), width, a(onSurfaceVariant(), .90, alpha));
            }
            int selected = scroll.isHovered(mx, my, scroll.getX(), scroll.getY(), scroll.getWidth(), scroll.getHeight())
                    ? rankAt(mx - x, my - y, width, count) : -1;
            setShouldOverrideMouseCursor(selected >= 0);
            double barWidth = count == 0 ? 0 : Math.min(width * .30,
                    Math.max(px(38), textSm(true).getStringWidthD(items().get(0).playCount + " 次") + px(1)));
            for (int i = 0; i < RANK_LIMIT; i++) {
                ListeningStats.RankedItem item = item(i);
                boolean missing = item == null || item.music == null;
                covers[i].setHidden(missing);
                if (missing) {
                    hover[i] = 0;
                    continue;
                }
                hover[i] = approach(hover[i], selected == i ? 1 : 0);
                drawRow(i, item, barWidth, hover[i], motion.enter(80 + kind * 25 + i * 22, 330));
            }
        }

        private void drawRow(int i, ListeningStats.RankedItem item, double barWidth, float h, double reveal) {
            boolean first = i == 0;
            double x = getX() + INSET, width = getWidth() - 2 * INSET;
            double y = getY() + rankTop(i), height = first ? FEATURE : ROW;
            double cy = y + height / 2;
            float alpha = getAlpha();
            if (first || h > 0) {
                fill(x, y, width, height, RADIUS_LG, a(primary(), (first ? .105 : 0) + .085 * h, alpha));
            }
            textCentered(textSm(true), Integer.toString(i + 1), x, cy, px(30),
                    a(i < 3 ? primary() : onSurfaceVariant(), .94 * (1 - h), alpha));
            if (h > 0) {
                SPlayerIcons.draw(kind == 2 ? SPlayerIcons.SEARCH : SPlayerIcons.PLAY,
                        x + px(15), cy, px(12 + 4 * h), a(primary(), h, alpha));
            }

            HomeSections.requestCover(item.music, false);
            double size = px(first ? 44 : 32);
            double coverSize = size + px(2 * h);
            double left = x + px(32) + (size - coverSize) / 2;
            double radius = kind == 2 ? coverSize / 2 : RADIUS_MD;
            covers[i].setBounds(left - getX(), cy - getY() - coverSize / 2, coverSize, coverSize);
            covers[i].setRadius(radius);
            fill(left, cy - coverSize / 2, coverSize, coverSize, radius, a(primary(), .10, alpha));
            SPlayerIcons.draw(icon, left + coverSize / 2, cy, coverSize * .48, a(primary(), .6, alpha));

            String count = item.playCount + " 次";
            CFontRenderer countFont = textSm(true);
            double countWidth = Math.min(barWidth, countFont.getStringWidthD(count) + px(1));
            double right = x + width - px(10);
            double share = item.playCount / (double) Math.max(1, items().get(0).playCount);
            text(countFont, count, right - countWidth, cy - px(4), countWidth,
                    a(first ? primary() : onSurface(), .95, alpha));
            fill(right - barWidth, cy + px(8), barWidth, px(3), px(1.5), a(primary(), .13, alpha));
            double bar = barWidth * Math.min(1, share) * reveal;
            if (bar > 0) fill(right - bar, cy + px(8), bar, px(3), px(1.5), a(primary(), first ? 1 : .70 + .3 * h, alpha));

            double baseX = x + px(42) + size;
            double textX = baseX + px(3 * h);
            double available = Math.max(1, right - barWidth - px(15) - baseX);
            boolean subtitle = item.subtitle != null && !item.subtitle.isEmpty();
            text(first ? textBase(true) : textSm(false), item.title, textX,
                    subtitle ? cy - px(9) : cy, available, a(onSurface(), .97, alpha));
            if (subtitle) {
                text(textXs(false), item.subtitle, textX, cy + px(9), available,
                        a(onSurfaceVariant(), .88, alpha));
            }
        }
    }
}
