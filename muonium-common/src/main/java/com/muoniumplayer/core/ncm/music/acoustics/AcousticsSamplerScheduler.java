package com.muoniumplayer.core.ncm.music.acoustics;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * 中立采样调度:tick 记最新请求,后台采样,只允许当前 epoch 的新鲜结果交付。
 *
 * <p>调度状态和目标发布共用一把锁;capture/推导/submit 都在锁外。失效和超时
 * 只撤销目标,不释放仍在执行的采样闸。音频线程不调用本类。</p>
 */
final class AcousticsSamplerScheduler {

    static final long TARGET_TTL_MS = 2000;
    private static final long SETTLE_PROBE_MS = 200;
    private static final double TURN_THRESHOLD_RAD = 0.05;

    private final Object lock = new Object();
    private final LongSupplier clock;
    private final Function<Runnable, CompletableFuture<Void>> submitter;
    private final TargetSink target;
    private final BiFunction<RoomPlan, RoomPlan, RoomPlan> transition;
    private final long movingIntervalMs;
    private final long settledIntervalMs;
    private final long settleAfterMs;

    // 以下状态只在 lock 内读写,包括 future 回执与 tick 的交接。
    private long epoch;
    private boolean active;
    private Object context;
    private int availableChannels;
    private SpeakerState leftEmitter, rightEmitter;
    private StageRack lastRack;
    private Task inFlight;
    private Request pending;
    private boolean hasSubmitted;
    private long lastSampleMs;
    private boolean hasTarget;
    private long targetRequestedMs;
    private RoomPlan lastPlan;
    private final SceneRayBudget rayBudget = new SceneRayBudget();

    private boolean hasOrigin;
    private boolean hasAngles;
    private boolean hasSettleProbe;
    private double lastOriginX, lastOriginY, lastOriginZ;
    private double lastYaw, lastPitch;
    private long lastMoveMs;
    private long lastSettleProbeMs;
    private boolean settled;

    AcousticsSamplerScheduler(LongSupplier clock,
                              Function<Runnable, CompletableFuture<Void>> submitter,
                              TargetSink target,
                              BiFunction<RoomPlan, RoomPlan, RoomPlan> transition,
                              long movingIntervalMs, long settledIntervalMs, long settleAfterMs) {
        this.clock = Objects.requireNonNull(clock);
        this.submitter = Objects.requireNonNull(submitter);
        this.target = Objects.requireNonNull(target);
        this.transition = Objects.requireNonNull(transition);
        this.movingIntervalMs = movingIntervalMs;
        this.settledIntervalMs = settledIntervalMs;
        this.settleAfterMs = settleAfterMs;
    }

    void onClientTick(boolean enabled, AcousticsRuntime.ListenerSampler sampler, float strength) {
        final Request request;
        synchronized (lock) {
            if (!enabled || sampler == null) {
                target.route(null, false);
                invalidateLocked();
                return;
            }
            final Object key = sampler.contextKey();
            if (!active || context != key) {
                target.route(key, sampler.worldOutput());
                invalidateLocked();
                active = true;
                context = key;
            }
            var partner = sampler.partner();
            int channels = (sampler.available() ? 1 : 0) | (partner != null && partner.available() ? 2 : 0);
            SpeakerState left = sampler.emitter(), right = partner == null ? null : partner.emitter();
            StageRack rack = partner == null ? null : StagePlan.geometry(key);
            // 摆位变化立即获取新路径。增益、延时和换线不改变几何，不打断采样周期。
            if (channels != availableChannels || left != leftEmitter || right != rightEmitter
                    || !StageRack.sameGeometry(lastRack, rack)) {
                // 单侧卸载、恢复或旋转时立即重采，拒绝旧结果，保留延迟和尾音。
                epoch++;
                pending = null;
                hasSubmitted = false;
                availableChannels = channels;
                leftEmitter = left;
                rightEmitter = right;
                lastRack = rack;
                rayBudget.reset();
                if (AcousticRayDebug.enabled()) AcousticRayDebug.publish(null);
                if (channels == 0) clearTargetLocked();
            }
            if (channels == 0) return;
            final long now = clock.getAsLong();
            if (hasTarget && expired(now, targetRequestedMs)) {
                clearTargetLocked();
            }
            updateSettleStateLocked(now, sampler);
            final long interval = settled ? settledIntervalMs : movingIntervalMs;
            if (hasSubmitted && now - lastSampleMs < interval) return;
            request = new Request(epoch, key, sampler, strength, now);
        }
        // 快照复制不占发布锁；构造完成后再交给在飞任务的完成回调。
        long started = AcousticRayDebug.recording() ? System.nanoTime() : 0;
        sampler.prepareCapture();
        if (started != 0) request.snapshotNs = System.nanoTime() - started;
        final Task next;
        synchronized (lock) {
            if (!current(request)) return;
            pending = request;
            next = takePendingLocked(clock.getAsLong());
        }
        submit(next);
    }

    /** tick 入口自身失败也必须撤销 epoch,不能直接拆掉实际在飞的闸。 */
    void invalidate() {
        synchronized (lock) {
            invalidateLocked();
        }
    }

    private void invalidateLocked() {
        epoch++;
        active = false;
        context = null;
        availableChannels = 0;
        leftEmitter = rightEmitter = null;
        lastRack = null;
        pending = null;
        hasSubmitted = false;
        hasOrigin = false;
        hasAngles = false;
        hasSettleProbe = false;
        settled = false;
        clearTargetLocked();
    }

    private void clearTargetLocked() {
        hasTarget = false;
        lastPlan = null;
        rayBudget.reset();
        if (AcousticRayDebug.enabled()) AcousticRayDebug.publish(null);
        target.clear();
    }

    private void updateSettleStateLocked(long now, AcousticsRuntime.ListenerSampler sampler) {
        if (hasSettleProbe && now - lastSettleProbeMs < SETTLE_PROBE_MS) {
            return;
        }
        hasSettleProbe = true;
        lastSettleProbeMs = now;
        final double[] pose;
        try {
            pose = sampler.originMeters();
        } catch (Throwable ignored) {
            hasOrigin = false;
            hasAngles = false;
            settled = false;
            return;
        }
        if (pose == null || pose.length < 3
                || !Double.isFinite(pose[0]) || !Double.isFinite(pose[1]) || !Double.isFinite(pose[2])) {
            hasOrigin = false;
            hasAngles = false;
            settled = false;
            return;
        }
        final double dx = pose[0] - lastOriginX;
        final double dy = pose[1] - lastOriginY;
        final double dz = pose[2] - lastOriginZ;
        final boolean angles = pose.length >= 5 && Double.isFinite(pose[3]) && Double.isFinite(pose[4]);
        final boolean turned = angles && (!hasAngles
                || Math.abs(Math.IEEEremainder(pose[3] - lastYaw, 2 * Math.PI)) > TURN_THRESHOLD_RAD
                || Math.abs(Math.IEEEremainder(pose[4] - lastPitch, 2 * Math.PI)) > TURN_THRESHOLD_RAD);
        if (!angles) {
            hasAngles = false;
        }
        if (!hasOrigin || dx * dx + dy * dy + dz * dz > 0.25 || turned) {
            hasOrigin = true;
            lastOriginX = pose[0];
            lastOriginY = pose[1];
            lastOriginZ = pose[2];
            hasAngles = angles;
            if (angles) {
                lastYaw = pose[3];
                lastPitch = pose[4];
            }
            lastMoveMs = now;
            settled = false;
            return;
        }
        settled = now - lastMoveMs >= settleAfterMs;
    }

    private boolean current(Request request) {
        return active && request.epoch == epoch && request.context == context;
    }

    private static boolean expired(long now, long requestedMs) {
        return now - requestedMs >= TARGET_TTL_MS;
    }

    private Task takePendingLocked(long now) {
        if (inFlight != null || pending == null) {
            return null;
        }
        final Request request = pending;
        pending = null;
        if (!current(request) || expired(now, request.requestedMs)) {
            hasSubmitted = false;
            return null;
        }
        final Task task = new Task(request, rayBudget.begin(availableChannels));
        inFlight = task;
        hasSubmitted = true;
        lastSampleMs = now;
        return task;
    }

    private void submit(Task task) {
        if (task == null) {
            return;
        }
        try {
            final CompletableFuture<Void> future = submitter.apply(() -> runSample(task));
            if (future == null) {
                throw new IllegalStateException("采样提交没有返回 future");
            }
            // BackgroundWork 的拒绝只写 future,不能只依赖 submit 的 catch。
            future.whenComplete((ignored, failure) -> submissionCompleted(task, failure));
        } catch (Throwable failure) {
            submissionCompleted(task, failure);
        }
    }

    private void runSample(Task task) {
        final boolean capture;
        synchronized (lock) {
            if (inFlight != task || task.finished || task.started) {
                return;
            }
            task.started = true;
            capture = current(task.request) && !expired(clock.getAsLong(), task.request.requestedMs);
        }
        ListenerSample sample = null;
        RoomPlan plan = null;
        Throwable failure = null;
        try {
            if (capture) {
                AcousticsRuntime.ListenerSampler primary = task.request.sampler;
                AcousticsRuntime.ListenerSampler partner = primary.partner();
                long start = System.nanoTime();
                sample = primary.available() ? primary.capture(task.round.left()) : null;
                plan = SceneResponse.respond(sample, task.request.strength, primary.emitter());
                if (partner != null) {
                    if (AcousticRayDebug.recording()) task.leftNs = System.nanoTime() - start;
                    task.rightSample = partner.available() ? partner.capture(task.round.right()) : null;
                    task.pair = StereoPlan.of(plan, SceneResponse.respond(task.rightSample,
                            task.request.strength, partner.emitter()));
                    plan = task.pair.room();
                    StagePlan stage = StagePlan.capture(primary, partner, task.pair);
                    if (stage != null) task.pair = new StereoPlan(task.pair.left(),
                            task.pair.right(), plan, stage);
                }
                task.elapsedNs = System.nanoTime() - start;
                if (partner == null) task.leftNs = task.elapsedNs;
            }
        } catch (Throwable caught) {
            failure = caught;
        } finally {
            final Task next;
            synchronized (lock) {
                next = finishLocked(task, sample, plan, failure, clock.getAsLong());
            }
            submit(next);
        }
    }

    private void submissionCompleted(Task task, Throwable failure) {
        final Task next;
        synchronized (lock) {
            if (inFlight != task || task.finished) {
                return;
            }
            if (task.started) {
                if (failure != null) {
                    task.futureFailure = failure;
                    failOpenLocked(task, failure);
                }
                // future 失败/取消不证明 capture 已经退出;只由真实任务结束释放闸。
                return;
            }
            next = finishLocked(task, null, null, failure, clock.getAsLong());
        }
        submit(next);
    }

    private Task finishLocked(Task task, ListenerSample sample, RoomPlan plan,
                              Throwable failure, long now) {
        if (inFlight != task || task.finished) {
            return null;
        }
        task.finished = true;
        try {
            if (current(task.request)) {
                final Throwable cause = task.futureFailure == null ? failure : task.futureFailure;
                if (cause != null) {
                    failOpenLocked(task, cause);
                } else if (plan == null || expired(now, task.request.requestedMs)) {
                    clearTargetLocked();
                    hasSubmitted = false;
                } else {
                    RoomPlan room = transition.apply(plan, lastPlan);
                    if (task.pair == null) {
                        target.apply(sample, room);
                    } else {
                        target.applyPair(sample, task.rightSample,
                                new StereoPlan(task.pair.left(), task.pair.right(), room, task.pair.stage()));
                    }
                    rayBudget.accept(task.round, task.pair, task.elapsedNs);
                    if (AcousticRayDebug.recording()) {
                        AcousticRayDebug.publishFrame(sample, task.rightSample, plan, task.pair, task.round,
                                task.request.snapshotNs, task.leftNs, task.elapsedNs);
                    }
                    lastPlan = plan;
                    targetRequestedMs = task.request.requestedMs;
                    hasTarget = true;
                }
            }
        } catch (Throwable deliveryFailure) {
            failOpenLocked(task, deliveryFailure);
        } finally {
            // token 校验使 runnable/future 的重复终结不能释放下一轮的闸。
            inFlight = null;
        }
        return takePendingLocked(now);
    }

    private void failOpenLocked(Task task, Throwable failure) {
        if (!current(task.request) || task.failureHandled) {
            return;
        }
        task.failureHandled = true;
        hasSubmitted = false;
        clearTargetLocked();
        target.failed(failure);
    }

    /** 回调只在调度锁内执行,必须是短时的目标发布/诊断,不能启动音频引擎。 */
    interface TargetSink {
        default void route(Object token, boolean speaker) { }

        default void applyPair(ListenerSample left, ListenerSample right, StereoPlan pair) {
            throw new UnsupportedOperationException("未接入双箱输出");
        }

        void apply(ListenerSample sample, RoomPlan plan);

        void clear();

        void failed(Throwable failure);
    }

    private static final class Request {
        final long epoch;
        final Object context;
        final AcousticsRuntime.ListenerSampler sampler;
        final float strength;
        final long requestedMs;
        long snapshotNs;

        Request(long epoch, Object context, AcousticsRuntime.ListenerSampler sampler,
                float strength, long requestedMs) {
            this.epoch = epoch;
            this.context = context;
            this.sampler = sampler;
            this.strength = strength;
            this.requestedMs = requestedMs;
        }
    }

    private static final class Task {
        final Request request;
        final SceneRayBudget.Round round;
        long leftNs, elapsedNs;
        ListenerSample rightSample;
        StereoPlan pair;
        boolean started;
        boolean finished;
        boolean failureHandled;
        Throwable futureFailure;

        Task(Request request, SceneRayBudget.Round round) {
            this.request = request;
            this.round = round;
        }
    }
}
