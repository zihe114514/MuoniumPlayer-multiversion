package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.MusicPlatform;

/** 界面线程换页、刷新二维码或离开时一次发布新状态，轮询线程只读。 */
final class AccountPage {
    private record State(MusicPlatform platform, long generation) {}
    private volatile State state = new State(null, 0);

    long open(MusicPlatform platform) {
        state = new State(platform, state.generation() + 1);
        return state.generation();
    }

    long renew() {
        return open(platform());
    }

    void leave() {
        open(null);
    }

    long generation() {
        return state.generation();
    }

    MusicPlatform platform() {
        return state.platform();
    }

    boolean accepts(MusicPlatform platform, long generation) {
        State current = state;
        return platform != null && current.platform() == platform && current.generation() == generation;
    }
}
