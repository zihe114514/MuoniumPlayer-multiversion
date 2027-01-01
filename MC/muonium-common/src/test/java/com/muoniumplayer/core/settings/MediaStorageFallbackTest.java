package com.muoniumplayer.core.settings;

import com.google.gson.Gson;
import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MediaStorageFallbackTest {
    @TempDir Path temp;

    @Test void failedVolumeLookupUsesTheActualSongDirectory() throws Exception {
        Path music = Files.createDirectories(temp.resolve("muonium-session-1/music"));
        MediaCacheSpace.Query broken = dir -> {
            assertEquals(music, dir);
            throw new FileSystemException(dir.toString(), null, "目录不是根");
        };
        assertTrue(MediaCacheSpace.usable(music, broken) > 0);
        assertEquals(0, MediaCacheSpace.usable(music, dir -> 0));
        Files.delete(music);
        assertThrows(IOException.class, () -> MediaCacheSpace.usable(music, broken));
    }

    @Test void blockedSharedMusicUsesInstanceThenRecoversWithoutMovingFiles() throws Exception {
        run("blocked", "instance");
        run("restored", "shared");
    }

    @Test void blockedLocksAndInstanceUsePrivateTemp() throws Exception {
        run("locks", "temp");
    }

    @Test void noDiskUsesMemoryForOneLaunchOnly() throws Exception {
        run("noDisk", "memory");
        run("restored", "shared");
    }

    // Cache roots are fixed during class initialization. Give each launch its own JVM and OS profile.
    private void run(String setup, String expected) throws Exception {
        Path game = Files.createDirectories(temp.resolve("game"));
        Path home = Files.createDirectories(temp.resolve("profile"));
        Path tmp = temp.resolve("tmp-" + setup);
        if (setup.equals("noDisk")) Files.createFile(tmp);
        else Files.createDirectory(tmp);
        String cp = classes(Probe.class) + File.pathSeparator + classes(MediaStorage.class)
                + File.pathSeparator + classes(Gson.class);
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + tmp, "-cp", cp, Probe.class.getName(), setup, expected);
        for (String key : new String[]{"LOCALAPPDATA", "XDG_DATA_HOME", "XDG_CACHE_HOME"})
            builder.environment().put(key, home.toString());
        Path log = temp.resolve(setup + ".log");
        Process child = builder.directory(game.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue(), new String(Files.readAllBytes(log)));
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    private static String classes(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    public static class Probe {
        public static void main(String[] args) throws Exception {
            Path home = UserStorage.MEDIA_HOME;
            if (home == null || !home.startsWith(Path.of(System.getProperty("user.home")).toRealPath()))
                throw new AssertionError("Expected isolated profile");
            Path selection = Files.createDirectories(home.resolve("state/storage")).resolve("cache-location-v1.txt");
            Path shared = Files.createDirectories(home.resolve("cache"));
            Path local = Path.of("MuoniumPlayer/cache");
            if (args[0].equals("restored")) {
                Files.delete(shared.resolve("music"));
            } else {
                Files.writeString(selection, "USER");
                Files.createFile(shared.resolve(args[0].equals("locks") ? ".locks" : "music"));
                if (!args[0].equals("blocked")) Files.createFile(Files.createDirectories(local).resolve("music"));
            }
            Path active = MediaStorage.root(local.toFile()).toPath();
            if (!Files.readString(selection).equals("USER") || Files.exists(Path.of("config/muonium/storage/memory-audio")))
                throw new AssertionError("Fallback changed user preferences");
            if (MediaStorage.memoryOnly() != args[1].equals("memory")) throw new AssertionError("Wrong audio mode");
            if (MediaStorage.upgradeEnabled() != args[1].equals("shared")) throw new AssertionError("Wrong import mode");
            switch (args[1]) {
                case "shared" -> { if (!active.equals(shared)) throw new AssertionError(active); }
                case "instance" -> { if (!active.equals(local)) throw new AssertionError(active); }
                case "temp" -> {
                    if (!active.getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toRealPath()))
                        throw new AssertionError(active);
                }
                case "memory" -> { return; }
                default -> throw new AssertionError(args[1]);
            }
            for (String dir : new String[]{"music", ".locks"}) {
                try (var entries = Files.list(active.resolve(dir))) {
                    if (entries.findAny().isPresent()) throw new AssertionError("Write probe left a file");
                }
            }
        }
    }
}
