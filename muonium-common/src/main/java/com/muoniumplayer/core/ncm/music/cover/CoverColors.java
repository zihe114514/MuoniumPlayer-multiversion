package com.muoniumplayer.core.ncm.music.cover;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;

import java.awt.image.BufferedImage;

/**
 * 曲库和外部播放器共用的封面取色结果。同一份像素生成主题色与歌词渐变，
 * 同曲的不同队列对象各持一份数组，预加载只填曲目，不改变当前界面。
 */
public final class CoverColors {
    private final int[] palette;
    private final int[] representatives;

    private CoverColors(int[] palette, int[] representatives) {
        this.palette = palette;
        this.representatives = representatives;
    }

    /** 仅在后台从已解码的封面提取。 */
    public static CoverColors extract(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        return extract(pixels, width, height);
    }

    static CoverColors extract(int[] pixels, int width, int height) {
        return new CoverColors(CoverPalette.extractPixels(pixels, 6),
                CoverRepresentativeColors.extract(pixels, width, height, 4));
    }

    /** 只在请求仍有效时调用。取色与纹理上传均在发布锁外进行。 */
    public void applyTo(Music music) {
        if (music == null) return;
        synchronized (CoverColors.class) {
            music.setCoverPalette(palette.clone());
            music.setRepresentativeColors(representatives.clone());
            publishCoverColors(music);
        }
    }

    /**
     * 起播、交接、换源、恢复和异步取色共用这一个发布口。必须在同一把锁内检查播放对象，
     * 以免旧任务排在新歌的发布之后。缺图时主题保持原值，歌词渐变立即回到底色。
     */
    public static synchronized void publishCoverColors(Music song) {
        if (song != CloudMusic.currentlyPlaying) return;
        int[] themePalette = song == null ? null : song.getCoverPalette();
        if (themePalette != null && themePalette.length > 0) {
            CoverThemePalette.set(themePalette);
        }
        int[] gradient = song == null ? null : song.getRepresentativeColors();
        if (gradient != null && gradient.length > 0) {
            CoverGradientColors.set(gradient);
        } else {
            CoverGradientColors.clear();
        }
    }
}
