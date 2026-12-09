package com.muoniumplayer.core.ncm.music;

import com.google.gson.Gson;
import com.muoniumplayer.core.ncm.music.dto.Music;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExternalTrackSelectionTest {
    private static final Gson GSON = new Gson();
    private static ExternalSnapshot snapshot(String artist) {
        return ExternalSnapshot.parseState("""
                {"session":true,"app":"fixture","title":"Morning Rain","artist":"%s","album":"First Light","durMs":180000}
                """.formatted(artist), 1);
    }
    private static Music item(int id, String name, String artist, String album, int duration) {
        return GSON.fromJson("""
                {"id":%d,"name":"%s","ar":[{"name":"%s"}],"al":{"name":"%s"},"dt":%d}
                """.formatted(id,name,artist,album,duration), Music.class);
    }

    @Test void slowerAccurateProviderWinsOverFirstResult() {
        var started = new CountDownLatch(3);
        var result = ExternalTrackMatcher.search(snapshot("Mira Chen"), (provider,k,t,a) -> {
            started.countDown();
            try {
                if (!started.await(1000,TimeUnit.MILLISECONDS)) return List.of();
                if (provider==MusicPlatform.KUGOU) Thread.sleep(80);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return List.of();
            }
            if (provider==MusicPlatform.NETEASE)
                return List.of(item(1,"Morning Rain","Other Artist","Other EP",179999),
                               item(2,"Morning Rain","Mira Chen","Greatest Hits",180600));
            if (provider==MusicPlatform.KUGOU)
                return List.of(item(3,"Morning Rain","Mira Chen","First Light",180000));
            return List.of(item(4,"Morning Rain (Live)","Mira Chen","First Light",180000));
        });
        assertNotNull(result);
        assertEquals(3, result.music().getId());
    }

    @Test void refusesTitleAndDurationWithoutIdentity() {
        assertNull(ExternalTrackMatcher.search(snapshot(""), (provider,k,t,a) ->
                List.of(item(1,"Morning Rain","Other Artist","Other EP",180000))));
    }
}
