package com.muoniumplayer.party.ui;

/** Validate pasted text as a whole. Never silently truncate a URL to a room code. */
final class RelayInvite {
    private RelayInvite() {}

    static boolean partial(String value) {
        return value != null && value.matches("[A-HJ-NP-Za-hj-np-z2-9]{0,6}");
    }

    static boolean valid(String value) {
        return value != null && value.strip().length() == 6 && partial(value.strip());
    }

    static String code(String input) {
        return valid(input) ? input.strip().toUpperCase(java.util.Locale.ROOT) : "";
    }
}
