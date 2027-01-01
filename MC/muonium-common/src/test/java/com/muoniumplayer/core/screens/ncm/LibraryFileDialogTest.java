package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.EventQueue;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class LibraryFileDialogTest {
    @TempDir Path folder;

    @Test
    void snapshotKeepsMultiselectOrderAndHandlesSingleFileFallback() throws Exception {
        EventQueue.invokeAndWait(() -> {
            var picker = new JFileChooser(folder.toFile());
            assertTrue(LibraryFileDialog.selection(picker).isEmpty());
            Path one = folder.resolve("一.flac");
            Path two = folder.resolve("二.flac");
            picker.setMultiSelectionEnabled(true);
            picker.setSelectedFile(one.toFile());
            assertEquals(List.of(one), LibraryFileDialog.selection(picker));
            picker.setSelectedFiles(new File[]{two.toFile(), one.toFile()});
            assertEquals(List.of(two, one), LibraryFileDialog.selection(picker));
        });
    }

    @Test
    void exportAppendsOnlyTheMissingSuffixAndKeepsExplicitExtensions() throws Exception {
        EventQueue.invokeAndWait(() -> {
            var picker = new JFileChooser(folder.toFile());
            picker.setDialogType(JFileChooser.SAVE_DIALOG);
            picker.setFileFilter(new FileNameExtensionFilter("M3U8", "m3u8"));
            picker.setSelectedFile(folder.resolve("曲目").toFile());
            assertEquals(List.of(folder.resolve("曲目.m3u8")), LibraryFileDialog.selection(picker));
            picker.setSelectedFile(folder.resolve("曲目.PLS").toFile());
            assertEquals(List.of(folder.resolve("曲目.PLS")), LibraryFileDialog.selection(picker));
        });
    }

    @Test
    void immediateCancellationDoesNotCreateAWindowOrDispatchASecondResult() throws Exception {
        var picker = new LibraryFileDialog();
        var created = new AtomicBoolean();
        EventQueue.invokeAndWait(() -> {
            var pending = picker.open("Test", chooser -> created.set(true));
            assertFalse(pending.isDone());
            picker.cancel();
            picker.focus();
            picker.cancel();
            assertEquals(List.of(), pending.getNow(null));
        });
        EventQueue.invokeAndWait(() -> assertFalse(created.get()));
    }

    @Test
    void setupRunsOnDesktopQueueAndReportsFailureWithoutHanging() throws Exception {
        var picker = new LibraryFileDialog();
        var onDesktop = new AtomicBoolean();
        var pending = picker.open("Test", chooser -> {
            onDesktop.set(EventQueue.isDispatchThread());
            throw new IllegalArgumentException("invalid fixture");
        });
        var failure = assertThrows(java.util.concurrent.ExecutionException.class,
                () -> pending.get(8, TimeUnit.SECONDS));
        assertTrue(onDesktop.get());
        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
        picker.cancel();
        assertTrue(pending.isCompletedExceptionally());
    }
}
