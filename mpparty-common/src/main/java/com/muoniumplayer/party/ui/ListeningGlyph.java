package com.muoniumplayer.party.ui;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.widgets.DialogText;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;

import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** 一起听用播放器矢量图标。保留旧字形作无画布时的回退，其他弹层的图标字体不变。 */
public final class ListeningGlyph extends LabelWidget {
    private final double size;

    private ListeningGlyph(Supplier<String> glyph, double size) {
        super(glyph, DialogText.iconFont(size));
        this.size = size;
        setClickable(false);
    }

    public static ListeningGlyph add(AbstractWidget<?> host, Supplier<String> glyph, double size,
                                     DoubleSupplier x, DoubleSupplier y, IntSupplier tint) {
        ListeningGlyph mark = new ListeningGlyph(glyph, size);
        host.addChild(mark);
        mark.setBeforeRenderCallback(() -> {
            mark.setColor(tint.getAsInt());
            mark.setBounds(size, size);
            mark.setPosition(x.getAsDouble() - size / 2, y.getAsDouble() - size / 2);
        });
        return mark;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        String glyph = getLabel();
        if (glyph.isEmpty() || getAlpha() <= .004f) return;
        double cx = getX() + size / 2, cy = getY() + size / 2;
        String name = vector(glyph);
        boolean solid = name.equals(SPlayerIcons.PLAY) || name.equals(SPlayerIcons.PAUSE);
        if (SPlayerIcons.draw(name, cx, cy, size, getHexColor(), solid)) return;
        if (glyph.charAt(0) >= 0xe000 && getFont() != null) {
            DialogText.placeIcon(this, getFont(), getRelativeX() + size / 2, getRelativeY() + size / 2,
                    PartyIcons.FRAME.charAt(0));
            super.onRender(mouseX, mouseY);
        }
    }

    static String vector(String glyph) {
        return switch (glyph) {
            case PartyIcons.GROUP -> SPlayerIcons.USERS;
            case PartyIcons.PERSON -> SPlayerIcons.USER_ROUND;
            case PartyIcons.PERSON_ADD -> SPlayerIcons.USER_PLUS;
            case PartyIcons.HEADPHONES -> SPlayerIcons.LISTEN_TOGETHER;
            case PartyIcons.VIP -> SPlayerIcons.CROWN;
            case PartyIcons.HOST -> SPlayerIcons.SHIELD;
            case PartyIcons.GAVEL -> SPlayerIcons.BAN;
            case PartyIcons.VOTE -> SPlayerIcons.VOTE;
            case PartyIcons.MAIL -> SPlayerIcons.MAIL;
            case PartyIcons.MAIL_UNREAD -> SPlayerIcons.MAIL_DOT;
            case PartyIcons.PUBLIC_ROOM -> SPlayerIcons.GLOBE;
            case PartyIcons.LOCK -> SPlayerIcons.LOCK;
            case PartyIcons.KEY -> SPlayerIcons.KEY_ROUND;
            case PartyIcons.CHANNEL -> SPlayerIcons.MEGAPHONE;
            case PartyIcons.EXPLORE -> SPlayerIcons.COMPASS;
            case PartyIcons.PLAY -> SPlayerIcons.PLAY;
            case PartyIcons.PAUSE -> SPlayerIcons.PAUSE;
            case PartyIcons.SKIP_PREVIOUS -> SPlayerIcons.SKIP_BACK;
            case PartyIcons.SKIP_NEXT -> SPlayerIcons.SKIP_FORWARD;
            case PartyIcons.REPEAT -> SPlayerIcons.REPEAT;
            case PartyIcons.REPEAT_ONE -> SPlayerIcons.REPEAT_ONE;
            case PartyIcons.SHUFFLE -> SPlayerIcons.SHUFFLE;
            case PartyIcons.QUEUE_MUSIC -> SPlayerIcons.LIST_MUSIC;
            case PartyIcons.PLAY_NEXT -> SPlayerIcons.LIST_PLUS;
            case PartyIcons.TOP -> SPlayerIcons.ARROW_UP;
            case PartyIcons.CLOSE -> SPlayerIcons.CLOSE;
            case PartyIcons.SWEEP -> SPlayerIcons.TRASH;
            case PartyIcons.LINK -> SPlayerIcons.LINK;
            case PartyIcons.SYNC -> SPlayerIcons.REFRESH;
            case PartyIcons.LOGOUT -> SPlayerIcons.DOOR_EXIT;
            case PartyIcons.CANCEL -> SPlayerIcons.CIRCLE_CLOSE;
            case PartyIcons.CLOUD_DONE -> SPlayerIcons.CLOUD_CHECK;
            case PartyIcons.CLOUD_OFF -> SPlayerIcons.CLOUD_OFF;
            case PartyIcons.CHECK -> SPlayerIcons.CHECK;
            case PartyIcons.WARNING -> SPlayerIcons.TRIANGLE_ALERT;
            case PartyIcons.INFO -> SPlayerIcons.INFO;
            case PartyIcons.NOTE -> SPlayerIcons.MUSIC;
            case PartyIcons.SEARCH -> SPlayerIcons.SEARCH;
            case PartyIcons.ADD -> SPlayerIcons.PLUS;
            case PartyIcons.CHEVRON_LEFT -> SPlayerIcons.CHEVRON_LEFT;
            case PartyIcons.CHEVRON_RIGHT -> SPlayerIcons.CHEVRON_RIGHT;
            case PartyIcons.TIMER -> SPlayerIcons.CLOCK;
            case PartyIcons.BLOCK -> SPlayerIcons.BAN;
            case PartyIcons.PAUSE_CIRCLE -> SPlayerIcons.CIRCLE_PAUSE;
            case PartyIcons.PLAY_CIRCLE -> SPlayerIcons.CIRCLE_PLAY;
            case PartyIcons.RADIO -> SPlayerIcons.RADIO;
            case PartyIcons.HOURGLASS -> SPlayerIcons.HOURGLASS;
            case PartyIcons.MIC -> SPlayerIcons.MIC_VOCAL;
            case PartyIcons.ALBUM -> SPlayerIcons.DISC;
            case PartyIcons.TEXT_FORMAT -> SPlayerIcons.TYPE;
            case PartyIcons.FOLDER_OPEN -> SPlayerIcons.FOLDER;
            default -> glyph;
        };
    }
}
