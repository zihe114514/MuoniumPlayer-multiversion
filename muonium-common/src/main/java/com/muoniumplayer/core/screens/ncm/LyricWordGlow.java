package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.lyrics.LyricLine;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.render.skija.SkijaGfx;

final class LyricWordGlow {
    private LyricWordGlow() {}

    /** qplayer 的单个 2.2px 词光晕；仅持续 1.5s 的词才获得它。 */
    static void draw(LyricLine.Word word, double x, double drawY, float alpha) {
        if (alpha <= .01f || FullscreenLyricStage.transitionFastPath()) return;
        io.github.humbleui.skija.BlendMode previous = SkijaGfx.blendMode();
        SkijaGfx.setBlendMode(io.github.humbleui.skija.BlendMode.PLUS);
        try {
            FontManager.pf65bold.drawStringGlow(word.word, x, drawY,
                    ((int) (Math.max(0f, Math.min(1f, alpha)) * 255f) << 24) | 0xE6E6E6, 2.2);
        } finally {
            SkijaGfx.setBlendMode(previous);
        }
    }
}
