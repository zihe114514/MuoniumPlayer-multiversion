package com.muoniumplayer.core.screens.ncm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UpdateNoticeLayoutTest {
    @Test void actionsStayInsideTheDialogAndLeaveRoomToRead() {
        for (double width : new double[]{270, 310, 322, 410, 463, 500, 636}) {
            for (double height : new double[]{285, 335, 420, 440, 720}) {
                for (int mode = 0; mode < 3; mode++) {
                    var box = UpdateNoticeLayout.fit(width, height, 75, mode == 1, mode == 2);
                    assertTrue(box.height() <= height - 28);
                    assertTrue(box.viewport() >= UpdateNoticeLayout.LINE);
                    assertTrue(box.buttonTop() >= 32);
                    assertTrue(box.primaryWidth() >= 105);
                    if (box.forced()) {
                        assertTrue(box.primaryX() >= box.copyWidth() + 8);
                    } else {
                        assertTrue(box.secondaryX() >= box.copyWidth() + 8);
                        if (box.stacked()) assertTrue(box.buttonTop() + 44 + 38 <= box.footer());
                        else assertTrue(box.secondaryX() + box.actionWidth() + 8 <= box.primaryX());
                    }
                }
            }
        }
    }

    @Test void longNotesScrollWithoutGrowingTheDialogOrMovingActions() {
        var shortNotes = UpdateNoticeLayout.fit(636, 720, 3, false, false);
        var full = UpdateNoticeLayout.fit(636, 720, 9, false, false);
        assertEquals(full, UpdateNoticeLayout.fit(636, 720, 500, false, false));
        assertEquals(6 * UpdateNoticeLayout.LINE, full.viewport() - shortNotes.viewport());
        assertEquals(shortNotes.primaryX(), full.primaryX());
    }
}
