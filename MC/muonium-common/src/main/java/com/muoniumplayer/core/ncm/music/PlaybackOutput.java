package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.audio.output.OpenAlPcmSink;
import com.muoniumplayer.core.ncm.music.audio.OpenALAudioDevice;
import com.muoniumplayer.playback.PlaybackWatchdog;
import java.util.function.BiConsumer;
import com.muoniumplayer.core.utils.other.multithreading.LatestWork;
import repackage.processing.sound.Engine;

import java.io.IOException;

/** 设备探测与重建不占用播放器状态锁。引擎重启后才取锁，重新接回当时仍属于播放器的两路。 */
final class PlaybackOutput {
    private static final LatestWork RELOAD = new LatestWork("Muonium-Output", 1);

    private PlaybackOutput() {}

    static String formatDeviceName(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("OpenAL Soft on ")) {
            trimmed = trimmed.substring("OpenAL Soft on ".length()).trim();
        }
        return trimmed;
    }

    static void recoverIfStalled(AudioPlayer player, PlaybackWatchdog watchdog) {
        if (!Engine.isCreated() || Engine.isOutputRunning() || player.isPausing() || player.isFinished()) return;
        if (watchdog.tryRecoveryProbe(System.currentTimeMillis()) && OpenALAudioDevice.hasDefaultOutputDevice()) {
            reload(null);
        }
    }

    static void requestReload(BiConsumer<String, Boolean> notice) {
        RELOAD.submit(ticket -> reload(notice));
    }

    static synchronized boolean reload(BiConsumer<String, Boolean> notice) {
        OpenAlPcmSink.ReloadSummary summary = OpenALAudioDevice.reloadActiveOutputs();
        boolean engineRestarted = false;
        Throwable engineFailure = null;
        if (Engine.isCreated()
                && !Engine.isOutputRunning()) {
            if (!OpenALAudioDevice.hasDefaultOutputDevice()) {
                engineFailure = new IOException("未检测到可用的音频输出设备");
            } else {
                try {
                    engineRestarted = Engine.restartSynthIfStopped();
                    if (engineRestarted) {
                        synchronized (CloudMusic.PLAYER_STATE_LOCK) {
                            AudioPlayer active = CloudMusic.player;
                            AudioPlayer fading = CloudMusic.fadingOutPlayer;
                            if (active != null) active.reattachAfterEngineRestart();
                            if (fading != null && fading != active) fading.reattachAfterEngineRestart();
                        }
                    }
                } catch (Throwable failure) {
                    engineFailure = failure;
                }
            }
        }

        boolean success = engineFailure == null && summary.failed() == 0
                && (summary.reloaded() > 0 || engineRestarted || OpenALAudioDevice.hasDefaultOutputDevice());
        if (notice != null) {
            String device = formatDeviceName(
                    summary.deviceName().isEmpty() ? OpenALAudioDevice.activeDeviceName() : summary.deviceName());
            String detail;
            if (success) {
                if (summary.reloaded() > 0 || engineRestarted) {
                    detail = device.isEmpty() ? "已重新打开默认音频输出" : "已切换到「" + device + "」";
                } else {
                    detail = device.isEmpty() ? "默认音频输出设备正常" : "当前默认设备「" + device + "」可用";
                }
            } else {
                Throwable cause = engineFailure != null ? engineFailure : summary.failure();
                String message = cause == null || cause.getMessage() == null ? "" : cause.getMessage().trim();
                detail = message.isEmpty() ? "未检测到可用的音频输出设备" : "重建失败：" + message;
            }
            try {
                notice.accept(detail, success);
            } catch (Throwable ignored) {
            }
        }
        return success;
    }
}
