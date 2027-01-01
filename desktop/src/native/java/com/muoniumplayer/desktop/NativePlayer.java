package com.muoniumplayer.desktop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.graalvm.nativeimage.ProcessProperties;

/** The Windows image is its own launcher. No Java launcher, JVM or classpath is used. */
public final class NativePlayer {
    private NativePlayer() {}

    public static void main(String[] args) throws Exception {
        Path executable = Path.of(ProcessProperties.getExecutableName()).toRealPath();
        if (args.length == 1 && "--session".equals(args[0])) {
            // Windows AWT reads the font mapping relative to the application image.
            Path home = executable.getParent();
            if (!Files.isRegularFile(home.resolve("lib/fontconfig.bfc"))) throw new IOException("Missing font configuration");
            System.setProperty("java.home", home.toString());
            // The optional Closure compiler is a dynamically loaded JVM jar. Rhino remains available.
            System.setProperty("muonium.lx.transpilerDownload", "false");
            DesktopPlayer.main(new String[0]);
        } else {
            DesktopLauncher.launch(args, List.of(executable.toString(), "--session"), true);
        }
    }
}
