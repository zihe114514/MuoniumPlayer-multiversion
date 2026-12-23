package com.muoniumplayer.core.screens.ncm.panels;

/** 页面请求只允许写回发起它的那一次装配。离开后若仍是同一请求，只安排重新绑定。 */
record PageRequest(long generation, long hostGeneration) {
    enum Action { DROP, RELOAD, APPLY }

    Action action(long currentGeneration, long currentHost, boolean active) {
        if (generation != currentGeneration) return Action.DROP;
        if (!active || hostGeneration != currentHost) return Action.RELOAD;
        return Action.APPLY;
    }
}
