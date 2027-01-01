package com.muoniumplayer.render;

import com.muoniumplayer.download.AudioDownloadProgress;

/** Publish to the existing widget and island, without drawing on the download thread. */
public enum AudioDownloadView implements AudioDownloadProgress.Listener {
    INSTANCE;

    @Override public void begin() {
        DownloadDynamicIsland.beginDownload();
    }

    @Override public void progress(double value) {
        DownloadDynamicIsland.updateProgress(value);
    }

    @Override public void speed(String text) {
        DownloadDynamicIsland.updateSpeed(text);
    }

    @Override public void finish() {
        DownloadDynamicIsland.finishDownload();
    }

    @Override public void cancel() {
        DownloadDynamicIsland.cancelDownload();
    }
}
