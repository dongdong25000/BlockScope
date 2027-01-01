package com.blockscope.client.scan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.blockscope.ScopeState;
import com.blockscope.config.ScopeSettings;
import com.blockscope.selection.SelectionManager;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

/**
 * Client-side target scan manager.
 *  - reads only chunks that are already loaded on the client (never forces a chunk load)
 *  - caches per-chunk hits, rescans only when needed (chunk load/unload/reload, periodic sweep,
 *    target or range change) and spreads work over ticks with a small time budget
 *  - caches are cleared when xray is switched off or the world is unloaded/changed
 */
public class ScanManager {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    public static final class Hit {
        public final int x;
        public final int y;
        public final int z;
        public final int blockId;
        public final int meta;

        Hit(int x, int y, int z, int blockId, int meta) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.blockId = blockId;
            this.meta = meta;
        }
    }

    private static final class ChunkEntry {
        final int cx;
        final int cz;
        final Chunk chunk;
        final List<Hit> hits;

        ChunkEntry(int cx, int cz, Chunk chunk, List<Hit> hits) {
            this.cx = cx;
            this.cz = cz;
            this.chunk = chunk;
            this.hits = hits;
        }
    }

    private final Map<Long, ChunkEntry> cache = new LinkedHashMap<Long, ChunkEntry>();
    private final ArrayDeque<Long> pending = new ArrayDeque<Long>();
    private final java.util.HashSet<Long> pendingSet = new java.util.HashSet<Long>();
    private List<Hit> hitsView = Collections.emptyList();
    private boolean viewDirty = true;

    private World lastWorld;
    private int lastSelectionRevision = -1;
    private int lastRange = -1;
    private boolean criteriaDirty = true;
    private boolean wasEnabled;
    private int lastChunkX = Integer.MIN_VALUE;
    private int lastChunkZ = Integer.MIN_VALUE;
    private long ticks;
    private long lastSweepTick = Long.MIN_VALUE / 2;

    public volatile boolean enabledHook = true;
    private volatile int hitCount;
    private volatile int scannedChunks;
    private volatile int pendingCount;
    private volatile long lastPassNanos;
    private volatile long totalScanNanos;
    private volatile int passCount;
    private volatile int rescanRequests;
    private volatile String lastResetReason = "";

    private static long key(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    public List<Hit> hits() {
        if (viewDirty) {
            rebuildView();
        }
        return hitsView;
    }

    private void rebuildView() {
        viewDirty = false;
        if (cache.isEmpty()) {
            hitsView = Collections.emptyList();
            hitCount = 0;
            scannedChunks = 0;
            return;
        }
        List<Hit> all = new ArrayList<Hit>(hitCount > 0 ? hitCount : 64);
        for (ChunkEntry ce : cache.values()) {
            if (!ce.hits.isEmpty()) {
                all.addAll(ce.hits);
            }
        }
        hitsView = all;
        hitCount = all.size();
        scannedChunks = cache.size();
    }

    public long lastPassNanos() {
        return lastPassNanos;
    }

    public long totalScanNanos() {
        return totalScanNanos;
    }

    public int passCount() {
        return passCount;
    }

    public int pendingCount() {
        return pendingCount;
    }

    public int rescanRequests() {
        return rescanRequests;
    }

    public String lastResetReason() {
        return lastResetReason;
    }

    // ---------------- lifecycle / events ----------------

    public void clear(String reason) {
        if (!cache.isEmpty() || !pending.isEmpty()) {
            LOGGER.info("[BlockScope] Scan cache cleared (" + reason + "): " + cache.size() + " chunks, "
                + pending.size() + " pending.");
        }
        lastResetReason = reason == null ? "" : reason;
        cache.clear();
        pending.clear();
        pendingSet.clear();
        viewDirty = true;
        pendingCount = 0;
        hitCount = 0;
        scannedChunks = 0;
    }

    /** Called when selection targets or scan range changed. */
    public void markCriteriaDirty() {
        criteriaDirty = true;
    }

    public void onChunkUnload(int cx, int cz) {
        long k = key(cx, cz);
        if (cache.remove(k) != null) {
            viewDirty = true;
        }
        pendingSet.remove(k);
    }

    public void onChunkLoad(int cx, int cz) {
        // sweep will enqueue it within rescanIntervalTicks; nothing else needed here
    }

    public void onWorldUnloaded() {
        clear("world unload");
        lastWorld = null;
        lastChunkX = Integer.MIN_VALUE;
        lastChunkZ = Integer.MIN_VALUE;
    }

    // ---------------- ticking ----------------

    public void tick(Minecraft mc) {
        WorldClient world = mc.field_71441_e;
        EntityPlayer player = mc.field_71439_g;
        if (world == null || player == null) {
            if (lastWorld != null) {
                clear("world exit");
                lastWorld = null;
                lastChunkX = Integer.MIN_VALUE;
                lastChunkZ = Integer.MIN_VALUE;
            }
            return;
        }
        if (world != lastWorld) {
            boolean hadOld = lastWorld != null;
            clear(hadOld ? "world changed" : "world entered");
            lastWorld = world;
            lastChunkX = Integer.MIN_VALUE;
            lastChunkZ = Integer.MIN_VALUE;
            lastSweepTick = Long.MIN_VALUE / 2;
            criteriaDirty = true;
            lastSelectionRevision = -1;
            lastRange = -1;
        }
        if (!enabledHook) {
            wasEnabled = false;
            if (!cache.isEmpty() || !pending.isEmpty()) {
                clear("xray disabled");
            }
            return;
        }
        if (!wasEnabled) {
            wasEnabled = true;
            criteriaDirty = true; // fresh scan whenever xray is (re)enabled
        }
        ScopeSettings s = ScopeState.settings;
        SelectionManager sel = ScopeState.selection;
        int rev = sel.getRevision();
        int range = s.scanRange;
        if (rev != lastSelectionRevision || range != lastRange) {
            lastSelectionRevision = rev;
            lastRange = range;
            criteriaDirty = true;
        }
        if (criteriaDirty) {
            criteriaDirty = false;
            clear("targets/range changed");
            rescanRequests++;
            lastChunkX = Integer.MIN_VALUE; // force enqueue pass below
            lastSweepTick = ticks; // enqueue pass happens via chunk-change branch
            pending.clear();
            pendingSet.clear();
        }
        ticks++;

        int pcx = MathHelper.func_76128_c(player.field_70165_t) >> 4;
        int pcz = MathHelper.func_76128_c(player.field_70161_v) >> 4;
        if (pcx != lastChunkX || pcz != lastChunkZ) {
            lastChunkX = pcx;
            lastChunkZ = pcz;
            enqueueInRange(world, player, range, false);
        }
        if (ticks - lastSweepTick >= s.rescanIntervalTicks) {
            lastSweepTick = ticks;
            enqueueInRange(world, player, range, true);
        }
        if (!pending.isEmpty()) {
            processPending(world, player, sel.getIndex(), range);
        } else if (viewDirty) {
            rebuildView();
        }
    }

    /** Enqueues loaded chunks inside the scan range. If sweepAll=false only chunks missing from cache. */
    private void enqueueInRange(WorldClient world, EntityPlayer player, int range, boolean sweepAll) {
        double rangeSq = (double) range * (double) range;
        int minCx = MathHelper.func_76128_c(player.field_70165_t - range) >> 4;
        int maxCx = MathHelper.func_76128_c(player.field_70165_t + range) >> 4;
        int minCz = MathHelper.func_76128_c(player.field_70161_v - range) >> 4;
        int maxCz = MathHelper.func_76128_c(player.field_70161_v + range) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!chunkTouchesRange(cx, cz, player.field_70165_t, player.field_70161_v, rangeSq)) {
                    continue;
                }
                Chunk c = world.func_72964_e(cx, cz);
                if (c == null || c.func_76621_g()) {
                    continue; // not loaded on client: never force-load
                }
                long k = key(cx, cz);
                if (pendingSet.contains(k)) {
                    continue;
                }
                if (!sweepAll) {
                    ChunkEntry ce = cache.get(k);
                    if (ce != null && ce.chunk == c) {
                        continue;
                    }
                }
                pending.addLast(k);
                pendingSet.add(k);
            }
        }
        pendingCount = pending.size();
    }

    private static boolean chunkTouchesRange(int cx, int cz, double px, double pz, double rangeSq) {
        double minX = cx * 16.0;
        double minZ = cz * 16.0;
        double dx = px < minX ? minX - px : (px > minX + 16.0 ? px - (minX + 16.0) : 0.0);
        double dz = pz < minZ ? minZ - pz : (pz > minZ + 16.0 ? pz - (minZ + 16.0) : 0.0);
        return dx * dx + dz * dz <= rangeSq;
    }

    private void processPending(WorldClient world, EntityPlayer player, SelectionManager.Index idx, int range) {
        long start = System.nanoTime();
        long budget = 3_000_000L; // 3 ms per tick
        double rangeSq = (double) range * (double) range;
        int processed = 0;
        while (!pending.isEmpty()) {
            long now = System.nanoTime();
            if (processed > 0 && now - start >= budget) {
                break;
            }
            long k = pending.pollFirst();
            pendingSet.remove(k);
            int cx = (int) (k >> 32);
            int cz = (int) k;
            if (!chunkTouchesRange(cx, cz, player.field_70165_t, player.field_70161_v, rangeSq)) {
                cache.remove(k);
                viewDirty = true;
                continue;
            }
            Chunk chunk = world.func_72964_e(cx, cz);
            if (chunk == null || chunk.func_76621_g()) {
                cache.remove(k);
                viewDirty = true;
                continue; // unloaded since enqueue
            }
            ChunkEntry old = cache.get(k);
            if (old != null && old.chunk == chunk) {
                processed++;
                continue; // already up to date
            }
            List<Hit> hits = scanChunk(chunk, cx, cz, player, idx, rangeSq);
            cache.put(k, new ChunkEntry(cx, cz, chunk, hits));
            viewDirty = true;
            processed++;
        }
        pendingCount = pending.size();
        long elapsed = System.nanoTime() - start;
        lastPassNanos = elapsed;
        totalScanNanos += elapsed;
        passCount++;
        if (viewDirty) {
            rebuildView();
        }
    }

    private List<Hit> scanChunk(Chunk chunk, int cx, int cz, EntityPlayer player, SelectionManager.Index idx,
        double rangeSq) {
        List<Hit> hits = new ArrayList<Hit>();
        int baseX = cx << 4;
        int baseZ = cz << 4;
        int yMin = Math.max(0, MathHelper.func_76128_c(player.field_70163_u - Math.sqrt(rangeSq)));
        int yMax = Math.min(255, MathHelper.func_76128_c(player.field_70163_u + Math.sqrt(rangeSq)));
        for (int lx = 0; lx < 16; lx++) {
            int bx = baseX + lx;
            double dx = bx + 0.5 - player.field_70165_t;
            double dx2 = dx * dx;
            if (dx2 > rangeSq) {
                continue;
            }
            for (int lz = 0; lz < 16; lz++) {
                int bz = baseZ + lz;
                double dz = bz + 0.5 - player.field_70161_v;
                double hor = dx2 + dz * dz;
                if (hor > rangeSq) {
                    continue;
                }
                for (int y = yMin; y <= yMax; y++) {
                    Block block;
                    try {
                        block = chunk.func_150810_a(lx, y, lz);
                    } catch (Throwable t) {
                        continue;
                    }
                    if (block == null) {
                        continue;
                    }
                    int id;
                    try {
                        id = Block.func_149682_b(block);
                    } catch (Throwable t) {
                        continue;
                    }
                    if (id <= 0 || !idx.hasBlock(id)) {
                        continue;
                    }
                    int meta = chunk.func_76628_c(lx, y, lz);
                    if (idx.entryFor(id, meta) == null) {
                        continue;
                    }
                    double dy = y + 0.5 - player.field_70163_u;
                    if (hor + dy * dy > rangeSq) {
                        continue;
                    }
                    hits.add(new Hit(bx, y, bz, id, meta));
                }
            }
        }
        return hits;
    }

    /** Debug/summary string used by GUI status strip and test harness. */
    public String statsLine() {
        return "hits=" + hitCount + ", chunks=" + scannedChunks + ", pending=" + pending.size() + ", passes="
            + passCount + ", lastPass=" + (lastPassNanos / 1000L) + "us, total=" + (totalScanNanos / 1000000L)
            + "ms, rescans=" + rescanRequests;
    }
}
