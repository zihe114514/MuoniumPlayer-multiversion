package com.muoniumplayer.host;

/** Only used by the opt-in graphics probe. */
public interface WindowDiagnostics {
    void resizeProbeWindow(int width, int height);
    void closeProbeWindow();
}
