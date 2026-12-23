package com.muoniumplayer.core.screens.ncm;

/** 只在 UI 线程使用：后提交的导航、换源或离开页面，会使旧异步结果失效。 */
final class NavigationRequestGate {
    private long revision;
    private String sidebarKey;

    long begin() { return ++revision; }

    /** 侧栏动作可能只打开弹层。只有动作内同步挂载的第一页可以接收这一行的键。 */
    void runSidebarAction(String key, Runnable action) {
        sidebarKey = key;
        try {
            action.run();
        } finally {
            sidebarKey = null;
        }
    }

    String beginMount() {
        String key = sidebarKey;
        invalidate();
        return key;
    }

    void invalidate() {
        ++revision;
        sidebarKey = null;
    }

    boolean isCurrent(long ticket) { return revision == ticket; }
}
