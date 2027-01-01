package com.blockscope.client.xray;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.blockscope.ScopeState;
import com.blockscope.config.ScopeSettings;
import com.blockscope.core.BlockScopeTransformer;
import com.blockscope.selection.SelectionManager;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.world.World;

/**
 * Owns the active xray mode and keeps the three modes' runtime state in sync.
 * Mode A (Traditional X-Ray) additionally requires the ASM hooks; a failed switch
 * is rolled back, logged, and chunk renderers are rebuilt so nothing is left half-applied.
 */
public class XrayController {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");
    public static final XrayController INSTANCE = new XrayController();

    private volatile boolean enabled;
    private volatile String mode = ScopeSettings.MODE_OUTLINE;
    private volatile boolean lastXrayOn;
    private volatile String lastError = "";
    private volatile boolean optifineChecked;
    private volatile boolean optifinePresent;
    private final List<Runnable> listeners = new ArrayList<Runnable>();
    private boolean started;

    private XrayController() {
    }

    public static String modeLabel(String m) {
        if (ScopeSettings.MODE_XRAY.equals(m)) {
            return "传统透视 X-Ray";
        }
        if (ScopeSettings.MODE_OUTLINE.equals(m)) {
            return "轮廓高亮 Outline";
        }
        if (ScopeSettings.MODE_TRUEVIEW.equals(m)) {
            return "真实外观透视 True View";
        }
        return String.valueOf(m);
    }

    public static boolean validMode(String m) {
        return ScopeSettings.MODE_XRAY.equals(m) || ScopeSettings.MODE_OUTLINE.equals(m)
            || ScopeSettings.MODE_TRUEVIEW.equals(m);
    }

    /** Called once on client init (after settings/selection loaded). Never auto-enables mode A. */
    public synchronized void init() {
        if (started) {
            return;
        }
        started = true;
        ScopeSettings s = ScopeState.settings;
        enabled = s.enabled;
        mode = validMode(s.mode) ? s.mode : ScopeSettings.MODE_OUTLINE;
        if (enabled && ScopeSettings.MODE_XRAY.equals(mode)) {
            String reason = xrayUnavailableReason();
            if (reason != null) {
                lastError = reason;
                LOGGER.error("[BlockScope] Traditional X-Ray unavailable at startup (" + reason + "); keeping it off.");
                enabled = false;
                s.enabled = false;
            }
        }
        ScopeState.selection.addListener(new Runnable() {
            @Override
            public void run() {
                onSelectionChanged();
            }
        });
        try {
            syncRuntime(false);
        } catch (Throwable t) {
            LOGGER.error("[BlockScope] Failed to initialise xray runtime: " + t, t);
            enabled = false;
            mode = ScopeSettings.MODE_OUTLINE;
        }
        detectOptiFine();
    }

    private void detectOptiFine() {
        if (optifineChecked) {
            return;
        }
        optifineChecked = true;
        boolean found = false;
        try {
            List<?> mods = Loader.instance().getActiveModList();
            for (Object o : mods) {
                if (o instanceof ModContainer) {
                    ModContainer c = (ModContainer) o;
                    String id = c.getModId() == null ? "" : c.getModId().toLowerCase();
                    String name = c.getName() == null ? "" : c.getName().toLowerCase();
                    if (id.contains("optifine") || name.contains("optifine")) {
                        found = true;
                    }
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
        if (!found) {
            try {
                Class.forName("optifine.OptiFineForgeTweaker", false, XrayController.class.getClassLoader());
                found = true;
            } catch (Throwable ignored) {
                // not installed
            }
        }
        optifinePresent = found;
        if (found) {
            LOGGER.warn("[BlockScope] OptiFine detected. Traditional X-Ray depends on RenderBlocks/TESR hooks; "
                + "if OptiFine alters those classes the mode will refuse to start instead of faking. "
                + "Compat switch (optifineCompat)=" + ScopeState.settings.optifineCompat);
        }
    }

    public boolean isOptiFinePresent() {
        detectOptiFine();
        return optifinePresent;
    }

    private String xrayUnavailableReason() {
        if (!BlockScopeTransformer.isCoreXrayReady()) {
            String f = BlockScopeTransformer.getLastFailure();
            return "传统透视核心 ASM 钩子未生效 (renderBlocks=" + BlockScopeTransformer.isRenderBlocksHooked()
                + ", shouldSideBeRendered=" + BlockScopeTransformer.isSideRenderedHooked()
                + ", tesr=" + BlockScopeTransformer.isTileEntityHooked()
                + (f == null || f.isEmpty() ? "" : ", 原因: " + f) + ")";
        }
        detectOptiFine();
        if (optifinePresent && !ScopeState.settings.optifineCompat) {
            return "检测到 OptiFine 且兼容开关 optifineCompat 已关闭，传统透视被禁用";
        }
        return null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getMode() {
        return mode;
    }

    public String getLastError() {
        return lastError;
    }

    public boolean isXrayActive() {
        return enabled && ScopeSettings.MODE_XRAY.equals(mode);
    }

    public boolean isOutlineActive() {
        return enabled && ScopeSettings.MODE_OUTLINE.equals(mode);
    }

    public boolean isTrueViewActive() {
        return enabled && ScopeSettings.MODE_TRUEVIEW.equals(mode);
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
        for (Runnable r : new ArrayList<Runnable>(listeners)) {
            try {
                r.run();
            } catch (Throwable t) {
                LOGGER.warn("[BlockScope] xray listener failed: " + t);
            }
        }
    }

    /** Applies a new on/off + mode state atomically. Returns false (previous state kept) on failure. */
    public synchronized boolean apply(boolean enable, String newMode) {
        if (newMode != null && !newMode.isEmpty() && !validMode(newMode)) {
            lastError = "无效的透视模式: " + newMode;
            LOGGER.error("[BlockScope] Mode switch rejected: " + lastError);
            return false;
        }
        String m = validMode(newMode) ? newMode : mode;
        boolean prevEnabled = enabled;
        String prevMode = mode;
        if (enable && ScopeSettings.MODE_XRAY.equals(m)) {
            String reason = xrayUnavailableReason();
            if (reason != null) {
                lastError = reason;
                LOGGER.error("[BlockScope] Mode switch to Traditional X-Ray refused: " + reason);
                try {
                    syncRuntime(true);
                } catch (Throwable t) {
                    LOGGER.error("[BlockScope] Restore after refused switch failed: " + t, t);
                }
                fireChanged();
                return false;
            }
        }
        try {
            enabled = enable;
            mode = m;
            ScopeState.settings.enabled = enable;
            ScopeState.settings.mode = m;
            lastError = "";
            syncRuntime(true);
            ScopeState.settings.save(com.blockscope.config.ScopeConfig.settingsFile());
            fireChanged();
            return true;
        } catch (Throwable t) {
            LOGGER.error("[BlockScope] Mode switch failed (" + enable + "/" + m + "), restoring render state: " + t, t);
            lastError = "模式切换失败，已恢复原渲染状态: " + t;
            enabled = prevEnabled;
            mode = prevMode;
            ScopeState.settings.enabled = prevEnabled;
            ScopeState.settings.mode = prevMode;
            try {
                syncRuntime(true);
            } catch (Throwable t2) {
                LOGGER.error("[BlockScope] Failed to restore render state after switch failure: " + t2, t2);
            }
            fireChanged();
            return false;
        }
    }

    public boolean setEnabled(boolean enable) {
        return apply(enable, mode);
    }

    public boolean toggle() {
        return apply(!enabled, mode);
    }

    public boolean setMode(String m) {
        return apply(enabled, m);
    }

    /** Cycles X-Ray -> Outline -> True View -> X-Ray. Always enables. */
    public boolean cycleMode() {
        String next;
        if (ScopeSettings.MODE_XRAY.equals(mode)) {
            next = ScopeSettings.MODE_OUTLINE;
        } else if (ScopeSettings.MODE_OUTLINE.equals(mode)) {
            next = ScopeSettings.MODE_TRUEVIEW;
        } else {
            next = ScopeSettings.MODE_XRAY;
        }
        return apply(true, next);
    }

    /** Re-syncs hooks/index (e.g. after a profile load changed targets or settings). */
    public synchronized void refreshRuntime() {
        try {
            boolean wantXray = enabled && ScopeSettings.MODE_XRAY.equals(mode);
            if (wantXray && !BlockScopeTransformer.isCoreXrayReady()) {
                String reason = xrayUnavailableReason();
                lastError = reason;
                LOGGER.error("[BlockScope] Disabling Traditional X-Ray: " + reason);
                enabled = false;
                ScopeState.settings.enabled = false;
                fireChanged();
            }
            syncRuntime(true);
        } catch (Throwable t) {
            LOGGER.error("[BlockScope] refreshRuntime failed: " + t, t);
        }
    }

    private void onSelectionChanged() {
        try {
            boolean xrayOn = isXrayActive();
            XrayRuntimeHooks.set(xrayOn, ScopeState.selection.getIndex());
            if (xrayOn) {
                markAllChunksDirty();
            }
        } catch (Throwable t) {
            LOGGER.warn("[BlockScope] Selection sync failed: " + t);
        }
        fireChanged();
    }

    private void syncRuntime(boolean rebuildChunks) {
        boolean xrayOn = enabled && ScopeSettings.MODE_XRAY.equals(mode);
        if (xrayOn && !BlockScopeTransformer.isCoreXrayReady()) {
            // should have been prevented earlier; never pretend mode A works
            throw new IllegalStateException("Traditional X-Ray hooks are not installed");
        }
        XrayRuntimeHooks.set(xrayOn, ScopeState.selection.getIndex());
        if (rebuildChunks && (xrayOn || lastXrayOn)) {
            markAllChunksDirty();
        }
        lastXrayOn = xrayOn;
        if (ScopeState.settings.debug) {
            LOGGER.info("[BlockScope] Runtime synced: enabled=" + enabled + ", mode=" + mode + ", xrayHooks=" + xrayOn);
        }
    }

    /** Marks every loaded chunk renderer dirty so the world is re-tessellated (vanilla also rebuilds slowly). */
    public boolean markAllChunksDirty() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71438_f == null) {
            return true; // no world: nothing to rebuild
        }
        RenderGlobal rg = mc.field_71438_f;
        try {
            WorldRenderer[] arr = findWorldRendererArray(rg);
            if (arr != null) {
                List<WorldRenderer> loaded = new ArrayList<WorldRenderer>();
                final World world = mc.field_71441_e;
                final net.minecraft.world.chunk.IChunkProvider cp = world == null ? null : world.func_72863_F();
                final net.minecraft.world.chunk.Chunk blank = blankChunk(cp);
                final double px = mc.field_71439_g == null ? 0 : mc.field_71439_g.field_70165_t;
                final double py = mc.field_71439_g == null ? 0 : mc.field_71439_g.field_70169_q;
                final double pz = mc.field_71439_g == null ? 0 : mc.field_71439_g.field_70161_v;
                for (int i = 0; i < arr.length; i++) {
                    WorldRenderer wr = arr[i];
                    if (wr == null) {
                        continue;
                    }
                    // the array is pre-allocated for every possible chunk; only touch chunks that exist in the world
                    if (cp != null && !isChunkLoaded(cp, blank, wr)) {
                        continue;
                    }
                    wr.field_78939_q = true;
                    loaded.add(wr);
                }
                java.util.Collections.sort(loaded, new java.util.Comparator<WorldRenderer>() {
                    @Override
                    public int compare(WorldRenderer a, WorldRenderer b) {
                        return Double.compare(distSq(a, px, py, pz), distSq(b, px, py, pz));
                    }
                });
                rebuildQueue.clear();
                rebuildQueue.addAll(loaded);
                LOGGER.info("[BlockScope] Queued " + loaded.size() + " loaded chunk renderers for rebuild (slots="
                    + arr.length + ").");
                return true;
            }
        } catch (Throwable t) {
            LOGGER.warn("[BlockScope] Could not flag WorldRenderers directly: " + t);
        }
        try {
            rg.func_72712_a(); // reloadRenderers() fallback
            return true;
        } catch (Throwable t) {
            LOGGER.error("[BlockScope] Failed to rebuild chunk renderers: " + t, t);
            return false;
        }
    }

    private static double distSq(WorldRenderer wr, double px, double py, double pz) {
        double dx = wr.field_78923_c + 8 - px;
        double dy = wr.field_78920_d + 8 - py;
        double dz = wr.field_78921_e + 8 - pz;
        return dx * dx + dy * dy + dz * dz;
    }

    private final java.util.ArrayDeque<WorldRenderer> rebuildQueue = new java.util.ArrayDeque<WorldRenderer>();

    /**
     * Rebuilds a few queued chunks per client tick (nearest first) so a mode switch restores the
     * world within a few frames instead of waiting for vanilla's 2-chunks-per-frame budget across
     * 10k pre-allocated renderer slots. Called on the client thread before rendering.
     */
    public void tickRebuildQueue() {
        if (rebuildQueue.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71441_e == null || mc.field_71439_g == null || mc.field_71438_f == null) {
            rebuildQueue.clear();
            return;
        }
        World world = mc.field_71441_e;
        net.minecraft.world.chunk.IChunkProvider cp = world.func_72863_F();
        net.minecraft.world.chunk.Chunk blank = blankChunk(cp);
        long deadline = System.nanoTime() + 25L * 1000L * 1000L;
        int processed = 0;
        while (processed < 128 && !rebuildQueue.isEmpty()) {
            if (processed > 0 && System.nanoTime() > deadline) {
                break;
            }
            WorldRenderer wr = rebuildQueue.pollFirst();
            if (wr == null || !wr.field_78939_q) {
                continue;
            }
            if (cp != null && !isChunkLoaded(cp, blank, wr)) {
                continue;
            }
            try {
                wr.func_147892_a(mc.field_71439_g);
                wr.field_78939_q = false;
            } catch (Throwable t) {
                // leave the vanilla dirty flag set so the chunk is still rebuilt by RenderGlobal later
                LOGGER.warn("[BlockScope] Immediate chunk rebuild failed, leaving it to vanilla: " + t);
            }
            processed++;
        }
    }

    public void clearRebuildQueue() {
        rebuildQueue.clear();
    }

    public int pendingRebuildCount() {
        return rebuildQueue.size();
    }

    /**
     * 1.7.10's client chunk provider reports chunkExists()==true for every coordinate and returns a
     * shared blank chunk for missing ones, so the blank instance is the only reliable "not loaded" marker.
     */
    private static net.minecraft.world.chunk.Chunk blankChunk(net.minecraft.world.chunk.IChunkProvider cp) {
        if (cp == null) {
            return null;
        }
        try {
            return cp.func_73154_d(999999, 999999);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isChunkLoaded(net.minecraft.world.chunk.IChunkProvider cp,
        net.minecraft.world.chunk.Chunk blank, WorldRenderer wr) {
        try {
            net.minecraft.world.chunk.Chunk c = cp.func_73154_d(wr.field_78923_c >> 4, wr.field_78921_e >> 4);
            return c != null && c != blank;
        } catch (Throwable t) {
            return false;
        }
    }

    private static WorldRenderer[] findWorldRendererArray(RenderGlobal rg) throws Exception {
        Field[] fields = RenderGlobal.class.getDeclaredFields();
        for (int i = 0; i < fields.length; i++) {
            Field f = fields[i];
            if (f.getType() == WorldRenderer[].class) {
                f.setAccessible(true);
                return (WorldRenderer[]) f.get(rg);
            }
        }
        return null;
    }

    /** Diagnostic snapshot for GUI/debug/harness. */
    public String statusLine() {
        return "enabled=" + enabled + ", mode=" + mode + ", hooks(renderBlocks="
            + BlockScopeTransformer.isRenderBlocksHooked() + ", side=" + BlockScopeTransformer.isSideRenderedHooked()
            + ", tesr=" + BlockScopeTransformer.isTileEntityHooked() + "), optifine=" + isOptiFinePresent()
            + (lastError.isEmpty() ? "" : ", lastError=" + lastError);
    }
}
