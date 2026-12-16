package com.muoniumplayer.core.ncm.music.acoustics;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.function.BiPredicate;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayField.Stats;

/**
 * 调度器保证 capture 串行。几何只在一次投射内部复用，跨批仅保留有界的变化检测样本
 * 和最近四批声场。不得保存 tracer、回调或世界强引用。
 */
public final class AcousticSampling<K, G> {
    private static final int CAPACITY = 2048;
    static final int BATCHES = 4;
    private final HashMap<K, G> cells = new HashMap<>();
    private WeakReference<Object> world = new WeakReference<>(null);
    private long generation;
    private double ox, oy, oz, ex, ey, ez;
    private final Stats[] history = new Stats[BATCHES];
    private final int[] sizes = new int[BATCHES];
    private int samples, idle;
    private double lastLoss;
    private boolean hasOpening;
    private Stats last;
    private boolean wasMoving;

    public G cell(K key) {
        return cells.get(key);
    }

    public boolean hasSpace() {
        return cells.size() < CAPACITY;
    }

    /** DDA 游标会复用，调用者只传不可变位置。 */
    public void remember(K key, G geometry) {
        if (hasSpace()) cells.put(key, geometry);
    }

    public void clear() {
        world.clear();
        cells.clear();
        last = null;
        idle = 0;
        forgetHistory();
    }

    private void forgetHistory() {
        java.util.Arrays.fill(history, null);
        samples = 0;
    }

    private boolean changed(BiPredicate<K, G> unchanged) {
        // 本次快照已冻结。检查有界集合中的门板和空气格，封口时不能沿用旧开口的抽头。
        for (var entry : cells.entrySet()) {
            if (!unchanged.test(entry.getKey(), entry.getValue())) return true;
        }
        return false;
    }

    /** 即使直达线上的方块不在缓存内，明显改变的透射或绕射也必须使早反射重新采样。 */
    public void observePath(AcousticPassage.Transmission transmission, AcousticPassage.Route route) {
        double loss = transmission == null ? 0 : transmission.lossDb();
        if (hasOpening != (route != null) || Math.abs(loss - lastLoss) >= 3 || (loss == 0) != (lastLoss == 0)) {
            last = null;
            forgetHistory();
        }
        lastLoss = loss;
        hasOpening = route != null;
    }

    public Stats sample(Object context, long epoch, AcousticRayField.Tracer tracer,
                        BiPredicate<K, G> unchanged, double x, double y, double z,
                        double earX, double earY, double earZ, int movingLimit, int settledLimit) {
        return sample(context, epoch, tracer, unchanged, x, y, z, earX, earY, earZ, movingLimit, settledLimit, null);
    }

    public Stats sample(Object context, long epoch, AcousticRayField.Tracer tracer,
                        BiPredicate<K, G> unchanged, double x, double y, double z,
                        double earX, double earY, double earZ, int movingLimit, int settledLimit,
                        SceneRayBudget.Share share) {
        if (world.get() != context || generation != epoch) {
            clear();
            generation = epoch;
            world = new WeakReference<>(context);
        }
        boolean moved = last == null || distanceSq(x - ox, y - oy, z - oz) > .25
                || distanceSq(earX - ex, earY - ey, earZ - ez) > .25;
        boolean edit = !moved && changed(unchanged);
        if (!moved && !wasMoving && !edit && !AcousticRayDebug.needsCapture(last.debugPaths)
                && ++idle < 3) return last;
        idle = 0;
        if (moved || edit || wasMoving) forgetHistory();
        int rays = share != null ? share.allocate(moved, movingLimit, settledLimit)
                : moved ? movingLimit : Math.max(32, settledLimit / BATCHES);
        // 新批次重新读取方块，避免多方块碰撞形状、区块卸载或流体更新留下旧几何。
        cells.clear();
        Stats fresh = AcousticRayField.cast(tracer, x, y, z, earX, earY, earZ, rays, samples % BATCHES);
        if (fresh == Stats.NONE || (last != null && (Math.abs(fresh.trapped - last.trapped) > .25
                || Math.abs(fresh.escape - last.escape) > .25))) forgetHistory();
        int index = samples % BATCHES;
        history[index] = fresh;
        sizes[index] = rays;
        samples++;
        last = samples == 1 ? fresh : combine(fresh);
        if (index == 0) {
            ox = x; oy = y; oz = z;
            ex = earX; ey = earY; ez = earZ;
        }
        wasMoving = moved;
        return last;
    }

    private static double distanceSq(double x, double y, double z) {
        return x * x + y * y + z * z;
    }

    /** 每轮首批固定早反射，避免方向轮换使声像漂移。调试线仍显示最新实际投射。 */
    private Stats combine(Stats fresh) {
        int total = 0;
        float trapped = 0, escape = 0, segment = 0, reflect = 0, reach = 0;
        float coupling = 0, depth = 0;
        float[] bands = new float[EnergyField.BANDS];
        EnergyField histogram = new EnergyField();
        for (int i = 0; i < history.length; i++) {
            Stats s = history[i];
            if (s == null || s == Stats.NONE) continue;
            int n = sizes[i];
            total += n;
            trapped += s.trapped * n;
            escape += s.escape * n;
            segment += s.segMean * n;
            reflect += s.reflectivity * n;
            reach += s.reachable * n;
            coupling += s.flow.coupled() * n;
            depth += s.flow.extraMeters() * n;
            for (int b = 0; b < bands.length; b++) bands[b] += s.bandRho[b] * n;
            histogram.add(s.histogram);
        }
        if (total == 0) return fresh;
        Stats early = history[0] == Stats.NONE ? fresh : history[0];
        for (int b = 0; b < bands.length; b++) bands[b] /= total;
        return new Stats(fresh.enclosure, trapped / total, escape / total, fresh.escapeTransitions,
                fresh.firstHitMean, segment / total, reflect / total, bands, reach / total,
                early.tapCount, early.tapDelays, early.tapGains, early.tapHighRatio, early.tapArrX,
                early.tapArrZ, early.tapArrY, histogram, fresh.debugPaths,
                new RoomOpenings.Flow(fresh.flow.outside(), coupling / total, depth / total,
                        fresh.flow.indirectReturns()));
    }
}
