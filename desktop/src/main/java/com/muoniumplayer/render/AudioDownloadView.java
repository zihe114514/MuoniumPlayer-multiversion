package com.muoniumplayer.render;

import com.muoniumplayer.download.AudioDownloadProgress;

/** Publish transfer state without drawing on the download thread. */
public enum AudioDownloadView implements AudioDownloadProgress.Listener {
    INSTANCE;

    @Override public void begin() {
        DesktopFeedback.beginDownload();
    }

    @Override public void progress(double value) {
        DesktopFeedback.updateProgress(value);
    }

    @Override public void speed(String text) {
        DesktopFeedback.updateSpeed(text);
    }

    @Override public void finish() {
        DesktopFeedback.finishDownload();
    }

    @Override public void cancel() {
        DesktopFeedback.cancelDownload();
    }
}
