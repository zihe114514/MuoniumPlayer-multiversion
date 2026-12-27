package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.render.skija.SkijaGfx;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsPaint.alpha;

/** 供同一播放器里的设置面板使用。一个面板一份标题时序和画笔，不持有 Canvas。 */
public final class WorkbenchControls implements AutoCloseable {
    private final EffectsHeading heading = new EffectsHeading();
    private final EffectsPaint painter = new EffectsPaint();
    private SettingsPalette source;
    private EffectsPalette colors;
    private float opacity = -1;

    public EffectsPalette palette(SettingsPalette frame) {
        if (source != frame) {
            source = frame;
            colors = EffectsPalette.fromColors(frame.surface(), frame.panel(), frame.surfaceAlt(),
                    frame.outline(), frame.onSurface(), frame.onSurfaceVariant(), frame.primary());
            opacity = -1;
        }
        return colors;
    }

    public void changeHeading(long now) {
        heading.change(now, .86);
    }

    public void heading(double x, double center, double width, double unit, float alpha,
                        String title, String subtitle, long now) {
        if (SkijaGfx.canvas() == null) return;
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(x, center);
            SkijaGfx.scale(unit, unit);
            heading.draw(SkijaGfx.canvas(), painter, new Box(0, -26, width / unit, 52),
                    title, subtitle, alpha(colors.text(), alpha), alpha(colors.muted(), alpha), now);
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    public void toggle(double x, double center, double unit, float alpha, boolean large,
                       double tint, double position, double hover, double press) {
        if (opacity != alpha) {
            opacity = alpha;
            EffectsPalette p = colors;
            // 工作台的开关在自己的不透明图层里画。设置页由控件继承父级透明度，只合成一次。
            painter.setPalette(alpha == 1 ? p : new EffectsPalette(alpha(p.background(), alpha),
                    p.surface(), p.container(), p.input(), alpha(p.high(), alpha), p.outline(),
                    alpha(p.text(), alpha), p.muted(), alpha(p.primary(), alpha), p.primaryContainer(),
                    p.onPrimary(), p.primaryHover(), p.success(), p.warning(), p.error()));
        }
        if (SkijaGfx.canvas() == null) return;
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(x, center);
            SkijaGfx.scale(unit, unit);
            painter.audioSwitch(SkijaGfx.canvas(), new Box(-25, -13, 50, 26),
                    large, tint, position, hover, press, true);
        } finally {
            SkijaGfx.popMatrix();
        }
    }

    @Override
    public void close() {
        heading.clear();
        painter.close();
    }
}
