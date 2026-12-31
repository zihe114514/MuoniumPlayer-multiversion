package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.screens.ncm.together.ListenTogetherOverlay;
import com.muoniumplayer.party.ui.MpPartyOverlay;

import static com.muoniumplayer.core.screens.ncm.ModalRouter.Id.*;
import static com.muoniumplayer.core.screens.ncm.ModalRouter.Keys.*;

/** 播放器模态层清单。按从底到顶的顺序绘制，Id 声明输入优先级。 */
final class PlayerLayers {
    private PlayerLayers() {}

    static ModalRouter create(NCMScreen screen) {
        ModalRouter layers = new ModalRouter();
        layers.bind(ADD, () -> screen.addToPlaylistOverlay, () -> screen.addToPlaylistOverlay = null,
                AddToPlaylistOverlay::shouldClose, ESCAPE_ONLY, AddToPlaylistOverlay::requestClose);
        layers.bind(SPOTIFY, () -> screen.spotifyConnectSheet, () -> screen.spotifyConnectSheet = null,
                SpotifyConnectSheet::shouldClose, PANEL_FIRST, SpotifyConnectSheet::handleEscape)
                .release(SpotifyConnectSheet::dispose);
        layers.bind(EFFECTS, () -> screen.viperOverlay, () -> screen.viperOverlay = null,
                ViperOverlay::shouldClose, PANEL_FIRST, ViperOverlay::handleEscape)
                .release(ViperOverlay::onHostClosed)
                .enabledWhen(() -> !layers.hasOtherThan(EFFECTS))
                .interaction(ViperOverlay::setInteractionOwned);
        layers.bind(LISTEN, () -> screen.listenTogetherOverlay, () -> screen.listenTogetherOverlay = null,
                ListenTogetherOverlay::shouldClose, PANEL_FIRST, ListenTogetherOverlay::handleEscape)
                .release(ListenTogetherOverlay::dispose);
        layers.bind(PARTY, () -> screen.mpPartyOverlay, () -> screen.mpPartyOverlay = null,
                MpPartyOverlay::shouldClose, PANEL_FIRST, MpPartyOverlay::handleEscape)
                .release(MpPartyOverlay::dispose);
        layers.bind(THEME, () -> screen.themePaletteOverlay, () -> screen.themePaletteOverlay = null,
                ThemePaletteOverlay::shouldClose, ESCAPE_ONLY, ThemePaletteOverlay::handleEscape)
                .release(ThemePaletteOverlay::dispose);
        layers.bind(FONT, () -> screen.fontPickerOverlay, () -> screen.fontPickerOverlay = null,
                FontPickerOverlay::shouldClose, TEXT, FontPickerOverlay::handleEscape)
                .release(FontPickerOverlay::dispose);
        layers.bind(SETTINGS, () -> screen.settingsSheet, () -> screen.settingsSheet = null,
                SPlayerSettingsSheet::shouldClose, TEXT, SPlayerSettingsSheet::handleEscape)
                .release(SPlayerSettingsSheet::dispose)
                .onHostClose(SPlayerSettingsSheet::flush);
        layers.bind(IMPORT, () -> screen.playlistImportOverlay, () -> screen.playlistImportOverlay = null,
                PlaylistImportOverlay::shouldClose, TEXT, PlaylistImportOverlay::handleEscape)
                .release(PlaylistImportOverlay::dispose);
        layers.bind(CREATE, () -> screen.playlistCreateSheet, () -> screen.playlistCreateSheet = null,
                PlaylistCreateSheet::shouldClose, TEXT, PlaylistCreateSheet::handleEscape)
                .release(PlaylistCreateSheet::dispose);
        layers.bind(CLOUD, () -> screen.qishuiCloudPlaylistSheet, () -> screen.qishuiCloudPlaylistSheet = null,
                QishuiCloudPlaylistSheet::shouldClose, TEXT, QishuiCloudPlaylistSheet::handleEscape)
                .release(QishuiCloudPlaylistSheet::dispose);
        layers.bind(LYRICS, () -> screen.lyricSearchOverlay, () -> screen.lyricSearchOverlay = null,
                LyricSearchOverlay::shouldClose, TEXT, LyricSearchOverlay::handleEscape)
                .release(LyricSearchOverlay::dispose)
                .units(WindowAdaptiveScale::lyricSearchUnitsPerLayout);
        layers.bind(SEARCH, () -> screen.musicSearchOverlay, () -> screen.musicSearchOverlay = null,
                MusicSearchOverlay::shouldClose, TEXT, MusicSearchOverlay::requestClose)
                .onHostClose(MusicSearchOverlay::requestClose)
                .afterExit(search -> {
                    NCMPanel pending = search.consumePendingPanel();
                    if (pending != null) screen.setCurrentPanel(pending);
                });
        layers.bind(ACCOUNT, () -> screen.accountManagerOverlay, () -> screen.accountManagerOverlay = null,
                AccountManagerOverlay::shouldClose, PANEL_FIRST, AccountManagerOverlay::handleEscape)
                .release(AccountManagerOverlay::dispose);
        layers.bind(CONFIRM, () -> screen.confirmationOverlay, () -> screen.confirmationOverlay = null,
                ConfirmationOverlay::shouldClose, ESCAPE_ONLY, ConfirmationOverlay::cancel)
                .onHostClose(ConfirmationOverlay::cancel);
        layers.bind(SPEED, () -> screen.playbackSpeedOverlay, () -> screen.playbackSpeedOverlay = null,
                PlaybackSpeedOverlay::shouldClose, ESCAPE_ONLY, PlaybackSpeedOverlay::requestClose)
                .onHostClose(PlaybackSpeedOverlay::onHostClosed);
        layers.bind(OUTPUT, () -> screen.outputInfoOverlay, () -> screen.outputInfoOverlay = null,
                OutputInfoOverlay::shouldClose, ESCAPE_ONLY, OutputInfoOverlay::requestClose);
        layers.bind(MODEL, () -> screen.modelInstallNoticeOverlay, () -> screen.modelInstallNoticeOverlay = null,
                ModelInstallNoticeOverlay::shouldClose, ESCAPE_ONLY, ModelInstallNoticeOverlay::handleEscape);
        layers.bind(SPONSOR, () -> screen.sponsorNoticeOverlay, () -> screen.sponsorNoticeOverlay = null,
                SponsorNoticeOverlay::shouldClose, ESCAPE_ONLY, SponsorNoticeOverlay::handleEscape)
                .release(SponsorNoticeOverlay::releaseResources)
                .onHostClose(SponsorNoticeOverlay::onHostClosed);
        layers.bind(DOWNLOAD, () -> screen.downloadManagerOverlay, () -> screen.downloadManagerOverlay = null,
                DownloadManagerOverlay::shouldClose, ESCAPE_ONLY, DownloadManagerOverlay::handleEscape)
                .onHostClose(DownloadManagerOverlay::handleEscape);
        layers.bind(FILE_PICKER, () -> screen.libraryPickerOverlay, () -> screen.libraryPickerOverlay = null,
                LibraryPickerOverlay::shouldClose, ESCAPE_ONLY, LibraryPickerOverlay::requestClose)
                .onHostClose(LibraryPickerOverlay::onHostClosed);
        return layers;
    }
}
