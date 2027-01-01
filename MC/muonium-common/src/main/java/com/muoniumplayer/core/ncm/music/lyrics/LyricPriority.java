package com.muoniumplayer.core.ncm.music.lyrics;

import java.util.List;

/** 每次请求只捕获一份偏好，避免切换顺序时把旧结果写到新缓存键下。 */
public record LyricPriority(String formats, String providers, boolean searchOthers, boolean onlineFirst, boolean sourceFirst) {
    public static final LyricPriority DEFAULT = new LyricPriority("twl", "paqkn", true, false, false);

    public LyricPriority {
        formats = Order.FORMAT.normalize(formats);
        providers = Order.PROVIDER.normalize(providers);
    }

    public enum Order {
        FORMAT("twl", "TTML", "逐字歌词", "行同步 LRC"),
        PROVIDER("paqkn", "歌曲原平台", "AMLL", "QQ 音乐", "酷狗音乐", "网易云音乐");

        private final String keys;
        public final List<String> labels;

        Order(String keys, String... labels) {
            this.keys = keys;
            this.labels = List.of(labels);
        }

        String normalize(String input) {
            if (input == null || input.length() != keys.length()) return keys;
            for (int i = 0; i < keys.length(); i++) {
                if (input.indexOf(keys.charAt(i)) < 0) return keys;
            }
            return input;
        }

        public int itemAt(LyricPriority policy, int position) {
            return keys.indexOf((this == FORMAT ? policy.formats : policy.providers).charAt(position));
        }

        /** 插入到目标位置，沿途的其他项保持相对顺序。 */
        public LyricPriority place(LyricPriority policy, int from, int to) {
            if (from == to || from < 0 || from >= keys.length() || to < 0 || to >= keys.length()) return policy;
            StringBuilder order = new StringBuilder(this == FORMAT ? policy.formats : policy.providers);
            char item = order.charAt(from);
            order.deleteCharAt(from).insert(to, item);
            return replace(policy, order.toString());
        }

        public LyricPriority reset(LyricPriority policy) { return replace(policy, keys); }

        private LyricPriority replace(LyricPriority policy, String value) {
            return new LyricPriority(this == FORMAT ? value : policy.formats,
                    this == PROVIDER ? value : policy.providers, policy.searchOthers, policy.onlineFirst, policy.sourceFirst);
        }
    }

    int rank(char format, char provider) {
        int f = formats.indexOf(format), p = providers.indexOf(provider);
        return sourceFirst ? p * formats.length() + f : f * providers.length() + p;
    }

    String cacheSuffix() {
        return "|order:" + formats + providers + (searchOthers ? "1" : "0") + (onlineFirst ? "1" : "0") + (sourceFirst ? "1" : "0");
    }
}
