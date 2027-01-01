package com.muoniumplayer.core.settings;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class StorageManagerTest {
    @TempDir Path tmp;

    private StorageManager layout(StorageManager.Mode mode, String game) {
        return new StorageManager(tmp.resolve("user"), tmp.resolve(game), mode, false, "", "");
    }

    @Test void missingDesktopHomeDoesNotEnableAndroidAccounts() {
        assertFalse(AccountStorage.android("Linux", java.util.Map.of(), false));
        assertTrue(AccountStorage.android("Linux", java.util.Map.of("ANDROID_DATA", "/data"), false));
        assertTrue(AccountStorage.android("Android", java.util.Map.of(), false));
        assertTrue(AccountStorage.android("Linux", java.util.Map.of(), true));
    }

    @Test void privateProfileScopesBothLegacyAndActiveAccountPaths() throws Exception {
        String property = "muonium.storage.privateProfile";
        String previous = System.getProperty(property);
        try {
            System.setProperty(property, "true");
            Path instance = Path.of("").toAbsolutePath().normalize();
            Path legacy = instance.resolve("MuoniumPlayer/auth");
            assertEquals(legacy, AccountStorage.processDirectory());
            assertEquals(legacy, AccountStorage.directory(tmp.toFile()).toPath());
            var portable = new StorageManager(legacy.getParent(), instance,
                    StorageManager.Mode.PORTABLE, true, "", "");
            assertFalse(portable.sharedAccounts);
            assertEquals(legacy.resolve("portable/vault-v1"), portable.vault);
            assertNull(portable.settings);
            assertNull(portable.models);
            assertNull(portable.runtime);
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }

    @Test void modeBoundaries() {
        var standard = layout(StorageManager.Mode.SHARED, "a");
        var isolated = layout(StorageManager.Mode.ISOLATED, "a");
        var portable = layout(StorageManager.Mode.PORTABLE, "a");
        assertEquals(tmp.resolve("user/auth/vault-v1"), standard.vault);
        assertEquals(standard.vault, layout(StorageManager.Mode.SHARED, "b").vault);
        assertNotEquals(standard.vault, isolated.vault);
        assertNotEquals(isolated.vault, layout(StorageManager.Mode.ISOLATED, "b").vault);
        assertEquals(standard.runtime, isolated.runtime);
        assertNull(isolated.settings);
        assertNull(portable.runtime);
        assertTrue(portable.vault.startsWith(tmp.resolve("a")));
        assertThrows(IllegalArgumentException.class, () -> standard.component("runtime/../auth"));
        assertThrows(IllegalArgumentException.class, () -> standard.component("config/player.json"));
    }

    @Test void customParentsAreIndependent() throws Exception {
        String parent = tmp.toRealPath().toString();
        var custom = new StorageManager(tmp.resolve("user"), tmp.resolve("a"), StorageManager.Mode.SHARED,
                false, parent, parent);
        assertEquals(tmp.toRealPath().resolve("MuoniumPlayer-runtime/libs"), custom.component("runtime/libs"));
        assertEquals(tmp.toRealPath().resolve("MuoniumPlayer-models/models-v1-x64"),
                custom.component("runtime/models-v1-x64"));
        Path unknown = Files.createDirectory(tmp.resolve("other"));
        Files.createDirectory(unknown.resolve("MuoniumPlayer-runtime"));
        assertEquals(tmp.resolve("user/runtime"), new StorageManager(tmp.resolve("user"), tmp.resolve("a"),
                StorageManager.Mode.SHARED, false, unknown.toString(), "").runtime);
    }

    @Test void plainHudSurvivesInterruptedMigrationAndManualEdit() throws Exception {
        Path source = tmp.resolve("muonium_hud.json"), dest = tmp.resolve("config/hud.json");
        String data = "{ \"x\": 41, \"y\": 18, \"theme\": \"自定义\" }";
        Files.writeString(source, data);
        StorageMigration.preferences(source, dest);
        assertEquals(data, Files.readString(dest));
        Path state = dest.getParent().resolve("storage/migrations/v1");
        assertEquals(data, Files.readString(state.resolve("muonium_hud.json.backup")));
        Files.delete(state.resolve("muonium_hud.json.done"));
        Files.delete(dest);
        Files.delete(source);
        StorageMigration.preferences(source, dest);
        assertEquals(data, Files.readString(dest));
        Files.writeString(dest, "{\"x\":55}");
        StorageMigration.preferences(source, dest);
        assertEquals("{\"x\":55}", Files.readString(dest));
    }

    @Test void damagedOrConflictingLegacyDataNeverReplacesPreferences() throws Exception {
        Path source = Files.writeString(tmp.resolve("old"), "{");
        Path dest = tmp.resolve("config/player.json");
        StorageMigration.preferences(source, dest);
        assertFalse(Files.exists(dest));
        Files.writeString(dest, "{}");
        Files.writeString(source, "{\"x\":1}");
        StorageMigration.preferences(source, dest);
        assertEquals("{}", Files.readString(dest));
    }

    @Test void pathOwnership() throws Exception {
        Set<String> owners = Set.of("ConfigPaths.java", "UserStorage.java", "StorageManager.java",
                "MediaStorage.java", "AccountStorage.java", "ComponentStorage.java", "GameRestart.java");
        try (var files = Files.walk(ProjectPaths.sharedJava().resolve("com/muoniumplayer"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (owners.contains(file.getFileName().toString())) continue;
                String source = Files.readString(file);
                for (String literal : new String[]{"new File(\"config/muonium", "Path.of(\"config/muonium",
                        "System.getProperty(\"user.home\""}) assertFalse(source.contains(literal), file.toString());
            }
        }
    }

    @Test void storageChoiceIsScopedToGameAndDoesNotContainCredentials() throws Exception {
        Path home = tmp.toRealPath();
        var first = StoragePreferences.file(home, home.resolve("game1"));
        var second = StoragePreferences.file(home, home.resolve("game2"));
        assertNotEquals(first.path(), second.path());
        assertEquals(StoragePreferences.DEFAULT, StoragePreferences.read(first));
        var choice = new StoragePreferences.Selection("isolated", home.toString(), "");
        StoragePreferences.write(first, choice);
        assertEquals(choice, StoragePreferences.read(first));
        assertEquals(StoragePreferences.DEFAULT, StoragePreferences.read(second));
        assertEquals(Set.of("mode", "runtimeParent", "modelsParent"),
                com.google.gson.JsonParser.parseString(Files.readString(first.path())).getAsJsonObject().keySet());
        Files.writeString(first.path(), "{");
        assertThrows(java.io.IOException.class, () -> StoragePreferences.read(first));
        assertEquals("{", Files.readString(first.path()));
    }

    @Test void instanceModeIsNotImportedIntoDesktopPreferences() throws Exception {
        Path game = Files.createDirectory(tmp.resolve("game"));
        var local = StoragePreferences.file(null, game);
        var desktop = StoragePreferences.file(tmp.resolve("desktop"), game);
        StoragePreferences.write(local, new StoragePreferences.Selection("portable", "ignored", "ignored"));
        assertEquals(new StoragePreferences.Selection("portable", "", ""), StoragePreferences.read(local));
        assertEquals(StoragePreferences.DEFAULT, StoragePreferences.read(desktop));
        assertFalse(Files.exists(desktop.path()));
    }

    @Test void instanceStorageNeverReplacesConflictingFiles() throws Exception {
        Path conflict = Files.writeString(tmp.resolve("config"), "keep");
        assertThrows(java.io.IOException.class, () -> StoragePreferences.file(null, tmp));
        assertEquals("keep", Files.readString(conflict));
    }
}
