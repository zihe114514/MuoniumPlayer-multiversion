package com.muoniumplayer.ui.player;

import com.muoniumplayer.source.spi.QrCode;
import com.muoniumplayer.source.spi.QrLoginState;
import com.muoniumplayer.player.MusicPlatform;
import com.muoniumplayer.player.MusicServices;

/** 工作线程上的一次扫码。取码时选定渠道，轮询不再读取表单状态。 */
final class AccountQrSession {
    private final MusicPlatform platform;
    private final boolean wechat;
    private final QrCode qr;

    AccountQrSession(MusicPlatform platform, boolean wechat, boolean kuGouConcept) {
        this.platform = platform;
        this.wechat = platform == MusicPlatform.QQ && wechat;
        qr = this.wechat ? MusicServices.QQ.createQqWechatQrCode()
                : MusicServices.createQrCode(platform, kuGouConcept);
    }

    String content() {
        return qr.getQrContent();
    }

    QrLoginState poll() {
        return wechat ? MusicServices.QQ.checkQqWechatQrCode(qr)
                : MusicServices.checkQrCodeSession(platform, qr);
    }
}
