package com.blockscope.selection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;

/** Runtime selection of xray targets plus favorites. Registry name is the stable identity. */
public class SelectionManager {
    private final LinkedHashMap<String, TargetEntry> targets = new LinkedHashMap<String, TargetEntry>();
    private final LinkedHashSet<String> favorites = new LinkedHashSet<String>();
    private final List<Runnable> listeners = new ArrayList<Runnable>();
    private volatile Index index = new Index(new ArrayList<TargetEntry>(0));
    private int revision;

    public static final class Index {
        private final TargetEntry[] byId = new TargetEntry[4096];
        private final int count;

        Index(List<TargetEntry> entries) {
            int n = 0;
            for (TargetEntry e : entries) {
                if (e == null || e.blockId < 0 || e.blockId >= byId.length) {
                    continue;
                }
                byId[e.blockId] = e;
                n++;
            }
            this.count = n;
        }

        public TargetEntry entryFor(int blockId, int meta) {
            if (blockId < 0 || blockId >= byId.length) {
                return null;
            }
            TargetEntry e = byId[blockId];
            if (e == null || !e.hasAnyMeta()) {
                return null;
            }
            return e.enabled && e.matchesMeta(meta) ? e : null;
        }

        /** Entry that covers this block id regardless of enabled flag / metadata. */
        public TargetEntry entryForBlock(int blockId) {
            if (blockId < 0 || blockId >= byId.length) {
                return null;
            }
            return byId[blockId];
        }

        public boolean hasBlock(int blockId) {
            TargetEntry e = entryForBlock(blockId);
            return e != null && e.enabled && e.hasAnyMeta();
        }

        public TargetEntry[] array() {
            return byId;
        }

        public int count() {
            return count;
        }
    }

    public void addListener(Runnable r) {
        if (r != null && !listeners.contains(r)) {
            listeners.add(r);
        }
    }

    public void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private void fireChanged() {
        revision++;
        refreshIndex();
        for (Runnable r : new ArrayList<Runnable>(listeners)) {
            try {
                r.run();
            } catch (Throwable t) {
                // listeners must never break selection edits
            }
        }
    }

    public int getRevision() {
        return revision;
    }

    public Index getIndex() {
        return index;
    }

    public TargetEntry get(String registry) {
        return registry == null ? null : targets.get(registry);
    }

    public TargetEntry getForBlock(Block block) {
        if (block == null) {
            return null;
        }
        TargetEntry e = index.entryForBlock(Block.func_149682_b(block));
        if (e != null) {
            return e;
        }
        String name = BlockRegistryNames.nameOf(block);
        return name == null ? null : targets.get(name);
    }

    public boolean isSelected(String registry) {
        return registry != null && targets.containsKey(registry);
    }

    public Collection<TargetEntry> entries() {
        return targets.values();
    }

    public int size() {
        return targets.size();
    }

    public TargetEntry put(String registry, int blockId, boolean allMetas, int color) {
        TargetEntry e = targets.get(registry);
        if (e == null) {
            e = new TargetEntry(registry, blockId, allMetas, color);
            targets.put(registry, e);
        } else {
            e.blockId = blockId;
            e.allMetas = allMetas;
        }
        fireChanged();
        return e;
    }

    public void putRaw(TargetEntry e) {
        if (e == null || e.registry == null || e.registry.isEmpty()) {
            return;
        }
        targets.put(e.registry, e);
    }

    /** Replaces the complete target list (profile load / restore default). */
    public void replaceAll(Collection<TargetEntry> entries) {
        targets.clear();
        if (entries != null) {
            for (TargetEntry e : entries) {
                if (e != null && e.registry != null && !e.registry.isEmpty()) {
                    targets.put(e.registry, e);
                }
            }
        }
        fireChanged();
    }

    public boolean remove(String registry) {
        if (targets.remove(registry) != null) {
            fireChanged();
            return true;
        }
        return false;
    }

    public void clear() {
        if (!targets.isEmpty()) {
            targets.clear();
            fireChanged();
        }
    }

    public void setAllEnabled(boolean enabled) {
        boolean changed = false;
        for (TargetEntry e : targets.values()) {
            if (e.enabled != enabled) {
                e.enabled = enabled;
                changed = true;
            }
        }
        if (changed) {
            fireChanged();
        }
    }

    /** Selection edit from the GUI: whole block <-> explicit meta subset. */
    public void toggleParent(String registry, int blockId, boolean partiallySelected, int defaultColor) {
        TargetEntry e = targets.get(registry);
        if (e == null) {
            put(registry, blockId, true, defaultColor);
            return;
        }
        if (e.allMetas) {
            targets.remove(registry);
        } else {
            // partial or single -> recover whole-block selection
            e.allMetas = true;
            e.metas.clear();
            fireChanged();
            return;
        }
        fireChanged();
    }

    public void toggleVariant(String registry, int blockId, int meta, List<Integer> validMetas, int defaultColor) {
        TargetEntry e = targets.get(registry);
        if (e == null) {
            e = new TargetEntry(registry, blockId, false, defaultColor);
            e.metas.add(Integer.valueOf(meta));
            targets.put(registry, e);
            fireChanged();
            return;
        }
        if (e.allMetas) {
            e.allMetas = false;
            e.metas.clear();
            if (validMetas != null && !validMetas.isEmpty()) {
                for (Integer m : validMetas) {
                    if (m.intValue() != meta) {
                        e.metas.add(m);
                    }
                }
            }
        } else {
            Integer key = Integer.valueOf(meta);
            if (!e.metas.remove(key)) {
                e.metas.add(key);
            }
            if (validMetas != null && !validMetas.isEmpty() && e.metas.containsAll(validMetas)) {
                e.allMetas = true;
                e.metas.clear();
            }
        }
        if (!e.allMetas && e.metas.isEmpty()) {
            targets.remove(registry);
        }
        fireChanged();
    }

    /** Selection state of a parent: 0 = none, 1 = partial, 2 = all. */
    public int parentState(String registry, List<Integer> validMetas) {
        TargetEntry e = targets.get(registry);
        if (e == null) {
            return 0;
        }
        if (e.allMetas) {
            return 2;
        }
        if (validMetas == null || validMetas.isEmpty()) {
            return e.hasAnyMeta() ? 2 : 0;
        }
        int have = 0;
        for (Integer m : validMetas) {
            if (e.metas.contains(m)) {
                have++;
            }
        }
        if (have <= 0) {
            return 0;
        }
        return have >= validMetas.size() ? 2 : 1;
    }

    public boolean variantSelected(String registry, int meta) {
        TargetEntry e = targets.get(registry);
        return e != null && e.matchesMeta(meta);
    }

    public void notifyMutated() {
        fireChanged();
    }

    /** Resolves block ids for registry names (used after world/registry available). */
    public void refreshIndex() {
        for (TargetEntry e : targets.values()) {
            if (e.blockId < 0 || Block.func_149729_e(e.blockId) == null) {
                Block b = Block.func_149684_b(e.registry);
                e.blockId = b == null ? -1 : Block.func_149682_b(b);
            }
        }
        index = new Index(new ArrayList<TargetEntry>(targets.values()));
    }

    /** Snapshot for persistence. */
    public List<TargetEntry> snapshot() {
        return new ArrayList<TargetEntry>(targets.values());
    }

    // ---- favorites ----

    public boolean isFavorite(String registry) {
        return registry != null && favorites.contains(registry);
    }

    public void toggleFavorite(String registry) {
        if (registry == null) {
            return;
        }
        if (!favorites.remove(registry)) {
            favorites.add(registry);
        }
        fireChanged();
    }

    public LinkedHashSet<String> getFavorites() {
        return favorites;
    }

    public void setFavorites(Collection<String> list) {
        favorites.clear();
        if (list != null) {
            for (String s : list) {
                if (s != null && !s.isEmpty()) {
                    favorites.add(s);
                }
            }
        }
    }

    public Map<String, TargetEntry> asMap() {
        return new LinkedHashMap<String, TargetEntry>(targets);
    }
}
