package com.muoniumplayer.testsupport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 检查具体弹层绑定。优先级、单次消费和回收行为由 ModalRouterTest 验证。 */
public final class PlayerLayerWiring {
    private PlayerLayerWiring() {}

    public static void assertLayer(String id, String field, String type, String keys, String escape,
                                   String... callbacks) throws IOException {
        Path folder = ProjectPaths.sharedJava().resolve("com/muoniumplayer/core/screens/ncm");
        String layers = Files.readString(folder.resolve("PlayerLayers.java"));
        int start = layers.indexOf("layers.bind(" + id + ", () -> screen." + field
                + ", () -> screen." + field + " = null,");
        assertTrue(start >= 0, "缺少浮层绑定和卸载 " + id);
        int next = layers.indexOf("layers.bind(", start + 1);
        String registration = layers.substring(start, next < 0 ? layers.length() : next);
        assertTrue(registration.contains(type + "::shouldClose, " + keys + ", " + type + "::" + escape + ")"),
                "退场、键盘或返回接线错误 " + id);
        for (String callback : callbacks) assertTrue(registration.contains(callback), id + " 缺少 " + callback);
    }
}
