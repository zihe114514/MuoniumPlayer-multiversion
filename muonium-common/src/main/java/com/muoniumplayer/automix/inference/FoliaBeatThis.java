package com.muoniumplayer.automix.inference;

import com.muoniumplayer.automix.analysis.AutomixAnalyzer;
import com.muoniumplayer.automix.model.FoliaModelManager;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CancellationException;

/** Beat This! ONNX 适配器。它在下载的 Folia Python 运行时中运行。 */
public final class FoliaBeatThis {
    private static final int MODEL_RATE = 22_050;

    private FoliaBeatThis() {}

    public static AutomixAnalyzer.BeatGrid analyse(float[] mono, int sampleRate, boolean outgoing) {
        if (mono == null || mono.length < MODEL_RATE || sampleRate <= 0) return null;
        if (!FoliaModelManager.isInstalled(FoliaModelManager.Kind.BEAT_THIS)) return null;
        if (Thread.currentThread().isInterrupted()) return null;
        float[] resampled;
        try {
            resampled = FoliaRunner.resample(mono, sampleRate, MODEL_RATE);
        } catch (CancellationException cancelled) {
            return null;
        }
        // 推理引擎按平台各一条：安卓走进程内 ONNX Runtime，桌面走 Python 子进程。
        if (FoliaModelManager.preferOnnxInference()) {
            if (!FoliaModelManager.isInstalled(FoliaModelManager.Kind.ONNX_RUNTIME)) {
                System.err.println("[Automix/Folia] Beat This ONNX 不可用: 运行包不完整（"
                        + FoliaModelManager.onnxRuntimeStatus() + "）");
                return null;
            }
            if (!FoliaOnnx.available()) {
                return null;   // 具体失败原因已由 FoliaOnnx 打印
            }
            double[][] grid = FoliaBeatOnnx.analyse(resampled);
            if (grid == null) return null;
            return grid(grid[0], grid[1], outgoing);
        }
        if (!FoliaModelManager.isInstalled(FoliaModelManager.Kind.RUNTIME)) return null;
        File input = null, output = null, script = null;
        try {
            input = File.createTempFile("folia-beat-", ".raw");
            output = File.createTempFile("folia-beat-", ".json");
            FoliaRunner.writePlanes(input, resampled, 1);
            script = FoliaRunner.script("folia_beat_this.py");
            FoliaRunner.run(new ProcessBuilder(FoliaModelManager.pythonExecutable().getAbsolutePath(),
                    script.getAbsolutePath(), input.getAbsolutePath(),
                    FoliaModelManager.path(FoliaModelManager.Kind.BEAT_THIS).getAbsolutePath(),
                    output.getAbsolutePath()), 120L);
            JsonObject root = JsonParser.parseString(new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
            double[] beats = numbers(root.getAsJsonArray("beats"));
            double[] downbeats = numbers(root.getAsJsonArray("downbeats"));
            return grid(beats, downbeats, outgoing);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (CancellationException cancelled) {
            return null;
        } catch (Throwable failure) {
            System.err.println("[Automix/Folia] Beat This unavailable: " + failure.getMessage());
            return null;
        } finally {
            FoliaRunner.delete(input); FoliaRunner.delete(output); FoliaRunner.delete(script);
        }
    }

    private static AutomixAnalyzer.BeatGrid grid(double[] beats, double[] downbeats, boolean outgoing) {
        if (beats.length < 8) return null;
        double[] intervals = new double[beats.length - 1];
        for (int i = 1; i < beats.length; i++) intervals[i - 1] = beats[i] - beats[i - 1];
        Arrays.sort(intervals);
        double period = intervals[intervals.length / 2];
        if (!(period > .18) || !(period < 2.0)) return null;
        double mean = 0.0; for (double interval : intervals) mean += interval; mean /= intervals.length;
        double variance = 0.0; for (double interval : intervals) variance += (interval - mean) * (interval - mean);
        double tolerance = Math.sqrt(variance / intervals.length) / period;
        float confidence = (float) Math.max(.2, Math.min(1.0, 1.0 - tolerance * 8.0));
        double phase = positive(beats[beats.length - 1], period) * 1000.0;
        double barBeat = downbeats.length > 0 ? downbeats[outgoing ? downbeats.length - 1 : 0] : beats[beats.length - 1];
        double bar = positive(barBeat, period * 4.0) * 1000.0;
        return new AutomixAnalyzer.BeatGrid((float) (60.0 / period), (float) phase, (float) bar,
                confidence, (float) Math.max(.003, Math.min(.05, tolerance)));
    }

    private static double positive(double value, double period) {
        double out = value % period; return out < 0.0 ? out + period : out;
    }

    private static double[] numbers(JsonArray array) {
        double[] values = new double[array == null ? 0 : array.size()];
        for (int i = 0; i < values.length; i++) values[i] = array.get(i).getAsDouble();
        return values;
    }
}
