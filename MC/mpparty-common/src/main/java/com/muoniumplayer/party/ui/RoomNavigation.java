package com.muoniumplayer.party.ui;

import java.util.List;

/** 页面按当前会话显示可用目的地。房间断开或来源切换时不能继续使用上一间的入口。 */
final class RoomNavigation {
    enum Tab { ROOM, QUEUE, MEMBERS, ONLINE, DISCOVER, INVITES }
    enum Source { SERVER, DIRECT, RELAY }

    private static final List<Tab> BASIC = List.of(Tab.ROOM);
    private static final List<Tab> LOBBY = List.of(Tab.ROOM, Tab.DISCOVER, Tab.ONLINE, Tab.INVITES);
    private static final List<Tab> PLAYING = List.of(Tab.ROOM, Tab.QUEUE, Tab.MEMBERS);
    private static final List<Tab> SERVER = List.of(Tab.ROOM, Tab.QUEUE, Tab.MEMBERS, Tab.ONLINE, Tab.DISCOVER, Tab.INVITES);

    static List<Tab> tabs(Source source, boolean seated, boolean v2) {
        boolean directory = source == Source.SERVER && v2;
        if (seated) return directory ? SERVER : PLAYING;
        return directory ? LOBBY : BASIC;
    }

    static String invitation(Source source, String relayCode, String serverCode, boolean channel) {
        if (source == Source.RELAY) return relayCode;
        if (source == Source.DIRECT || channel) return "";
        return serverCode;
    }

    static boolean sameSession(Source before, String originalId, Source now, String currentId) {
        return before == now && originalId != null && !originalId.isEmpty() && originalId.equals(currentId);
    }

    private RoomNavigation() {}
}
