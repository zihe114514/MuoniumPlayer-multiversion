package com.muoniumplayer.core.ncm.music.library;

import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Artist;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.settings.ConfigPaths;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Local playback identity, file lookup and artwork. LibraryIndex owns scanning. */
public final class LocalMusicLibrary {
    private LocalMusicLibrary() {}

    /** 本地扫描的音频扩展名；最终是否含可解码音轨由 native 探测确认。 */
    private static final Set<String> AUDIO_EXTENSIONS = new LinkedHashSet<>(Arrays.asList(
            "mp3", "mp2", "flac", "wav", "m4a", "aac", "mp4", "ogg", "opus",
            "ape", "wv", "wma", "aif", "aiff", "mka", "mkv", "ac3", "eac3", "caf"));

    public static boolean isAudioFile(File file) {
        if (file == null || !file.isFile()) return false;
        return hasAudioExtension(file.getName());
    }

    static boolean hasAudioExtension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return false;
        return AUDIO_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    public static Music fromLocalFile(File file) {
        if (file == null) return null;
        return fromIndex(fileIdentity(file), file.getName(), LocalAudioMetadata.read(file));
    }

    static Music fromIndex(String identity, String fileName, LocalAudioMetadata.Result meta) {
        long stableId = stableLong(identity);
        String title = meta != null && !meta.title.isEmpty()
                ? meta.title : stripExtension(fileName);
        String artist = meta == null ? "" : meta.artist;
        String album = meta == null ? "" : meta.album;
        long duration = meta == null ? 0L : meta.durationMillis;

        List<Artist> artistList = new ArrayList<>();
        if (!artist.trim().isEmpty()) {
            // 本地标签的歌手写法五花八门（"、""/"，";"），按在线平台同一套切法拆。
            for (String artistName : artist.split("\\s*[、,;/]\\s*")) {
                if (!artistName.trim().isEmpty()) {
                    artistList.add(new Artist(stableLong(identity + ":artist:" + artistName),
                            artistName.trim(), new ArrayList<>(), new ArrayList<>()));
                }
            }
        }
        if (artistList.isEmpty()) {
            // 占位名必须是 "Unknown"：AMLL 的匹配层认这个值（artistsOf 会把它排除掉），
            // 换成别的字符串会把「标签没写歌手」的文件当成歌手叫 "Local" 的歌去匹配。
            artistList.add(new Artist(0L, "Unknown", new ArrayList<>(), new ArrayList<>()));
        }

        Album albumDto = new Album(stableLong(identity + ":album:" + album), album, "",
                new ArrayList<>());

        Music music = new Music(title, title, "", stableId, artistList, new ArrayList<>(),
                albumDto, duration, 0L, 0L, new ArrayList<>());
        music.setSource(MusicPlatform.LOCAL);
        music.setSourceId(identity);
        music.setSourceMid("");
        music.setForeignCover(true); // 封面走本地提取，绝不该按 URL 下载。
        return music;
    }

    /** 由一行 LOCAL Music 反查它在磁盘上的文件；缺失/不存在返回 null。 */
    public static File fileOf(Music music) {
        if (music == null || music.getSource() != MusicPlatform.LOCAL) return null;
        String identity = music.getSourceId();
        if (identity == null || identity.isEmpty()) return null;
        // sourceId 存的就是规范化路径；老存档里若是哈希（不会发生，但防御），按缺失处理。
        if (identity.indexOf(File.separatorChar) < 0 && identity.indexOf('/') < 0) return null;
        File file = LibraryLocations.resolve(identity);
        return file.isFile() ? file : null;
    }

    /** Read tag bytes on the thumbnail worker without materializing a full-size image. */
    public static byte[] coverBytes(Music music) {
        File file = fileOf(music);
        if (file == null) return null;
        byte[] chosen = LibraryAssets.chosenImage(music.getSourceId());
        if (chosen != null) return chosen;
        LocalAudioMetadata.Result meta = LocalAudioMetadata.read(file);
        if (meta != null && LibraryAssets.validImage(meta.coverImage)) return meta.coverImage;
        return LibraryAssets.artwork(file.toPath());
    }

    /**
     * 提取这首歌的嵌入封面，落成渲染链能读到的 PNG。
     *
     * <p>落点是 {@code Music#getCoverLocation()} 的既有键位
     * （{@code textures/music/<stableKey>/cover.png}）之下的物理文件——封面加载链只认
     * 那个 Location，我们提前把字节写到同一个键上，链路无需任何分支。刷新时重新核对音频和同目录图片。</p>
     */
    public static boolean ensureCoverExtracted(Music music) {
        if (music == null || music.getSource() != MusicPlatform.LOCAL) return false;
        File audio = fileOf(music);
        if (audio == null) return false;
        File target = physicalCoverFile(music);
        if (target == null) return false;
        try {
            byte[] bytes = coverBytes(music);
            if (bytes == null) return false;
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) return false;
            Files.createDirectories(target.getParentFile().toPath());
            // 先写临时文件再原子替换：写到一半被杀会留下截断的 PNG，渲染链读到的就是坏纹理。
            File temp = new File(target.getParentFile(), target.getName() + ".tmp");
            ImageIO.write(image, "png", temp);
            try {
                Files.move(temp.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException fallback) {
                Files.move(temp.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            System.err.println("[Music/Local] Cover extract failed for " + music.getStableKey()
                    + ": " + failure.getMessage());
            return false;
        }
    }

    /** 这首歌的提取封面落点（可能尚不存在——先调 {@link #ensureCoverExtracted}）。 */
    public static File coverFileOf(Music music) {
        File target = physicalCoverFile(music);
        return target == null ? new File(ConfigPaths.LOCAL_ART_DIR, "missing.png") : target;
    }

    /** Location 是逻辑名；本地封面要落成物理文件，得按同一规则拼出物理路径。 */
    private static File physicalCoverFile(Music music) {
        // Music.getCoverLocation() = "muonium/textures/music/<stableKey>/cover.png"。
        // 纹理根在 assets 里，但 DownloadDynamicIsland / 静态封面的运行时贴图走的是
        // 可写目录；这里沿用本地缓存的目录约定，落 ConfigPaths.LOCAL_ART_DIR，
        // 由封面加载链的 LOCAL 分支显式指向这里（见 MusicCoverService）。
        try {
            File dir = new File(ConfigPaths.LOCAL_ART_DIR, music.getStableKey());
            return new File(dir, "cover.png");
        } catch (Throwable failure) {
            return null;
        }
    }

    // ════════════════════════════ 身份 ════════════════════════════

    /**
     * 文件的稳定身份：绝对路径的规范化小写。
     *
     * <p>存进 {@code Music.sourceId} 与落盘存档。用路径而不是内容哈希是刻意的：
     * 内容哈希要在导入时读一遍每个文件的完整字节（一个 10GB 的目录扫一次要几分钟），
     * 而路径对「同一个文件两次启动必须是同一首」已经足够——文件被移动/重命名，
     * 用户视角它就是变了位置，缓存键换掉并无不妥。</p>
     */
    static String fileIdentity(File file) {
        try {
            return file.getAbsoluteFile().getCanonicalPath().toLowerCase(Locale.ROOT)
                    .replace('\\', '/');
        } catch (IOException broken) {
            // getCanonicalPath 在盘符级故障下才抛；退回绝对路径，身份稳定性让位于可用性。
            return file.getAbsoluteFile().getPath().toLowerCase(Locale.ROOT).replace('\\', '/');
        }
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** 与 {@code Music} 私有 stableLong 同一套 FNV-1a：身份语义必须完全一致。 */
    private static long stableLong(String value) {
        byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
        long hash = 0xcbf29ce484222325L;
        for (byte b : bytes) {
            hash ^= b & 0xffL;
            hash *= 0x100000001b3L;
        }
        return hash & Long.MAX_VALUE;
    }

}
