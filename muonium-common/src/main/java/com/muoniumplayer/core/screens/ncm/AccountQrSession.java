package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.music.source.QrCode;
import com.muoniumplayer.core.music.source.QrLoginState;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.NeteaseMusicService;

/** 工作线程上的一次扫码。取码时选定渠道，轮询不再读取表单状态。 */
final class AccountQrSession {
    private final MusicPlatform platform;
    private final boolean wechat;
    private final QrCode qr;

    AccountQrSession(MusicPlatform platform, boolean wechat, boolean kuGouConcept) {
        this.platform = platform;
        this.wechat = platform == MusicPlatform.QQ && wechat;
        qr = this.wechat ? NeteaseMusicService.createQqWechatQrCode()
                : NeteaseMusicService.createQrCode(platform, kuGouConcept);
    }

    String content() {
        return qr.getQrContent();
    }

    QrLoginState poll() {
        return wechat ? NeteaseMusicService.checkQqWechatQrCode(qr)
                : NeteaseMusicService.checkQrCodeSession(platform, qr);
    }
}
