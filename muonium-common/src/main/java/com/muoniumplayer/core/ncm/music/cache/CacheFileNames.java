package com.muoniumplayer.core.ncm.music.cache;

import java.util.regex.Pattern;

/** Decorate a stable key without introducing separators or changing its eviction prefix. */
public final class CacheFileNames {
    private CacheFileNames() {}

    private static final Pattern SPACES = Pattern.compile("\\s+");

    public static String readableKey(String key, String name) {
        if (name == null || name.isBlank()) return key;
        StringBuilder title = new StringBuilder();
        name.codePoints().limit(38).forEach(cp -> {
            if (Character.isISOControl(cp) || "<>:\"/\\|?*.【】".indexOf(cp) >= 0) title.append(' ');
            else title.appendCodePoint(cp);
        });
        String clean = SPACES.matcher(title.toString().strip()).replaceAll(" ");
        return clean.isBlank() ? key : key + ".【" + clean + "】";
    }
}
