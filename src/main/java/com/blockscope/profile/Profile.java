package com.blockscope.profile;

import java.util.ArrayList;
import java.util.List;

import com.blockscope.selection.TargetEntry;

/** A saveable BlockScope profile stored as profiles/&lt;file&gt;.json. */
public class Profile {
    public int formatVersion = 1;
    public String name = "";
    public List<TargetEntry> targets = new ArrayList<TargetEntry>();
    public String mode = "OUTLINE";
    public int scanRange = 64;
    public int outlineWidth = 2;
    public int defaultColor = 0x00E5FF;
    public boolean showTargetNames = false;

    public Profile() {
    }

    public Profile(String name) {
        this.name = name;
    }

    public Profile copyWithName(String newName) {
        Profile p = new Profile(newName);
        p.mode = mode;
        p.scanRange = scanRange;
        p.outlineWidth = outlineWidth;
        p.defaultColor = defaultColor;
        p.showTargetNames = showTargetNames;
        for (TargetEntry e : targets) {
            if (e == null) {
                continue;
            }
            TargetEntry c = new TargetEntry();
            c.registry = e.registry;
            c.blockId = e.blockId;
            c.allMetas = e.allMetas;
            c.metas.addAll(e.metas);
            c.enabled = e.enabled;
            c.color = e.color;
            c.outline = e.outline;
            c.trueView = e.trueView;
            p.targets.add(c);
        }
        return p;
    }
}
