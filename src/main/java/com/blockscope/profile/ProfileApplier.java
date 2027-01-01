package com.blockscope.profile;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.blockscope.config.ScopeSettings;
import com.blockscope.selection.SelectionManager;
import com.blockscope.selection.TargetEntry;

/** Deep-copy bridge between stored profiles and the live selection/settings state. */
public final class ProfileApplier {
    private ProfileApplier() {
    }

    public static TargetEntry copy(TargetEntry e) {
        TargetEntry c = new TargetEntry();
        c.registry = e.registry;
        c.blockId = e.blockId;
        c.allMetas = e.allMetas;
        if (e.metas != null) {
            c.metas.addAll(e.metas);
        }
        c.enabled = e.enabled;
        c.color = e.color;
        c.outline = e.outline;
        c.trueView = e.trueView;
        return c;
    }

    public static List<TargetEntry> deepCopy(Collection<TargetEntry> src) {
        List<TargetEntry> out = new ArrayList<TargetEntry>();
        if (src != null) {
            for (TargetEntry e : src) {
                if (e != null && e.registry != null && !e.registry.isEmpty()) {
                    out.add(copy(e));
                }
            }
        }
        return out;
    }

    /** Applies a profile's display settings (mode, scan range, outline, ...) to the global settings. */
    public static void applyToSettings(Profile p, ScopeSettings s) {
        if (p == null || s == null) {
            return;
        }
        if (ScopeSettings.MODE_XRAY.equals(p.mode) || ScopeSettings.MODE_OUTLINE.equals(p.mode)
            || ScopeSettings.MODE_TRUEVIEW.equals(p.mode)) {
            s.mode = p.mode;
        }
        s.scanRange = ScopeSettings.clamp(p.scanRange, ScopeSettings.MIN_RANGE, ScopeSettings.MAX_RANGE);
        s.outlineWidth = ScopeSettings.clamp(p.outlineWidth, ScopeSettings.MIN_OUTLINE_WIDTH, ScopeSettings.MAX_OUTLINE_WIDTH);
        s.defaultColor = p.defaultColor & 0xFFFFFF;
        s.showTargetNames = p.showTargetNames;
    }

    /** Replaces the live selection with deep copies of the profile's targets. */
    public static void loadInto(Profile p, SelectionManager sel) {
        sel.replaceAll(deepCopy(p == null ? null : p.targets));
    }

    /** Copies the live selection + display settings into a profile object (not yet written to disk). */
    public static void capture(Profile p, SelectionManager sel, ScopeSettings s) {
        if (p == null) {
            return;
        }
        p.targets = deepCopy(sel.snapshot());
        p.mode = s.mode;
        p.scanRange = s.scanRange;
        p.outlineWidth = s.outlineWidth;
        p.defaultColor = s.defaultColor & 0xFFFFFF;
        p.showTargetNames = s.showTargetNames;
    }
}
