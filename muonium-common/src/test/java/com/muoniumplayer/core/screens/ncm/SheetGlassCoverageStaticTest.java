package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.testsupport.ProjectPaths;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 弹窗与页面里那些「自己画的一块底」各归哪一档玻璃。
 *
 * <p>2026-10-03 玩家四张截图指着这几处：一起听那三张卡、私人 FM 的推荐卡、下一首播放抽屉、
 * 音乐来源底下那两行开关。它们全都是<em>手搓的</em> RoundedRectWidget / RoundedButtonWidget，
 * 没有走 {@code NcmSheet.card()} 那套已经接过玻璃的公共件，所以一处都没吃上。</p>
 *
 * <p>分档只问一件事：<b>这一块背后是什么</b>。贴在面板页上的（FM hero 卡、那颗「播放」）背后就是
 * 这一帧采进来的游戏画面 → PLATE；浮在我们自己画的面板之上的那一张（待播抽屉）背后是面板加遮罩，
 * 两样都不在采集里 → SHEET（贴压暗过的背景，不折边）；已经落在别人那块玻璃<em>里面</em>的卡、行、
 * 按钮、输入框 → RIM，再各贴一遍真背景就是一排挖在玻璃上的洞。</p>
 *
 * <p>三条反向断言（白底二维码板、全屏遮罩、白色勾选徽标）钉的是「不许上玻璃」：二维码板要能被扫，
 * 遮罩必须实，徽标是盘面上唯一的高对比标记。</p>
 */
class SheetGlassCoverageStaticTest {

    private static String source(String... parts) throws Exception {
        StringBuilder relative = new StringBuilder();
        for (String part : parts) {
            if (relative.length() > 0) {
                relative.append('/');
            }
            relative.append(part);
        }
        Path path = ProjectPaths.sourceFile(relative.toString());
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static final String PARTY = "com/muoniumplayer/core/screens/ncm";
    private static final String PANELS = "com/muoniumplayer/core/screens/ncm/panels";

    /** 取锚点起、到下一个 {@code });} 那一段（一次控件登记 + 它的绘制回调）。 */
    private static String blockOf(String src, String anchor) {
        int at = src.indexOf(anchor);
        assertTrue(at >= 0, "找不到锚点：" + anchor);
        int end = src.indexOf("});", at);
        assertTrue(end > at, anchor + " 之后找不到回调结尾");
        return src.substring(at, end);
    }

    @Test
    @DisplayName("一起听：房间卡与首页房间按钮走 RIM，主操作和返回房间保持实心")
    void listenTogetherCardsStayOnRim() throws Exception {
        String src = source(PARTY, "together/ListenTogetherOverlay.java");
        String card = blockOf(source(PARTY, "together/ListenRoomView.java"), "RoundedRectWidget card = new RoundedRectWidget();");
        assertTrue(card.contains("setGlassRim(GlassLook.Surface.PLAYER)"));
        assertTrue(card.contains("card.setFillAlpha(GlassLook.washAlpha("));
        assertFalse(card.contains("setGlassPlate"));
        String home = src.substring(src.indexOf("private void homeButton("), src.indexOf("private Panel section("));
        assertTrue(home.contains("new SheetButton("));
        assertTrue(home.contains("button.tone(primary ? SheetButton.Tone.PRIMARY : SheetButton.Tone.NORMAL)"));
        String button = source(PARTY, "controls/SheetButton.java");
        assertTrue(button.contains("setGlassRim(GlassLook.Surface.PLAYER)"));
        assertFalse(button.contains("setGlassPlate"));
        assertTrue(button.contains("boolean solid = tone == Tone.PRIMARY"));
        assertTrue(button.contains("setFillAlpha(solid ? 1f : GlassLook.washAlpha("));
        String actions = homeActions(src);
        assertTrue(homeButton(actions, "创建好友房间").startsWith("homeButton(controls,63,0,2,true,"));
        assertTrue(homeButton(actions, "返回房间").contains(",true,()->\"返回房间\",this::openCurrent"));
        assertTrue(homeButton(actions, "输入邀请码").startsWith("homeButton(controls,63,1,2,false,"));
    }

    @Test
    @DisplayName("一起听：首页支持登录引导，创建与加入分别检查权限")
    void listenTogetherHomeChecksAccessBeforeOpeningRooms() throws Exception {
        String src = source(PARTY, "together/ListenTogetherOverlay.java");
        assertTrue(src.contains("MpPartyClient.inRoom() || MpDirect.isActive() || MpDirect.isPendingJoin()"));
        String actions = homeActions(src);
        assertTrue(actions.contains("booleanrelayAvailable=(RelayAccess.available()||RelayAccess.hasUi());"),
                "IRC 提供中继地址或登录引导时才显示好友房间入口");
        assertTrue(actions.contains("StringhostIssue=RelayAccess.roomIssue(true);"));
        String create = homeButton(actions, "创建好友房间");
        assertTrue(create.contains("hostIssue.equals(\"login\")?\"登录后建房\":\"创建好友房间\""));
        int existing = create.indexOf("if(MpRelay.engaged()||otherRoom()){openCurrent();return;}");
        int check = create.indexOf("if(checkAccess(true))return;");
        int open = create.indexOf("openRelayRoom();");
        assertTrue(existing >= 0 && check > existing && open > check && create.indexOf("createFriendRoom();") > open,
                "已有会话应先返回当前房间，建房前必须经过房主权限检查");
        assertTrue(homeButton(actions, "输入邀请码").contains("if(!checkAccess(false))openRelayRoom();"),
                "输入邀请码前应当检查加入权限");
    }

    private static String homeActions(String src) {
        int start = src.indexOf("private void buildHome(");
        int end = src.indexOf("private void centered(", start);
        assertTrue(start >= 0 && end > start, "找不到一起听首页布局");
        return src.substring(start, end).replaceAll("\\s+", "");
    }

    /** 只检查对应按钮，避免其他入口的同名权限检查造成误判。 */
    private static String homeButton(String actions, String label) {
        int at = actions.indexOf("\"" + label + "\"");
        int start = actions.lastIndexOf("homeButton(", at);
        int end = actions.indexOf(",PartyIcons.", at);
        assertTrue(start >= 0 && end > at, "找不到首页按钮 " + label);
        return actions.substring(start, end);
    }

    @Test
    @DisplayName("一起听：白底二维码板与全屏遮罩不许上玻璃")
    void qrPlateAndMaskStayOpaque() throws Exception {
        String src = source(PARTY, "together/ListenRoomView.java");
        String plate = blockOf(src, "RoundedRectWidget plate = new RoundedRectWidget();");
        assertFalse(plate.contains("setGlass"), "二维码底板是白底，压薄或贴背景都会让手机扫不出来");
        String mask = blockOf(source(PARTY, "NcmSheet.java"), "final RectWidget mask = new RectWidget();");
        assertFalse(mask.contains("setGlass"), "遮罩必须实：它负责把底下那一页压暗");
    }

    @Test
    @DisplayName("账号解析开关使用设置页的 ToggleControl，表单内部保留玻璃边缘")
    void accountResolutionUsesSettingsControls() throws Exception {
        String model = source("com/muoniumplayer/core/screens/hud", "PresetsHudSection.java");
        assertTrue(model.contains("toggle(\"灰色歌曲解灰\"") && model.contains("toggle(\"跨平台自动换源\""));
        String settings = source(PARTY, "SPlayerSettingsSheet.java");
        assertTrue(settings.contains("case TOGGLE -> new ToggleControl(entry)"));
        assertTrue(settings.contains("new PlatformControl(entry)"));
        String forms = source(PARTY, "MusicSourceOverlay.java");
        assertTrue(forms.contains("surface.setGlassRim(GlassLook.Surface.PLAYER);"));
        assertTrue(forms.contains("surface.setFillAlpha(GlassLook.washAlpha(GlassLook.Surface.PLAYER, 1.0f));"));
        assertFalse(forms.contains("setGlassPlate("));
    }

    @Test
    @DisplayName("下一首播放：抽屉是浮在面板上的那一张（SHEET），里面的行只上边光")
    void queueDrawerIsASheet() throws Exception {
        String src = source(PANELS, "PlayQueuePanel.java");
        String surface = source(PANELS, "QueuePopover.java");
        assertTrue(surface.contains("this.surface.setGlassSheet(GlassLook.Surface.PLAYER);"),
                "抽屉没接玻璃：它还是盖在列表上的一块实心板");
        assertFalse(surface.contains("this.surface.setGlassPlate"),
                "抽屉背后是我们自己画的面板，不在采集里 —— 贴真背景会变成透着晴天的窗");
        String row = blockOf(src, "private QueueRow(Music music) {");
        assertTrue(row.contains("this.setGlassRim(GlassLook.Surface.PLAYER)"),
                "行在抽屉那块玻璃里面，只该上自己那道边缘光");
        assertFalse(row.contains("setGlassPlate"), "行不许在抽屉里再贴一遍真背景");
        assertTrue(src.contains("this.setFillAlpha(dragging ? 1.0f :"),
                "拖起来那一行是强调色，压薄就看不出正在拖的是哪一行");
    }

    @Test
    @DisplayName("私人 FM：hero 卡与那颗「播放」贴在面板上 = 一整块小玻璃")
    void fmHeroIsAPlate() throws Exception {
        String src = source(PANELS, "PersonalFmPanel.java");
        String hero = blockOf(src, "RoundedRectWidget card = new RoundedRectWidget();");
        assertTrue(hero.contains("card.setGlassPlate(GlassLook.Surface.PLAYER)"),
                "hero 卡没贴真背景：它是红框里那块唯一的实心深色板，而底下的曲目行已经是玻璃");
        assertTrue(hero.contains("setFillAlpha(GlassLook.washAlpha"), "hero 卡底色没压薄");
        assertTrue(src.contains("play.setGlassPlate(GlassLook.Surface.PLAYER);"),
                "「播放」和页脚那颗是同一种东西，不该一个是一个不是");
        String skip = blockOf(src, "RoundedButtonWidget skip = new RoundedButtonWidget(");
        assertTrue(skip.contains("skip.setGlassRim(GlassLook.Surface.PLAYER)"),
                "「换一首」是强调色，只上边缘光");
        assertFalse(skip.contains("washAlpha"), "「换一首」被压薄就没有主操作的分量了");
    }

}
