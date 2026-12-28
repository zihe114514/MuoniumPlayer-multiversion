package com.muoniumplayer.core.screens.ncm;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** 注册顺序是绘制顺序，输入优先级独立。每帧只采样一次，不在派发中向下寻找第二个接收者。 */
final class ModalRouter {
    enum Id {
        FILE_PICKER, DOWNLOAD, SPONSOR, MODEL, CONFIRM, SPEED, OUTPUT, THEME, FONT, SETTINGS, IMPORT,
        CREATE, CLOUD, SEARCH, LYRICS, SPOTIFY, EFFECTS, LISTEN, PARTY, ACCOUNT, ADD
    }

    enum Keys { ESCAPE_ONLY, TEXT, PANEL_FIRST }

    interface Painter {
        void draw(NCMPanel panel, double unit, int wheel);
    }

    private final List<Slot<?>> paint = new ArrayList<>();
    private final Slot<?>[] priority = new Slot<?>[Id.values().length];
    private boolean inFrame;
    private Slot<?> frameOwner;

    <T extends NCMPanel> Slot<T> bind(Id id, Supplier<T> current, Runnable detach,
                                     Predicate<T> gone, Keys keys, Consumer<T> escape) {
        if (priority[id.ordinal()] != null) throw new IllegalArgumentException(id.name());
        Slot<T> slot = new Slot<>(id, current, detach, gone, keys, escape);
        paint.add(slot);
        priority[id.ordinal()] = slot;
        return slot;
    }

    List<Id> paintOrder() {
        return paint.stream().map(slot -> slot.id).toList();
    }

    NCMPanel beginFrame() {
        inFrame = true;
        frameOwner = null;
        for (Slot<?> slot : priority) {
            if (slot != null) slot.capture();
        }
        frameOwner = selectOwner();
        return owner();
    }

    void endFrame() {
        for (Slot<?> slot : priority) {
            if (slot != null) slot.frame = null;
        }
        frameOwner = null;
        inFrame = false;
    }

    private Slot<?> top() {
        return inFrame ? frameOwner : selectOwner();
    }

    private Slot<?> selectOwner() {
        for (Slot<?> slot : priority) {
            if (slot != null && slot.panel(inFrame) != null && slot.allowed.getAsBoolean()) return slot;
        }
        return null;
    }

    NCMPanel owner() {
        Slot<?> slot = top();
        return slot == null ? null : slot.panel(inFrame);
    }

    boolean hasOtherThan(Id id) {
        for (Slot<?> slot : priority) {
            if (slot != null && slot.id != id && slot.panel(inFrame) != null) return true;
        }
        return false;
    }

    void draw(int wheel, Painter painter) {
        for (int i = 0; i < paint.size(); i++) {
            Slot<?> slot = paint.get(i);
            slot.draw(slot == frameOwner, wheel, painter);
        }
    }

    boolean click(double mouseX, double mouseY, int mouseButton) {
        Slot<?> slot = top();
        if (slot == null) return false;
        NCMPanel panel = slot.panel(inFrame);
        if (slot.accepts(panel)) {
            double unit = inFrame ? slot.frameUnit : slot.units.getAsDouble();
            panel.onMouseClickReceived(mouseX * unit, mouseY * unit, mouseButton);
        }
        return true;
    }

    boolean key(char typedChar, int keyCode, boolean escape) {
        Slot<?> slot = top();
        if (slot == null) return false;
        slot.key(inFrame, typedChar, keyCode, escape);
        return true;
    }

    /** 宿主强制关闭时按输入优先级结算，搜索等浮层不得执行正常退场的跳页动作。 */
    void closeHost() {
        for (Slot<?> slot : priority) {
            if (slot != null) slot.closeHost();
        }
    }

    static final class Slot<T extends NCMPanel> {
        private final Id id;
        private final Supplier<T> current;
        private final Runnable detach;
        private final Predicate<T> gone;
        private final Keys keys;
        private final Consumer<T> escape;
        private DoubleSupplier units = () -> 1;
        private Consumer<T> release;
        private Consumer<T> hostClose;
        private Consumer<T> afterExit;
        private BiConsumer<T, Boolean> interaction;
        private BooleanSupplier allowed = () -> true;
        private T frame;
        private double frameUnit;

        private Slot(Id id, Supplier<T> current, Runnable detach, Predicate<T> gone,
                     Keys keys, Consumer<T> escape) {
            this.id = id;
            this.current = current;
            this.detach = detach;
            this.gone = gone;
            this.keys = keys;
            this.escape = escape;
        }

        Slot<T> units(DoubleSupplier value) {
            units = value;
            return this;
        }

        Slot<T> release(Consumer<T> action) {
            release = action;
            return this;
        }

        Slot<T> onHostClose(Consumer<T> action) {
            hostClose = action;
            return this;
        }

        Slot<T> afterExit(Consumer<T> action) {
            afterExit = action;
            return this;
        }

        Slot<T> interaction(BiConsumer<T, Boolean> action) {
            interaction = action;
            return this;
        }

        Slot<T> enabledWhen(BooleanSupplier condition) {
            allowed = condition;
            return this;
        }

        private boolean accepts(NCMPanel panel) {
            return panel == current.get() && !panel.isDismissing();
        }

        private void capture() {
            frame = current.get();
            if (frame != null) frameUnit = units.getAsDouble();
        }

        private T panel(boolean inFrame) {
            return inFrame ? frame : current.get();
        }

        private void key(boolean inFrame, char typedChar, int keyCode, boolean back) {
            T panel = panel(inFrame);
            if (!accepts(panel)) return;
            if (keys == Keys.PANEL_FIRST || (keys == Keys.TEXT && !back)) {
                if (panel.onKeyTypedReceived(typedChar, keyCode)) return;
            }
            if (back && accepts(panel)) escape.accept(panel);
        }

        private void draw(boolean owned, int wheel, Painter painter) {
            T panel = frame;
            if (panel == null || panel != current.get()) return;
            boolean active = owned && accepts(panel);
            if (interaction != null) interaction.accept(panel, active);
            painter.draw(panel, frameUnit, active ? wheel : 0);
            if (panel == current.get() && gone.test(panel)) {
                remove(panel, release);
                if (afterExit != null) afterExit.accept(panel);
            }
        }

        private void closeHost() {
            T panel = current.get();
            if (panel != null) remove(panel, hostClose != null ? hostClose : release);
        }

        private void remove(T panel, Consumer<T> action) {
            if (action != null) action.accept(panel);
            if (panel == current.get()) detach.run();
        }
    }
}
