package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.UUID;

/** 一次性布置。按下音响键时用同一算法和当下命中点重算，不提交前一帧的预览。 */
public final class SpeakerPlacement {
    public enum Preset {
        DESK("桌面", 2), ROOM("客厅", 4), STAGE("舞台", 8);

        public final String title;
        public final int spacing;

        Preset(String title, int spacing) {
            this.title = title;
            this.spacing = spacing;
        }
    }

    final Preset preset;
    private final UUID left, right;

    SpeakerPlacement(Preset preset, SpeakerLayout current) {
        this.preset = preset;
        left = current.first() == null ? UUID.randomUUID() : current.first().id();
        right = current.paired() ? current.second().id() : UUID.randomUUID();
    }

    SpeakerLayout project(String dimension, double x, double y, double z, double nx, double nz,
                          double eyeX, double eyeY, double eyeZ) {
        // 立面沿墙铺开，水平面按听者到中心的水平视线确定左右。俯视正下方时没有可靠朝向。
        if (nx == 0 && nz == 0) {
            nx = eyeX - x;
            nz = eyeZ - z;
        }
        double norm = Math.hypot(nx, nz);
        if (!(norm >= .2)) return SpeakerLayout.EMPTY;
        double dx = .5 * preset.spacing * nz / norm, dz = -.5 * preset.spacing * nx / norm;
        SpeakerState a = SpeakerState.candidate(left, x - dx, y, z - dz, dimension, eyeX, eyeY, eyeZ);
        SpeakerState b = SpeakerState.candidate(right, x + dx, y, z + dz, dimension, eyeX, eyeY, eyeZ);
        if (a == null || b == null || !a.directional() || !b.directional()) return SpeakerLayout.EMPTY;
        return new SpeakerLayout(a, b);
    }
}
