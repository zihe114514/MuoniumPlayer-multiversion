package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.utils.network.HttpDownloadRace;
import com.muoniumplayer.core.utils.network.MirrorSource;
import com.muoniumplayer.core.download.ComponentStorage;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Skija 原生库（全平台，含 Windows）的「伴生包」自动下载器。
 *
 * <h2>为什么需要它</h2>
 * 主包不再内置任何平台的原生库（七个平台全塞进一个 jar 会让包体从 58 MB 涨到约 121 MB，
 * 越过 GitHub release 的单文件上限；瘦身轮之后连 Windows 那份 10.6 MB 也改为按需下载）。
 * 原生库以「伴生包」形式托管在公开清单仓库 {@code MuoniumPlayer-updates} 的
 * {@code skija-companion/} 目录，客户端在<b>磁盘上一个候选都没有</b>时自动下载本机平台的那一份、
 * 校验字节数与 sha256、解压到伴生包目录；装好后<b>必须重启游戏</b>才生效（重启看门狗置闸，
 * 见 {@link #isRestartRequired()}）——重启由模组替用户自动完成（{@code GameRestart}：等回主菜单
 * 后优雅关游戏、看守脚本原命令重开），不试热加载。进度条与状态展示由提示层照 {@link #state()} 画。
 *
 * <h2>触发条件（同时满足才下载）</h2>
 * <ol>
 *   <li>{@link SkijaNatives#ensureLoaded()} 以「一个候选都没有」收场——候选找到了却加载不了
 *       的不在此列，那种情况重复下载同一个包没有意义（真机 2026-09-29 的教训）；</li>
 *   <li>本机判定平台在 {@link #PACKS} 里有对应包；</li>
 *   <li>没有被 {@value #PROP_ENABLED} 显式关掉；</li>
 *   <li>不在下载中，且本会话的尝试预算与冷却时间还允许（见 {@link #MAX_ATTEMPTS}）。</li>
 * </ol>
 *
 * <h2>钉死字节数与 sha256</h2>
 * 下载的是「会跑起来变成可执行代码的二进制」，和更新清单一样必须可校验：
 * {@link #PACKS} 每个平台都钉住字节数与 sha256，对不上换下一个镜像重试，全失败才放弃。
 * 换包时三处必须一起改：清单仓库里的 zip、本类的常量、{@code dist/skija-companion} 里的产物；
 * {@code tools/publish-skija-companion.ps1} 会交叉校验这三处，静态测试也会在产物漂移时报红。
 *
 * <h2>落点</h2>
 * 解到 {@link SkijaNatives#nativeRoot()}（{@code config/muonium/native/skija/}），布局与
 * 「用户手动解压伴生包」完全一致：{@code <os>/<arch>/{libskija.*, skija.version}}。
 * 解压先落在 {@code .incoming-<时间戳>/} 暂存目录，整包校验通过后才并入——扫描逻辑不看
 * 点开头的目录，所以写到一半的文件不会进加载试探。安卓上这个目录在外置存储、
 * 链接器不允许从那里 dlopen，那是 {@link SkijaNatives} 的暂存机制负责的事（搬去 libjvm
 * 同源目录再加载），本类不重复处理。
 *
 * <h2>开发期替代源</h2>
 * {@code -Dmuonium.skija.companionDir=...} 可从本地目录取包（例如构建产物
 * {@code dist/skija-companion}），校验（字节数 + sha256）与网络路径完全一致，方便离线核对。
 */
final class SkijaCompanionDownload {

    /**
     * 下载镜像链，前五路 GitHub 系 + 两路官网系（Cloudflare）：Pages 直链与 R2 对象存储直链。
     * Pages {@code dl/} 与 R2 {@code fenfa} 桶是同一批文件的镜像（R2 无 25MiB 单文件限制），
     * 两条互为备份——国内对 CF 边缘的连接波动大，多一路就多一分命中的机会。
     */
    static final List<String> MIRRORS = List.of(
            "https://file.melodifymc.cc.cd/skija-companion/",
            "https://gh-proxy.com/https://raw.githubusercontent.com/zihe114514/MuoniumPlayer-updates/main/skija-companion/");

    /** 国内镜像已上传的平台包；其余平台保持原有镜像链。 */
    private static final java.util.Set<String> MIRRORED_PLATFORMS = java.util.Set.of("windows/x64", "android/arm64", "android/x64");

    /** 某个平台包的镜像顺序：国内镜像在前，原有镜像链兜底。 */
    static List<String> mirrorsFor(Pack pack) {
        if (!MIRRORED_PLATFORMS.contains(pack.platform())) return MIRRORS;
        List<String> mirrors = new ArrayList<String>(MIRRORS.size() + 1);
        mirrors.add(MirrorSource.directory("skija-companion"));
        mirrors.addAll(MIRRORS);
        return mirrors;
    }

    /** 关闭自动下载的开关（默认开，只有显式 {@code =false} 才关）。包级可见：静态测试要读它。 */
    static final String PROP_ENABLED = "muonium.skija.autoDownload";

    /** 开发期替代源：从一个本地目录取包，不经网络。 */
    static final String PROP_LOCAL_DIR = "muonium.skija.companionDir";

    /** 同一会话内最多尝试几次：网络断了不该每 20 秒重评都打一次。 */
    private static final int MAX_ATTEMPTS = 5;

    /** 两次尝试之间的冷却：给网络恢复留时间，也避免频繁重试刷日志。 */
    static long retryDelayNanos(int attempt) {
        return (10L << Math.max(0, Math.min(3, attempt - 1))) * 1_000_000_000L;
    }

    static void retryNow() {
        synchronized (LOCK) {
            if (inFlight || restartRequired || SkijaNatives.status().loaded()) return;
            repairRequested = true;
            attempts = 0;
            nextAttemptAtNanos = System.nanoTime();
        }
        onNoCandidates(SkijaNatives.status().mappedPlatform());
    }

    /** 暂存目录前缀。扫描层对「点开头」的目录一律不看，两边靠这个约定对齐。 */
    private static final String INCOMING_PREFIX = ".incoming-";

    /** 一个平台对应的一份伴生包：文件名 + 字节数 + sha256，三个都必须精确。 */
    record Pack(String platform, String fileName, long bytes, String sha256) {
    }

    /**
     * 七份伴生包，与 {@code dist/skija-companion} 的 {@code packageSkijaCompanion}
     * 产物同名。字节数与 sha256 以清单仓库里实际托管的文件为准（发布时由
     * {@code tools/publish-skija-companion.ps1} 交叉校验）。安卓两份 2026-10-05
     * 真机复测通过（MobileGlues 渲染器 + 关闭 ANGLE 的组合）。
     * Windows 那份 2026-10-10 起接管原「主包内置」的职责。
     */
    static final List<Pack> PACKS = List.of(
            new Pack("windows/x64", "muonium-skija-windows-x64-0.143.17.zip", 10_560_236L,
                    "1d74e9ac8c5249c9f9d833b3c9e02c542c88185f07901ab4f4f02b446ef2e747"),
            new Pack("android/arm64", "muonium-skija-android-arm64-0.143.17.zip", 11_944_117L,
                    "83e2341715365f5680afa35501913463bacad68e004e778df21eb710f79f5ca5"),
            new Pack("android/x64", "muonium-skija-android-x64-0.143.17.zip", 12_169_687L,
                    "50507d6cda88897c0aafa258cb63a348d6318e51c14593175f1157eee588a60a"),
            new Pack("linux/arm64", "muonium-skija-linux-arm64-0.143.17.zip", 13_091_040L,
                    "ce10e7aab2028e1eda5c04496e382239803d4ecb73c5015fc095aef3830a723b"),
            new Pack("linux/x64", "muonium-skija-linux-x64-0.143.17.zip", 13_339_715L,
                    "e9b3c500bde60538f4e7b810f604f630b6e1c82ac0624a75c185dc3e5cd4c1c1"),
            new Pack("macos/arm64", "muonium-skija-macos-arm64-0.143.17.zip", 10_797_393L,
                    "fa2999a335ea9ab6c2d83d61d2f7591726b259a92657f5c5bae7077f3d92bdeb"),
            new Pack("macos/x64", "muonium-skija-macos-x64-0.143.17.zip", 11_334_535L,
                    "b241d8c4783b0cd23e4abf6b9af134897c6dc1b4412a3ecac7db41c4fb21dde1"));

    /** 下载状态机；提示层照它决定说什么（「缺库」分四种处境，用户动作完全不同）。 */
    enum Phase {
        /** 没在下载（没触发、平台无包、或开关关掉）——提示层回到「手动补包」的旧文案。 */
        IDLE,
        /** 正在下载。 */
        DOWNLOADING,
        /** 下载完成，正在解压安装。 */
        INSTALLING,
        /** 装好了。置重启闸：生效统一走重启（GameRestart 替用户完成）。 */
        DONE,
        /** 本会话内失败（重试预算没用完时冷却到了会再试）。 */
        FAILED
    }

    /**
     * 给提示层与日志的状态快照。
     *
     * @param percent 0~100；-1 表示总长度未知（拿不到 Content-Length）
     * @param detail  仅 FAILED 用：一句人话的失败原因
     */
    record State(Phase phase, int percent, String detail) {
    }

    private static final Object LOCK = new Object();
    private static volatile State state = new State(Phase.IDLE, 0, null);
    private static boolean inFlight;
    // A previous install stamp does not prove that the library can still be linked.
    private static volatile boolean repairRequested;
    private static volatile int attempts;
    private static volatile long nextAttemptAtNanos;

    /**
     * 重启看门狗的闸：本会话里自动下载装好了伴生包、<b>必须重启游戏才能生效</b>。
     *
     * <p>装完不试热加载：救援改由 {@code GameRestart} 替用户把「关掉再打开」整段走完
     * （等主菜单 → 优雅 stop → 看守原命令重开），玩家只需要看着。本闸的效果与旧版一致：
     * {@code SkijaHost} 的重评窗口对它让路（不再白烧 CPU 反复重试 dlopen），提示层挂出重启
     * 倒计时。重启后是全新的 JVM，文件已在磁盘上，加载走首次启动的正常路径，本闸自然不存在。</p>
     *
     * <p>手动放置伴生包的用户不受本闸影响——那条路没有「装好」信号，重评窗口照常每 20 秒
     * 重试；真热载成功时 {@code SkijaNatives} 的 FALSE→TRUE 跃迁钩子会重建文字渲染器
     * （当年「UI 活了文字全空」的焊死点已修），界面当帧复活。</p>
     */
    private static volatile boolean restartRequired;

    private SkijaCompanionDownload() {
    }

    /**
     * 本会话是否已进入「装好了、必须重启」状态。提示层、重评窗口与自动重启都读它。
     * 万一库其实已经加载成功（比如手动放包后重评抢先热载了），不再要求重启。
     */
    static boolean isRestartRequired() {
        if (!restartRequired) {
            return false;
        }
        SkijaNatives.Status current = SkijaNatives.status();
        return current == null || !current.loaded();
    }

    /** 当前（或最近一次）的下载状态；提示层每帧读它，永远不会为 null。 */
    static String retryHint() {
        if (attempts >= MAX_ATTEMPTS) return "自动尝试已用完，请点重新下载或手动安装";
        long seconds = Math.max(0L, (nextAttemptAtNanos - System.nanoTime() + 999_999_999L) / 1_000_000_000L);
        return seconds > 0 ? "下次自动检查最早在 " + seconds + " 秒后" : "等待下一次自动检查";
    }

    static State state() {
        return state;
    }

    public static State catalogState() {
        return state;
    }

    /** 本机平台对应的伴生包；表里没有的平台（如 Skija 没出包的 windows/arm64）返回 null。 */
    static Pack packFor(String mappedPlatform) {
        for (Pack pack : PACKS) {
            if (pack.platform().equals(mappedPlatform)) {
                return pack;
            }
        }
        return null;
    }

    /** The same companion can be prepared before startup or loading a running client.
     * Authenticate the archive and compare every extracted native file before the first JNI call. */
    static File preparedDirectory(String platform) {
        if (!"windows/x64".equals(platform)) return null;
        Pack pack = packFor(platform);
        if (pack == null) return null;
        Path archive = ComponentStorage.prepared(pack.sha256());
        if (archive == null) return null;
        try {
            if (!ComponentStorage.verified(archive, pack.bytes(), pack.sha256())) return null;
            Path dir = archive.resolveSibling(pack.sha256() + ".d").resolve(platform);
            try (var zip = new java.util.zip.ZipFile(archive.toFile())) {
                for (String name : List.of("skija.dll", "skija.version", "icudtl.dat")) {
                    var entry = zip.getEntry(platform + "/" + name);
                    if (entry == null || entry.getSize() <= 0 || entry.getSize() > 32L * 1024 * 1024) return null;
                    MessageDigest sha = MessageDigest.getInstance("SHA-256");
                    try (var input = zip.getInputStream(entry)) {
                        byte[] buffer = new byte[65536];
                        for (int n; (n = input.read(buffer)) > 0; ) sha.update(buffer, 0, n);
                    }
                    if (!ComponentStorage.verified(dir.resolve(name), entry.getSize(),
                            java.util.HexFormat.of().formatHex(sha.digest()))) return null;
                }
            }
            if (SkijaNatives.PINNED_SKIJA_VERSION.equals(Files.readString(dir.resolve("skija.version")).trim()))
                return dir.toFile();
        } catch (IOException | NoSuchAlgorithmException | RuntimeException unavailable) {
            // Preserve the regular in-game companion discovery and recovery path.
        }
        return null;
    }

    /** 自动下载是否启用：默认启用，只有显式设成 false 才关。 */
    static boolean enabled() {
        String value = System.getProperty(PROP_ENABLED);
        return value == null || value.isBlank() || !"false".equalsIgnoreCase(value.trim());
    }

    /**
     * {@link SkijaNatives#ensureLoaded()} 以「磁盘上一个候选都没有」收场时进来；
     * 决定要不要起一次后台下载。
     *
     * <p>渲染线程（重评路径）与下载线程（装完后的立刻重试）都可能调到本方法，
     * 但真正干活的那次一定在后台线程上——渲染线程只做一次判断就走，绝不在这里等网络。
     */
    static void onNoCandidates(String mappedPlatform) {
        if (!enabled()) {
            return;
        }
        Pack pack = packFor(mappedPlatform);
        if (pack == null) {
            return;
        }
        synchronized (LOCK) {
            if (restartRequired || inFlight || attempts >= MAX_ATTEMPTS) {
                return;
            }
            long now = System.nanoTime();
            if (attempts > 0 && now - nextAttemptAtNanos < 0) {
                return;
            }
            attempts++;
            state = new State(Phase.DOWNLOADING, -1, null);
            inFlight = true;
        }
        Thread worker = new Thread(() -> run(pack), "MuoniumPlayer-SkijaCompanion");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * 下载 → 校验 → 解压 → 校验 → 并入伴生包目录 → 置重启闸。
     *
     * <p>全程在后台线程。装好即置位 {@link #restartRequired}：不试热加载，直接等
     * {@code GameRestart} 在主菜单布防、倒计时、优雅关游戏、看守原命令重开。</p>
     */
    private static void run(Pack pack) {
        File root = SkijaNatives.nativeRoot();
        try (var lease = com.muoniumplayer.core.download.ComponentStorage.lock(root, "skija")) {
            File completed = new File(root, "." + pack.fileName() + ".installed");
            if (!repairRequested && completed.isFile()) {
                try {
                    verifyExtracted(root, pack);
                    state = new State(Phase.DONE, 100, null);
                    restartRequired = true;
                    return;
                } catch (IOException incomplete) { Files.deleteIfExists(completed.toPath()); }
            }
            state = new State(Phase.DOWNLOADING, -1, null);
            log("开始自动下载 " + pack.fileName() + "（镜像链 " + MIRRORS.size() + " 条）");
            File archive = new File(root, pack.fileName() + ".part");
            fetch(pack, archive);

            state = new State(Phase.INSTALLING, 100, null);
            deleteStaleIncoming(root);
            File incoming = Files.createTempDirectory(root.toPath().toRealPath(), INCOMING_PREFIX).toFile();
            try {
                unzip(archive, incoming);
                verifyExtracted(incoming, pack);
                copyTree(incoming, root);
                verifyExtracted(root, pack);
                Files.writeString(completed.toPath(), pack.fileName(), StandardCharsets.UTF_8);
            } finally {
                deleteRecursively(incoming);
            }
            Files.deleteIfExists(archive.toPath());

            state = new State(Phase.DONE, 100, null);
            // 重启看门狗：置闸、不试热加载。GameRestart 等回主菜单后倒计时关游戏、看守原命令重开。
            restartRequired = true;
            log("已自动装好 " + pack.fileName() + " → " + root.getAbsolutePath()
                    + "；等待自动重启（回主菜单后 15 秒倒计时，ESC 可取消）");
        } catch (Throwable failure) {
            boolean installing = state.phase() == Phase.INSTALLING;
            nextAttemptAtNanos = System.nanoTime() + retryDelayNanos(attempts);
            state = new State(Phase.FAILED, 0, (installing ? "安装失败 · " : "下载或校验失败 · ") + safeMessage(failure));
            log("自动下载失败：" + describe(failure));
        } finally {
            synchronized (LOCK) {
                inFlight = false;
            }
        }
    }

    /**
     * 取包到 {@code archive}。本地替代源优先；否则多路竞速下载（见 {@link HttpDownloadRace}），
     * 开关关掉时退回旧的逐路串行回退（带同镜像 Range 续传）。
     */
    private static void fetch(Pack pack, File archive) throws Exception {
        String localDir = System.getProperty(PROP_LOCAL_DIR);
        if (localDir != null && !localDir.isBlank()) {
            File local = new File(localDir, pack.fileName());
            if (!local.isFile()) {
                throw new IOException("本地伴生包目录里没有 " + pack.fileName() + "：" + localDir);
            }
            verify(local, pack);
            Files.copy(local.toPath(), archive.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        List<String> sources = mirrorsFor(pack);
        if (HttpDownloadRace.enabled()) {
            List<String> urls = new ArrayList<String>(sources.size());
            for (String mirror : sources) {
                urls.add(mirror + pack.fileName());
            }
            HttpDownloadRace.fetch("skija", urls, pack.bytes(), pack.sha256(), archive, percent ->
                    state = new State(Phase.DOWNLOADING, percent, null));
            verify(archive, pack);
            return;
        }
        Exception last = null;
        for (String mirror : sources) {
            try {
                // 同镜像先续传重试（最多 3 次，download 内部按 archive 已收字节挂 Range）：
                // gh-proxy 这类代理对大文件常在中途截断但支持 Range 续传，接着拉就能拿全。
                for (int retry = 0; retry <= 3; retry++) {
                    try {
                        download(pack, mirror + pack.fileName(), archive);
                        break;
                    } catch (Exception attempt) {
                        if (retry == 3) {
                            throw attempt;
                        }
                        if (attempt instanceof IOException
                                && String.valueOf(attempt.getMessage()).contains("sha256")) {
                            Files.deleteIfExists(archive.toPath());
                        }
                    }
                }
                return;
            } catch (Exception failure) {
                last = failure;
                try {
                    Files.deleteIfExists(archive.toPath());
                } catch (Throwable ignored) {
                }
            }
        }
        throw last == null ? new IOException("没有可用的下载源") : last;
    }

    /** 单次下载：读流与校验同步走，进度按整百分比推给 {@link #state()}。支持断点续传。 */
    private static void download(Pack pack, String url, File archive) throws Exception {
        long already = archive.isFile() ? archive.length() : 0L;
        if (already > pack.bytes()) {
            throw new IOException(".part 超长：已有 " + already + " 字节，应为 " + pack.bytes());
        }
        HttpURLConnection connection = openFollowing(URI.create(url).toURL(), 0, already);
        int code = connection.getResponseCode();
        // 续传被服务端拒绝（不认 Range）时它会给全量 200：把已收部分清掉按从头下处理。
        if (already > 0L && code == 200) {
            connection.disconnect();
            Files.deleteIfExists(archive.toPath());
            connection = openFollowing(URI.create(url).toURL(), 0, 0L);
            code = connection.getResponseCode();
            already = 0L;
        }
        if (code < 200 || code >= 300) {
            throw new IOException("HTTP " + code);
        }
        if (already > 0L && code != 206) {
            throw new IOException("续传未生效：HTTP " + code);
        }
        long total = connection.getContentLengthLong();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long done = 0L;
        int shown = -1;
        try (InputStream input = new BufferedInputStream(connection.getInputStream());
             FileOutputStream output = new FileOutputStream(archive, already > 0L)) {
            // 已收的前缀在续传时不再过哈希：整包 sha256 校验在收完后照做，
            // 前缀损坏（极小概率）会在那里被抓住、换下一路重来。
            digestSkip(input, already);
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                output.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                done += read;
                if (already + done > pack.bytes()) {
                    throw new IOException("下超了：已收 " + (already + done) + " 字节，应为 " + pack.bytes());
                }
                int percent = (int) Math.min(100L, (already + done) * 100L / pack.bytes());
                if (percent != shown) {
                    shown = percent;
                    state = new State(Phase.DOWNLOADING, percent, null);
                }
            }
        }
        checkAgainst(pack, archive.length(), hex(digest.digest()));
    }

    /** 续传时跳过已收前缀（服务端已按 Range 从该字节开始发）。 */
    private static void digestSkip(InputStream input, long skip) throws IOException {
        while (skip > 0) {
            long jumped = input.skip(skip);
            if (jumped <= 0) {
                throw new IOException("续传前缀跳读失败：还剩 " + skip + " 字节");
            }
            skip -= jumped;
        }
    }

    /** 重定向自己跟（镜像会 30x 到 CDN），最多 6 跳，与 Folia 的下载器同款。rangeFrom &gt; 0 时挂 Range 续传头。 */
    private static HttpURLConnection openFollowing(URL url, int depth, long rangeFrom) throws Exception {
        if (depth > 6) {
            throw new IOException("重定向过多");
        }
        HttpURLConnection connection = MirrorSource.open(url);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(60_000);
        connection.setRequestProperty("User-Agent", "MuoniumPlayer-Skija/1.0");
        if (rangeFrom > 0L) {
            connection.setRequestProperty("Range", "bytes=" + rangeFrom + "-");
        }
        int code = connection.getResponseCode();
        if (code >= 300 && code < 400) {
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (location == null) {
                throw new IOException("重定向没有 Location");
            }
            return openFollowing(new URL(url, location), depth + 1, rangeFrom);
        }
        return connection;
    }

    /** 本地文件路径的校验（开发期替代源用），与下载路径同一套判据。 */
    private static void verify(File file, Pack pack) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException("本机 JRE 没有 SHA-256", impossible);
        }
        try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
        }
        checkAgainst(pack, file.length(), hex(digest.digest()));
    }

    /** 整包校验：字节数与 sha256 都要对上钉住的值。 */
    private static void checkAgainst(Pack pack, long bytes, String sha256) throws IOException {
        if (bytes != pack.bytes()) {
            throw new IOException("大小不符：得到 " + bytes + " 字节，应为 " + pack.bytes());
        }
        if (!pack.sha256().equalsIgnoreCase(sha256)) {
            throw new IOException("sha256 不符：得到 " + sha256);
        }
    }

    /**
     * 并入前先核对包内结构：{@code <os>/<arch>/} 下的版本标记要等于主包钉的那版、
     * 原生库文件名要对该 OS 家族。防的是「上传错了包 / 包结构变了」——
     * 这两种错按 sha256 拦不住（包本身合法，只是不是我们要的），只能按内容校验。
     */
    private static void verifyExtracted(File incoming, Pack pack) throws IOException {
        String platform = pack.platform();
        String os = SkijaNativeCatalog.osOf(platform);
        String arch = platform.substring(platform.indexOf('/') + 1);
        File dir = new File(new File(incoming, os), arch);
        File marker = new File(dir, SkijaNativeCatalog.VERSION_FILE);
        if (!marker.isFile()) {
            throw new IOException("包内缺 " + os + "/" + arch + "/" + SkijaNativeCatalog.VERSION_FILE);
        }
        String version = Files.readString(marker.toPath(), StandardCharsets.UTF_8).trim();
        if (!SkijaNatives.PINNED_SKIJA_VERSION.equals(version)) {
            throw new IOException("包内 Skija 版本是 " + version + "，本模组要 "
                    + SkijaNatives.PINNED_SKIJA_VERSION);
        }
        File library = new File(dir, SkijaNativeCatalog.libraryNameFor(platform));
        if (!library.isFile()) {
            throw new IOException("包内缺 " + library.getName());
        }
    }

    /** 清掉上一次失败/崩溃留下的暂存目录：扫描虽然不看它们，但 30 MB 一份不该堆着。 */
    private static void deleteStaleIncoming(File root) {
        File[] children = root.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory() && child.getName().startsWith(INCOMING_PREFIX)) {
                deleteRecursively(child);
            }
        }
    }

    /** 把暂存目录整棵树并入目标目录；同名文件覆盖——覆盖的正是我们要替换的那几个。 */
    private static void copyTree(File from, File to) throws IOException {
        File[] children = from.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            File target = new File(to, child.getName());
            if (child.isDirectory()) {
                copyTree(child, childDirectory(to.toPath().toRealPath(), child.getName()).toFile());
            } else {
                Files.copy(child.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    // Resolve the existing staging root once. An entry may have parents that do not exist yet.
    static void unzip(File archive, File target) throws IOException {
        Path root = target.toPath().toRealPath();
        try (var zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(archive)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains(":")) {
                    throw new IOException("不安全的压缩包条目: " + name);
                }
                String[] parts = name.split("/", -1);
                Path parent = root;
                for (int i = 0; i < parts.length; i++) {
                    String part = parts[i];
                    if (part.isEmpty() && i == parts.length - 1 && entry.isDirectory()) break;
                    if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ") || part.indexOf(0) >= 0) {
                        throw new IOException("不安全的压缩包条目: " + name);
                    }
                    if (i < parts.length - 1) {
                        parent = childDirectory(parent, part);
                    } else {
                        try (var output = Files.newOutputStream(parent.resolve(part), StandardOpenOption.CREATE_NEW,
                                StandardOpenOption.WRITE)) {
                            zip.transferTo(output);
                        }
                    }
                }
                zip.closeEntry();
            }
        }
    }

    private static Path childDirectory(Path parent, String name) throws IOException {
        Path child = parent.resolve(name);
        if (Files.notExists(child, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(child);
        if (!Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS) || !child.toRealPath().equals(child)) {
            throw new IOException("伴生包目录发生重定向: " + name);
        }
        return child;
    }

    private static void deleteRecursively(File file) {
        if (file == null) {
            return;
        }
        if (Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            try {
                Path path = file.toPath().toAbsolutePath().normalize();
                if (!path.toRealPath().equals(path)) return;
            } catch (IOException inaccessible) {
                return;
            }
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        try {
            Files.deleteIfExists(file.toPath());
        } catch (Throwable ignored) {
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            out.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return out.toString();
    }

    /** 状态里给用户看的一句人话；空消息退化成异常类名。 */
    private static String safeMessage(Throwable failure) {
        String message = failure == null ? null : failure.getMessage();
        return message == null || message.isEmpty() ? failure.getClass().getSimpleName() : message;
    }

    /** 日志里带类名，排查「到底哪一步挂的」时比只有消息强。 */
    private static String describe(Throwable failure) {
        return failure.getClass().getName() + ": " + failure.getMessage();
    }

    private static void log(String message) {
        System.out.println("[MuoniumPlayer/SkijaCompanionDownload] " + message);
    }
}
