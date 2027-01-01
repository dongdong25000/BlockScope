package com.blockscope;

import com.blockscope.config.ScopeSettings;
import com.blockscope.profile.ProfileManager;
import com.blockscope.selection.SelectionManager;

/** Shared (both-side) runtime state created during pre-init. */
public final class ScopeState {
    public static volatile ScopeSettings settings;
    public static volatile ProfileManager profiles;
    public static volatile SelectionManager selection;

    private ScopeState() {
    }
}
