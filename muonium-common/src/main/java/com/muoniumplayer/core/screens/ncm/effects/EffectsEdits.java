package com.muoniumplayer.core.screens.ncm.effects;

import com.muoniumplayer.core.viper.ViperPresetEditor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/** 主线程提交编辑，后台只持有独立副本。旧保存仍可确认首次建档，但不能清除新版本的错误。 */
final class EffectsEdits {
    private static final int HISTORY_LIMIT = 32;
    private final Deque<ViperPresetEditor> undo = new ArrayDeque<>();
    private final Deque<ViperPresetEditor> redo = new ArrayDeque<>();
    private final Set<Save> pending = new HashSet<>();
    private long epoch;
    private long revision;
    private long queued = -1;
    private String error;

    record Save(long epoch, long revision, ViperPresetEditor snapshot) {}
    enum Result { STALE, EARLIER, CURRENT }

    void reset() {
        epoch++;
        revision = 0;
        queued = -1;
        error = null;
        undo.clear();
        redo.clear();
    }

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }
    boolean saving() { return !pending.isEmpty(); }
    String error() { return error; }

    boolean finish(ViperPresetEditor before, ViperPresetEditor after) {
        if (!different(before, after)) return false;
        undo.addLast(before);
        while (undo.size() > HISTORY_LIMIT) undo.removeFirst();
        redo.clear();
        revision++;
        return true;
    }

    private static boolean different(ViperPresetEditor before, ViperPresetEditor after) {
        for (int i = 0; i < before.groupCount(); i++) {
            if (!before.presetGroup(before.groupKey(i)).equals(after.presetGroup(after.groupKey(i)))) return true;
        }
        return false;
    }

    ViperPresetEditor undo(ViperPresetEditor current) {
        redo.addLast(current.copy());
        revision++;
        return undo.removeLast();
    }

    ViperPresetEditor redo(ViperPresetEditor current) {
        undo.addLast(current.copy());
        revision++;
        return redo.removeLast();
    }

    Save submit(ViperPresetEditor editor) {
        if (editor == null || revision == queued) return null;
        Save save = new Save(epoch, revision, editor.copy());
        pending.add(save);
        queued = revision;
        return save;
    }

    Result complete(Save save, String failure) {
        if (!pending.remove(save) || epoch != save.epoch()) return Result.STALE;
        if (revision != save.revision()) return Result.EARLIER;
        error = failure;
        if (failure != null) queued = -1;
        return Result.CURRENT;
    }
}
