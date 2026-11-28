package com.muoniumplayer.core.ncm.lxsource;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 随包分发、启动后按链接下载的内置 LX Music 音源。
 *
 * <p>发布包只携带链接，不携带脚本正文。下载到的正文仍按上游格式缓存在玩家的
 * {@code lx_sources.json} 中，所以首次下载成功以后离线启动仍可使用；每次启动会在后台
 * 刷新 {@code latest.js}，正文没变时不重写存档。</p>
 */
public final class LxBundledSources {

    public static final String GRASS_ID = "builtin_grass";
    public static final String FLOWER_ID = "builtin_flower";
    /** 旧版本曾把野草正文直接打进 jar，用这个固定 ID 存档。迁移时换成新的远程条目。 */
    public static final String LEGACY_GRASS_ID = "builtin_wildgrass";

    public static final String GRASS_URL =
            "https://gh-proxy.org/raw.githubusercontent.com/pdone/lx-music-source/main/grass/latest.js";
    public static final String FLOWER_URL =
            "https://gh-proxy.org/raw.githubusercontent.com/pdone/lx-music-source/main/flower/latest.js";

    private static final List<Source> ALL = Collections.unmodifiableList(Arrays.asList(
            new Source(GRASS_ID, GRASS_URL, "野草"),
            new Source(FLOWER_ID, FLOWER_URL, "野花")
    ));

    private LxBundledSources() {
    }

    public static List<Source> all() {
        return ALL;
    }

    /** 旧野草条目迁到新的固定 ID；其它 ID 原样返回。 */
    public static String canonicalId(String id) {
        return LEGACY_GRASS_ID.equals(id) ? GRASS_ID : (id == null ? "" : id);
    }

    public static boolean isBundledId(String id) {
        String canonical = canonicalId(id);
        for (Source source : ALL) {
            if (source.id.equals(canonical)) return true;
        }
        return false;
    }

    public static final class Source {
        public final String id;
        public final String url;
        public final String displayName;

        Source(String id, String url, String displayName) {
            this.id = id;
            this.url = url;
            this.displayName = displayName;
        }
    }
}
