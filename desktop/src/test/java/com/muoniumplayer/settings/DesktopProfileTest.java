package com.muoniumplayer.settings;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class DesktopProfileTest {
    @Test void privateSessionKeepsItsVaultAndAccountImportInsideTheProfile() {
        String property = "muonium.storage.privateProfile";
        String original = System.getProperty(property);
        try {
            System.setProperty(property, "true");
            Path home = Path.of("").toAbsolutePath().normalize();
            Path auth = home.resolve("MuoniumPlayer/auth");
            assertEquals(auth, AccountStorage.processDirectory());
            assertEquals(auth.resolve("vault-v1"), AccountStorage.sharedVault(home.resolve("MuoniumPlayer")));
        } finally {
            if (original == null) System.clearProperty(property);
            else System.setProperty(property, original);
        }
    }
}
