package com.muoniumplayer.core.rendering.ui;

/** 提示跟随锚点，在播放器或屏幕的可见边界内择侧放置。 */
record TooltipPlacement(double x, double y) {
    static TooltipPlacement place(double centerX, double anchorTop, double anchorBottom,
                                  double width, double height,
                                  double left, double top, double right, double bottom) {
        double above = anchorTop - 4 - height;
        double below = anchorBottom + 4;
        boolean flip = above < top && (below + height <= bottom
                || bottom - anchorBottom > anchorTop - top);
        return new TooltipPlacement(Math.max(left, Math.min(centerX - width * .5, right - width)),
                Math.max(top, Math.min(flip ? below : above, bottom - height)));
    }
}
