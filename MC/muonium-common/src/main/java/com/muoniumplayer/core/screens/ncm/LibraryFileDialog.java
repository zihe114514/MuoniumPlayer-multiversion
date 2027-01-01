package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.ncm.music.library.PlaylistFiles;
import com.muoniumplayer.core.utils.SwingDialogs;

import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.AWTError;
import java.awt.EventQueue;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** 桌面窗口只归 AWT 事件线程所有。播放器接收路径快照，取消与确认只结算一次。 */
final class LibraryFileDialog {
    private final CompletableFuture<List<Path>> result = new CompletableFuture<>();
    private JFrame window;

    CompletableFuture<List<Path>> open(String title, Consumer<JFileChooser> setup) {
        // 临时属性只覆盖 AWT 事件队列的初始化，不横跨用户挑选文件的时间。
        boolean queued = SwingDialogs.withHeadful(() -> {
            EventQueue.invokeLater(() -> create(title, setup));
            return true;
        }, false);
        if (!queued) result.completeExceptionally(new IllegalStateException("无法启动桌面选择器"));
        return result;
    }

    private void create(String title, Consumer<JFileChooser> setup) {
        if (result.isDone()) return;
        try {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle(title);
            setup.accept(chooser);
            if (result.isDone()) return;
            // 独立顶层窗口可以从任务栏找回。不要在渲染线程上调用 showOpenDialog 等待用户。
            window = new JFrame(title);
            window.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            window.setContentPane(chooser);
            window.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) {
                    result.complete(List.of());
                    window = null;
                }
            });
            chooser.addActionListener(event -> {
                try {
                    result.complete(JFileChooser.APPROVE_SELECTION.equals(event.getActionCommand())
                            ? selection(chooser) : List.of());
                } catch (RuntimeException failure) {
                    result.completeExceptionally(failure);
                } finally {
                    dispose();
                }
            });
            window.pack();
            window.setMinimumSize(window.getSize());
            window.setSize(Math.max(620, window.getWidth()), Math.max(400, window.getHeight()));
            window.setLocationRelativeTo(null);
            if (result.isDone()) dispose();
            else window.setVisible(true);
        } catch (RuntimeException | AWTError | LinkageError failure) {
            dispose();
            result.completeExceptionally(failure);
        }
    }

    static List<Path> selection(JFileChooser chooser) {
        if (chooser.isMultiSelectionEnabled() && chooser.getSelectedFiles().length > 0)
            return Arrays.stream(chooser.getSelectedFiles()).map(File::toPath).toList();
        File file = chooser.getSelectedFile();
        if (file == null) return List.of();
        Path path = file.toPath();
        if (chooser.getDialogType() == JFileChooser.SAVE_DIALOG && PlaylistFiles.format(path) == null
                && chooser.getFileFilter() instanceof FileNameExtensionFilter filter)
            path = path.resolveSibling(path.getFileName() + "." + filter.getExtensions()[0]);
        return List.of(path);
    }

    void focus() {
        if (result.isDone()) return;
        EventQueue.invokeLater(() -> {
            if (window == null || result.isDone()) return;
            window.setExtendedState(window.getExtendedState() & ~JFrame.ICONIFIED);
            window.toFront();
            window.requestFocus();
        });
    }

    void cancel() {
        if (result.complete(List.of())) EventQueue.invokeLater(this::dispose);
    }

    private void dispose() {
        if (window != null) window.dispose();
        window = null;
    }
}
