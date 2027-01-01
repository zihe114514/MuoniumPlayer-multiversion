package com.muoniumplayer.core.ncm.music;

import java.util.concurrent.atomic.AtomicLong;

/** One timeline for automatic recommendations and explicit playback commands. */
final class RecommendationIntent {
    private static final AtomicLong REVISION = new AtomicLong();

    private RecommendationIntent() {}

    static long invalidate() { return REVISION.incrementAndGet(); }
    static long current() { return REVISION.get(); }

    static boolean matches(long revision, MusicSourceIdentity source) {
        return current() == revision && !source.invalidated()
                && source.platform() == MusicServices.getCurrentPlatform()
                && !com.muoniumplayer.party.MpPartyClient.inRoom()
                && !ExternalPlayback.isMirroring()
                && !com.muoniumplayer.core.ncm.spotify.SpotifyConnectMirror.isMirroring();
    }
}
