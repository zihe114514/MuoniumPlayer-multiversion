package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.download.AudioDownloadProgress;

/** Publish to the existing widget and island, without drawing on the download thread. */
public enum AudioDownloadView implements AudioDownloadProgress.Listener {
    INSTANCE;

    @Override public void begin() {
        var info = MuoniumPlayerExtension.getInstance().musicInfo;
        info.downloading = true;
        info.downloadProgress = 0;
        info.downloadSpeed = "0 b/s";
        DownloadDynamicIsland.beginDownload();
    }

    @Override public void progress(double value) {
        var info = MuoniumPlayerExtension.getInstance().musicInfo;
        info.downloadProgress = value;
        DownloadDynamicIsland.updateProgress(value);
        if (value >= 1) info.downloading = false;
    }

    @Override public void speed(String text) {
        MuoniumPlayerExtension.getInstance().musicInfo.downloadSpeed = text;
        DownloadDynamicIsland.updateSpeed(text);
    }

    @Override public void finish() {
        var info = MuoniumPlayerExtension.getInstance().musicInfo;
        info.downloadProgress = 1.0;
        info.downloading = false;
        DownloadDynamicIsland.finishDownload();
    }

    @Override public void cancel() {
        MuoniumPlayerExtension.getInstance().musicInfo.downloading = false;
        DownloadDynamicIsland.cancelDownload();
    }
}
