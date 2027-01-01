package com.muoniumplayer.automix.inference;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/** Desktop model I/O. Only the analysis worker owns the child and its temporary files. */
final class FoliaRunner {
    private FoliaRunner() {}

    static ProcessBuilder stemCommand(File python, File script, File input, File weights, File material) {
        return new ProcessBuilder(python.getAbsolutePath(), script.getAbsolutePath(), input.getAbsolutePath(),
                "-", weights.getAbsolutePath(), material == null ? "-" : material.getAbsolutePath());
    }

    static Process startStemSession(File python, File script, File weights, int threads, int channels)
            throws IOException {
        return new ProcessBuilder(python.getAbsolutePath(), script.getAbsolutePath(), weights.getAbsolutePath(),
                Integer.toString(threads), Integer.toString(channels))
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }

    static float[] resample(float[] input, int from, int to) {
        if (from == to || input.length == 0) return input;
        int length = Math.max(1, (int) Math.round(input.length * (double) to / from));
        float[] output = new float[length];
        for (int i = 0; i < length; i++) {
            if ((i & 65535) == 0) AutomixWork.checkCancelled();
            double position = i * (double) from / to;
            int a = Math.min(input.length - 1, (int) position);
            int b = Math.min(input.length - 1, a + 1);
            double t = position - a;
            output[i] = (float) (input[a] * (1.0 - t) + input[b] * t);
        }
        return output;
    }

    /** HTDemucs expects two complete planes with the same mono data. */
    static void writePlanes(File input, float[] samples, int planes) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN);
        try (OutputStream out = Files.newOutputStream(input.toPath())) {
            for (int plane = 0; plane < planes; plane++) {
                for (int offset = 0; offset < samples.length; ) {
                    AutomixWork.checkCancelled();
                    int count = Math.min(samples.length - offset, buffer.capacity() / Float.BYTES);
                    buffer.clear();
                    for (int i = 0; i < count; i++) buffer.putFloat(samples[offset + i]);
                    out.write(buffer.array(), 0, buffer.position());
                    offset += count;
                }
            }
        }
    }

    static File script(String name) throws IOException {
        try (InputStream in = FoliaRunner.class.getResourceAsStream("/muonium/automix/" + name)) {
            if (in == null) throw new IOException("Missing Folia resource " + name);
            File file = File.createTempFile("folia-", ".py");
            try (OutputStream out = Files.newOutputStream(file.toPath())) {
                in.transferTo(out);
            } catch (IOException failure) {
                delete(file);
                throw failure;
            }
            return file;
        }
    }

    /** Redirect before waiting so a full stdout pipe cannot stall the worker. */
    static void run(File result, ProcessBuilder builder, long timeoutSeconds) throws IOException, InterruptedException {
        AutomixWork.checkCancelled();
        File log = File.createTempFile("folia-", ".log");
        Process process = null;
        try {
            process = builder.redirectError(log).redirectOutput(result).start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("Model timed out after " + timeoutSeconds + "s");
            }
            if (process.exitValue() != 0) {
                try (InputStream in = Files.newInputStream(log.toPath())) {
                    throw new IOException("Model exited " + process.exitValue() + " "
                            + new String(in.readNBytes(8192), StandardCharsets.UTF_8));
                }
            }
        } finally {
            try {
                if (process != null && process.isAlive()) {
                    process.destroyForcibly();
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        System.err.println("[Automix/Folia] Model process did not exit after cancellation");
                    }
                }
            } finally {
                delete(log);
            }
        }
    }

    static void delete(File file) {
        if (file == null) return;
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException failure) {
            System.err.println("[Automix/Folia] Temporary file cleanup failed: " + failure.getMessage());
        }
    }
}
