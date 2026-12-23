package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.dto.User;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

import java.util.List;
import java.util.function.Supplier;

/**
 * 页头里会随折叠收起的那一段（SPlayer 的「可折叠区」）：一行简介，下面一行带图标的元信息 ——
 * 创建者、共几首、约多长时间。都是 {@code text-sm}；简介 {@code on-surface-variant/70}，
 * 元信息 {@code /50} 且 {@code leading-none}。高度 = 20 + 8（gap-2）+ 14。
 */
final class PlaylistFacts extends Panel {
    static final double LINE = SPlayerStyle.px(20);
    static final double GAP = SPlayerStyle.px(8);
    static final double META_LINE = SPlayerStyle.px(14);
    static final double HEIGHT = LINE + GAP + META_LINE;

    private List<Music> cachedMusics;
    private int cachedSize = -1;
    private final DetailTextLine descriptionLine = new DetailTextLine();
    private final Supplier<PlayList> playlist;
    private PlayList displayed;
    private String creator;
    private String duration = "";

    PlaylistFacts(Supplier<PlayList> playlist) {
        this.playlist = playlist;
        this.setClickable(false);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        double x = this.getX();
        double width = this.getWidth();
        float alpha = this.getAlpha();
        CFontRenderer font = SPlayerStyle.textSm(false);
        PlayList current = playlist.get();
        if (current != displayed) {
            displayed = current;
            creator = DetailTextLine.singleLine(creatorName(current));
        }
        String description = current.getDescription();
        descriptionLine.draw(font, description == null || description.isBlank() ? "还没有描述哦~" : description,
                x, this.getY() + LINE * .5, width, LINE, 1,
                SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .70, alpha), mouseX, mouseY);

        List<Music> musics = current.getMusics();
        if (musics != this.cachedMusics || musics == null || musics.size() != this.cachedSize) {
            // 大歌单逐首累加不是每帧都算得起的事：列表对象没换、首数没变就沿用上一次的总和。
            this.cachedMusics = musics;
            this.cachedSize = musics == null ? -1 : musics.size();
            long cachedDurationMillis = musics == null ? 0L : musics.stream().mapToLong(Music::getDuration).sum();
            duration = cachedDurationMillis > 0 ? "约 " + formatClock(cachedDurationMillis) : "";
        }
        int meta = SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, alpha);
        double centerY = this.getY() + LINE + GAP + META_LINE * .5;
        String count = "共 " + (musics == null ? 0 : musics.size()) + " 首";
        double itemSpace = SPlayerStyle.px(14 + 4 + 12);
        double reserved = itemSpace + font.getStringWidthD(count);
        if (!duration.isEmpty()) reserved += itemSpace + font.getStringWidthD(duration);
        double cursor = creator.isEmpty() ? x : fact(x, centerY, SPlayerIcons.USER, creator, font, meta,
                x + width - reserved);
        cursor = fact(cursor, centerY, SPlayerIcons.LIST_MUSIC, count, font, meta, x + width);
        if (!duration.isEmpty()) fact(cursor, centerY, SPlayerIcons.HOURGLASS, duration, font, meta, x + width);
    }

    /** 「图标 + 文字」一项：项内 {@code gap-1}，项与项之间 {@code gap-3}。返回下一项的起点。 */
    private double fact(double x, double centerY, String icon, String text, CFontRenderer font, int color,
                        double limit) {
        double iconSize = SPlayerStyle.px(14);
        double textX = x + iconSize + SPlayerStyle.px(4);
        if (textX >= limit) return x;
        String shown = SPlayerStyle.fitTitle(font, text, limit - textX);
        if (shown.isEmpty() || "…".equals(shown)) return x;
        SPlayerIcons.draw(icon, x + iconSize * .5, centerY, iconSize, color);
        font.drawString(shown, textX, SPlayerStyle.centeredTextY(font, centerY), color);
        return textX + font.getStringWidthD(shown) + SPlayerStyle.px(12);
    }

    /**
     * 元信息行里的创建者。没有创建者时退到「这张单来自哪个平台」。本地单不能这么退：它的 platform
     * 字段顶着 NETEASE（那只是它被造出来时所处的世界），照抄就会在本机自建的单子上写「网易云」。
     */
    private static String creatorName(PlayList playList) {
        if (playList.isLocalPlaylist()) return "Mu本地";
        User creator = playList.getCreator();
        String creatorText = creator == null ? "" : creator.getName();
        if ((creatorText == null || creatorText.trim().isEmpty())
                && playList.isSearchCollection() && playList.getDescription() != null) {
            creatorText = playList.getDescription().trim();
        }
        return creatorText == null || creatorText.trim().isEmpty()
                ? playList.getPlatform().getDisplayName() : creatorText;
    }

    /** SPlayer 的 {@code formatTime}：不足一小时 {@code m:ss}，够一小时 {@code h:mm:ss}。 */
    private static String formatClock(long totalMillis) {
        long totalSeconds = totalMillis / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format("%d:%02d:%02d", hours, minutes, seconds)
                : String.format("%d:%02d", minutes, seconds);
    }
}
