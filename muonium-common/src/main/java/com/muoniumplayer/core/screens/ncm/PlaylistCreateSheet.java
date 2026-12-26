package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.ncm.bodian.BodianMusicService;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.ncm.music.dto.PlayList;
import com.muoniumplayer.core.ncm.music.library.LocalMusicLibrary;
import com.muoniumplayer.core.ncm.music.library.LocalPlaylistStore;
import com.muoniumplayer.core.ncm.netease.NeteaseLibrary;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.ncm.panels.PlaylistPanel;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.party.ui.PartyIcons;

/**
 * 新建一张本地歌单：只要一个名字。
 *
 * <p>它同时是侧栏「＋」的落点，所以底部留了一颗「从链接导入」 —— 建单和导入是同一件事的两个入口
 * （「我要往这张单子里放歌」），把它们分成两处会让人找不到导入去哪了。点它先把自己回收，
 * 免得两层浮层叠在一起。</p>
 *
 * <p>换上一个 {@code renaming} 之后这一页变成「重命名」：字段、按钮排版都一样，只有落盘的动作不同
 * （{@link LocalPlaylistStore#rename} 换对象，因为 {@code PlayList.name} 是 final）。为这件事再开一份
 * 近乎抄一遍的表单元页不值当。</p>
 *
 * <p>建出来的是一张<b>空</b>单。空单在侧栏和详情页都要能正常活着：它没有封面、没有曲目，
 * 但表头、播放按钮、右键移除这些都得照常画出来而不是崩成空白页。</p>
 */
public final class PlaylistCreateSheet extends NcmSheet {

    private static final double INSET = PlaylistFormLayout.INSET;
    private static final double FIELD_H = 64.0;
    /** 歌单名上限。40 个汉字足够表达任何一张单子，再长侧栏那一行也放不下。 */
    private static final int NAME_LIMIT = 40;
    /** 网易云歌单简介的上限。 */
    private static final int DESCRIPTION_LIMIT = 1000;

    private static final String IDLE_TEXT = "只存在本机 · 不上传到任何平台";
    private static final String IDLE_TEXT_RENAME = "只改名字 · 曲目与所属音源都不动";
    private static final String IDLE_TEXT_DESCRIBE = "只改简介 · 名字、曲目与所属音源都不动";

    private final NcmExpressiveLayout layout = new NcmExpressiveLayout();
    private TextFieldWidget input;
    /** 非空即「重命名这一张」模式；为 null 时是新建。 */
    private final PlayList renaming;
    private final com.muoniumplayer.core.ncm.music.MusicSourceIdentity account;
    /** 为真即「编辑这一张的简介」模式（{@link #renaming} 同时非空）；只对网易云自建歌单开放。 */
    private final boolean describing;
    private String statusText = IDLE_TEXT;
    private boolean failed;
    /** 网易云改名请求在途：防连点发出两次写请求。 */
    private boolean neteaseRenameInFlight;
    /** 「导入本地文件夹」的选择器在打开中；同一张建单页同一时刻只许一枚系统对话框。 */
    private boolean folderImportInFlight;

    private boolean isQQCloudMode() {
        return MusicServices.getCurrentPlatform() == MusicPlatform.QQ
                && MusicServices.isLoggedIn(MusicPlatform.QQ);
    }

    private boolean isBodianCloudMode() {
        return MusicServices.getCurrentPlatform() == MusicPlatform.BODIAN
                && MusicServices.isLoggedIn(MusicPlatform.BODIAN);
    }

    private boolean isCloudPlaylistMode() {
        return isQQCloudMode() || isBodianCloudMode();
    }

    public PlaylistCreateSheet() {
        this(null);
    }

    public PlaylistCreateSheet(PlayList renaming) {
        this(renaming, false);
    }

    /** 同一张表单的「编辑简介」模式：一个输入框、保存 / 取消，提交走网易云的简介接口。 */
    public static PlaylistCreateSheet describing(PlayList playlist) {
        return new PlaylistCreateSheet(playlist, true);
    }

    private PlaylistCreateSheet(PlayList renaming, boolean describing) {
        this.renaming = renaming;
        this.account = com.muoniumplayer.core.ncm.music.MusicSourceIdentity.capture(
                renaming == null ? MusicServices.getCurrentPlatform() : renaming.getPlatform());
        this.describing = describing;
        if (renaming != null) this.statusText = describing ? IDLE_TEXT_DESCRIBE : IDLE_TEXT_RENAME;
    }

    @Override
    public void renderWidget(double mouseX, double mouseY, int dWheel) {
        layout.render(this, mouseX, mouseY, dWheel, (x, y, wheel) -> {
            super.renderWidget(x, y, 0);
            if (wheel != 0 && !isDismissing()) super.onDWheelReceived(x, y, wheel);
        });
    }

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int button) {
        layout.dispatch(this, mouseX, mouseY, button, (x, y, input) -> super.onMouseClickReceived(x, y, input));
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        layout.dispatch(this, mouseX, mouseY, dWheel, (x, y, input) -> super.onDWheelReceived(x, y, input));
    }

    @Override
    public void onInit() {
        beginPage();

        final Panel dialog = NcmExpressive.shell(this, 660, () -> renaming == null ? 686 : 472,
                () -> presentation, this::dismiss);
        NcmExpressive.header(dialog, renaming == null ? PartyIcons.ALBUM : PartyIcons.TEXT_FORMAT,
                () -> describing ? "网易云歌单" : isQQCloudMode() ? "QQ 音乐歌单" : isBodianCloudMode() ? "波点音乐歌单" : "Mu 本地歌单",
                () -> renaming == null
                        ? (isQQCloudMode() ? "新建 QQ 音乐歌单" : isBodianCloudMode() ? "新建波点音乐歌单" : "新建本地歌单")
                        : describing ? "编辑歌单简介"
                        : (isQQCloudMode() ? "重命名 QQ 音乐歌单" : isBodianCloudMode() ? "重命名波点音乐歌单"
                        : renaming.getPlatform() == MusicPlatform.NETEASE ? "重命名网易云歌单" : "重命名本地歌单"),
                this::dismiss);
        final Panel content = body(dialog, () -> NcmExpressive.headerHeight(dialog) + 14,
                () -> PlaylistFormLayout.footerHeight(dialog));
        final ScrollPanel list = feed(content);
        nameForm = strip(list, () -> (renaming == null ? 438 : 224) + errorDetailsHeight());
        buildNameForm(nameForm);
        if (renaming == null && !isCloudPlaylistMode()) buildImportEntries(nameForm);

        final Panel footer = new Panel();
        dialog.addChild(footer);
        footer.setBeforeRenderCallback(() -> {
            footer.setBounds(dialog.getWidth(), PlaylistFormLayout.footerHeight(dialog));
            footer.setPosition(0, Math.max(0, dialog.getHeight() - footer.getHeight()));
        });
        NcmExpressive.action(footer, "", () -> "取消", NcmExpressive.ActionStyle.TONAL,
                () -> INSET, () -> 20,
                () -> PlaylistFormLayout.cancelWidth(footer),
                () -> NcmExpressive.BUTTON_HEIGHT, this::dismiss);
        NcmExpressive.action(footer, PartyIcons.CHECK, () -> renaming == null ? "新建" : "保存",
                NcmExpressive.ActionStyle.PRIMARY,
                () -> footer.getWidth() - INSET - PlaylistFormLayout.confirmWidth(footer),
                () -> footer.getWidth() < 360 ? 82 : 20,
                () -> PlaylistFormLayout.confirmWidth(footer), () -> NcmExpressive.BUTTON_HEIGHT, this::submit);
    }

    private void buildNameForm(Panel host) {
        NcmExpressive.label(host, () -> renaming == null ? "给歌单起个名字" : describing ? "歌单简介" : "输入新的歌单名",
                NcmExpressive.labelFont(), () -> INSET, () -> 24,
                () -> host.getWidth() - INSET * 2, () -> NcmExpressivePalette.live().text());
        final RoundedRectWidget field = NcmExpressive.surface(host, INSET, 54,
                () -> host.getWidth() - INSET * 2, () -> FIELD_H, 17,
                () -> NcmExpressivePalette.live().input());
        stroke(field, 17, () -> NcmExpressivePalette.live().outline(), () -> .7);
        stroke(field, 17, () -> failed ? NcmExpressivePalette.live().error()
                        : NcmExpressivePalette.live().primary(),
                () -> failed || input.isFocused() ? 1 : 0);
        NcmExpressive.icon(field, renaming == null ? PartyIcons.ALBUM : PartyIcons.TEXT_FORMAT,
                ICON_L, () -> 27, () -> FIELD_H * .5,
                () -> failed ? NcmExpressivePalette.live().error() : NcmExpressivePalette.live().muted());

        // 同一张表单保留建单与改名的输入、回车和原生剪贴板路径。
        final CFontRenderer font = NcmExpressive.bodyFont();
        input = new TextFieldWidget(font) {
            @Override
            public boolean onKeyTyped(char character, int keyCode) {
                if (keyCode == Keyboard.KEY_TAB) {
                    setFocused(true);
                    return true;
                }
                if (isFocused() && (keyCode == Keyboard.KEY_RETURN
                        || keyCode == Keyboard.KEY_NUMPADENTER)) {
                    submit();
                    return true;
                }
                return super.onKeyTyped(character, keyCode);
            }
        };
        field.addChild(input);
        // 简介是一段话，不能用歌单名的 40 字上限去截；网易云自己的上限是 1000 字。
        input.getTextField().setMaxStringLength(describing ? DESCRIPTION_LIMIT : NAME_LIMIT);
        input.setEnabled(true).setFocused(true);
        // 编辑简介时把现有简介填进去接着改；空简介保持空白，只显示占位说明。
        if (describing && renaming.getDescription() != null && !renaming.getDescription().isEmpty()) {
            input.setText(renaming.getDescription());
            input.getTextField().setCursorPositionEnd();
        }
        // 保留空输入的新名字语义；旧名字只在占位说明中显示，不触碰既有歌单对象。
        input.setPlaceholder(describing ? "写几句介绍这张歌单的话"
                : renaming == null ? "比如「跑步」「睡前」「待听」"
                : "当前「" + (renaming.getName() == null ? "" : renaming.getName()) + "」· 输入新名字");
        input.drawUnderline(false);
        input.setBeforeRenderCallback(() -> {
            input.setBounds(Math.max(1, field.getWidth() - 70), FIELD_H - 16);
            input.setPosition(52, 8);
            NcmExpressivePalette palette = NcmExpressivePalette.live();
            input.setColor(palette.text());
            input.setDisabledTextColor(palette.muted());
        });
        NcmExpressive.label(host,
                () -> renaming == null ? "建好后，可从任意音源把喜欢的歌加进来。"
                        : describing ? "留空即清除简介。" : "这里只换名字，不会移除或重新下载曲目。",
                NcmExpressive.bodyFont(), () -> INSET, () -> 146,
                () -> host.getWidth() - INSET * 2, () -> NcmExpressivePalette.live().muted());
        NcmExpressive.status(host, () -> failed ? PartyIcons.CLOSE : PartyIcons.INFO, () -> statusText,
                () -> INSET, () -> 176, () -> host.getWidth() - INSET * 2,
                () -> failed ? NcmExpressivePalette.live().error() : NcmExpressivePalette.live().primary());
        buildErrorDetails(host);
    }

    private void buildErrorDetails(Panel host) {
        final Panel details = new Panel();
        host.addChild(details);
        final long[] renderedRevision = {-1};
        details.setClickable(false).setBeforeRenderCallback(() -> {
            details.setBounds(host.getWidth(), errorDetailsHeight());
            details.setPosition(0, 224);
            if (renderedRevision[0] == formLayout.revision()) return;
            renderedRevision[0] = formLayout.revision();
            details.getChildren().clear();
            CFontRenderer caption = NcmExpressive.captionFont();
            double centerY = PlaylistFormLayout.errorLineHeight() * .5;
            for (String line : formLayout.lines()) {
                final String text = line;
                final double y = centerY;
                NcmExpressive.label(details, () -> text, caption, () -> INSET, () -> y,
                        () -> host.getWidth() - INSET * 2, () -> NcmExpressivePalette.live().error());
                centerY += PlaylistFormLayout.errorLineHeight();
            }
        });
    }

    private void buildImportEntries(Panel host) {
        final Panel entries = new Panel();
        host.addChild(entries);
        entries.setBeforeRenderCallback(() -> {
            entries.setBounds(host.getWidth(), 214);
            entries.setPosition(0, 224 + errorDetailsHeight());
        });
        NcmExpressive.label(entries, () -> "已有收藏？也可以直接导入", NcmExpressive.labelFont(),
                () -> INSET, () -> 22, () -> entries.getWidth() - INSET * 2,
                () -> NcmExpressivePalette.live().text());
        buildImportEntry(entries, 50, PartyIcons.LINK, "从链接导入", "保存歌单引用，不下载全部歌曲", this::openImport);
        buildImportEntry(entries, 136, PartyIcons.FOLDER_OPEN, "导入本地文件夹", "系统选择器 · 只扫描这一层，不递归", this::openLocalFolderImport);
    }

    private void buildImportEntry(Panel host, double top, String glyph, String title,
                                  String detail, Runnable onClick) {
        final RoundedRectWidget entry = NcmExpressive.hitSurface(host, () -> INSET, () -> top,
                () -> host.getWidth() - INSET * 2, () -> 76, NcmExpressive.CARD_RADIUS,
                () -> NcmExpressivePalette.live().container(), onClick);
        NcmExpressive.icon(entry, glyph, ICON_XL, () -> 32, () -> 38,
                () -> NcmExpressivePalette.live().primary());
        NcmExpressive.label(entry, () -> title, NcmExpressive.labelFont(), () -> 62, () -> 25,
                () -> entry.getWidth() - 90, () -> NcmExpressivePalette.live().text());
        NcmExpressive.label(entry, () -> detail, NcmExpressive.captionFont(), () -> 62, () -> 52,
                () -> entry.getWidth() - 90, () -> NcmExpressivePalette.live().muted());
        NcmExpressive.icon(entry, PartyIcons.CHEVRON_RIGHT, ICON_M,
                () -> entry.getWidth() - 20, () -> 38, () -> NcmExpressivePalette.live().muted());
    }

    private Panel nameForm;
    private final PlaylistFormLayout formLayout = new PlaylistFormLayout();

    private double errorDetailsHeight() {
        return formLayout.errorDetailsHeight(failed && statusText != null ? statusText : "", nameForm.getWidth());
    }

    @Override
    public boolean onKeyTyped(char character, int keyCode) {
        if (keyCode == Keyboard.KEY_TAB && !closing) {
            input.setFocused(true);
            return true;
        }
        return super.onKeyTyped(character, keyCode);
    }

    public void handleEscape() {
        dismiss();
    }

    private void dismiss() {
        dispose();
    }

    private void openImport() {
        // 先把自己收掉：两层浮层叠着的话，导入面板关掉后会露出这张空白的建单页。
        dispose();
        NCMScreen.getInstance().openPlaylistImport();
    }

    /**
     * 「导入本地文件夹」：系统目录选择器挑一个磁盘目录，扫描其中的音频文件灌成一张新歌单。
     *
     * <p>目录选择器在主线程打开。选定后由曲库后台扫描并建单，页面只负责显示结果。
     * 用户已经切走时，已导入的歌单仍保留在侧栏。</p>
     *
     * <p>防重入：选择器开着时按钮还能被点到（系统对话框吞不到我们的鼠标事件），加一扇闸。</p>
     */
    private void openLocalFolderImport() {
        openLocalFolderImport(this::dispose);
    }

    /** 链接/文件夹导入页复用同一条选择与扫描路径；有效选择后才关闭调用方浮层。 */
    void openLocalFolderImport(Runnable onAccepted) {
        if (folderImportInFlight) return;
        folderImportInFlight = true;
        try {
            var directories = LocalMusicLibrary.directories();
            String initial = directories.isEmpty() ? new java.io.File("").getAbsolutePath() : directories.get(0);
            javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(initial);
            chooser.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
            chooser.setDialogTitle("选择音乐文件夹");
            chooser.setApproveButtonText("导入这个文件夹");
            // 点击回调本身就跑在主线程上（addScheduledTask 有同线程 fast path，直接执行不排队）。
            // 必须经 withHeadful：原版 Main 的静态初始化把 java.awt.headless 写死成 true，
            // 直接 showOpenDialog 会抛 HeadlessException，表现就是「点了没反应」。
            Boolean approved = com.muoniumplayer.core.utils.SwingDialogs.withHeadful(
                    () -> chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION,
                    Boolean.FALSE);
            if (!approved) {
                return;
            }
            final java.io.File picked = chooser.getSelectedFile();
            if (picked == null || !picked.isDirectory()) {
                return;
            }
            final String directory = picked.getAbsolutePath();
            NCMScreen screen = NCMScreen.getInstance();
            NCMPanel origin = screen.getCurrentPanel();
            long ticket = screen.beginContentRequest();
            onAccepted.run();
            MultiThreadingUtil.runAsync(() -> {
                final PlayList created;
                try {
                    created = LocalMusicLibrary.importDirectory(directory);
                } catch (RuntimeException failure) {
                    MultiThreadingUtil.runOnMainThread(() -> {
                        if (screen.isContentRequestCurrent(ticket) && screen.isContentPanelActive(origin)) {
                            DownloadDynamicIsland.showModelOperationResult("本地音乐", "导入失败：" + failure.getMessage(), false);
                        }
                    });
                    return;
                }
                MultiThreadingUtil.runOnMainThread(() -> {
                    screen.markDirty();
                    if (!screen.isContentRequestCurrent(ticket) || !screen.isContentPanelActive(origin)) return;
                    DownloadDynamicIsland.showModelOperationResult("本地音乐",
                            "已导入 " + created.getMusics().size() + " 首 → 「" + created.getName() + "」", true);
                    screen.setCurrentPanel(new PlaylistPanel(created));
                });
            });
        } finally {
            folderImportInFlight = false;
        }
    }

    private boolean savingLocal;

    private void submit() {
        if (savingLocal || neteaseRenameInFlight) return;
        if ((renaming == null || !renaming.isLocalPlaylist()) && (account.invalidated()
                || renaming == null && MusicServices.getCurrentPlatform() != account.platform())) {
            failed = true;
            statusText = "账号或音源已切换，请重新打开歌单窗口";
            return;
        }
        final String name = input.getText() == null ? "" : input.getText().trim();
        // 简介模式单独走：它允许留空（留空 = 清除简介），不能套「名字不能为空」那一条。
        if (describing && renaming != null) {
            saveDescription(name);
            return;
        }
        if (name.isEmpty()) {
            statusText = renaming == null ? "先给歌单起个名字" : "名字不能是空的";
            failed = true;
            return;
        }
        if (renaming != null) {
            if (isQQCloudMode() && renaming.getPlatform() == MusicPlatform.QQ) {
                renameQQ(name);
                return;
            }
            if (isBodianCloudMode() && renaming.getPlatform() == MusicPlatform.BODIAN) {
                renameBodian(name);
                return;
            }
            renameTo(name);
            return;
        }
        if (isQQCloudMode()) {
            createQQ(name);
            return;
        }
        if (isBodianCloudMode()) {
            createBodian(name);
            return;
        }
        saveLocal(() -> LocalPlaylistStore.create(name), "已新建",
                created -> NCMScreen.getInstance().setCurrentPanel(new PlaylistPanel(created)));
    }

    private void saveLocal(java.util.function.Supplier<PlayList> edit, String action,
                           java.util.function.Consumer<PlayList> open) {
        savingLocal = true;
        statusText = "正在保存…";
        failed = false;
        NCMScreen screen = NCMScreen.getInstance();
        var origin = screen.getCurrentPanel();
        long generation = screen.getContentHostGeneration();
        LocalPlaylistStore.edit(edit, (result, failure) -> {
            savingLocal = false;
            if (failure == null) screen.markDirty();
            if (closing || screen.getContentHostGeneration() != generation || screen.getCurrentPanel() != origin) return;
            if (failure != null) {
                statusText = "保存失败，请检查磁盘后重试";
                failed = true;
                return;
            }
            DownloadDynamicIsland.showModelOperationResult("本地歌单",
                    action + "「" + result.getName() + "」", true);
            dispose();
            open.accept(result);
        });
    }

    /**
     * 保存网易云歌单简介。{@code PlayList.description} 是 final，所以成功后不就地改，
     * 让当前页按新的简介重新加载；空串即清除。
     */
    private void saveDescription(String description) {
        if (neteaseRenameInFlight) return;
        final long playlistId = renaming.getId();
        var screen = NCMScreen.getInstance();
        var origin = screen.getCurrentPanel();
        long host = screen.getContentHostGeneration();
        neteaseRenameInFlight = true;
        statusText = "正在保存…";
        failed = false;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            final String error = account.invalidated() ? "账号已切换" : NeteaseLibrary.updateNeteasePlaylistDescription(playlistId, description);
            com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runOnMainThread(() -> {
                neteaseRenameInFlight = false;
                if (closing || account.invalidated() || origin != screen.getCurrentPanel()
                        || host != screen.getContentHostGeneration()) return;
                if (!error.isEmpty()) {
                    statusText = "保存失败：" + error;
                    failed = true;
                    return;
                }
                NCMScreen.getInstance().markDirty();
                DownloadDynamicIsland.showModelOperationResult("网易云歌单", "简介已更新", true);
                dispose();
                NCMScreen.getInstance().replaceCurrentPanel(new PlaylistPanel(renaming));
            });
        }).whenComplete((unused, failure) -> {
            if (failure != null) com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.LOGGER
                    .catching(failure);
        });
    }

    private void createQQ(String name) { saveCloud(name, MusicPlatform.QQ, false); }
    private void renameQQ(String name) { saveCloud(name, MusicPlatform.QQ, true); }
    private void createBodian(String name) { saveCloud(name, MusicPlatform.BODIAN, false); }
    private void renameBodian(String name) { saveCloud(name, MusicPlatform.BODIAN, true); }

    private void saveCloud(String name, MusicPlatform platform, boolean rename) {
        if (savingLocal || closing || account.invalidated() || account.platform() != platform) return;
        savingLocal = true;
        failed = false;
        statusText = "正在保存…";
        NCMScreen screen = NCMScreen.getInstance();
        var origin = screen.getCurrentPanel();
        long generation = screen.getContentHostGeneration();
        MultiThreadingUtil.runAsync(() -> {
            PlayList updated = null;
            try {
                if (!account.invalidated()) updated = writeCloud(name, platform, rename);
            } catch (Exception ignored) {
                // No automatic retries for a write whose acknowledgement was lost.
            }
            final PlayList result = updated;
            MultiThreadingUtil.runOnMainThread(() -> {
                savingLocal = false;
                if (account.invalidated()) return;
                if (result != null) {
                    if (platform == MusicPlatform.QQ) MusicServices.QQ.forceRefreshQQAccountAsync(null);
                    else BodianMusicService.forceRefreshUserPlaylistsAsync(null);
                    screen.markDirty();
                }
                if (closing || generation != screen.getContentHostGeneration() || origin != screen.getCurrentPanel()) return;
                if (result == null) {
                    failed = true;
                    statusText = "未确认保存结果，请先刷新歌单";
                    return;
                }
                DownloadDynamicIsland.showModelOperationResult(platform.getDisplayName() + "歌单",
                        (rename ? "已改名为「" : "已新建「") + name + "」", true);
                dispose();
                if (rename) screen.replaceCurrentPanel(new PlaylistPanel(result));
                else screen.setCurrentPanel(new PlaylistPanel(result));
            });
        });
    }

    private PlayList writeCloud(String name, MusicPlatform platform, boolean rename) throws Exception {
        if (!rename && platform == MusicPlatform.BODIAN) return BodianMusicService.createPlaylist(name);
        if (!rename) {
            long tid = MusicServices.QQ.createQQPlaylist(name);
            if (tid <= 0L) return null;
            PlayList created = new PlayList(tid, name, "", 0, 0L, null, "QQ 音乐歌单", 0L);
            created.setPlatform(MusicPlatform.QQ);
            created.setPlatformPlaylistId(String.valueOf(tid));
            return created;
        }
        String id = renaming.getPlatformPlaylistId();
        boolean ok = platform == MusicPlatform.QQ ? MusicServices.QQ.renameQQPlaylist(id, name)
                : BodianMusicService.renamePlaylist(id, name);
        if (!ok) return null;
        PlayList renamed = new PlayList(renaming.getId(), name, renaming.getCoverUrl(), renaming.getCount(),
                renaming.getPlayCount(), renaming.getCreator(), renaming.getDescription(), renaming.getCreateTime());
        renamed.setPlatform(platform);
        renamed.setPlatformPlaylistId(id);
        return renamed;
    }

    private void renameNeteaseCloud(String name) {
        if (neteaseRenameInFlight) return;
        final long playlistId = renaming.getId();
        var screen = NCMScreen.getInstance();
        var origin = screen.getCurrentPanel();
        long host = screen.getContentHostGeneration();
        neteaseRenameInFlight = true;
        statusText = "正在保存…";
        failed = false;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(() -> {
            final String error = account.invalidated() ? "账号已切换" : NeteaseLibrary.renameNeteasePlaylist(playlistId, name);
            com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runOnMainThread(() -> {
                neteaseRenameInFlight = false;
                if (closing || account.invalidated() || origin != screen.getCurrentPanel()
                        || host != screen.getContentHostGeneration()) return;
                if (!error.isEmpty()) {
                    statusText = "改名失败：" + error;
                    failed = true;
                    return;
                }
                NCMScreen.getInstance().markDirty();
                DownloadDynamicIsland.showModelOperationResult("网易云歌单", "已改名为「" + name + "」", true);
                dispose();
                // 用替换而不是压栈：回去不该在历史里多出一页旧名字的。
                NCMScreen.getInstance().replaceCurrentPanel(new PlaylistPanel(renaming));
            });
        }).whenComplete((unused, failure) -> {
            if (failure != null) com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.LOGGER
                    .catching(failure);
        });
    }

    private void renameTo(String name) {
        if (renaming.getPlatform() == MusicPlatform.NETEASE && !renaming.isLocalPlaylist()) {
            renameNeteaseCloud(name);
            return;
        }
        if (name.equals(renaming.getName())) {
            // 名字没动就别改盘、也别换页：这一下点击就当取消。
            dispose();
            return;
        }
        saveLocal(() -> LocalPlaylistStore.rename(renaming, name), "已改名为",
                renamed -> NCMScreen.getInstance().replaceCurrentPanel(new PlaylistPanel(renamed)));
    }
}
