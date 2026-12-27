package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;
import static com.muoniumplayer.core.screens.ncm.panels.LibraryQuery.*;

/** Attach only the visible range of album, artist, folder or playlist entries. */
final class LibraryRows extends ScrollPanel {
    private static final double HEIGHT = px(60);
    private final Consumer<Group> open;
    private final Function<Group, List<DropdownMenu.Item>> actions;
    private final DropdownMenu menu;
    private List<Row> data = List.of();
    private final PanelItemEntrance.RevealQueue reveal = new PanelItemEntrance.RevealQueue();
    private int start = -1;

    LibraryRows(Consumer<Group> open, Function<Group, List<DropdownMenu.Item>> actions, DropdownMenu menu) {
        this.open = open;
        this.actions = actions;
        this.menu = menu;
        setSpacing(0).setUniformVerticalItemHeight(HEIGHT);
    }

    void replace(List<Row> data, double offset) {
        this.data = data;
        reveal.restart();
        start = -1;
        getChildren().clear();
        scrollToOffsetImmediately(offset);
    }

    @Override public void onRender(double mouseX, double mouseY) {
        reveal.beginFrame();
        reveal.setAnimationsSuppressed(isScrollActive());
        super.onRender(mouseX, mouseY);
    }

    @Override protected int uniformRowCount() { return data.size(); }
    @Override protected double getChildrenHeightSum() { return uniformContentLength(); }

    @Override protected int prepareUniformWindow(int first, int end) {
        if (start == first && getChildren().size() == end - first) return first;
        var old = List.copyOf(getChildren());
        getChildren().clear();
        for (int i = first; i < end; i++) {
            int index = i - start;
            var entry = index >= 0 && index < old.size() ? old.get(index) : new Entry(data.get(i));
            entry.setParent(this);
            getChildren().add(entry);
        }
        start = first;
        return first;
    }

    private final class Entry extends LibraryActionRow {
        private final Row row;
        private final String icon;
        private final boolean hasMenu;

        Entry(Row row) {
            revealWith(reveal);
            this.row = row;
            Group group = row.group();
            icon = switch (group.kind()) {
                case ALBUMS -> SPlayerIcons.DISC;
                case ARTISTS -> SPlayerIcons.USER;
                case LISTS -> SPlayerIcons.LIST_MUSIC;
                case SMART -> SPlayerIcons.SLIDERS;
                case TOOLS -> group.action() == LibraryCatalog.Action.CHECK ? SPlayerIcons.COPY : SPlayerIcons.SETTINGS;
                default -> SPlayerIcons.FOLDER;
            };
            setShouldOverrideMouseCursor(true);
            setBounds(1, HEIGHT);
            setOnClickCallback((x, y, button) -> {
                if (button == 0) open.accept(group);
                else if (button == 1) menu.showAtScreen(() -> actions.apply(group), null, getX() + x, getY() + y);
                return true;
            });
            hasMenu = group.kind() == Tab.LISTS || group.kind() == Tab.FOLDERS || group.rule() != null;
            if (hasMenu) {
                var more = SPlayerButton.icon(SPlayerIcons.ELLIPSIS, SPlayerButton.Variant.GHOST);
                more.onPrimaryClick(() -> menu.show(() -> actions.apply(group), more));
                more.setBeforeRenderCallback(() -> more.setBounds(getWidth() - px(40), px(14), px(32), px(32)));
                addChild(more);
            } else if (row.sample() != null) {
                var song = row.sample().music();
                var location = LibraryCovers.location(song);
                var image = new RoundedImageWidget(() -> location, px(8), px(8), px(44), px(44));
                image.setClickable(false);
                image.fadeOnArrival(alpha -> approach((float) alpha, 1f));
                image.setRadius(group.kind() == Tab.ARTISTS ? px(22) : RADIUS_MD);
                image.setBeforeRenderCallback(() -> LibraryCovers.request(song, location));
                addChild(image);
            }
        }

        @Override public void onRender(double mouseX, double mouseY) {
            setBounds(getParentWidth(), HEIGHT);
            double x = getX(), y = getY(), width = getWidth();
            paintFeedback(mouseX, mouseY, !hasMenu);
            fill(x + px(8), y + px(8), px(44), px(44), row.group().kind() == Tab.ARTISTS ? px(22) : RADIUS_MD,
                    a(onSurface(), .06, getAlpha()));
            SPlayerIcons.draw(icon, x + px(30), y + px(30), px(22), a(primary(), 1, getAlpha()));
            text(textBase(true), row.group().title(), x + px(64), y + px(20), width - px(112),
                    a(onSurface(), 1, getAlpha()));
            text(textSm(false), (row.count() < 0 ? "" : row.count() + " 首 · ") + row.group().detail(), x + px(64), y + px(41),
                    width - px(112), a(onSurfaceVariant(), .82, getAlpha()));
        }
    }
}
