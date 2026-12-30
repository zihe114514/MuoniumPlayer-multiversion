package com.muoniumplayer.live;

/** Stable player package marker for existing installers. The signed manifest selects the entry revision. */
public final class PlayerAgent {
    private PlayerAgent() {}
    public static void agentmain(String command, java.lang.instrument.Instrumentation vm) {
        PlayerAgentV2.agentmain(command, vm);
    }
}
