package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;

/** 弹层在渲染线程借用主字体，只拥有自己派生的半像素字号。换字、热重载或退场时释放。 */
public final class SPlayerSettingsFonts implements AutoCloseable {
    private final Face body = new Face();
    private final Face bold = new Face();

    public CFontRenderer get(double size, boolean strong) {
        CFontRenderer anchor = strong ? FontManager.pf16bold : FontManager.pf16;
        if (anchor == null) return SPlayerStyle.textBase(strong);
        return (strong ? bold : body).get(anchor, size);
    }

    @Override
    public void close() {
        body.clear();
        bold.clear();
    }

    private static final class Face {
        private final CFontRenderer[] sizes = new CFontRenderer[64];
        private CFontRenderer source;
        private long revision;

        CFontRenderer get(CFontRenderer font, double size) {
            if (source != font || revision != font.metricsRevision()) {
                clear();
                source = font;
                revision = font.metricsRevision();
            }
            int key = Math.max(1, Math.min(sizes.length - 1, (int) Math.round(size * 2)));
            if (sizes[key] == null) sizes[key] = font.deriveAtSize(key * .5f);
            return sizes[key];
        }

        void clear() {
            for (int i = 0; i < sizes.length; i++) {
                if (sizes[i] == null) continue;
                sizes[i].close();
                sizes[i] = null;
            }
            source = null;
        }
    }
}
