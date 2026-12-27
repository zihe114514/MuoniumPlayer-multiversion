package com.muoniumplayer.party.ui;

import com.muoniumplayer.party.MpInvite;
import com.muoniumplayer.party.MpMember;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.party.MpRoom;
import com.muoniumplayer.party.MpTrack;

/** 即时投影展示数据。槽位复用时不缓存房间、成员或权限。 */
final class PartyPresentation {
    private PartyPresentation() {}

    static String headerSubtitle() {
        MpRoom room = MpPartyClient.room();
        if (room != null) {
            String kind = com.muoniumplayer.party.relay.MpRelay.engaged() ? "跨服" :
                    com.muoniumplayer.party.direct.MpDirect.isActive() ? "直连" : room.kindLabel();
            return kind + "   ·   " + room.members.size() + " 人在房间   ·   " + room.listeners + " 人在听";
        }
        if (!MpPartyClient.serverPresent() && !com.muoniumplayer.party.direct.MpDirect.isActive()) {
            return "同一服务器内同步播放，支持跨音源点歌";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("在线 ").append(Math.max(0, MpPartyClient.onlineCount())).append(" 人");
        if (!MpPartyClient.v2()) {
            // proto==0 = 从没处理过任何 S_HELLO，与「对端回了 hello 但协议是 v1」是两回事：
            // 前者多半不是服务端没装，而是帧没回来 —— 直连托管占用了本世界的引擎（主机侧），
            // 或者服务端 mod 启动异常 / 版本过旧。文案要让用户能对着这两种情况自查，
            // 而不是把「明明装了 mod」误读成「旧版本」。
            if (MpPartyClient.serverProtocol() <= 0) {
                sb.append(" · 服务端没有应答握手：若这是自己的世界且开着直连房间，"
                        + "局域网一起听正被直连托管占用（关闭直连后自动恢复）；"
                        + "否则请检查服务端 mod 是否正常启动或版本过旧");
            } else {
                sb.append(" · 服务端是旧版协议 v").append(MpPartyClient.serverProtocol())
                        .append("，在线态与公开房间不可用");
            }
            return sb.toString();
        }
        sb.append("   ·   公开房间 ").append(MpPartyClient.publicRooms().size()).append(" 个");
        if (MpPartyClient.channelEnabled()) {
            sb.append("  ·  频道「").append(MpPartyClient.channelName()).append("」");
        }
        return sb.toString();
    }

    static String lobbyHint(boolean banned, boolean v2, boolean channel) {
        if (banned) return "封禁到期后才能建房或加入，具体原因见上方横幅。";
        if (!v2) return "旧版服务端仅支持创建和加入房间";
        if (channel) {
            return "创建独立房间，或进入全服频道投票切歌";
        }
        return "使用本服邀请码加入，或在「发现」浏览公开房间";
    }

    static String invitation(String code, String from, String room) {
        if (code == null || code.isEmpty()) return "还没有收到邀请。别人邀请你时会出现在「收件箱」，不刷聊天框。";
        return "来自 " + from + " 的邀请  ·  房间「"
                + room + "」·  邀请码 " + code;
    }

    static String roomCode(MpRoom room) {
        return room == null || room.channel ? "" : room.code;
    }

    static String members(MpRoom room) {
        return room == null ? "" : room.members.size() + " 人";
    }

    static String listeners(MpRoom room) {
        return room == null ? "" : room.listeners + " 在听";
    }

    static String vip(MpRoom room) {
        if (room == null) return "";
        int count = room.vipCount();
        return count <= 0 ? "" : count + " 会员";
    }

    static String queueTitle(MpTrack track, int index) {
        return track == null ? "" : (index + 1) + ".  " + track.name;
    }

    static String queueSubtitle(MpTrack track) {
        if (track == null) return "";
        StringBuilder sb = new StringBuilder();
        // 「交接点已算好」放在最前：它是这一行唯一一条关于「房间现在处于什么状态」的信息，
        // 后面两句都是静态元数据。没有它，分析这件事在整个界面上完全不可见。
        if (track.planReady) sb.append("无缝已就绪");
        if (has(track.artist)) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(track.artist);
        }
        if (track.fromPlaylist()) {
            // 灌进来的那批<b>不写「点歌 某人」</b>：一行行全是「点歌 张三」时，别人看不出
            // 后面几十首是自动排的，更不知道自己刚点的那首其实插在那批歌前面 —— 看起来就像
            // 排序坏了。这里换成歌单名，优先级这件事才在界面上看得见。
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append("歌单 ").append(track.playlist);
        } else if (has(track.requesterName)) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append("点歌 ").append(track.requesterName);
        }
        return sb.toString();
    }

    static boolean isSelf(MpMember member, MpMember me) {
        return me != null && member != null && me.uuid != null && me.uuid.equals(member.uuid);
    }

    static String memberName(MpMember member, MpMember me) {
        return member == null ? "" : member.name + (isSelf(member, me) ? "（你）" : "");
    }

    static String inviteHint(MpInvite invite) {
        if (invite == null) return "";
        return has(invite.code) ? "邀请码 " + invite.code : "点「接受」直接进房";
    }

    static boolean has(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
