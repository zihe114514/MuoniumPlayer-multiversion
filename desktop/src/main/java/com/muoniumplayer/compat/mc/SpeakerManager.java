package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.ncm.music.acoustics.SpeakerSession;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerStore;

/** No world is joined on the desktop. Expose the real disconnected speaker state to the effects page. */
public final class SpeakerManager {
    private SpeakerManager() {}
    private static final class Holder {
        static final SpeakerSession SESSION = new SpeakerSession(SpeakerStore.load());
    }
    public static SpeakerSession controls() { return Holder.SESSION; }
}
