package com.muoniumplayer.desktop;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Establish the actual working directory before any relative paths, JNI or account stores initialize. */
public final class DesktopLauncher {
    private DesktopLauncher() {}

    public static void main(String[] args) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        if (!Files.isRegularFile(java)) throw new IOException("Missing development JDK");
        String classpath = Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)))
                .map(s -> Path.of(s).toAbsolutePath().normalize().toString())
                .collect(Collectors.joining(File.pathSeparator));
        launch(args, List.of(java.toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", classpath, DesktopPlayer.class.getName()), false);
    }

    /** Both development and native launches establish the same working directory before starting the UI. */
    static void launch(String[] args, List<String> command, boolean logToFile) throws Exception {
        boolean buttons = args.length == 1 && args[0].equals("--verify-window");
        boolean verify = buttons || args.length == 1 && args[0].equals("--verify");
        if (!verify && args.length != 0) throw new IllegalArgumentException("Expected --verify, --verify-window or no arguments");
        Path profile = verify ? Files.createTempDirectory("MuoniumDesktop-check-") : userDirectory();
        Path home = Files.createDirectories(profile).toRealPath();
        var session = new ProcessBuilder(command).directory(home.toFile());
        var environment = session.environment();
        environment.put("MUONIUM_DESKTOP_PROFILE", home.toString());
        environment.remove("MUONIUM_DESKTOP_FRAMES");
        if (buttons) environment.put("MUONIUM_WINDOW_TEST", "1");
        else environment.remove("MUONIUM_WINDOW_TEST");
        Path logs = home.resolve("logs");
        if (verify) {
            logs = Path.of(System.getProperty("muonium.desktop.frames", home.resolve("frames").toString()))
                    .toAbsolutePath().normalize();
            environment.put("MUONIUM_DESKTOP_FRAMES", logs.toString());
            environment.put("LOCALAPPDATA", home.toString());
        }
        if (logToFile) {
            session.redirectErrorStream(true).redirectOutput(Files.createDirectories(logs).resolve("desktop.log").toFile());
        } else session.inheritIO();
        int exit = session.start().waitFor();
        if (exit != 0) throw new IOException("Player exited with status " + exit + (logToFile ? ". See " + logs : ""));
    }

    private static Path userDirectory() {
        String local = System.getenv("LOCALAPPDATA");
        Path base = local != null && !local.isBlank() && Path.of(local).isAbsolute() ? Path.of(local)
                : Path.of(System.getProperty("user.home"), "AppData", "Local");
        return base.resolve("MuoniumPlayerDesktop");
    }
}
