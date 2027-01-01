package com.muoniumplayer.core.ncm.music;

import java.nio.ByteBuffer;

/** Thread-confined JNI calls. Only the media worker may enter this API. */
final class SmtcNativeBridge {
    private SmtcNativeBridge() {}
    static native void initialize();
    static native void shutdown();
    static native boolean snapshot(ByteBuffer target, boolean force);
    static native byte[] art();
    static native long pump();
    static native boolean command(String name, String data, long first, long second, byte[] image);
}
