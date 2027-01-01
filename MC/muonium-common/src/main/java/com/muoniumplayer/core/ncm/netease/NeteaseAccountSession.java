package com.muoniumplayer.core.ncm.netease;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.ncm.OptionsUtil;
import com.muoniumplayer.core.ncm.music.CloudMusic.NeteaseRefreshResult;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.QRCodeGenerator;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.dto.User;
import lombok.SneakyThrows;

import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.muoniumplayer.core.ncm.music.CloudMusic.COOKIE_FILE;
import static com.muoniumplayer.core.ncm.music.CloudMusic.likeList;
import static com.muoniumplayer.core.ncm.music.CloudMusic.playLists;
import static com.muoniumplayer.core.ncm.music.CloudMusic.profile;

/** 网易云登录、账号资料同步及刷新互斥。对外可见的资料仍由 CloudMusic 发布。 */
public final class NeteaseAccountSession {
    private NeteaseAccountSession() {}

    // 仅保护账号切换和结果发布。网络查询在锁外完成。
    private static volatile long generation;
    private static volatile long likesRevision;

    public static long currentGeneration() {
        return generation;
    }

    public static synchronized void updateLike(long owner, long songId, boolean liked) {
        if (owner != generation || likeList == null) return;
        likesRevision++;
        if (likeList.contains(songId) == liked) return;
        var copy = new java.util.ArrayList<>(likeList);
        if (liked) copy.add(songId);
        else copy.removeIf(id -> id == songId);
        likeList = new NeteaseLikes(copy);
    }

    public static synchronized void removeLikes(long owner, Set<Long> songIds) {
        if (owner != generation || likeList == null || songIds.isEmpty()) return;
        likesRevision++;
        List<Long> copy = new java.util.ArrayList<>(likeList);
        if (copy.removeAll(songIds)) likeList = new NeteaseLikes(copy);
    }

    public static boolean confirmedLike(com.muoniumplayer.core.ncm.RequestUtil.RequestAnswer answer) {
        if (answer == null || answer.getStatus() != 200) return false;
        try {
            var body = answer.toJsonObject();
            if (body == null || !body.has("code") || !body.get("code").isJsonPrimitive()) return false;
            return "200".equals(body.get("code").getAsString());
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    /** Capture the request options before handing off to the worker. Never use a later login. */
    public static java.util.function.BooleanSupplier prepareLike(long owner, long songId, boolean liked) {
        var options = OptionsUtil.createOptions("weapi");
        return () -> owner == generation && java.util.Objects.equals(options.getCookie(), OptionsUtil.getCookie())
                && confirmedLike(CloudMusicApi.like(songId, liked, options));
    }

    public static synchronized void clearAccount() {
        generation++;
        if (profile != null) com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.invalidateAccess();
        profile = null;
        playLists = null;
        likeList = null;
        userCloudSongIds = Collections.emptySet();
    }

    static synchronized boolean publish(long request, User user, List<PlayList> playlists,
                                        List<Long> likes, Set<Long> cloudSongs) {
        if (generation != request) return false;
        boolean hadAccess = profile != null && profile.isVipMember();
        profile = user;
        if (hadAccess != (user != null && user.isVipMember()))
            com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher.invalidateAccess();
        playLists = playlists;
        likeList = likes == null || likes instanceof NeteaseLikes ? likes : new NeteaseLikes(likes);
        if (cloudSongs != null) userCloudSongIds = cloudSongs;
        return true;
    }

    /** 仅属于当前账号的云盘标记。 */
    private static volatile Set<Long> userCloudSongIds = Collections.emptySet();

    /**
     * 防止前一个刷新请求仍在运行时发起重复的账号刷新请求。
     */
    private static final AtomicBoolean NETEASE_REFRESHING = new AtomicBoolean(false);

    @SneakyThrows
    private static String loadCookie() {
        if (!COOKIE_FILE.exists()) {
            return "";
        }

        List<String> cookieLines = com.muoniumplayer.core.settings.AccountStorage.text(COOKIE_FILE.toPath()).lines().toList();
        return cookieLines.isEmpty() ? "" : cookieLines.get(0);
    }

    public static String getCookieFromFileOrOptions() {
        String optionCookie = OptionsUtil.getCookie();
        return optionCookie == null || optionCookie.isEmpty() ? loadCookie() : optionCookie;
    }

    public static void loadNCM(String cookie) {
        loadNCM(cookie, () -> {});
    }

    public static void loadNCM(String cookie, Runnable localReady) {
        final long request;
        synchronized (NeteaseAccountSession.class) {
            clearAccount();
            OptionsUtil.setCookie(cookie);
            request = generation;
        }
        localReady.run();
        try {
            loadProfile(request, true);
            if (request != currentGeneration()) throw new IllegalStateException("网易云账号状态已更新");
            if (profile == null && !java.util.Objects.equals(cookie, OptionsUtil.getCookie())) {
                MusicServices.rejectNetease(request, cookie);
                if (request != currentGeneration()) throw new IllegalStateException("网易云账号资料未通过验证");
            }
        } catch (RuntimeException | LinkageError failure) {
            if (profile == null) MusicServices.rejectNetease(request, cookie);
            throw failure;
        }
    }

    /** Switch identity immediately. A late network response cannot revive a previous account. */
    public static void adoptSharedCookie(String cookie) {
        final long request;
        synchronized (NeteaseAccountSession.class) {
            clearAccount();
            OptionsUtil.setCookie(cookie);
            request = generation;
        }
        CloudMusic.notifyLibraryChanged();
        if (!cookie.isEmpty()) {
            com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> loadProfile(request, false));
        }
    }

    private static void loadProfile(long request, boolean localLogin) {
        if (request != currentGeneration()) return;
        User user = NeteaseAccountRepository.getUserProfile();
        if (user == null || request != currentGeneration()) return;

        // 听歌打卡组件（zstd-jni，2MB JNI 包，不进主包）在登录这一刻触发下载：
        // 扫码 / Cookie / 启动自动恢复三条登录路都汇聚在 loadNCM，这里是唯一触发点。
        // 打卡按天记账，组件就位前上报轮次安静跳过，就位后下一轮播放自然带上。
        ZstdNativeDownload.ensureJar();

        List<PlayList> playlists = NeteaseAccountRepository.loadUserPlaylists(user);
        List<Long> likes = NeteaseAccountRepository.loadLikeList(user);
        Set<Long> cloudSongs = NeteaseAccountRepository.loadCloudSongIds();
        if (!publish(request, user, playlists, likes, cloudSongs)) return;
        if (localLogin && !OptionsUtil.getCookie().isEmpty() && request == currentGeneration()) {
            MusicServices.confirmNetease(request);
        }
        CloudMusic.notifyLibraryChanged();
    }

    /**
     * 同一时间仅允许一个网易云账号刷新任务。
     */
    public static boolean beginNeteaseRefresh() {
        return NETEASE_REFRESHING.compareAndSet(false, true);
    }

    public static void endNeteaseRefresh() {
        NETEASE_REFRESHING.set(false);
    }

    /**
     * 重新加载已登录网易云账号数据，且不触发初始登录的副作用。
     * 网络工作在调用者的线程上执行。已发布的快照仅在
     * 所有请求全部成功完成后才被替换，因此瞬时故障会保留旧数据。
     */
    public static NeteaseRefreshResult refreshNeteaseAccountData() {
        long startedAt = System.currentTimeMillis();
        long request = currentGeneration();
        String cookie = getCookieFromFileOrOptions();
        if (cookie == null || cookie.trim().isEmpty()) {
            return NeteaseRefreshResult.failure(System.currentTimeMillis() - startedAt, "未登录网易云账号");
        }

        try {
            synchronized (NeteaseAccountSession.class) {
                if (request != generation) return NeteaseRefreshResult.failure(0, "账号已切换");
                OptionsUtil.setCookie(cookie);
            }
            User refreshedProfile = NeteaseAccountRepository.getUserProfile();
            if (refreshedProfile == null) {
                return NeteaseRefreshResult.failure(System.currentTimeMillis() - startedAt, "登录状态已失效");
            }

            List<PlayList> refreshedPlaylists = NeteaseAccountRepository.loadUserPlaylistsStrict(refreshedProfile);
            long before = likesRevision;
            List<Long> refreshedLikeList = NeteaseAccountRepository.loadLikeListStrict(refreshedProfile);
            Set<Long> refreshedCloudSongIds = NeteaseAccountRepository.loadCloudSongIds();

            synchronized (NeteaseAccountSession.class) {
                // A later click or confirmation wins over a snapshot fetched before the write.
                if (before != likesRevision && likeList != null) refreshedLikeList = likeList;
                if (!publish(request, refreshedProfile, refreshedPlaylists, refreshedLikeList, refreshedCloudSongIds)) {
                    return NeteaseRefreshResult.failure(System.currentTimeMillis() - startedAt, "账号已切换");
                }
            }
            return NeteaseRefreshResult.success(System.currentTimeMillis() - startedAt,
                    refreshedPlaylists.size(), refreshedLikeList.size());
        } catch (Throwable throwable) {
            String detail = throwable.getMessage();
            if (detail == null || detail.trim().isEmpty()) {
                detail = "网络请求失败";
            }
            System.err.println("[NCM] Playlist refresh failed: " + detail);
            return NeteaseRefreshResult.failure(System.currentTimeMillis() - startedAt, detail);
        }
    }

    /**
     * 返回已登录用户的网易云网盘中是否存在某首网易云歌曲。
     */
    public static boolean isUserCloudSong(long songId) {
        return songId > 0L && userCloudSongIds.contains(songId);
    }

    /**
     * 轮询扫码结果，直到确认（803）、被中断，或超过轮询上限。
     *
     * <p>上限是有意的防线：以前是纯 {@code while(true)}，唯一出口是 interrupt——一旦调用方
     * （LoginRenderer）不再持有这条线程的引用，它就会以 3 秒一次的频率永久打接口。虽然当前
     * 代码树里登录流程走的是账号浮层，这里仍是公开 API，所以按<b>总轮询次数</b>计上限
     * （200 轮 × 3 秒 ≈ 10 分钟；key 过期换新也照常计入），超时返回空串，由调用方按「未登录」处理。</p>
     */
    public static String qrCodeLogin() {
        String key = NeteaseAccountRepository.qrKey();

        QRCodeGenerator.generateAndLoadTexture("https://music.163.com/login?codekey=" + key);

        int totalPolls = 0;
        final int maxTotalPolls = 200;

        while (true) {

            if (Thread.currentThread().isInterrupted()) {
                return "";
            }

            if (++totalPolls > maxTotalPolls) {
                System.out.println("[MuoniumPlayer] 扫码登录轮询超时，放弃本次登录");
                return "";
            }

            JsonObject json = CloudMusicApi.loginQrCheck(key).toJsonObject();

            int code = json.get("code").getAsInt();
            if (code == 800) {
                key = NeteaseAccountRepository.qrKey();

                QRCodeGenerator.generateAndLoadTexture("https://music.163.com/login?codekey=" + key);
            }

            if (code == 802) {
                Thread owner = Thread.currentThread();
                String name = json.has("nickname") ? json.get("nickname").getAsString() : null;
                String avatar = json.has("avatarUrl") ? json.get("avatarUrl").getAsString() : null;
                CloudMusic.publishLoginPreview(owner, name, avatar);
            }

            if (code == 803) {

                String cookie = json.get("cookie").getAsString();

                String[] split = cookie.split(";");
                StringBuilder sb = new StringBuilder();
                for (String s : split) {
                    if (s.contains("MUSIC_U") || s.contains("__csrf")) {
                        sb.append(s).append("; ");
                    }
                }

                return sb.substring(0, sb.length() - 2);
            }

            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                // 中断即退出：恢复中断位让调用方感知，返回空串按「未登录」收尾。
                Thread.currentThread().interrupt();
                return "";
            }
        }
    }
}
