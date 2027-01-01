package com.blockscope.profile;

import java.util.ArrayList;
import java.util.List;

import com.blockscope.config.ScopeSettings;
import com.blockscope.selection.TargetEntry;

/** Built-in default selection and default profile. */
public final class Defaults {
    public static final String DEFAULT_PROFILE_NAME = "默认配置";

    /** Ordinary overworld ores; entries that do not exist in the current pack are simply unresolved. */
    public static final String[] DEFAULT_TARGETS = new String[] {
        "minecraft:coal_ore",
        "minecraft:iron_ore",
        "minecraft:gold_ore",
        "minecraft:diamond_ore",
        "minecraft:emerald_ore",
        "minecraft:lapis_ore",
        "minecraft:redstone_ore"
    };

    private Defaults() {
    }

    public static List<TargetEntry> defaultTargets() {
        List<TargetEntry> list = new ArrayList<TargetEntry>();
        for (String r : DEFAULT_TARGETS) {
            TargetEntry e = new TargetEntry();
            e.registry = r;
            e.blockId = -1;
            e.allMetas = true;
            e.color = 0x00E5FF;
            list.add(e);
        }
        return list;
    }

    public static Profile defaultProfile() {
        Profile p = new Profile(DEFAULT_PROFILE_NAME);
        p.targets = defaultTargets();
        p.mode = ScopeSettings.MODE_OUTLINE;
        p.scanRange = 64;
        p.outlineWidth = 2;
        p.defaultColor = 0x00E5FF;
        p.showTargetNames = false;
        return p;
    }
}
