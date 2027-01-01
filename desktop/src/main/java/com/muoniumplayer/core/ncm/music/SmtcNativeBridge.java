package com.muoniumplayer.core.ncm.music;

import java.nio.ByteBuffer;

/** This package is the JNI symbol name in MuoniumMedia.dll. Only ExternalMediaService calls it. */
public final class SmtcNativeBridge {
    private SmtcNativeBridge() {}
    public static native void initialize();
    public static native void shutdown();
    public static native boolean snapshot(ByteBuffer target, boolean force);
    public static native byte[] art();
    public static native long pump();
    public static native boolean command(String name, String data, long first, long second, byte[] image);
}
