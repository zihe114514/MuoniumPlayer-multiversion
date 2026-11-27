package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.ArtistCatalogService;
import com.muoniumplayer.core.ncm.music.BilibiliFavoriteService;
import com.muoniumplayer.core.ncm.music.BodianMusicService;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.KuGouMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;
import com.muoniumplayer.core.ncm.music.QishuiMusicService;
import com.muoniumplayer.core.ncm.music.YouTubeMusicService;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.screens.ncm.NCMPanel;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 侧栏两条固定栏目（「我喜欢的音乐」「我的收藏」）的按音源取数入口。
 *
 * <p>两个栏目属于页面而不是某张歌单：无论当前是哪个音源，行都在同一个位置；点进去的内容
 * 由<b>当前音源此刻真实具备的能力</b>决定 —— 上游给得出列表的就接（阻塞取数，调用方在工作线程），
 * 给不出的如实落到空态，不拼假数据。能力矩阵：</p>
 *
 * <ul>
 *   <li><b>喜欢的音乐</b>：网易（红心歌单）、酷狗（{@code listid=2} 歌单）、波点（fond 虚拟单）、
 *       汽水（收藏歌曲流）、YouTube（{@code LM} 歌单）；其余音源只有「这首喜没喜欢过」的查询，
 *       给不出列表。</li>
 *   <li><b>收藏 · 歌单</b>：网易 / QQ / 波点按 {@code subscribed} 过滤；汽水（收藏列表）、YouTube
 *       （账号歌单）有专用接口；酷狗 / B 站 / Spotify / Apple 的收藏与自建在云端就是一份混合列表，
 *       照实整列展示。</li>
 *   <li><b>收藏 · 专辑 / 歌手</b>：仅网易（{@code /api/album/sublist}、{@code /api/artist/sublist}）。
 *       专辑点开走的 {@code loadAlbumSongs} 只支持酷狗 / QQ / 网易，所以这一栏只接网易 ——
 *       别的音源摆出来也点不开，按「不留点了没反应的入口」不做。</li>
 * </ul>
 */
public final class FavoritePages {

    /** 虚拟单的占位 id：负数段避开真实歌单，与汽水收藏页（-910_000_001L）同一约定。 */
    private static final long QISHUI_LIKED_SHELL_ID = -910_000_002L;
    private static final long YOUTUBE_LIKED_SHELL_ID = -930_000_001L;
    private static final long NETEASE_ALBUM_SHELL_ID = -920_000_000L;

    private FavoritePages() {
    }

    /**
     * 「我喜欢的音乐」页。取不到（音源不支持或未登录）返回 {@code null}，由调用方落到空态。
     * 阻塞调用，放到工作线程。
     */
    public static NCMPanel likedMusicPanel() {
        MusicPlatform platform = NeteaseMusicService.getCurrentPlatform();
        switch (platform) {
            case NETEASE: {
                PlayList liked = NeteaseMusicService.likedNeteasePlaylist();
                return liked == null ? null : new PlaylistPanel(liked, "我喜欢的音乐");
            }
            case KUGOU: {
                PlayList liked = KuGouMusicService.likedKugouPlaylist();
                return liked == null ? null : new PlaylistPanel(liked, "我喜欢的音乐");
            }
            case BODIAN: {
                PlayList liked = BodianMusicService.likedBodianPlaylist();
                return liked == null ? null : new PlaylistPanel(liked, "我喜欢的音乐");
            }
            case QISHUI: {
                List<Music> tracks = QishuiMusicService.collectionTracks(500);
                if (tracks.isEmpty()) return null;
                PlayList shell = new PlayList(QISHUI_LIKED_SHELL_ID, "我喜欢的音乐", "", tracks.size(),
                        0L, null, "汽水音乐收藏", 0L);
                shell.setPlatform(MusicPlatform.QISHUI);
                shell.setPlatformPlaylistId("liked-songs");
                shell.setSearchMode(true);
                shell.setSearchResultList(true);
                shell.setMusics(new CopyOnWriteArrayList<>(tracks));
                shell.setMusicsQueried(true);
                shell.setMusicsLoaded(true);
                return new PlaylistPanel(shell, "我喜欢的音乐");
            }
            case YOUTUBE: {
                // platformPlaylistId = "LM"：YouTube 喜欢的歌就是这张官方「Liked Music」歌单，
                // PlayList 的取曲分发对 YOUTUBE 会调 getPlaylist("LM")，它对 LM 有专用的 browseId。
                PlayList shell = new PlayList(YOUTUBE_LIKED_SHELL_ID, "我喜欢的音乐", "", 0,
                        0L, null, "YouTube Music", 0L);
                shell.setPlatform(MusicPlatform.YOUTUBE);
                shell.setPlatformPlaylistId("LM");
                shell.setSearchMode(true);
                shell.setSearchResultList(true);
                return new PlaylistPanel(shell, "我喜欢的音乐");
            }
            default:
                return null;
        }
    }

    /**
     * 「我的收藏」页。三个 tab 的数据按当前音源取齐后交给 {@link FavoritesPanel}；没有的能力给空
     * 列表，页面里如实显示空态。永远返回一个面板（栏目行本身不该「点不动」）。阻塞调用。
     */
    public static NCMPanel favoritesPanel() {
        MusicPlatform platform = NeteaseMusicService.getCurrentPlatform();
        return new FavoritesPanel(favoritePlaylists(platform), favoriteAlbums(platform), favoriteArtists(platform));
    }

    /** 收藏的歌单：按上表逐平台取。 */
    private static List<PlayList> favoritePlaylists(MusicPlatform platform) {
        try {
            switch (platform) {
                case NETEASE: {
                    List<PlayList> all = CloudMusic.playLists;
                    List<PlayList> subscribed = new ArrayList<>();
                    if (all != null) {
                        for (PlayList playlist : all) {
                            if (playlist != null && playlist.isSubscribed()) subscribed.add(playlist);
                        }
                    }
                    return subscribed;
                }
                case QQ: {
                    List<PlayList> all = NeteaseMusicService.getQQUserPlaylistsSnapshot();
                    List<PlayList> subscribed = new ArrayList<>();
                    if (all != null) {
                        for (PlayList playlist : all) {
                            if (playlist != null && playlist.isSubscribed()) subscribed.add(playlist);
                        }
                    }
                    return subscribed;
                }
                case BODIAN: {
                    List<PlayList> all = BodianMusicService.getUserPlaylists();
                    List<PlayList> subscribed = new ArrayList<>();
                    if (all != null) {
                        for (PlayList playlist : all) {
                            if (playlist != null && playlist.isSubscribed()) subscribed.add(playlist);
                        }
                    }
                    return subscribed;
                }
                case QISHUI:
                    return QishuiMusicService.collectionPlaylists(100);
                case YOUTUBE:
                    return YouTubeMusicService.getAccountPlaylists(100);
                case KUGOU:
                    // 酷狗的「收藏」在云端就是把歌单复制一份进来：收藏与自建本来就是一份混合列表。
                    return snapshot(KuGouMusicService.getUserPlaylistsSnapshot());
                case BILIBILI:
                    // B 站的收藏夹同理：自建与收藏的两类合并在一份列表里。
                    return snapshot(BilibiliFavoriteService.getUserPlaylistsSnapshot());
                case SPOTIFY:
                    return snapshot(com.muoniumplayer.core.ncm.spotify.SpotifyMusicService.getUserPlaylistsSnapshot());
                case APPLE:
                    return snapshot(com.muoniumplayer.core.ncm.apple.AppleMusicService.getUserPlaylistsSnapshot());
                default:
                    return new ArrayList<>();
            }
        } catch (Throwable failure) {
            System.err.println("[Music/Favorites] playlist collection failed: " + failure);
            return new ArrayList<>();
        }
    }

    /** 收藏的专辑：只有网易提供读取接口（专辑点开也只支持网易取曲）。 */
    private static List<ArtistCatalogService.ArtistAlbum> favoriteAlbums(MusicPlatform platform) {
        if (platform != MusicPlatform.NETEASE) return new ArrayList<>();
        try {
            return NeteaseMusicService.subscribedNeteaseAlbums();
        } catch (Throwable failure) {
            System.err.println("[Music/Favorites] album collection failed: " + failure);
            return new ArrayList<>();
        }
    }

    /** 收藏的歌手：只有网易提供读取接口。 */
    private static List<ArtistCatalogService.ArtistRef> favoriteArtists(MusicPlatform platform) {
        if (platform != MusicPlatform.NETEASE) return new ArrayList<>();
        try {
            return NeteaseMusicService.subscribedNeteaseArtists();
        } catch (Throwable failure) {
            System.err.println("[Music/Favorites] artist collection failed: " + failure);
            return new ArrayList<>();
        }
    }

    /** 快照判空防御：null 与内部元素都不要带出去。 */
    private static List<PlayList> snapshot(List<PlayList> all) {
        List<PlayList> result = new ArrayList<>();
        if (all == null) return result;
        for (PlayList playlist : all) {
            if (playlist != null) result.add(playlist);
        }
        return result;
    }
}
