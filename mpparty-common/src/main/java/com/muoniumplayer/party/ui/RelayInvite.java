package com.muoniumplayer.party.ui;

import com.muoniumplayer.party.relay.RelayAccess;
import com.muoniumplayer.party.relay.RelayProtocol;

/** Resolve short codes against the displayed service, never a previous account's server. */
final class RelayInvite {
    private RelayInvite() {}

    static boolean valid(String value) {
        return value != null && value.strip().length() <= 240 && problem("", value, false, true) == null;
    }

    static String problem(String server, String value, boolean managed) {
        return problem(server, value, managed, false);
    }

    private static String problem(String server, String value, boolean managed, boolean syntaxOnly) {
        String input = value.strip();
        if (input.isEmpty()) return "请先填写房间号或粘贴邀请链接";
        String selected = RelayAccess.normalize(server);
        if (!input.contains("#")) {
            if (!input.matches("[A-HJ-NP-Za-hj-np-z2-9]{6}")) return "房间号为 6 位字母或数字，不含 I、O、0 和 1";
            return !syntaxOnly && selected.isEmpty() ? "请先填写服务地址，或使用完整邀请链接" : null;
        }
        String[] parts = RelayProtocol.parseInvite(input, "");
        String destination = parts == null ? "" : RelayAccess.normalize(parts[0]);
        if (destination.isEmpty()) return "邀请链接无效，请向房主索取新的邀请";
        if (managed && !selected.equals(destination)) return "邀请来自其他服务，请与房主确认 IRC 服务地址";
        return null;
    }

    static String full(String server, String invite) {
        return invite.contains("#") ? invite.strip() : RelayAccess.normalize(server) + "#" + invite.strip();
    }
}
