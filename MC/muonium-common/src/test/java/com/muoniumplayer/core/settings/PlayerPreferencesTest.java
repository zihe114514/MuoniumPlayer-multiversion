package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the real config in fresh processes without the game's classpath or the user's profile. */
class PlayerPreferencesTest {
    @TempDir Path temp;

    @Test
    void sharedPreferencesSurviveRestartWithoutOpeningThePlayer() throws Exception {
        launch("defaults");
        launch("legacy");
        launch("restart");
    }

    private void launch(String step) throws Exception {
        Path home = Files.createDirectories(temp.resolve("home"));
        Path game = Files.createDirectories(temp.resolve("instance"));
        Path log = temp.resolve(step + ".log");
        String cp = String.join(File.pathSeparator, classes(Probe.class), classes(NCMPlayerConfig.class),
                classes(Gson.class));
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home, "-Dmuonium.storage.mode=portable", "-cp", cp, Probe.class.getName(), step);
        for (String key : new String[]{"LOCALAPPDATA", "APPDATA", "XDG_DATA_HOME", "XDG_CACHE_HOME"})
            builder.environment().put(key, home.toString());
        Process child = builder.directory(game.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS), step);
            assertEquals(0, child.exitValue(), step + "\n" + Files.readString(log));
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static String classes(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    public static class Probe {
        public static void main(String[] args) throws Exception {
            Path file = ConfigPaths.PLAYER.toPath().toAbsolutePath().normalize();
            if (!file.startsWith(Path.of("").toRealPath())) throw new AssertionError("Unexpected storage " + file);
            switch (args[0]) {
                case "defaults" -> {
                    if (NCMPlayerConfig.getMusicCacheLimitBytes() != 16L << 30
                            || !NCMPlayerConfig.isQishuiRecentlyPlayedReportEnabled()) throw new AssertionError();
                }
                case "legacy" -> {
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, """
                            {"playerScale":0.85,"musicCacheLimitGigabytes":7,"musicSourcePlatform":"QQ"}
                            """);
                    if (NCMPlayerConfig.getMusicCacheLimitBytes() != 8L << 30) throw new AssertionError();
                    NCMPlayerConfig.setMusicCacheLimitGigabytes(-1);
                    if (NCMPlayerConfig.getMusicCacheLimitBytes() != 0) throw new AssertionError();
                    NCMPlayerConfig.setQishuiRecentlyPlayedReportEnabled(false);
                    NCMPlayerConfig.setMusicCacheLimitGigabytes(64);
                    JsonObject saved = new Gson().fromJson(Files.readString(file), JsonObject.class);
                    if (saved.get("musicCacheLimitGigabytes").getAsInt() != 64
                            || saved.get("qishuiRecentlyPlayedReportEnabled").getAsBoolean()) throw new AssertionError(saved);
                }
                case "restart" -> {
                    if (NCMPlayerConfig.getMusicCacheLimitBytes() != 64L << 30
                            || NCMPlayerConfig.getPlayerScalePercent() != 85
                            || NCMPlayerConfig.getMusicSourcePlatform() != MusicPlatform.QQ
                            || NCMPlayerConfig.isQishuiRecentlyPlayedReportEnabled()) throw new AssertionError();
                }
                default -> throw new AssertionError(args[0]);
            }
        }
    }
}
