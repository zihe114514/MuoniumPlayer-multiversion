package com.muoniumplayer.core.ncm.music;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SmtcPlatformTest {
    @Test void detectsWindowsOnly() {
        assertTrue(SmtcPlatform.isWindows("Windows 11"));
        assertTrue(SmtcPlatform.isWindows("Windows Server 2022"));
        for (String os : new String[]{"Darwin", "Linux", "Mac OS X", "", "Cygwin"}) {
            assertFalse(SmtcPlatform.isWindows(os), os);
        }
    }

    @Test void choosesJvmArchitecture() {
        assertEquals("x86_64", SmtcPlatform.dllArchitecture("AMD64"));
        assertEquals("x86_64", SmtcPlatform.dllArchitecture("x86_64"));
        assertEquals("arm64", SmtcPlatform.dllArchitecture("aarch64"));
        assertEquals("arm64", SmtcPlatform.dllArchitecture("ARM64"));
        assertThrows(UnsupportedOperationException.class, () -> SmtcPlatform.dllArchitecture("x86"));
    }
}
