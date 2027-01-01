package com.muoniumplayer.party.ui;

/** 成员行右侧三个操作共享同一收缩比例，窗口变化后由当前行宽重新计算。 */
record MemberTools(double left, double firstWidth, double lastWidth) {
    static MemberTools at(double width) {
        double squeeze = Math.max(0, Math.min(126, 518 - width));
        return new MemberTools(width - (222 - squeeze),
                62 - squeeze * 35 / 126, 76 - squeeze * 56 / 126);
    }

    double secondLeft() { return left + firstWidth + 6; }
    double lastLeft() { return secondLeft() + firstWidth + 6; }
}
