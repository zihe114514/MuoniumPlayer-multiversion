package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.library.LibraryIndex.Source;
import com.muoniumplayer.core.ncm.music.library.LibraryIndex.Track;
import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class LibraryPicker {
    private LibraryPicker() {}

    public static void relocate(Track track) {
        select("重新定位 · " + track.title(), picker -> {}, paths -> {
            Path path = paths.get(0);
            NCMScreen.getInstance().openConfirmation("确认重新关联？",
                    "将「" + track.title() + "」关联到 " + path.toAbsolutePath() + "。原文件不会被改动。", "关联", () -> {
                        if (!MusicLibrary.instance().relocate(track, path))
                            DownloadDynamicIsland.showModelOperationResult("资料库", "请等当前扫描完成后重试", false);
                    });
            return true;
        });
    }

    public static void attach(String key, boolean cover) {
        select(cover ? "选择本地封面" : "选择本地歌词（重新播放后生效）", picker -> {}, paths -> {
            MusicLibrary.instance().attachments().select(key, cover, paths.get(0));
            return true;
        });
    }

    public static void importPaths(List<Path> paths) {
        if (!MusicLibrary.instance().importPaths(paths)) unavailable();
    }

    private static void unavailable() {
        DownloadDynamicIsland.showModelOperationResult("资料库", "资料库正在忙，请稍后重试", false);
    }

    public static void playlists() {
        select("导入歌单 · 仅加载本地音频", picker -> {
            picker.setMultiSelectionEnabled(true);
            picker.setAcceptAllFileFilterUsed(false);
            picker.setFileFilter(new FileNameExtensionFilter("M3U / M3U8 / PLS", "m3u", "m3u8", "pls"));
        }, paths -> MusicLibrary.instance().importPaths(paths));
    }

    public static void export(String title, Supplier<List<Music>> tracks) {
        select("导出本地曲目 · 已存在的文件不会被覆盖", picker -> {
            picker.setDialogType(JFileChooser.SAVE_DIALOG);
            picker.setAcceptAllFileFilterUsed(false);
            for (String ext : List.of("m3u8", "m3u", "pls"))
                picker.addChoosableFileFilter(new FileNameExtensionFilter(ext.toUpperCase(java.util.Locale.ROOT), ext));
            String clean = title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
            picker.setSelectedFile(new File(clean.isEmpty() ? "资料库歌单" : clean));
        }, paths -> MusicLibrary.instance().export(paths.get(0), tracks));
    }

    /** 仅在客户端实际接受扫描后返回 true，取消、忙碌和已过期的窗口都保留当前表单。 */
    public static CompletableFuture<Boolean> choose(boolean files, boolean recursive) {
        MusicLibrary library = MusicLibrary.instance();
        if (library.busy() || !library.ready()) {
            DownloadDynamicIsland.showModelOperationResult("资料库", library.status(), false);
            return CompletableFuture.completedFuture(false);
        }
        return select(files ? "选择音乐文件" : recursive ? "添加音乐文件夹（包含子目录）" : "仅添加当前目录",
                picker -> {
                    picker.setMultiSelectionEnabled(true);
                    picker.setFileSelectionMode(files ? JFileChooser.FILES_ONLY : JFileChooser.DIRECTORIES_ONLY);
                    picker.setApproveButtonText("添加到资料库");
                }, paths -> files ? library.importPaths(paths)
                        : library.add(paths.stream().map(path -> new Source(path, recursive, false)).toList()));
    }

    private static CompletableFuture<Boolean> select(String title, Consumer<JFileChooser> setup,
                                                      Predicate<List<Path>> submit) {
        NCMScreen screen = NCMScreen.getInstance();
        NCMPanel origin = screen.getCurrentPanel();
        if (screen.libraryPickerOverlay != null || !screen.isContentPanelActive(origin))
            return CompletableFuture.completedFuture(false);
        long generation = screen.getContentHostGeneration();
        var create = screen.playlistCreateSheet;
        var imported = screen.playlistImportOverlay;
        var dialog = new LibraryFileDialog();
        var overlay = new LibraryPickerOverlay(dialog, title);
        overlay.onInit();
        screen.libraryPickerOverlay = overlay;
        return dialog.open(title, setup).handleAsync((paths, failure) -> {
            if (screen.libraryPickerOverlay != overlay || overlay.isDismissing()) return false;
            overlay.requestClose();
            if (generation != screen.getContentHostGeneration() || !screen.isContentPanelActive(origin)
                    || screen.playlistCreateSheet != create || screen.playlistImportOverlay != imported) return false;
            if (failure != null) {
                System.err.println("[MuoniumPlayer/Library] Desktop picker unavailable: " + failure);
                DownloadDynamicIsland.showModelOperationResult("资料库", "系统文件选择器不可用", false);
                return false;
            }
            if (paths.isEmpty()) return false;
            if (submit.test(paths)) return true;
            unavailable();
            return false;
        }, MultiThreadingUtil::runOnMainThread);
    }
}
