package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.Arrays;

/**
 * 用首段可见的轴向墙面估计局部空间的边界。只在多个命中支持的平面上找缺口，
 * 射线实际越过该平面、在更远处反射并能回到耳位才算相邻空间的回传。
 */
final class RoomOpenings {
    record Flow(float outside, float coupled, float extraMeters, int indirectReturns) {
        static final Flow NONE = new Flow(0, 0, 0, 0);
    }

    // 每个方向用半格宽的距离桶确定墙面，孤立的柱子不能单独定义一间房。
    private static final int BINS = 65;
    private final int[] support = new int[6 * BINS];
    private final double[] offsets = new double[6 * BINS];
    private final float[] directions;
    private final float[] distance;
    private final float[] returned;
    private AcousticRayField.Hit[] blocked;
    private double[] routes;

    RoomOpenings(int rays) {
        directions = new float[rays * 3];
        distance = new float[rays];
        returned = new float[rays];
    }

    void unknown(int i) {
        distance[i] = -1;
    }

    void first(int i, double dx, double dy, double dz, AcousticRayField.Hit hit, double meters,
               double midEnergy) {
        directions[3 * i] = (float) dx;
        directions[3 * i + 1] = (float) dy;
        directions[3 * i + 2] = (float) dz;
        distance[i] = (float) meters;
        returned[i] = (float) midEnergy;
        double incidence = -(dx * hit.nx + dy * hit.ny + dz * hit.nz);
        if (incidence <= 0) return;
        int side = hit.nx != 0 ? (hit.nx < 0 ? 0 : 1)
                : hit.ny != 0 ? (hit.ny < 0 ? 2 : 3) : (hit.nz < 0 ? 4 : 5);
        int bin = (int) Math.round(2 * meters * incidence);
        if (bin > 0 && bin < BINS) {
            support[side * BINS + bin]++;
            offsets[side * BINS + bin] += meters * incidence;
        }
    }

    // 二次反射的直线回程受阻时，保留出发段。只有分区完成后才知道它是否穿过开口。
    void blocked(int i, AcousticRayField.Hit hit, double path, double[] energy) {
        if (blocked == null) {
            blocked = new AcousticRayField.Hit[distance.length];
            routes = new double[distance.length * 4];
        }
        blocked[i] = hit;
        routes[i * 4] = path;
        System.arraycopy(energy, 0, routes, i * 4 + 1, 3);
    }

    Flow resolve(AcousticRayField.Tracer world, EnergyField histogram, double ox, double oy, double oz,
                 double ex, double ey, double ez, double direct, AcousticRayDebug.Recorder recorder) {
        double[] walls = new double[6];
        Arrays.fill(walls, Double.POSITIVE_INFINITY);
        int faces = 0;
        for (int s = 0; s < 6; s++) {
            int best = Math.max(2, distance.length / 100);
            for (int b = 1; b < BINS; b++) {
                int hits = support[s * BINS + b];
                if (hits > best) {
                    best = hits;
                    walls[s] = offsets[s * BINS + b] / hits;
                }
            }
            if (Double.isFinite(walls[s])) faces++;
        }
        // 草地或单面墙不产生虚构的相邻房间。
        if (faces < 3) return Flow.NONE;
        int outside = 0, attempts = 0, indirect = 0;
        double coupled = 0, extra = 0;
        for (int i = 0; i < distance.length; i++) {
            if (distance[i] < 0) continue;
            if (distance[i] == 0) {
                outside++;
                continue;
            }
            double crossing = Double.POSITIVE_INFINITY;
            for (int axis = 0; axis < 3; axis++) {
                double v = directions[3 * i + axis];
                if (Math.abs(v) < .05) continue;
                crossing = Math.min(crossing, walls[2 * axis + (v < 0 ? 1 : 0)] / Math.abs(v));
            }
            double beyond = distance[i] - crossing;
            if (beyond <= Math.max(1, .20 * crossing)) continue;
            // 立体角由射线占比给出。只在晚期平均自由程中计入回传深度，不重复添加早反射。
            coupled += returned[i];
            extra += returned[i] * Math.min(24, beyond);
            boolean indirectCandidate = blocked != null && blocked[i] != null && attempts < 24;
            if (!indirectCandidate && (recorder == null || returned[i] <= 0)) continue;
            double px = ox + crossing * directions[3 * i];
            double py = oy + crossing * directions[3 * i + 1];
            double pz = oz + crossing * directions[3 * i + 2];
            if (recorder != null && returned[i] > 0) {
                recorder.opening(px, py, pz, ox, oy, oz, ox + distance[i] * directions[3 * i],
                        oy + distance[i] * directions[3 * i + 1], oz + distance[i] * directions[3 * i + 2], false);
            }
            if (!indirectCandidate) continue;
            attempts++;
            AcousticRayField.Hit h = blocked[i];
            double dx = px - h.x, dy = py - h.y, dz = pz - h.z;
            double normal = dx * h.nx + dy * h.ny + dz * h.nz;
            if (normal <= .01 || world.cast(h.x + .01 * h.nx, h.y + .01 * h.ny, h.z + .01 * h.nz,
                    px, py, pz, null) != null) continue;
            // 随身模式开口到耳位就是已验证的首段，世界音箱则必须另做可达性检查。
            if (direct > 0 && world.cast(px, py, pz, ex, ey, ez, null) != null) continue;
            if (recorder != null) recorder.opening(px, py, pz, h.x, h.y, h.z, ex, ey, ez, true);
            double toOpening = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double toEar = Math.sqrt((px - ex) * (px - ex) + (py - ey) * (py - ey) + (pz - ez) * (pz - ez));
            double path = routes[4 * i] + toOpening + toEar;
            // 有限开口二次散射，只给扩散尾补能，不为弯折路线创建响亮的离散抽头。
            double weight = normal / toOpening / (path * path);
            for (int band = 0; band < 3; band++) {
                AcousticRayField.deposit(histogram, band, path, direct, routes[4 * i + band + 1] * weight);
            }
            indirect++;
        }
        return new Flow((float) outside / distance.length,
                (float) (coupled / distance.length), (float) (extra / distance.length), indirect);
    }
}
