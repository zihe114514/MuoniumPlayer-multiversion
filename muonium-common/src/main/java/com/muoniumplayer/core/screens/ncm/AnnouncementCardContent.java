package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.update.Announcement;
import com.muoniumplayer.core.update.AnnouncementChecker;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 公告卡片的摘要和链接筛选。保留主链接优先级，同一地址只出现一次。 */
final class AnnouncementCardContent {
    private AnnouncementCardContent() {}

    static String cardMeta(Announcement data, int section) {
        if (data == null) return "";
        if (!data.badge().isEmpty()) return data.badge();
        if (section == 1) return "赞助项目";
        if (section == 2) return "加入交流";
        String kind = data.kind().toLowerCase(Locale.ROOT);
        String label = "feature".equals(kind) ? "新功能" : "fix".equals(kind) ? "修复"
                : "warning".equals(kind) ? "重要提醒" : "event".equals(kind) ? "活动" : "公告";
        return label + (AnnouncementChecker.isRead(data.id()) ? "" : " · 未读");
    }

    static List<Announcement.Action> actionsFor(Announcement data) {
        List<Announcement.Action> actions = new ArrayList<>();
        if (AnnouncementChecker.isLinkAllowed(data.link())) {
            actions.add(new Announcement.Action(AnnouncementChecker.linkText(data), data.link()));
        }
        for (Announcement.Action action : data.actions()) {
            if (actions.size() >= 3) break;
            if (!AnnouncementChecker.isLinkAllowed(action.url())) continue;
            boolean duplicate = false;
            for (Announcement.Action prior : actions) if (prior.url().equals(action.url())) duplicate = true;
            if (!duplicate) actions.add(action);
        }
        return actions;
    }
}
