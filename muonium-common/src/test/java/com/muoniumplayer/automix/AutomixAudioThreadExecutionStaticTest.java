package com.muoniumplayer.automix;

import com.muoniumplayer.testsupport.AutomixSources;

import com.muoniumplayer.automix.planning.AutomixPlan;
import com.muoniumplayer.automix.planning.FoliaTransitionStyle;
import com.muoniumplayer.automix.playback.AutomixTransitionEngine;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自动过渡的音频线程行为与 DSP 写入边界。
 *
 * <p>执行器行为由可控时钟和假播放牌验证；源码断言保留直写端口与共享曲线写入器边界。</p>
 */
class AutomixAudioThreadExecutionStaticTest {

    private static final Path JAVA = ProjectPaths.sharedJava();

    /**
     * 完成竞态，通过算术而非锁定来消除。
     *
     * <p>The executor clears its active transition and then flattens the owned incoming deck.
     * 音频任务已经在处理的帧仍可能在之后到达，因此计划自身的结束状态
     * 必须<em>就是</em>扁平化状态——否则一次意外写入可能导致低音切除或
     * 人声消除卡在听众保留的通道上。</p>
     */
    @Test
    @DisplayName("斜坡终点的曲线全部回到中性，晚到的一帧不可能把进场 deck 掀平")
    void lastFrameOfTheRampIsIndistinguishableFromTheReset() {
        AutomixPlan[] plans = {
                plan(FoliaTransitionStyle.BASS_SWAP, .62f, 1.02f, -2.5f, 1.5f),
                plan(FoliaTransitionStyle.TAIL_RIDE, .62f, .96f, 3f, -3f),
                plan(FoliaTransitionStyle.PLAIN_BLEND, 0f, 1f, 0f, 0f),
                plan(null, .4f, .94f, -1f, 2f),
        };

        for (AutomixPlan plan : plans) {
            assertEquals(1f, plan.incomingGain(1.0), .0001f,
                    "进场增益必须回到 1，否则混响或音量偏移会留在曲子里");
            assertEquals(0f, plan.incomingBassDb(1.0), .0001f,
                    "低频 shelf 必须回到 0 dB，否则新曲会一直听起来发薄");
            assertEquals(0f, plan.incomingVocalDepth(1.0), .0001f,
                    "人声消除必须释放干净，否则歌会一直缺主唱");
            assertEquals(0f, plan.incomingMidDb(1.0), .0001f, "中频补偿必须归零");
            assertEquals(0f, plan.incomingHighDb(1.0), .0001f, "高频补偿必须归零");
        }
    }

    /** 一个曲线写入器，两个时钟：回退帧必须与音频线程帧具有相同的形状。 */
    @Test
    @DisplayName("曲线只有一份实现，tick 与音频任务都走它")
    void everyCurveWriteGoesThroughTheSharedFrameWriter() throws IOException {
        String engine = read(playback("AutomixTransitionEngine.java"));
        String writer = body(engine, "private void writeTransitionFrame(Transition<D> fade, double progress)");
        assertEquals(1, count(writer, "decks.writeIncoming("), "进场 DSP 曲线必须在共享写入器中写一次");
        assertEquals(1, count(writer, "decks.writeOutgoing("), "出场 DSP 曲线必须在共享写入器中写一次");

        String tick = body(engine, "public void tick(D activeDeck)");
        String audioTask = body(engine, "private void writeTransitionFrameOnAudioThread(Transition<D> fade)");
        assertTrue(tick.contains("writeTransitionFrame(fade, progress);"),
                "监督 tick 必须使用执行器的共享帧写入器");
        assertTrue(audioTask.contains("writeTransitionFrame(fade, progress);"),
                "音频任务必须使用同一个共享帧写入器");

        String cloud = read(music("CloudMusic.java"));
        String hostTick = body(cloud, "private void waitForPlaybackCompletion()");
        assertTrue(hostTick.contains("automixPlayback.tick(ownedPlayer)"),
                "CloudMusic 只负责把宿主播放牌接入监督 tick");
        assertTrue(cloud.contains("automixPlayback.start(outgoing, incoming, plan, effectiveOverlap)"),
                "播放牌交接完成后才启动执行器");
    }

    @Test
    @DisplayName("音频任务随一次淡化注册，两条结束路径都注销")
    void audioTaskRegistersAtStartAndIsClearedOnBothCompletionPaths() throws Exception {
        AtomicLong now = new AtomicLong();
        FakeDeckAccess decks = new FakeDeckAccess();
        FakeAudioTasks tasks = new FakeAudioTasks();
        FakeListener listener = new FakeListener();
        AutomixTransitionEngine<String> engine = engine(decks, tasks, listener, now::get);

        engine.start("out", "in", AutomixPlan.manualQuickMix(1_000L), 1_000L);
        assertEquals(1, tasks.added.size(), "start 必须注册一个音频任务");
        Runnable naturalTask = tasks.added.get(0);
        assertSame(naturalTask, tasks.active.get(0));
        now.set(1_000L);
        engine.tick("in");
        assertFalse(engine.isActive(), "监督 tick 到达终点后应自然收尾");
        assertEquals(1, tasks.removed.size(), "自然结束必须注销任务");
        assertSame(naturalTask, tasks.removed.get(0));
        assertTrue(tasks.active.isEmpty());
        assertEquals(1, decks.incomingGains.size(), "自然结束帧必须写一次进场曲线");
        assertEquals(1, decks.outgoingWrites, "自然结束帧必须写一次出场曲线");
        assertEquals(1, decks.restores);
        assertEquals(List.of("out"), listener.released);
        int naturalWrites = decks.incomingGains.size();
        naturalTask.run();
        assertEquals(naturalWrites, decks.incomingGains.size(), "注销后的残留回调不得保留引擎引用");

        AtomicLong finishClock = new AtomicLong();
        FakeDeckAccess finishDecks = new FakeDeckAccess();
        FakeAudioTasks finishTasks = new FakeAudioTasks();
        FakeListener finishListener = new FakeListener();
        AutomixTransitionEngine<String> finishEngine =
                engine(finishDecks, finishTasks, finishListener, finishClock::get);
        finishEngine.start("out", "in", AutomixPlan.manualQuickMix(1_000L), 1_000L);
        Runnable finishTask = finishTasks.active.get(0);
        finishEngine.finish("in");
        assertFalse(finishEngine.isActive());
        assertEquals(1, finishTasks.removed.size(), "提前 finish 必须注销任务");
        assertSame(finishTask, finishTasks.removed.get(0));
        assertTrue(finishTasks.active.isEmpty());
        assertEquals(1, finishDecks.restores);
        assertEquals(List.of("out"), finishListener.released);
        finishTask.run();
        assertTrue(finishDecks.incomingGains.isEmpty(), "提前 finish 后的回调不得再写曲线");
    }

    @Test
    @DisplayName("音频线程停更超过 40 ms 后监督 tick 接回两条曲线")
    void tickTakesBothCurveWritesBackAfterAudioTaskStops() throws Exception {
        AtomicLong now = new AtomicLong();
        FakeDeckAccess decks = new FakeDeckAccess();
        FakeAudioTasks tasks = new FakeAudioTasks();
        AutomixTransitionEngine<String> engine = engine(decks, tasks, new FakeListener(), now::get);
        engine.start("out", "in", AutomixPlan.manualQuickMix(1_000L), 1_000L);
        Runnable audioTask = tasks.active.get(0);

        now.set(10L);
        audioTask.run();
        assertEquals(1, decks.incomingGains.size());
        assertEquals(1, decks.outgoingWrites);
        now.set(30L);
        engine.tick("in");
        assertEquals(1, decks.incomingGains.size(), "40 ms 内监督 tick 不得重复写音频曲线");
        assertEquals(1, decks.outgoingWrites);

        now.set(51L);
        engine.tick("in");
        assertEquals(2, decks.incomingGains.size(), "音频任务停更 41 ms 后 tick 应接管");
        assertEquals(2, decks.outgoingWrites, "出场曲线也应随同一帧接管");
    }

    @Test
    @DisplayName("暂停期间剩余时长和音频采样进度保持冻结")
    void pausedTransitionFreezesRemainingTimeAndAudioCurve() throws Exception {
        AtomicLong now = new AtomicLong();
        FakeDeckAccess decks = new FakeDeckAccess();
        FakeAudioTasks tasks = new FakeAudioTasks();
        FakeListener listener = new FakeListener();
        AutomixTransitionEngine<String> engine = engine(decks, tasks, listener, now::get);
        engine.start("out", "in", AutomixPlan.manualQuickMix(1_000L), 1_000L);

        now.set(250L);
        decks.activePaused = true;
        engine.tick("in");
        long frozenRemaining = engine.remainingMillis();
        assertTrue(listener.paused);
        assertEquals(1_000L, frozenRemaining);

        now.set(500L);
        tasks.active.get(0).run();
        float frozenGain = decks.incomingGains.get(0);
        now.set(800L);
        engine.tick("in");
        assertEquals(frozenRemaining, engine.remainingMillis(), "暂停经过的墙钟时间不能消耗剩余渐变");
        tasks.active.get(0).run();
        assertEquals(frozenGain, decks.incomingGains.get(1), .0001f,
                "音频任务必须继续采样冻结的进度");

        decks.activePaused = false;
        now.set(900L);
        engine.tick("in");
        assertFalse(listener.paused);
        assertEquals(900L, engine.remainingMillis(), "恢复后渐变时钟继续前进");
    }

    /** {@code *Now} 系列存在的全部原因：不排队命令的端口写入。 */
    @Test
    @DisplayName("音频线程的 setter 直写端口，不排 JSyn 命令")
    void audioThreadSettersWriteThePortDirectly() throws IOException {
        String soundFile = read(repackage("processing", "sound", "SoundFile.java"));

        assertTrue(body(soundFile, "public void setAmplitudeNow(float amp)")
                        .contains("this.player.amplitude.setValueInternal(amp)"),
                "setAmplitudeNow 必须走 setValueInternal；用 set() 的话命令要到下一个块才生效");
        assertTrue(body(soundFile, "public void setRateNow(float rate)")
                        .contains("this.player.rate.setValueInternal(this.sampleRate() * rate)"),
                "setRateNow 同样必须直写读头端口");
        String both = body(soundFile, "public boolean setRateAndStretchNow(float rate, float stretch)");
        assertTrue(both.contains("setRateNow(rate)") && both.contains("timeStretch(stretch)"),
                "速率与伸缩合成一个方法是为了固定顺序：读头先落到音高上，再让伸缩按解耦比值跑");
    }

    /**
     * 音频线程对链路绝对不能做的一件事。
     *
     * <p>{@code resetTo} / {@code resetDepthTo} / {@code resetToneTo} clear filter state, which is
     * 仅对尚未开始发声的通道正确。按每个输出缓冲区运行它们会
     * 每秒数百次清零双二阶滤波器历史，频段消除器将永远无法
     * 收敛——而且这在单元测试中是听不见的，这正是在此固定它的原因。</p>
     */
    @Test
    @DisplayName("每帧发布目标值不清滤波器状态")
    void deckTargetsArePublishedWithoutClearingFilterState() throws IOException {
        String chain = read(repackage("processing", "sound", "AutomixDeckChain.java"));
        String targets = body(chain, "public void setTargetsNow(float bassDb, float duckDepth, float midDb, float highDb)");

        for (String target : new String[]{"gainDb(bassDb)", "duckDepth(duckDepth)",
                "midGainDb(midDb)", "highGainDb(highDb)"}) {
            assertTrue(targets.contains(target), "setTargetsNow 必须发布 " + target);
        }
        for (String reset : new String[]{"resetTo(", "resetDepthTo(", "resetToneTo("}) {
            assertFalse(targets.contains(reset),
                    "setTargetsNow 不得调用 " + reset + "：那是给还没出声的 deck 用的，每帧调用会把双二阶状态清零");
        }
    }

    @Test
    @DisplayName("重复预备先停旧读头并跨过音频缓冲边界，再改写流式 ring")
    void rearmingRenderedDeckWaitsForAudioBoundaryBeforeReseeding() throws IOException {
        String audioPlayer = read(music("AudioPlayer.java"));
        String prepare = body(audioPlayer, "public void prepareStart(float millis)");

        int stop = prepare.indexOf("this.player.stop()");
        int barrier = prepare.indexOf("Engine.awaitAudioBlocks(2, 500L)");
        int cue = prepare.indexOf("float cued = cueTo(millis)");
        assertTrue(stop >= 0 && barrier > stop && cue > barrier,
                "已渲染 deck 必须先停、等待两个音频缓冲，再 cue 和重填 ring");
        assertTrue(prepare.contains("if (this.hasStartedPlayback)"),
                "只有已被音频线程消费的 deck 才需等待停稳边界");

        String engine = read(repackage("processing", "sound", "Engine.java"));
        String await = body(engine, "public static boolean awaitAudioBlocks(int blocks, long timeoutMillis)");
        assertTrue(await.contains("completed.await("));
        assertTrue(await.contains("synth.addCompletedBufferTask(barrier)"));
        assertTrue(await.contains("synth.removeCompletedBufferTask(barrier)"));
        String synthesis = new String(Files.readAllBytes(JAVA.resolve(Paths.get(
                "repackage", "com", "jsyn", "engine", "SynthesisEngine.java"))), StandardCharsets.UTF_8);
        assertTrue(body(synthesis, "public void generateNextBuffer()").contains("for (Runnable task : completedBufferTasks)"),
                "屏障必须在整块混合和输出观察之后触发");
    }

    @Test
    @DisplayName("预卷在后台预填 cue 环形缓存，音频线程首读不做同步读盘")
    void preparedDeckSeedsItsStreamedPlaybackWindow() throws IOException {
        String audioPlayer = read(music("AudioPlayer.java"));
        String prepare = body(audioPlayer, "private void primeStreamWindow(float millis)");

        assertTrue(prepare.contains("preparePlaybackWindowAt((int) index)"),
                "流式 deck 的 cue 窗口必须预填到自己的 ring，而不能只依赖 OS 页缓存");
        assertTrue(prepare.contains("primeWindowAt((int) index)"),
                "非 RAF 读取器仍保留原有的页缓存预热回退");
    }

    /** 握手的通道侧。 */
    @Test
    @DisplayName("AudioPlayer 的音频线程帧用直写路径推四组参数与速度音高")
    void audioPlayerFrameUsesTheNonQueueingPath() throws IOException {
        String player = read(music("AudioPlayer.java"));
        String frame = body(player, "void applyAutomixFrame(float fade, float bassDb, float vocalDepth, float midDb, float highDb)");

        assertTrue(frame.contains("this.player.setAmplitudeNow(effectiveAmp())"),
                "振幅必须直写，并包含 deck 的曲目增益，否则交叉淡化会晚一块生效");
        assertTrue(frame.contains("chain.setTargetsNow("),
                "四个 DSP 目标必须一次性发布");
        String speed = body(player, "private void applySpeedAndPitchNow(float tempo, float pitch)");
        assertTrue(speed.contains("applyComposed(true)"),
                "音频线程上必须以 immediate 提交合成，不能走命令队列");
        String composed = body(player, "private void applyComposed(boolean immediate)");
        // 直写只允许出现在音频线程那一支：setRateAndStretchNow(readRate, 1) 就是「没有伸缩层时的
        // 单个重采样倍率」，所以这一条同时覆盖了有/无伸缩层两种情形。
        int immediateBranch = composed.indexOf("if (immediate) {");
        int queuedBranch = composed.indexOf("} else if (engine.pitchPreserved) {");
        int tapeBranch = composed.indexOf("} else {");
        assertTrue(immediateBranch >= 0 && queuedBranch > immediateBranch && tapeBranch > queuedBranch,
                "applyComposed 的三分支结构变了，这条守卫要跟着改");
        String audioThread = composed.substring(immediateBranch, queuedBranch);
        assertTrue(audioThread.contains("deck.setRateAndStretchNow(engine.readRate, engine.stretch)"),
                "音频线程上必须直写读头与伸缩端口");
        assertTrue(!audioThread.contains("deck.rate("), "音频线程分支不能走命令队列：曲线会晚一块生效");
        // 其余两支是从界面线程进来的（用户拖滑块），只能排队。以前这里钉的是磁带分支里的
        // deck.setRateNow(...)——那是音频回调专用的直写，界面线程在音频线程读端口的同时写它并不安全，
        // 而且与本用例「音频线程才直写」的名字自相矛盾。
        String uiThread = composed.substring(queuedBranch);
        assertTrue(!uiThread.contains("setRateNow("), "界面线程路径里出现了 setRateNow（音频线程专用直写）");
        assertTrue(!uiThread.contains("setRateAndStretchNow("), "界面线程路径里出现了 setRateAndStretchNow（音频线程专用直写）");
        assertTrue(uiThread.contains("deck.rate(engine.readRate)"), "界面线程的读头必须走命令队列的 rate()");
    }

    /** 任务注册所在的钩子。 */
    @Test
    @DisplayName("Engine 暴露音频线程钩子并指向 JSyn 的任务列表")
    void engineExposesTheAudioThreadHook() throws IOException {
        String engine = read(repackage("processing", "sound", "Engine.java"));

        assertTrue(body(engine, "public static void addAudioTask(Runnable task)")
                        .contains("Engine.getEngine().synth.addAudioTask(task)"), "任务必须注册在合成器上");
        assertTrue(body(engine, "public static void removeAudioTask(Runnable task)")
                        .contains("synth.removeAudioTask(task)"), "移除必须走同一个合成器");
        assertTrue(body(engine, "public static double audioTimeSeconds()")
                        .contains("getCurrentTime()"), "音频时间必须取合成器时钟");
    }

    private static AutomixPlan plan(FoliaTransitionStyle style, float duck, float tempo,
                                    float midTiltDb, float highTiltDb) {
        return new AutomixPlan(60_000L, 8_000L, 0L, 1f,
                true, true, tempo, false, 0L, duck, "test", style,
                midTiltDb, highTiltDb, false, .42, .42, .45, false, 500.0);
    }

    @SuppressWarnings("unchecked")
    private static AutomixTransitionEngine<String> engine(
            FakeDeckAccess decks, FakeAudioTasks tasks, FakeListener listener, LongSupplier clock)
            throws Exception {
        // The clock constructor is package-private; reflection lets this shared test inject deterministic time.
        Constructor<?> constructor = AutomixTransitionEngine.class.getDeclaredConstructor(
                AutomixTransitionEngine.DeckAccess.class,
                AutomixTransitionEngine.AudioTasks.class,
                AutomixTransitionEngine.Listener.class,
                LongSupplier.class);
        constructor.setAccessible(true);
        return (AutomixTransitionEngine<String>) constructor.newInstance(decks, tasks, listener, clock);
    }

    private static final class FakeDeckAccess implements AutomixTransitionEngine.DeckAccess<String> {
        private boolean activePaused;
        private boolean outgoingPaused;
        private int outgoingWrites;
        private int restores;
        private final List<Float> incomingGains = new ArrayList<>();

        @Override public boolean isPaused(String deck) { return activePaused; }
        @Override public boolean canPause(String deck) { return !outgoingPaused; }
        @Override public void pause(String deck) { outgoingPaused = true; }
        @Override public void resume(String deck) { outgoingPaused = false; }
        @Override public void stopForReplacement(String deck) { }
        @Override public void restore(String deck) { restores++; }
        @Override public float loudnessGain(String deck) { return 1.0f; }

        @Override
        public void writeIncoming(String deck, float gain, float bassDb, float vocalDepth,
                                  float midDb, float highDb) {
            incomingGains.add(gain);
        }

        @Override
        public void writeOutgoing(String deck, float gain, float bassDb, float vocalDepth,
                                  float midDb, float highDb, float tempo, float pitch) {
            outgoingWrites++;
        }
    }

    private static final class FakeAudioTasks implements AutomixTransitionEngine.AudioTasks {
        private final List<Runnable> active = new ArrayList<>();
        private final List<Runnable> added = new ArrayList<>();
        private final List<Runnable> removed = new ArrayList<>();

        @Override public void add(Runnable task) {
            active.add(task);
            added.add(task);
        }

        @Override public void remove(Runnable task) {
            active.remove(task);
            removed.add(task);
        }
    }

    private static final class FakeListener implements AutomixTransitionEngine.Listener<String> {
        private boolean paused;
        private final List<String> released = new ArrayList<>();

        @Override public void setPaused(boolean paused) { this.paused = paused; }
        @Override public void releaseOutgoing(String outgoing) { released.add(outgoing); }
    }

    private static int count(String haystack, String needle) {
        int total = 0;
        int at = haystack.indexOf(needle);
        while (at >= 0) {
            total++;
            at = haystack.indexOf(needle, at + needle.length());
        }
        return total;
    }

    /**
     * 一个成员的文本，通过签名查找并在匹配的右大括号处截断。
     *
      * <p>字符串字面量中的大括号对于本文件所检查的成员而言无需关注，而
     * 试图处理它们的扫描器比这种做法更容易出错。</p>
     */
    private static String body(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "源码里找不到: " + signature);
        int open = source.indexOf('{', start);
        assertTrue(open > start, "签名后面没有方法体: " + signature);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return source.substring(open, i + 1);
            }
        }
        throw new AssertionError("方法体没有闭合: " + signature);
    }

    private static Path music(String file) {
        return AutomixSources.music(file);
    }

    private static Path playback(String file) {
        return ProjectPaths.sharedJava().resolve(Paths.get("com", "muoniumplayer", "automix", "playback", file));
    }

    private static Path repackage(String a, String b, String file) {
        return ProjectPaths.sourceFile(Paths.get("repackage", a, b, file));
    }

    private static String read(Path path) throws IOException {
        assertTrue(Files.isRegularFile(path), "文件不存在: " + path);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
