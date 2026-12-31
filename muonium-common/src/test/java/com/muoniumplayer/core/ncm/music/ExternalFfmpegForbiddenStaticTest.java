package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** FFmpeg is an in-process native library; production sources must not restore the external tool chain. */
class ExternalFfmpegForbiddenStaticTest {
    private static final String[] TREES = {
            "1.20.1 recode", "1.21.1", "1.21.10", "1.21.11 recode", "26.1.2", "26.2", "26.3", "26.4", "26.4.1"
    };
    private static final Pattern LEGACY = Pattern.compile(
            "\\b(?:FfmpegSupport|FfmpegInstaller|FfmpegNotice|FfmpegNoticeOverlay|FfmpegPackageDownload|GuiFfmpegNotice|FFMPEG_NOTICE)\\b");
    private static final Pattern PROCESS = Pattern.compile("\\bProcessBuilder\\b|\\.\\s*exec\\s*\\(");
    private static final Pattern ENVIRONMENT = Pattern.compile("\\bgetenv\\s*\\(");

    @Test
    void allProductionJavaUseOnlyTheNativeLibrary() throws IOException {
        Path repo = ProjectPaths.repoRoot();
        List<Path> roots = new ArrayList<>();
        for (String shared : new String[]{"muonium-common", "mpparty-common"}) {
            assertTrue(Files.isDirectory(repo.resolve(shared).resolve("src/main/java")), "Missing shared source root: " + shared);
            addMainRoots(roots, repo.resolve(shared));
        }
        for (String tree : TREES) {
            Path version = repo.resolve(tree);
            assertTrue(Files.isDirectory(version.resolve("src/main/java")), "Missing version source root: " + tree);
            addMainRoots(roots, version);
            for (String loader : new String[]{"fabric", "forge", "neoforge"}) {
                addMainRoots(roots, version.resolve(loader));
            }
        }
        List<String> offenders = new ArrayList<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path file : walk.filter(Files::isRegularFile)
                        .filter(p -> p.toString().endsWith(".java")).toList()) {
                    List<String> reasons = violations(Files.readString(file));
                    if (LEGACY.matcher(file.getFileName().toString()).find()) reasons.add("removed source file");
                    if (!reasons.isEmpty()) offenders.add(repo.relativize(file) + ": " + String.join(", ", reasons));
                }
            }
        }
        offenders.sort(String::compareTo);
        assertTrue(offenders.isEmpty(), "External FFmpeg/ffprobe dependencies are forbidden:\n" + String.join("\n", offenders));
    }

    @Test
    void detectsDirectVariableAndAliasedProcessCommands() {
        for (String program : new String[]{"ffmpeg", "ffprobe", "C:/tools/ffmpeg.exe"}) {
            assertFalse(violations("new ProcessBuilder(\"" + program + "\", \"-version\").start();").isEmpty());
            assertFalse(violations("String executable = \"" + program + "\"; new ProcessBuilder(executable);").isEmpty());
        }
        assertFalse(violations("Runtime.getRuntime().exec(\"ffmpeg -version\");").isEmpty());
    }

    @Test
    void detectsPathDiscoveryAndRemovedClasses() {
        assertFalse(violations("String dirs = System.getenv(\"PATH\"); find(dirs, \"ffmpeg\");").isEmpty());
        assertFalse(violations("System.getenv(\"FFMPEG_PATH\");").isEmpty());
        assertFalse(violations("FfmpegSupport.executable();").isEmpty());
    }

    @Test
    void permitsOtherCompanionsNativeAssetsAndComments() {
        assertTrue(violations("new ProcessBuilder(\"node\", \"companion.js\"); System.getenv(\"PATH\");").isEmpty());
        assertTrue(violations("new ProcessBuilder(\"browser\", \"https://example.invalid/\");").isEmpty());
        assertTrue(violations("FfmpegRuntime.isLoaded(); nativeRoot.resolve(\"native/ffmpeg\"); System.getenv();").isEmpty());
        assertTrue(violations("if (name.contains(\"ffprobe\")) throw new IllegalArgumentException();").isEmpty());
        assertTrue(violations("// new ProcessBuilder(\"ffmpeg\");\nint x; /* ffprobe.exe */").isEmpty());
    }

    private static void addMainRoots(List<Path> roots, Path project) {
        roots.add(project.resolve("src/main/java"));
    }

    private static List<String> violations(String source) {
        Lexed lexed = lex(source);
        String text = lexed.code() + "\n" + String.join("\n", lexed.literals());
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> reasons = new ArrayList<>();
        if (LEGACY.matcher(text).find()) reasons.add("removed installer/probe/notice reference");
        if (lower.contains("ffmpeg") || lower.contains("ffprobe")) {
            if (PROCESS.matcher(lexed.code()).find()) reasons.add("FFmpeg subprocess");
            boolean path = lexed.literals().stream().map(s -> s.toLowerCase(Locale.ROOT))
                    .anyMatch(s -> s.equals("path") || ((s.contains("ffmpeg") || s.contains("ffprobe")) && s.contains("path")));
            if (path && ENVIRONMENT.matcher(lexed.code()).find()) reasons.add("FFmpeg PATH/environment discovery");
        }
        return reasons;
    }

    private record Lexed(String code, List<String> literals) {}

    /** Keep code separate from literals so comments cannot hide an executable call. */
    private static Lexed lex(String source) {
        StringBuilder code = new StringBuilder();
        List<String> literals = new ArrayList<>();
        int i = 0;
        while (i < source.length()) {
            if (source.startsWith("//", i)) {
                while (i < source.length() && source.charAt(i) != '\n') i++;
                code.append('\n');
            } else if (source.startsWith("/*", i)) {
                int end = source.indexOf("*/", i + 2);
                i = end < 0 ? source.length() : end + 2;
                code.append(' ');
            } else if (source.charAt(i) == '"' || source.charAt(i) == '\'') {
                char quote = source.charAt(i);
                boolean raw = source.startsWith("\"\"\"", i);
                i += raw ? 3 : 1;
                int start = i;
                while (i < source.length()) {
                    if (raw && source.startsWith("\"\"\"", i)) break;
                    if (!raw && source.charAt(i) == quote) break;
                    if (source.charAt(i) == '\\' && !raw) i++;
                    if (i < source.length()) i++;
                }
                literals.add(source.substring(start, Math.min(i, source.length())));
                i = Math.min(source.length(), i + (raw ? 3 : 1));
                code.append(' ');
            } else {
                code.append(source.charAt(i++));
            }
        }
        return new Lexed(code.toString(), literals);
    }
}
