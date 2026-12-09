package com.muoniumplayer.ffmpeg.bridge;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Windows 原生库必须使用进程内唯一基名。
 *
 * <p>Windows 按<b>基名</b>把 DLL 的导入解析到进程里已加载的模块。整合包里
 * {@code thefool_video} 自带 stock bytedeco FFmpeg 8.0.1，先加载了
 * {@code avutil-60.dll} 等文件；我们的 slim 8.1.2 JNI 仍按同名导入，于是被绑定到旧版，
 * 缺 {@code av_alpha_mode_name} 等符号而报「找不到指定的程序」。
 *
 * <p>本测试读真实预编译 cohort 的 PE 导入表，确认没有 stock 基名残留。它只读仓库内文件，
 * 不加载原生库，也不依赖操作系统；找不到预编译目录时显式跳过。
 */
class WindowsBaseNameGuardTest {
    private static final Set<String> STOCK_NAMES = Set.of(
            "avutil-60.dll", "swresample-6.dll", "avcodec-62.dll", "avformat-62.dll", "swscale-9.dll");
    private static final Set<String> UNIQUE_NAMES = Set.of(
            "muoavutil.dll", "muoresampler.dll", "muocodec62.dll", "muoformat62.dll", "muoscale9.dll");
    private static final String WINDOWS = "ffmpeg/windows-x86_64";

    @Test
    void embeddedCohortUsesProcessUniqueBaseNamesAndNoStockImports() throws Exception {
        Path directory = prebuiltWindows();
        Assumptions.assumeTrue(directory != null, "prebuilt Windows FFmpeg cohort is not in this checkout");
        List<String> problems = new ArrayList<>();
        for (String name : UNIQUE_NAMES) {
            if (!Files.isRegularFile(directory.resolve(name))) problems.add("missing " + name);
        }
        try (var files = Files.list(directory)) {
            for (Path file : files.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".dll")).toList()) {
                String name = file.getFileName().toString();
                if (STOCK_NAMES.contains(name.toLowerCase(Locale.ROOT))) problems.add("stock-named library " + name);
                for (String imported : importedLibraries(Files.readAllBytes(file))) {
                    if (STOCK_NAMES.contains(imported.toLowerCase(Locale.ROOT))) {
                        problems.add(name + " still imports " + imported);
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join("; ", problems));
    }

    @Test
    void runtimePreloadsExactlyTheRenamedCohortInDependencyOrder() throws Exception {
        Path directory = prebuiltWindows();
        Assumptions.assumeTrue(directory != null, "prebuilt Windows FFmpeg cohort is not in this checkout");
        assertEquals(List.of("muoavutil.dll", "muoresampler.dll", "muocodec62.dll", "muoformat62.dll", "muoscale9.dll"),
                List.of(FfmpegRuntimeImpl.WINDOWS_PRELOAD));
        for (String name : FfmpegRuntimeImpl.WINDOWS_PRELOAD) {
            assertTrue(Files.isRegularFile(directory.resolve(name)), "runtime preloads a missing library: " + name);
        }
        // Dependency order: a preloaded library may import only itself or an earlier entry.
        Set<String> seen = new TreeSet<>();
        for (String name : FfmpegRuntimeImpl.WINDOWS_PRELOAD) {
            for (String imported : importedLibraries(Files.readAllBytes(directory.resolve(name)))) {
                String lower = imported.toLowerCase(Locale.ROOT);
                if (lower.startsWith("muo") && !seen.contains(imported) && !imported.equalsIgnoreCase(name)) {
                    fail(name + " imports " + imported + " before it is preloaded");
                }
            }
            seen.add(name);
        }
    }

    @Test
    void stagingManifestNamesTheRenamedLibraries() throws Exception {
        Assumptions.assumeTrue(prebuiltWindows() != null, "prebuilt Windows FFmpeg cohort is not in this checkout");
        Path root = repoRoot();
        Assumptions.assumeTrue(root != null, "repository root with native/ffmpeg is not reachable from this working directory");
        Path manifest = root.resolve("native/ffmpeg/prebuilt/windows-x86_64/manifest.json");
        Assumptions.assumeTrue(Files.isRegularFile(manifest), "Windows prebuilt manifest is not in this checkout");
        String json = Files.readString(manifest, StandardCharsets.UTF_8);
        for (String name : UNIQUE_NAMES) {
            assertTrue(json.contains(WINDOWS + "/" + name), "manifest omits " + name);
        }
        for (String name : STOCK_NAMES) {
            assertFalse(json.contains(WINDOWS + "/" + name), "manifest still pins the stock name " + name);
        }
    }

    /**
     * Repository root: the nearest ancestor of the working directory that holds both
     * {@code native/ffmpeg} and {@code muonium-common}. Self-contained on purpose — some loader
     * test source sets do not compile the shared {@code testsupport} helper.
     */
    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            if (Files.isDirectory(dir.resolve("native/ffmpeg")) && Files.isDirectory(dir.resolve("muonium-common"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        return null;
    }

    private static Path prebuiltWindows() {
        Path root = repoRoot();
        if (root == null) return null;
        Path directory = root.resolve("native/ffmpeg/prebuilt/windows-x86_64").resolve(WINDOWS);
        return Files.isDirectory(directory) ? directory : null;
    }

    /** Minimal PE import-name reader: every imported DLL name, normal and delay imports. */
    static List<String> importedLibraries(byte[] data) throws IOException {
        if (data.length < 0x40 || data[0] != 'M' || data[1] != 'Z') throw new IOException("not a PE file");
        int pe = u32(data, 0x3C);
        if (pe + 24 > data.length || data[pe] != 'P' || data[pe + 1] != 'E') throw new IOException("not a PE file");
        int coff = pe + 4;
        int sections = u16(data, coff + 2);
        int optionalSize = u16(data, coff + 16);
        int optional = coff + 20;
        int magic = u16(data, optional);
        int directory = optional + (magic == 0x20B ? 112 : 96);
        int headers = optional + optionalSize;
        List<int[]> layout = new ArrayList<>();
        for (int index = 0; index < sections; index++) {
            int entry = headers + index * 40;
            layout.add(new int[]{u32(data, entry + 12), Math.max(u32(data, entry + 8), u32(data, entry + 16)),
                    u32(data, entry + 20), u32(data, entry + 16)});
        }
        List<String> names = new ArrayList<>();
        for (int[] table : new int[][]{{1, 20}, {13, 32}}) {
            int rva = u32(data, directory + table[0] * 8);
            if (rva == 0) continue;
            int offset = offsetOf(data, layout, rva);
            while (true) {
                int nameRva = u32(data, offset + (table[1] == 20 ? 12 : 4));
                if (nameRva == 0) break;
                names.add(cString(data, offsetOf(data, layout, nameRva)));
                offset += table[1];
            }
        }
        return names;
    }

    private static int offsetOf(byte[] data, List<int[]> layout, int rva) throws IOException {
        for (int[] section : layout) {
            if (rva >= section[0] && rva < section[0] + section[1]) {
                int delta = rva - section[0];
                if (delta >= section[3]) throw new IOException("RVA outside file data");
                return section[2] + delta;
            }
        }
        throw new IOException("RVA outside every section");
    }

    private static String cString(byte[] data, int offset) throws IOException {
        int end = offset;
        while (end < data.length && data[end] != 0) end++;
        if (end >= data.length) throw new IOException("unterminated import name");
        return new String(data, offset, end - offset, StandardCharsets.US_ASCII);
    }

    private static int u16(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int u32(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16) | ((data[offset + 3] & 0xFF) << 24);
    }
}
