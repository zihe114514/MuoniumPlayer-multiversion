package com.muoniumplayer.core.utils.network;

import org.junit.jupiter.api.Test;

import javax.net.ssl.HttpsURLConnection;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MirrorSourceTest {
    @Test
    void baseAndDirectoryPrefixes() {
        assertEquals("https://123.57.233.241:18443/files/fenfa/", MirrorSource.BASE);
        assertEquals("https://123.57.233.241:18443/files/fenfa/libs/", MirrorSource.directory("libs"));
    }

    @Test
    void pinsOnlyTheMirrorOrigin() throws Exception {
        URL mirror = URI.create("https://123.57.233.241:18443/files/fenfa/libs/zstd-jni-1.5.6-9-forge189-slim.jar").toURL();
        URL otherHost = URI.create("https://file.melodifymc.cc.cd/libs/zstd-jni-1.5.6-9-forge189-slim.jar").toURL();
        URL otherPort = URI.create("https://123.57.233.241:18444/files/fenfa/x").toURL();
        URL plain = URI.create("http://123.57.233.241:18443/files/fenfa/x").toURL();
        assertTrue(MirrorSource.matches(mirror));
        assertFalse(MirrorSource.matches(otherHost));
        assertFalse(MirrorSource.matches(otherPort));
        assertFalse(MirrorSource.matches(plain));

        HttpURLConnection mirrorConnection = MirrorSource.open(mirror);
        javax.net.ssl.SSLSocketFactory mirrorFactory;
        try {
            assertTrue(mirrorConnection instanceof HttpsURLConnection);
            mirrorFactory = ((HttpsURLConnection) mirrorConnection).getSSLSocketFactory();
            assertNotNull(mirrorFactory, "镜像连接必须使用钉住的证书信任");
        } finally {
            mirrorConnection.disconnect();
        }
        HttpURLConnection otherConnection = MirrorSource.open(otherHost);
        try {
            assertTrue(otherConnection instanceof HttpsURLConnection);
            assertNotSame(mirrorFactory, ((HttpsURLConnection) otherConnection).getSSLSocketFactory(),
                    "其他主机保持 JVM 默认信任");
        } finally {
            otherConnection.disconnect();
        }
    }
}
