package com.muoniumplayer.automix.inference;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.TimeUnit;

import static com.muoniumplayer.automix.inference.FoliaMusicSeparator.INFERENCE;

/** 一个请求独占一个管道，只有完成握手并完整读出末块的进程可以回池。 */
final class StemSession implements FoliaMusicSeparator.Model {
    private static final long IDLE = TimeUnit.SECONDS.toNanos(60);
    private static volatile Child resident;
    private static volatile boolean stopping;
    private final Profile profile;
    private final CancellationToken cancel;
    private final boolean optional;
    private boolean acquired, reusable;
    private Child child;

    StemSession(Profile profile, CancellationToken cancel, boolean optional) {
        this.profile = profile;
        this.cancel = cancel;
        this.optional = optional;
    }

    private record Stamp(File path, Object key, long bytes, FileTime modified) {
        static Stamp read(File file) throws IOException {
            var info = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
            return new Stamp(file.getAbsoluteFile(), info.fileKey(), info.size(), info.lastModifiedTime());
        }
    }

    private record Identity(Profile profile, Stamp weights, Stamp python) {
        static Identity read(Profile profile) throws IOException {
            var weights = FoliaModelManager.path(profile.kind);
            var python = FoliaModelManager.pythonExecutable();
            if (python == null || !python.isFile() || !weights.isFile()) throw new FoliaMusicSeparator.Missing();
            return new Identity(profile, Stamp.read(weights), Stamp.read(python));
        }
    }

    static boolean warm(Profile p) {
        Child current = resident;
        return current != null && current.ready && !current.retire && current.id.profile == p;
    }

    private static long freeMemory() {
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)
                return os.getFreeMemorySize();
        } catch (LinkageError | RuntimeException unavailable) {
            // 精简运行时可能不包含 jdk.management。
        }
        return -1;
    }

    static boolean headroom(Profile p) {
        long free = freeMemory();
        return free < 0 || free >= ((p == Profile.SIX ? 1408L : 768L) << 20);
    }

    static void releaseIdle() {
        Child current = resident;
        if (current != null) current.retire = true;
    }

    static void shutdown() {
        stopping = true;
        Child current = resident;
        if (current != null) {
            current.process.destroyForcibly();
            FoliaRunner.delete(current.script);
        }
    }

    public void open() throws Exception {
        cancel.throwIfCancelled();
        if (optional) {
            if (!INFERENCE.tryAcquire(200, TimeUnit.MILLISECONDS)) throw new FoliaStemSeparator.Busy();
        } else {
            while (!INFERENCE.tryAcquire(100, TimeUnit.MILLISECONDS)) cancel.throwIfCancelled();
        }
        acquired = true;
        cancel.throwIfCancelled();
        if (stopping) throw new IOException("分轨已停止");
        Identity id = Identity.read(profile);
        Child current = resident;
        if (current != null && (!current.id.equals(id) || current.retire || !current.responds(cancel))) {
            current.dispose();
            current = null;
            cancel.throwIfCancelled();
            if (stopping) throw new IOException("分轨已停止");
        }
        if (current == null) {
            child = new Child(id);
            resident = child;
            if (stopping) throw new IOException("分轨已停止");
            child.start(cancel);
        } else {
            child = current;
        }
        reusable = true;
    }

    public void infer(float[] input, float[][] output) throws IOException { infer(input, output, true); }

    public void infer(float[] input, float[][] output, boolean last) throws IOException {
        cancel.throwIfCancelled();
        reusable = false;
        child.run(input, output, last, cancel);
        reusable = last;
    }

    public void close() {
        if (!acquired) return;
        try {
            if (child != null) {
                if (!reusable || child.retire || stopping || !child.process.isAlive()) child.dispose();
                else child.idleSince = System.nanoTime();
            }
        } finally {
            acquired = false;
            INFERENCE.release();
        }
    }

    private static final class Child {
        final Identity id;
        final File script;
        final Process process;
        final byte[] bytes;
        final FloatBuffer floats;
        final Thread watcher;
        volatile boolean ready, retire;
        volatile long idleSince;
        volatile Operation operation;

        record Operation(Thread owner, CancellationToken cancel, long deadline) {}

        Child(Identity id) throws IOException {
            this.id = id;
            bytes = new byte[id.profile.size * 8];
            floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
            script = FoliaRunner.script("folia_music_stems.py");
            try {
                int threads = Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() / 3));
                process = new ProcessBuilder(id.python.path.getAbsolutePath(), script.getAbsolutePath(),
                        id.weights.path.getAbsolutePath(), Integer.toString(threads), Integer.toString(id.profile.channels))
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            } catch (IOException | RuntimeException failure) {
                FoliaRunner.delete(script);
                throw failure;
            }
            watcher = new Thread(this::watch, "Muonium-Stem-Session");
            watcher.setDaemon(true);
            watcher.start();
        }

        private void begin(CancellationToken cancel) {
            operation = new Operation(Thread.currentThread(), cancel, System.nanoTime() + TimeUnit.SECONDS.toNanos(120));
        }

        // Windows 上进程刚刚退出时存活标志可能滞后。占有独占管道后再确认对端可用。
        boolean responds(CancellationToken cancel) {
            if (!ready || !process.isAlive()) return false;
            operation = new Operation(Thread.currentThread(), cancel, System.nanoTime() + TimeUnit.SECONDS.toNanos(2));
            try {
                process.getOutputStream().write('P');
                process.getOutputStream().flush();
                if (process.getInputStream().read() != 'R') return false;
                operation = null;
                return true;
            } catch (IOException closed) {
                return false;
            }
        }

        void start(CancellationToken cancel) throws IOException {
            begin(cancel);
            boolean verified = FoliaModelManager.verifyStemFile(id.weights.path, id.profile.kind,
                    () -> cancel.isCancelled() || stopping || Thread.currentThread().isInterrupted());
            cancel.throwIfCancelled();
            if (!verified || !id.equals(Identity.read(id.profile))) throw new FoliaMusicSeparator.Missing();
            process.getOutputStream().write('L');
            process.getOutputStream().flush();
            if (process.getInputStream().read() != 'R') throw new IOException("分轨模型初始化失败");
            operation = null;
            ready = true;
        }

        void run(float[] input, float[][] output, boolean last, CancellationToken cancel) throws IOException {
            begin(cancel);
            floats.clear().put(input);
            var pipe = process.getOutputStream();
            pipe.write(last ? 'T' : 'B');
            pipe.write(bytes);
            pipe.flush();
            for (int i = 0; i < output.length; i += 2) {
                if (process.getInputStream().readNBytes(bytes, 0, bytes.length) != bytes.length)
                    throw new EOFException("本地分轨进程意外结束");
                floats.clear().get(output[i]).get(output[i + 1]);
            }
            operation = null;
        }

        void watch() {
            try {
                int polls = 0;
                while (true) {
                    Thread.sleep(150);
                    Operation op = operation;
                    if (op != null && (op.cancel.isCancelled() || op.owner.isInterrupted()
                            || System.nanoTime() - op.deadline >= 0) && operation == op) {
                        process.destroyForcibly();
                        return;
                    }
                    if (op != null || !INFERENCE.tryAcquire()) continue;
                    try {
                        if (resident != this) return;
                        long free = ++polls % 20 == 0 ? freeMemory() : -1;
                        if (retire || !process.isAlive() || System.nanoTime() - idleSince >= IDLE
                                || free >= 0 && free < (768L << 20)) {
                            dispose();
                            return;
                        }
                    } finally {
                        INFERENCE.release();
                    }
                }
            } catch (InterruptedException done) { Thread.currentThread().interrupt(); }
        }

        void dispose() {
            if (resident == this) resident = null;
            if (Thread.currentThread() != watcher) watcher.interrupt();
            try {
                if (operation != null) process.destroyForcibly();
                process.getOutputStream().close();
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (IOException failure) {
                process.destroyForcibly();
            } catch (InterruptedException interrupted) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            } finally {
                FoliaRunner.delete(script);
            }
        }
    }
}
