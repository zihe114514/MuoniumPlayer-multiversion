package com.muoniumplayer.core.screens.ncm.panels;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 只保留上一次完成装配的行。换源静默重建时更新快照但不把旧行交给退场层。 */
final class SidebarRows<T> {
    private Map<String, T> previous;

    boolean initialized() {
        return previous != null;
    }

    List<T> publish(Map<String, T> current, boolean silent) {
        List<T> leaving = new ArrayList<>();
        if (initialized() && !silent) {
            previous.forEach((key, item) -> {
                if (!current.containsKey(key)) leaving.add(item);
            });
        }
        previous = new LinkedHashMap<>(current);
        return leaving;
    }
}
