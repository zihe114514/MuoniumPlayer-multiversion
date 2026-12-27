package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.library.LibraryIndex.Source;
import com.muoniumplayer.core.ncm.music.library.PlaylistFiles;
import com.muoniumplayer.core.ncm.music.library.MusicLibrary;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.utils.SwingDialogs;

import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

public final class LibraryPicker {
    private static boolean open;

    private LibraryPicker() {}

    public static void relocate(com.muoniumplayer.core.ncm.music.library.LibraryIndex.Track track) {
        if (open) return;
        open = true;
        try {
            File file = SwingDialogs.withHeadful(() -> {
                JFileChooser picker = new JFileChooser();
                picker.setDialogTitle("重新定位 · " + track.title());
                return picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION ? picker.getSelectedFile() : null;
            }, null);
            if (file == null) return;
            NCMScreen.getInstance().openConfirmation("确认重新关联？",
                    "将「" + track.title() + "」关联到 " + file.getAbsolutePath() + "。原文件不会被改动。", "关联", () -> {
                        if (!MusicLibrary.instance().relocate(track, file.toPath()))
                            DownloadDynamicIsland.showModelOperationResult("资料库", "请等当前扫描完成后重试", false);
                    });
        } finally {
            open = false;
        }
    }

    public static void attach(String key, boolean cover) {
        if (open) return;
        open = true;
        try {
            File file = SwingDialogs.withHeadful(() -> {
                JFileChooser picker = new JFileChooser();
                picker.setDialogTitle(cover ? "选择本地封面" : "选择本地歌词（重新播放后生效）");
                return picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION ? picker.getSelectedFile() : null;
            }, null);
            if (file != null) MusicLibrary.instance().attachments().select(key, cover, file.toPath());
        } finally {
            open = false;
        }
    }

    public static void importPaths(List<Path> paths) {
        if (!MusicLibrary.instance().importPaths(paths)) unavailable();
    }

    private static void unavailable() {
        DownloadDynamicIsland.showModelOperationResult("资料库", "资料库正在忙，请稍后重试", false);
    }

    public static void playlists() {
        if (open) return;
        open = true;
        try {
            File[] files = SwingDialogs.withHeadful(() -> {
                JFileChooser picker = new JFileChooser();
                picker.setMultiSelectionEnabled(true);
                picker.setDialogTitle("导入歌单 · 仅加载本地音频");
                picker.setAcceptAllFileFilterUsed(false);
                picker.setFileFilter(new FileNameExtensionFilter("M3U / M3U8 / PLS", "m3u", "m3u8", "pls"));
                return picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION ? picker.getSelectedFiles() : new File[0];
            }, null);
            if (files == null) DownloadDynamicIsland.showModelOperationResult("资料库", "系统文件选择器不可用", false);
            else if (files.length > 0) importPaths(Arrays.stream(files).map(File::toPath).toList());
        } finally {
            open = false;
        }
    }

    public static void export(String title, Supplier<List<Music>> tracks) {
        if (open) return;
        open = true;
        try {
            Path selected = SwingDialogs.withHeadful(() -> {
                JFileChooser picker = new JFileChooser();
                picker.setDialogTitle("导出本地曲目 · 已存在的文件不会被覆盖");
                picker.setAcceptAllFileFilterUsed(false);
                for (String ext : List.of("m3u8", "m3u", "pls"))
                    picker.addChoosableFileFilter(new FileNameExtensionFilter(ext.toUpperCase(java.util.Locale.ROOT), ext));
                String clean = title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
                picker.setSelectedFile(new File(clean.isEmpty() ? "资料库歌单" : clean));
                if (picker.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null;
                Path path = picker.getSelectedFile().toPath();
                if (PlaylistFiles.format(path) != null) return path;
                String ext = ((FileNameExtensionFilter) picker.getFileFilter()).getExtensions()[0];
                return path.resolveSibling(path.getFileName() + "." + ext);
            }, null);
            if (selected != null && !MusicLibrary.instance().export(selected, tracks)) unavailable();
        } finally {
            open = false;
        }
    }

    public static boolean choose(boolean files, boolean recursive) {
        if (open) return false;
        MusicLibrary library = MusicLibrary.instance();
        if (library.busy() || !library.ready()) {
            DownloadDynamicIsland.showModelOperationResult("资料库", library.status(), false);
            return false;
        }
        open = true;
        try {
            File[] selected = SwingDialogs.withHeadful(() -> {
                JFileChooser picker = new JFileChooser();
                picker.setMultiSelectionEnabled(true);
                picker.setFileSelectionMode(files ? JFileChooser.FILES_ONLY : JFileChooser.DIRECTORIES_ONLY);
                picker.setDialogTitle(files ? "选择音乐文件" : recursive ? "添加音乐文件夹（包含子目录）" : "仅添加当前目录");
                picker.setApproveButtonText("添加到资料库");
                return picker.showOpenDialog(null) == JFileChooser.APPROVE_OPTION ? picker.getSelectedFiles() : new File[0];
            }, null);
            if (selected == null) {
                DownloadDynamicIsland.showModelOperationResult("资料库", "系统文件选择器不可用", false);
                return false;
            }
            if (selected.length == 0) return false;
            if (files) {
                importPaths(Arrays.stream(selected).map(File::toPath).toList());
                return true;
            }
            boolean accepted = library.add(Arrays.stream(selected)
                    .map(file -> new Source(file.toPath(), recursive, files)).toList());
            if (!accepted) DownloadDynamicIsland.showModelOperationResult("资料库", "已有扫描任务，请稍后重试", false);
            return accepted;
        } finally {
            open = false;
        }
    }
}
