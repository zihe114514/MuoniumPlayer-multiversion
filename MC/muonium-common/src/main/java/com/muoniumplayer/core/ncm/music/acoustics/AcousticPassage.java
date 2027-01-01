package com.muoniumplayer.core.ncm.music.acoustics;

/** 一次音箱到耳位的直线测量。只保留碰撞区间和材质，不持有世界或方块对象。 */
public final class AcousticPassage {
    // 游戏内定标。第一个系数描述表面损失，第二个描述路径每增加一格的损失。
    enum Material {
        MASONRY(14, 26, 3.0), METAL(17, 28, 3.2), WOOD(12, 18, 2.4),
        GLASS(7, 15, 1.7), FIBER(6, 14, 3.7), FOLIAGE(1, 3, .9);

        final double surface, bulk, absorption;

        Material(double surface, double bulk, double absorption) {
            this.surface = surface;
            this.bulk = bulk;
            this.absorption = absorption;
        }
    }

    public record Transmission(double lossDb, double depth) {
        double amplitude() { return Math.pow(10, -lossDb / 20); }
        double cutoff() { return Math.max(200, DirectPath.FC_OPEN * Math.exp(-depth)); }
        public boolean needsSearch() { return lossDb >= 14; }
    }

    public record Point(double x, double y, double z) {
        double distance(Point b) {
            double dx = x - b.x, dy = y - b.y, dz = z - b.z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        Point shift(int axis, double step) {
            return new Point(x + (axis == 0 ? step : 0), y + (axis == 1 ? step : 0), z + (axis == 2 ? step : 0));
        }

        double coord(int axis) { return axis == 0 ? x : axis == 1 ? y : z; }
    }

    public record Route(Point launch, Point arrival, double meters, double excess, double bend) {
        boolean twoCorners() { return !launch.equals(arrival); }

        double amplitude() {
            return DirectPath.distanceAttenuation(meters) * DirectPath.diffractionGain(excess, bend)
                    * (twoCorners() ? .78 : 1);
        }

        double cutoff() {
            double bendLoss = Math.exp(-.004 * bend) * (twoCorners() ? .76 : 1);
            return Math.max(400, DirectPath.diffractionCutoffHz(excess) * bendLoss);
        }
    }

    interface Visibility {
        boolean clear(Point a, Point b);
    }

    private static final Material[] MATERIALS = Material.values();
    private final double[] lengths = new double[MATERIALS.length];
    private final Point source, ear;
    private final double length;
    private double first = 1, last;
    private double enter, exit;
    private int bx, by, bz;
    private Material material;

    AcousticPassage(Point source, Point ear) {
        this.source = source;
        this.ear = ear;
        length = ear.distance(source);
    }

    void cell(int x, int y, int z, Material type) {
        bx = x;
        by = y;
        bz = z;
        material = type;
    }

    // VoxelShape 分解成互不重叠的局部盒。仅累加线段在盒内的长度，擦过边界记零。
    void box(double x0, double y0, double z0, double x1, double y1, double z1) {
        enter = 0;
        exit = 1;
        if (!clip(source.x, ear.x, bx + x0, bx + x1)
                || !clip(source.y, ear.y, by + y0, by + y1)
                || !clip(source.z, ear.z, bz + z0, bz + z1)) return;
        double meters = (exit - enter) * length;
        if (meters <= 1e-6) return;
        first = Math.min(first, enter);
        last = Math.max(last, exit);
        lengths[material.ordinal()] += meters;
    }

    private boolean clip(double a, double b, double low, double high) {
        // 与分割面平行时半开区间保证相邻两个盒只计一次。
        if (Math.abs(b - a) < 1e-10) return a >= low && a < high;
        double u = (low - a) / (b - a), v = (high - a) / (b - a);
        enter = Math.max(enter, Math.min(u, v));
        exit = Math.min(exit, Math.max(u, v));
        return enter < exit;
    }

    double meters() { return length; }

    public Transmission transmission() {
        double loss = 0, depth = 0;
        for (Material m : MATERIALS) {
            double d = lengths[m.ordinal()];
            if (d <= 0) continue;
            // 按同材质总厚度合并，避免方块边界或碰撞盒分割导致重复扣除表面损失。
            double surface = Math.min(1, d / .16);
            loss += m.surface * surface + m.bulk * d;
            depth += m.absorption * (.32 * surface + .68 * d);
        }
        return new Transmission(Math.min(120, loss), Math.min(5, depth));
    }

    private Point at(double t) {
        return new Point(source.x + t * (ear.x - source.x), source.y + t * (ear.y - source.y),
                source.z + t * (ear.z - source.z));
    }

    // 沿直线首末阻挡面向两侧和上下找开口。每条折线的所有腿必须在当前快照内可达。
    Route search(Visibility visibility) {
        if (last <= first || length < .01) return null;
        Point near = at(Math.max(0, first - .06 / length));
        Point far = at(Math.min(1, last + .06 / length));
        int main = 0;
        for (int i = 1; i < 3; i++) {
            if (Math.abs(ear.coord(i) - source.coord(i)) > Math.abs(ear.coord(main) - source.coord(main))) main = i;
        }
        Route best = null;
        for (int i = 1; i <= 2; i++) {
            int axis = (main + i) % 3;
            for (int sign = -1; sign <= 1; sign += 2) {
                for (int offset = 0; offset < 4; offset++) {
                    Point a = outside(near, axis, sign, offset);
                    Point b = outside(far, axis, sign, offset);
                    if (source.distance(a) + a.distance(b) + b.distance(ear) > length + 8) break;
                    if (!visibility.clear(source, a) || !visibility.clear(b, ear) || !visibility.clear(a, b)) continue;
                    best = choose(best, a, b);
                    break;
                }
            }
        }
        // 正交矿道的拐角可能远离首个挡路方块。尝试沿各轴的 L 形路径。
        for (int axis = 0; axis < 3; axis++) {
            double delta = ear.coord(axis) - source.coord(axis);
            if (Math.abs(delta) < .08) continue;
            Point a = source.shift(axis, delta);
            if (a.distance(ear) > .08 && source.distance(a) + a.distance(ear) <= length + 8
                    && visibility.clear(source, a) && visibility.clear(a, ear)) best = choose(best, a, a);
            // Z 形巷道的两个外段平行，沿首末遮挡之间的横向通道接回耳位。
            if (axis == main && a.distance(ear) > .08) {
                for (int j = 1; j <= 3; j++) {
                    double offset = delta * (first + (last - first) * j / 4);
                    Point start = source.shift(axis, offset);
                    Point end = ear.shift(axis, offset - delta);
                    if (source.distance(start) + start.distance(end) + end.distance(ear) > length + 8) break;
                    if (visibility.clear(source, start) && visibility.clear(end, ear) && visibility.clear(start, end))
                        best = choose(best, start, end);
                }
            }
        }
        return best;
    }

    private static Point outside(Point point, int axis, int sign, int offset) {
        double c = point.coord(axis);
        double boundary = sign > 0 ? Math.floor(c) + 1 : Math.ceil(c) - 1;
        return point.shift(axis, boundary - c + sign * (.08 + offset));
    }

    private Route choose(Route best, Point a, Point b) {
        double path = source.distance(a) + a.distance(b) + b.distance(ear);
        double excess = Math.max(0, path - length);
        if (excess > 8 || excess < .00001) return best;
        double bend = a.equals(b) ? angle(source, a, ear) : angle(source, a, b) + angle(a, b, ear);
        Route next = new Route(a, b, path, excess, Math.min(180, bend));
        return best == null || next.amplitude() > best.amplitude() ? next : best;
    }

    private static double angle(Point a, Point b, Point c) {
        double len = a.distance(b) * b.distance(c);
        if (len < 1e-9) return 0;
        double dot = (b.x - a.x) * (c.x - b.x) + (b.y - a.y) * (c.y - b.y) + (b.z - a.z) * (c.z - b.z);
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot / len))));
    }
}
