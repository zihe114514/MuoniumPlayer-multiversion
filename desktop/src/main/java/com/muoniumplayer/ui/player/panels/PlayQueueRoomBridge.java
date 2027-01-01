package com.muoniumplayer.ui.player.panels;

import com.muoniumplayer.source.kugou.KuGouListenTogetherService;
import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.player.model.Music;

import java.util.List;

/** The badge and drawer must always present the same local or provider-owned queue. */
final class PlayQueueRoomBridge {
    private PlayQueueRoomBridge() {}

    static boolean roomActive() { return KuGouListenTogetherService.isActive(); }
    static List<Music> snapshot() { return KuGouListenTogetherService.getRoomSongs(); }

    static int displayQueuedCount() {
        return roomActive() ? snapshot().size() : CloudMusic.getQueuedNextCount();
    }
}
