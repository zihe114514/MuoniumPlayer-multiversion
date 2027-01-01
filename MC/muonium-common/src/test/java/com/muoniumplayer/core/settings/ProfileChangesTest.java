package com.muoniumplayer.core.settings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import static org.junit.jupiter.api.Assertions.*;

final class ProfileChangesTest {
    @TempDir Path work;

    @Test void observesOnlyPeerChangesAndSupportsLogoutAndRelogin() throws Exception {
        Path target = work.toRealPath().resolve("session");
        ProfileChanges.watch(target);
        assertFalse(ProfileChanges.changed(target));
        Files.writeString(target, "local");
        ProfileChanges.published(target);
        assertFalse(ProfileChanges.changed(target));
        Files.move(Files.writeString(work.resolve("peer"), "remote"), target, StandardCopyOption.REPLACE_EXISTING);
        assertTrue(ProfileChanges.changed(target));
        assertFalse(ProfileChanges.changed(target));
        Files.delete(target);
        assertTrue(ProfileChanges.changed(target));
        assertFalse(ProfileChanges.changed(target));
        Files.writeString(target, "relogin");
        assertTrue(ProfileChanges.changed(target));
    }

    @Test void unregisteredFilesAndUnusableInputsCannotTriggerLogin() throws Exception {
        Path target = work.toRealPath().resolve("private");
        Files.writeString(target, "fixture");
        assertFalse(ProfileChanges.changed(target));
        ProfileChanges.watch(target);
        Files.delete(target);
        Files.createDirectory(target);
        assertThrows(IOException.class, () -> ProfileChanges.changed(target));
    }

    @Test void reconcileAfterMergeRunsOnce() throws Exception {
        Path path = Files.writeString(work.resolve("preferences"), "first").toRealPath();
        ProfileChanges.watch(path);
        ProfileChanges.refreshLater(path);
        assertTrue(ProfileChanges.changed(path));
        assertFalse(ProfileChanges.changed(path));
    }

    @Test void sparseDefaultsCanBeRestoredWithoutRemovingOtherSettings() {
        var base = new com.google.gson.JsonObject();
        base.addProperty("kuGouPrivUrlFallback", true);
        base.addProperty("kuGouAuthStreamDisabled", true);
        base.addProperty("anotherPreference", 7);
        var local = new com.google.gson.JsonObject();
        var disk = base.deepCopy();
        disk.addProperty("anotherPreference", 9);
        var merged = UserStorage.mergeFile(Path.of("player.json"), base, local, disk);
        assertFalse(merged.has("kuGouPrivUrlFallback"));
        assertFalse(merged.has("kuGouAuthStreamDisabled"));
        assertEquals(9, merged.get("anotherPreference").getAsInt());
        var fresh = UserStorage.mergeFile(Path.of("player.json"), local, local, disk);
        assertEquals(disk, fresh);
    }

    @Test void firstEditKeepsPreferencesSavedByAPeerSinceStartup() throws Exception {
        var home = Files.createDirectories(work.resolve("user"));
        var app = Files.createDirectories(work.resolve("app"));
        String cp = String.join(java.io.File.pathSeparator, classes(FirstEdit.class),
                classes(UserStorage.class), classes(com.google.gson.Gson.class));
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home, "-Dmuonium.storage.mode=shared", "-cp", cp, FirstEdit.class.getName());
        for (String key : new String[]{"APPDATA", "LOCALAPPDATA", "XDG_DATA_HOME", "XDG_CACHE_HOME"})
            process.environment().put(key, home.toString());
        var log = work.resolve("first-edit.log");
        var child = process.directory(app.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(30, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, child.exitValue(), Files.readString(log));
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static String classes(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    public static final class FirstEdit {
        public static void main(String[] args) throws Exception {
            var config = ConfigPaths.PLAYER.toPath();
            if (!config.toAbsolutePath().startsWith(Path.of(System.getProperty("user.home")).toRealPath())
                    || Files.exists(config)) throw new AssertionError("Expected an isolated blank profile");
            NCMPlayerConfig.load();
            Files.writeString(config, "{\"musicSourcePlatform\":\"MIGU\",\"unrelated\":23}");
            NCMPlayerConfig.setNowPlayingTagsInEnglish(true);
            var saved = com.google.gson.JsonParser.parseString(Files.readString(config)).getAsJsonObject();
            if (!"MIGU".equals(saved.get("musicSourcePlatform").getAsString())
                    || saved.get("unrelated").getAsInt() != 23 || !saved.get("nowPlayingTagsInEnglish").getAsBoolean())
                throw new AssertionError("First save overwrote another player's edit");
        }
    }
}
