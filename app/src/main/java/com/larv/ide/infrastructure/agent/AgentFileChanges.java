package com.larv.ide.infrastructure.agent;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hand-off between the agent screen and the IDE: files the agent wrote or
 * reverted are reported here, and the editor refreshes them when it resumes.
 */
public final class AgentFileChanges {

    private static final Set<String> CHANGED = ConcurrentHashMap.newKeySet();

    private AgentFileChanges() {
    }

    public static void report(String absolutePath) {
        if (absolutePath != null) CHANGED.add(absolutePath);
    }

    /** Returns the pending paths and clears them. */
    public static Set<String> drain() {
        Set<String> copy = new HashSet<>(CHANGED);
        CHANGED.clear();
        return copy;
    }
}
