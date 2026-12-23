package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayDebug.LineSink;

/** 帧快照。延后提交几何的宿主只捕获不可变数据，不回读玩家或当前会话。 */
public record SpeakerMarkers(SpeakerLayout visible, SpeakerLayout preview, int left, int right, int selected,
                             StageRack extra) {
    public void draw(double x, double y, double z, LineSink lines) {
        if (visible.first() != null) {
            box(visible.first(), x, y, z, left, selected == 0, false, lines);
            if (visible.paired()) box(visible.second(), x, y, z, right, selected == 1, false, lines);
        }
        if (extra != null) {
            box(extra.rig.first(), x, y, z, 0x61EEC2, false, false, lines);
            box(extra.rig.second(), x, y, z, 0xFFB642, false, false, lines);
            if (extra.fill != null) box(extra.fill, x, y, z, 0xCE93FF, false, false, lines);
            if (extra.sub != null) box(extra.sub, x, y, z, 0xFFF176, false, false, lines);
        }
        if (!preview.paired()) return;
        SpeakerState a = preview.first(), b = preview.second();
        box(a, x, y, z, 0x45C9FF, false, true, lines);
        box(b, x, y, z, 0xFF7869, false, true, lines);
        float cx = (float) (a.x() - x), cy = (float) (a.y() - y), cz = (float) (a.z() - z);
        float dx = (float) (b.x() - a.x()), dz = (float) (b.z() - a.z());
        for (int i = 0; i < 16; i += 2) {
            lines.line(cx + dx * i / 16, cy, cz + dz * i / 16,
                    cx + dx * (i + 1) / 16, cy, cz + dz * (i + 1) / 16, 0xFFFFFF, 160);
        }
    }

    private static void box(SpeakerState s, double x, double y, double z, int rgb,
                            boolean selected, boolean ghost, LineSink lines) {
        float cx = (float) (s.x() - x), cy = (float) (s.y() - y), cz = (float) (s.z() - z);
        float h = .35f;
        int alpha = ghost ? 135 : 230;
        for (int sign = -1; sign <= 1; sign += 2) {
            float edge = sign * h;
            for (int side = -1; side <= 1; side += 2) {
                float offset = side * h;
                lines.line(cx - h, cy + edge, cz + offset, cx + h, cy + edge, cz + offset, rgb, alpha);
                lines.line(cx + edge, cy - h, cz + offset, cx + edge, cy + h, cz + offset, rgb, alpha);
                lines.line(cx + edge, cy + offset, cz - h, cx + edge, cy + offset, cz + h, rgb, alpha);
            }
        }
        float r = selected ? .72f : .55f;
        int base = selected ? 0xFFFFFF : rgb;
        lines.line(cx - r, cy - .4f, cz, cx + r, cy - .4f, cz, base, alpha);
        lines.line(cx, cy - .4f, cz - r, cx, cy - .4f, cz + r, base, alpha);
        AcousticRayDebug.drawFacing(s, cx, cy, cz, base, lines);
    }
}
