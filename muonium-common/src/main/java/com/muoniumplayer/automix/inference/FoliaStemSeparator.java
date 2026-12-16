package com.muoniumplayer.automix.inference;

import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.ncm.music.AnalysisAudio;
import com.muoniumplayer.core.ncm.music.acoustics.PortableStemCache;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CancellationException;

/** HTDemucs ONNX 适配器。它把繁重的分离保留在下载的 Folia Python 运行时中。 */
public final class FoliaStemSeparator {
    /** 模型只认这个采样率；素材缓存也按它落盘，两处必须是同一个数（{@link FoliaStemProfile#MATERIAL_RATE}）。 */
    private static final int MODEL_RATE = FoliaStemProfile.MATERIAL_RATE;
    /** 素材缓存的编码宽度：模型输出 float32，逐字节写盘，没有头。 */
    private static final int FLOAT_BYTES = 4;
    private static final long TIMEOUT_SECONDS = 180L;

    public static final class Busy extends CancellationException {}

    private FoliaStemSeparator() {}

    public static FoliaStemProfile analyse(File source, long startMillis, long lengthMillis,
                                    AnalysisAudio audio, float[] decodedMono, boolean outgoing, File material) {
        if (source == null || audio == null || lengthMillis <= 0L
                || !FoliaModelManager.hasStemModel()) return null;
        File materialPart = material == null ? null : new File(material.getAbsolutePath() + ".part");
        // 推理引擎按平台各一条：安卓走进程内 ONNX Runtime，桌面走 Python 子进程。
        if (FoliaModelManager.preferOnnxInference()) {
            if (!FoliaModelManager.isInstalled(FoliaModelManager.Kind.ONNX_RUNTIME)) {
                System.err.println("[Automix/Folia] HTDemucs ONNX 不可用: 运行包不完整（"
                        + FoliaModelManager.onnxRuntimeStatus() + "）");
                FoliaRunner.delete(materialPart);
                return null;
            }
            if (!FoliaOnnx.available()) {
                FoliaRunner.delete(materialPart);
                return null;   // 具体失败原因已由 FoliaOnnx 打印
            }
            try {
                float[] mono = decodedMono != null ? decodedMono : audio.readMono(startMillis, lengthMillis);
                if (mono.length < MODEL_RATE / 2) return null;
                float[] samples = FoliaRunner.resample(mono, audio.sampleRate(), MODEL_RATE);
                FoliaStemProfile profile = FoliaStemOnnx.analyse(samples, startMillis, lengthMillis,
                        !outgoing, materialPart);
                if (Thread.currentThread().isInterrupted() || profile == null || !profile.isUsable()) {
                    FoliaRunner.delete(materialPart);
                    return null;
                }
                if (materialPart == null) {
                    profile.materialFrames = 0L;          // 出场侧只要时间戳，没有素材可发布
                } else if (!publishMaterial(materialPart, material, profile)) {
                    FoliaRunner.delete(materialPart);
                    profile.materialFrames = 0L;
                }
                return profile;
            } catch (CancellationException cancelled) {
                FoliaRunner.delete(materialPart);
                return null;
            } catch (Throwable failure) {
                System.err.println("[Automix/Folia] HTDemucs unavailable: " + failure.getMessage());
                FoliaRunner.delete(materialPart);
                return null;
            }
        }
        if (!FoliaModelManager.isInstalled(FoliaModelManager.Kind.RUNTIME)) return null;
        File input = null, output = null, script = null;
        try {
            float[] mono = decodedMono != null ? decodedMono : audio.readMono(startMillis, lengthMillis);
            if (mono.length < MODEL_RATE / 2) return null;
            float[] samples = FoliaRunner.resample(mono, audio.sampleRate(), MODEL_RATE);
            var kind = FoliaModelManager.stemKind();
            if (PortablePlatform.SUPPORTED) {
                var type = kind == FoliaModelManager.Kind.HTDEMUCS_6S
                        ? FoliaMusicSeparator.Profile.SIX : FoliaMusicSeparator.Profile.FOUR;
                float[][] cached = PortableStemCache.analysisWindow(source.toPath(), type, startMillis, samples.length);
                AutomixWork.checkCancelled();
                if (cached == null) {
                    try (var session = new StemSession(type, new com.muoniumplayer.core.audio.ffmpeg.CancellationToken(), true)) {
                        session.open();
                        cached = analyseWindows(type, samples, session);
                    }
                }
                AutomixWork.checkCancelled();
                FoliaStemProfile hit = FoliaStemOnnx.evidence(samples, cached, startMillis, lengthMillis,
                        materialPart != null, materialPart);
                if (!hit.isUsable() || Thread.currentThread().isInterrupted()) return null;
                if (materialPart != null && !publishMaterial(materialPart, material, hit)) hit.materialFrames = 0;
                return hit;
            }
            input = File.createTempFile("folia-stems-", ".f32");
            output = File.createTempFile("folia-stems-", ".json");
            FoliaRunner.writePlanes(input, samples, 2);
            script = FoliaRunner.script("folia_htdemucs.py");
            FoliaRunner.run(output, new ProcessBuilder(FoliaModelManager.pythonExecutable().getAbsolutePath(),
                    script.getAbsolutePath(), input.getAbsolutePath(), "-",
                    FoliaModelManager.path(kind).getAbsolutePath(),
                    materialPart == null ? "-" : materialPart.getAbsolutePath()), TIMEOUT_SECONDS);
            JsonObject root = JsonParser.parseString(new String(Files.readAllBytes(output.toPath()),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            FoliaStemProfile profile = new FoliaStemProfile();
            profile.windowStartMillis = startMillis;
            profile.windowLengthMillis = lengthMillis;
            profile.vocalStartMillis = absolute(startMillis, root, "vocal_start");
            profile.vocalEndMillis = absolute(startMillis, root, "vocal_end");
            profile.sustainedVocalEndMillis = absolute(startMillis, root, "sustained_vocal_end");
            profile.drumEndMillis = absolute(startMillis, root, "drum_end");
            profile.bassEndMillis = absolute(startMillis, root, "bass_end");
            profile.confidence = number(root, "confidence");
            // 老 profile 没这个键：number() 还 -1，于是落在可信区间之外，素材这一路自动不启用，
            // 时间戳证据照旧。不必为此作废整份缓存、把每首歌重新推理一遍。
            profile.vocalProjection = number(root, "vocal_projection");
            profile.materialFrames = longOr(root, "samples", -1L);
            if (Thread.currentThread().isInterrupted() || !profile.isUsable()) {
                return null;
            }
            if (materialPart == null) {
                profile.materialFrames = 0L;              // 出场侧只要时间戳，没有素材可发布
            } else if (!publishMaterial(materialPart, material, profile)) {
                profile.materialFrames = 0L;
            }
            return profile;
        } catch (Busy busy) {
            throw busy;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (CancellationException cancelled) {
            return null;
        } catch (Throwable failure) {
            System.err.println("[Automix/Folia] HTDemucs unavailable: " + failure.getMessage());
            return null;
        } finally {
            FoliaRunner.delete(materialPart);
            FoliaRunner.delete(input);
            FoliaRunner.delete(output);
            FoliaRunner.delete(script);
        }
    }

    /** 与桌面窗口分析相同的 1/4 交叠及首尾权重。管道已经将左右预测取均值。 */
    static float[][] analyseWindows(FoliaMusicSeparator.Profile profile, float[] mono, FoliaMusicSeparator.Model model)
            throws Exception {
        int size = profile.size, overlap = size / 4, hop = size - overlap;
        float[] batch = new float[2 * size];
        float[][] prediction = new float[profile.channels][size];
        float[][] out = new float[3][mono.length];
        int[] stems = {0, 1, 3};
        for (int start = 0; start < mono.length; start += hop) {
            AutomixWork.checkCancelled();
            int count = Math.min(size, mono.length - start);
            boolean last = start + count == mono.length;
            for (int c = 0; c < 2; c++) {
                System.arraycopy(mono, start, batch, c * size, count);
                if (last) java.util.Arrays.fill(batch, c * size + count, (c + 1) * size, 0);
            }
            model.infer(batch, prediction, last);
            for (int s = 0; s < stems.length; s++) {
                float[] values = prediction[stems[s]];
                for (int f = 0; f < count; f++) {
                    float v = values[f];
                    if (!Float.isFinite(v)) throw new java.io.IOException("分轨模型电平异常");
                    if (start != 0 && f < overlap) {
                        float old = out[s][start + f];
                        v = old + (v - old) * (f / (float) (overlap - 1));
                    }
                    out[s][start + f] = v;
                }
            }
            if (last) break;
            FoliaInferenceBudget.yieldToGame();
        }
        return out;
    }

    /**
     * 把模型写好的素材从 {@code .part} 落成正式缓存文件。
     *
     * <p>先量长度再换名，是因为这份缓存的正确性完全建立在「素材第 0 帧 = 窗口第 0 帧」上：
     * 半截文件（进程被超时杀在写的中途、磁盘满）一旦当成好的用下去，交接期减掉的就是错位的人声，
     * 听起来是伴奏被啃掉一块，比没有素材严重得多。缓存头里记的是帧数，按 float32 折成字节校验。</p>
     */
    private static boolean publishMaterial(File part, File target, FoliaStemProfile profile) {
        try {
            if (!profile.hasVocalMaterial()) return false;
            if (!part.isFile() || part.length() != profile.materialFrames * FLOAT_BYTES) return false;
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return target.isFile();
        } catch (Throwable failure) {
            System.err.println("[Automix/Folia] 人声素材落盘失败: " + failure.getMessage());
            return false;
        }
    }

    private static long longOr(JsonObject root, String name, long missing) {
        return root.has(name) && !root.get(name).isJsonNull() ? root.get(name).getAsLong() : missing;
    }

    private static long absolute(long origin, JsonObject root, String name) {
        float value = number(root, name);
        return value < 0f ? -1L : origin + Math.round(value * 1000f);
    }

    private static float number(JsonObject root, String name) {
        return root.has(name) && !root.get(name).isJsonNull() ? root.get(name).getAsFloat() : -1f;
    }
}
