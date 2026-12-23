package com.muoniumplayer.core.settings;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.win32.StdCallLibrary;
import java.io.IOException;
import java.nio.file.Path;

/** Unicode Windows Shell folder browser. Called only on an STA worker, never on the render thread. */
public final class WindowsFolderPicker {
    private WindowsFolderPicker() {}

    public interface Shell extends StdCallLibrary {
        Pointer SHBrowseForFolderW(BrowseInfo info);
        boolean SHGetPathFromIDListW(Pointer item, char[] path);
    }

    @Structure.FieldOrder({"owner", "root", "displayName", "title", "flags", "callback", "parameter", "image"})
    public static class BrowseInfo extends Structure {
        public Pointer owner, root, displayName;
        public WString title;
        public int flags;
        public Pointer callback, parameter;
        public int image;
    }

    static Path choose() throws IOException {
        Ole32 ole = Ole32.INSTANCE;
        if (ole.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED).intValue() < 0)
            throw new IOException("Windows shell apartment unavailable");
        Pointer display = null;
        try {
            display = ole.CoTaskMemAlloc((long) WinDef.MAX_PATH * Native.WCHAR_SIZE);
            if (display == null) throw new IOException("Cannot allocate folder name buffer");
            Shell shell = Native.load("shell32", Shell.class);
            BrowseInfo info = new BrowseInfo();
            info.displayName = display;
            info.title = new WString("选择缓存文件夹，MuoniumPlayer 将在其中创建专用子目录");
            info.flags = 0x01 | 0x10 | 0x40; // filesystem folders, edit box, resizable dialog
            Pointer item = shell.SHBrowseForFolderW(info);
            if (item == null) return null;
            try {
                char[] path = new char[WinDef.MAX_PATH];
                if (!shell.SHGetPathFromIDListW(item, path)) throw new IOException("Not a filesystem directory");
                return Path.of(Native.toString(path));
            } finally { ole.CoTaskMemFree(item); }
        } finally {
            try { if (display != null) ole.CoTaskMemFree(display); }
            finally { ole.CoUninitialize(); }
        }
    }
}
