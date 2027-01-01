package com.blockscope.selection;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * A selected target block. Identified by registry name (stable across sessions);
 * the numeric block id is resolved at runtime. A target either covers every valid
 * metadata variant ("whole block") or an explicit subset of metas.
 */
public class TargetEntry {
    public String registry = "";
    public transient int blockId = -1;
    public boolean allMetas = true;
    public LinkedHashSet<Integer> metas = new LinkedHashSet<Integer>();
    public boolean enabled = true;
    public int color = 0x00E5FF;
    public boolean outline = true;
    public boolean trueView = true;

    public TargetEntry() {
    }

    public TargetEntry(String registry, int blockId, boolean allMetas, int color) {
        this.registry = registry;
        this.blockId = blockId;
        this.allMetas = allMetas;
        this.color = color;
    }

    public boolean matchesMeta(int meta) {
        return allMetas || metas.contains(Integer.valueOf(meta));
    }

    public boolean selectMeta(int meta) {
        return allMetas || metas.add(Integer.valueOf(meta));
    }

    public boolean hasAnyMeta() {
        return allMetas || !metas.isEmpty();
    }

    public List<Integer> sortedMetas() {
        List<Integer> list = new ArrayList<Integer>(metas);
        java.util.Collections.sort(list);
        return list;
    }
}
