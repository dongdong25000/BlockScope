package com.blockscope.client.render;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.glu.GLU;

import com.blockscope.ScopeState;
import com.blockscope.client.ClientProxy;
import com.blockscope.client.scan.ScanManager;
import com.blockscope.client.scan.ScanManager.Hit;
import com.blockscope.client.xray.XrayController;
import com.blockscope.config.ScopeSettings;
import com.blockscope.selection.SelectionManager;
import com.blockscope.selection.TargetEntry;

import cpw.mods.fml.client.registry.RenderingRegistry;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.IIcon;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;

/**
 * World-space rendering for the non-destructive xray modes:
 *  - OUTLINE  : colored outlines through terrain using each block's real bounds
 *  - TRUEVIEW : real block appearance (textures/model) rendered through terrain, outline fallback
 *               for blocks that cannot be drawn by the block renderer (TESR only / no icon / render error)
 *  - XRAY     : world itself re-tessellated by the ASM hooks; here only optional name labels are drawn
 */
public class WorldOverlayRenderer {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    private final List<Label> labels = new ArrayList<Label>();
    private FloatBuffer lastModel;
    private FloatBuffer lastProj;
    private IntBuffer lastViewport;
    private boolean hasProjection;
    private volatile boolean lastFrameProjectionValid;

    private final java.util.Set<String> loggedRenderFailures = new java.util.HashSet<String>();
    private volatile int lastOutlineCount;
    private volatile int lastTrueViewCount;
    private volatile int lastFallbackCount;
    private volatile int lastTrueViewErrors;

    private static final class Label {
        final double x;
        final double y;
        final double z;
        final String text;
        final int color;

        Label(double x, double y, double z, String text, int color) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.text = text;
            this.color = color;
        }
    }

    public int lastOutlineCount() {
        return lastOutlineCount;
    }

    public int lastTrueViewCount() {
        return lastTrueViewCount;
    }

    public int lastFallbackCount() {
        return lastFallbackCount;
    }

    public int lastTrueViewErrors() {
        return lastTrueViewErrors;
    }

    public void clearState() {
        labels.clear();
        hasProjection = false;
        lastFrameProjectionValid = false;
        loggedRenderFailures.clear();
    }

    @SubscribeEvent
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        labels.clear();
        lastFrameProjectionValid = false;
        lastOutlineCount = 0;
        lastTrueViewCount = 0;
        lastFallbackCount = 0;
        lastTrueViewErrors = 0;
        XrayController ctl = XrayController.INSTANCE;
        if (!ctl.isEnabled()) {
            return;
        }
        Minecraft mc = Minecraft.func_71410_x();
        WorldClient world = mc == null ? null : mc.field_71441_e;
        EntityPlayer player = mc == null ? null : mc.field_71439_g;
        if (world == null || player == null) {
            return;
        }
        try {
            boolean outlineMode = ctl.isOutlineActive();
            boolean trueViewMode = ctl.isTrueViewActive();
            boolean labelsWanted = ScopeState.settings.showTargetNames;
            if (!outlineMode && !trueViewMode && !labelsWanted) {
                return;
            }
            ScanManager scan = ClientProxy.get().scan;
            List<Hit> hits = scan.hits();
            if (hits.isEmpty()) {
                return;
            }
            SelectionManager.Index idx = ScopeState.selection.getIndex();
            ScopeSettings s = ScopeState.settings;
            double px = player.field_70165_t;
            double py = player.field_70163_u;
            double pz = player.field_70161_v;
            double rangeSq = (double) s.scanRange * (double) s.scanRange;
            int maxTargets = s.maxRenderTargets;

            if (labelsWanted) {
                captureProjection();
            }

            List<Hit> fallbackHits = null;
            if (trueViewMode) {
                fallbackHits = new ArrayList<Hit>();
            }
            List<Hit> outlineHits = outlineMode ? new ArrayList<Hit>() : null;

            int considered = 0;
            for (int i = 0; i < hits.size() && considered < maxTargets; i++) {
                Hit h = hits.get(i);
                double dx = h.x + 0.5 - px;
                double dy = h.y + 0.5 - py;
                double dz = h.z + 0.5 - pz;
                if (dx * dx + dy * dy + dz * dz > rangeSq) {
                    continue;
                }
                TargetEntry e = idx.entryFor(h.blockId, h.meta);
                if (e == null) {
                    continue;
                }
                // stale-entry guard: chunk must still be the loaded one
                if (world.func_72964_e(h.x >> 4, h.z >> 4).func_76621_g()) {
                    continue;
                }
                considered++;
                if (labelsWanted && labels.size() < 96) {
                    addLabel(world, h, e, idx);
                }
                if (outlineMode && e.outline) {
                    outlineHits.add(h);
                } else if (trueViewMode && e.trueView) {
                    // drawTrueViewPass renders supported blocks and returns the fallback list
                    fallbackHits.add(h);
                }
            }

            if (outlineMode && outlineHits != null && !outlineHits.isEmpty()) {
                drawOutlinePass(world, outlineHits, idx, s.outlineWidth);
                lastOutlineCount = outlineHits.size();
            }
            if (trueViewMode && fallbackHits != null && !fallbackHits.isEmpty()) {
                List<Hit> fallback = drawTrueViewPass(mc, world, fallbackHits, idx, s.outlineWidth);
                if (!fallback.isEmpty()) {
                    drawOutlinePass(world, fallback, idx, s.outlineWidth);
                    lastFallbackCount = fallback.size();
                }
            }
        } catch (Throwable t) {
            LOGGER.error("[BlockScope] World overlay render failed: " + t, t);
        }
    }

    private void addLabel(WorldClient world, Hit h, TargetEntry e, SelectionManager.Index idx) {
        try {
            com.blockscope.db.BlockInfo info = com.blockscope.db.BlockDatabase.instance().byId(h.blockId);
            String name = null;
            if (info != null) {
                com.blockscope.db.Variant v = info.variantForMeta(h.meta);
                name = v != null ? v.currentName : info.displayName();
                if (info.hasMultipleVariants() && v != null) {
                    name = name + " #" + h.meta;
                }
            }
            if (name == null) {
                name = "block#" + h.blockId;
            }
            labels.add(new Label(h.x + 0.5, h.y + 1.05, h.z + 0.5, name, e.color));
        } catch (Throwable ignored) {
            // labels are cosmetic only
        }
    }

    // ---------------- mode B: outlines ----------------

    private static void pushCameraRelative() {
        // RenderWorldLast runs with the modelview already translated to camera space
        GL11.glPushMatrix();
        GL11.glTranslated(-RenderManager.field_78725_b, -RenderManager.field_78726_c, -RenderManager.field_78723_d);
    }

    private static void popCameraRelative() {
        GL11.glPopMatrix();
    }

    private static boolean validBox(AxisAlignedBB bb) {
        if (bb == null) {
            return false;
        }
        double sx = bb.field_72336_d - bb.field_72340_a;
        double sy = bb.field_72337_e - bb.field_72338_b;
        double sz = bb.field_72334_f - bb.field_72339_c;
        if (Double.isNaN(sx) || Double.isNaN(sy) || Double.isNaN(sz)) {
            return false;
        }
        if (sx < 0.001 || sy < 0.001 || sz < 0.001) {
            return false;
        }
        if (sx > 1.01 || sy > 1.01 || sz > 1.01) {
            return false;
        }
        return true;
    }

    private static AxisAlignedBB boundsOf(Block b, WorldClient world, int x, int y, int z) {
        AxisAlignedBB bb = null;
        try {
            b.func_149719_a(world, x, y, z); // setBlockBoundsBasedOnState
            bb = b.func_149668_a(world, x, y, z); // getCollisionBoundingBoxFromPool-like bounds
        } catch (Throwable t) {
            bb = null;
        }
        if (!validBox(bb)) {
            bb = AxisAlignedBB.func_72330_a(x, y, z, x + 1, y + 1, z + 1);
        }
        return bb;
    }

    private void drawOutlinePass(WorldClient world, List<Hit> list, SelectionManager.Index idx, int lineWidth) {
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_LINE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT
            | GL11.GL_CURRENT_BIT | GL11.GL_LIGHTING_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_FOG_BIT
            | GL11.GL_CULL_FACE);
        try {
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glLineWidth(Math.max(1.0f, (float) lineWidth));
            GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
            ensureTessellatorIdle(Tessellator.field_78398_a);
            pushCameraRelative();
            for (int i = 0; i < list.size(); i++) {
                Hit h = list.get(i);
                TargetEntry e = idx.entryFor(h.blockId, h.meta);
                Block b = Block.func_149729_e(h.blockId);
                if (e == null || b == null) {
                    continue;
                }
                AxisAlignedBB bb = boundsOf(b, world, h.x, h.y, h.z);
                float r = ((e.color >> 16) & 0xFF) / 255.0f;
                float g = ((e.color >> 8) & 0xFF) / 255.0f;
                float bl = (e.color & 0xFF) / 255.0f;
                GL11.glColor4f(r, g, bl, 1.0f);
                drawBox(bb.field_72340_a, bb.field_72338_b, bb.field_72339_c, bb.field_72336_d, bb.field_72337_e,
                    bb.field_72334_f);
            }
            popCameraRelative();
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static java.lang.reflect.Field tessDrawingField;

    /**
     * Forge fires RenderWorldLast while the shared Tessellator can still be inside an unfinished batch;
     * flushing it first prevents "Already tesselating!" and keeps the HUD tessellator healthy.
     */
    private static void ensureTessellatorIdle(Tessellator t) {
        try {
            if (tessDrawingField == null) {
                java.lang.reflect.Field f = Tessellator.class.getDeclaredField("field_78415_z");
                f.setAccessible(true);
                tessDrawingField = f;
            }
            if (tessDrawingField.getBoolean(t)) {
                t.func_78381_a();
            }
        } catch (Throwable ignored) {
            // if the flag cannot be read we simply try to draw; failures are caught by callers
        }
    }

    private static void drawBox(double x1, double y1, double z1, double x2, double y2, double z2) {
        Tessellator t = Tessellator.field_78398_a;
        t.func_78371_b(GL11.GL_LINES);
        // bottom
        t.func_78377_a(x1, y1, z1);
        t.func_78377_a(x2, y1, z1);
        t.func_78377_a(x2, y1, z1);
        t.func_78377_a(x2, y1, z2);
        t.func_78377_a(x2, y1, z2);
        t.func_78377_a(x1, y1, z2);
        t.func_78377_a(x1, y1, z2);
        t.func_78377_a(x1, y1, z1);
        // top
        t.func_78377_a(x1, y2, z1);
        t.func_78377_a(x2, y2, z1);
        t.func_78377_a(x2, y2, z1);
        t.func_78377_a(x2, y2, z2);
        t.func_78377_a(x2, y2, z2);
        t.func_78377_a(x1, y2, z2);
        t.func_78377_a(x1, y2, z2);
        t.func_78377_a(x1, y2, z1);
        // verticals
        t.func_78377_a(x1, y1, z1);
        t.func_78377_a(x1, y2, z1);
        t.func_78377_a(x2, y1, z1);
        t.func_78377_a(x2, y2, z1);
        t.func_78377_a(x2, y1, z2);
        t.func_78377_a(x2, y2, z2);
        t.func_78377_a(x1, y1, z2);
        t.func_78377_a(x1, y2, z2);
        t.func_78381_a(); // draw() and reset the batch (func_78383_c only flags brightness, does not draw)
    }

    // ---------------- mode C: true appearance ----------------

    private static boolean canTrueView(Block b, int meta) {
        int rt;
        try {
            rt = b.func_149645_b();
        } catch (Throwable t) {
            return false;
        }
        if (rt < 0) {
            return false; // TESR-only block: cannot be drawn by the block renderer
        }
        try {
            IIcon icon = b.func_149691_a(2, meta);
            if (icon == null) {
                icon = b.func_149691_a(0, meta);
            }
            if (icon == null) {
                icon = b.func_149691_a(1, meta);
            }
            if (icon == null) {
                return false;
            }
        } catch (Throwable t) {
            return false;
        }
        return true;
    }

    /** Renders real block appearances through terrain; returns hits that must be drawn as outline fallback. */
    private List<Hit> drawTrueViewPass(Minecraft mc, WorldClient world, List<Hit> candidates,
        SelectionManager.Index idx, int lineWidth) {
        List<Hit> fallback = new ArrayList<Hit>();
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT
            | GL11.GL_CURRENT_BIT | GL11.GL_LIGHTING_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_FOG_BIT
            | GL11.GL_CULL_FACE | GL11.GL_LINE_BIT);
        try {
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
            net.minecraft.client.renderer.texture.TextureManager tm = BlockPreview.textureManager(mc);
            if (tm == null) {
                return fallback;
            }
            tm.func_110577_a(TextureMap.field_110575_b);

            RenderBlocks rb = new RenderBlocks(world);
            rb.func_147753_b(true); // renderAllFaces
            rb.field_147844_c = true;
            Tessellator tess = Tessellator.field_78398_a;
            ensureTessellatorIdle(tess);
            pushCameraRelative();

            for (int i = 0; i < candidates.size(); i++) {
                Hit h = candidates.get(i);
                Block b = Block.func_149729_e(h.blockId);
                if (b == null) {
                    continue;
                }
                if (!canTrueView(b, h.meta)) {
                    fallback.add(h);
                    continue;
                }
                int rt;
                try {
                    rt = b.func_149645_b();
                } catch (Throwable t) {
                    fallback.add(h);
                    continue;
                }
                boolean drawn = false;
                boolean failed = false;
                try {
                    tess.func_78382_b(); // startDrawingQuads
                    try {
                        drawn = rb.func_147805_b(b, h.x, h.y, h.z);
                        if (!drawn) {
                            try {
                                drawn = RenderingRegistry.instance().renderWorldBlock(rb, world, h.x, h.y, h.z, b, rt);
                            } catch (Throwable t) {
                                failed = true;
                                logRenderFailure(b, "custom ISBRH", t);
                            }
                        }
                    } finally {
                        // always close the batch we opened, even if the block renderer threw
                        tess.func_78381_a();
                    }
                } catch (Throwable t) {
                    failed = true;
                    logRenderFailure(b, "renderType " + rt, t);
                    ensureTessellatorIdle(tess);
                }
                if (failed || !drawn) {
                    fallback.add(h);
                } else {
                    lastTrueViewCount++;
                }
            }
            popCameraRelative();
        } finally {
            GL11.glPopAttrib();
        }
        return fallback;
    }

    private void logRenderFailure(Block b, String phase, Throwable t) {
        lastTrueViewErrors++;
        String reg = com.blockscope.selection.BlockRegistryNames.nameOf(b);
        String key = (reg == null ? b.getClass().getName() : reg) + "/" + phase;
        synchronized (loggedRenderFailures) {
            if (loggedRenderFailures.size() < 64 && loggedRenderFailures.add(key)) {
                LOGGER.warn("[BlockScope] True View render failed for " + key + " (" + phase + "), using outline fallback: "
                    + t);
            }
        }
    }

    // ---------------- name labels ----------------

    private double lastCamX;
    private double lastCamY;
    private double lastCamZ;

    private void captureProjection() {
        try {
            lastCamX = RenderManager.field_78725_b;
            lastCamY = RenderManager.field_78726_c;
            lastCamZ = RenderManager.field_78723_d;
            FloatBuffer model = BufferUtils.createFloatBuffer(16);
            FloatBuffer proj = BufferUtils.createFloatBuffer(16);
            IntBuffer view = BufferUtils.createIntBuffer(4);
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, model);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, proj);
            GL11.glGetInteger(GL11.GL_VIEWPORT, view);
            model.flip();
            proj.flip();
            view.flip();
            lastModel = model;
            lastProj = proj;
            lastViewport = view;
            hasProjection = true;
            lastFrameProjectionValid = true;
        } catch (Throwable t) {
            hasProjection = false;
        }
    }

    @SubscribeEvent
    public void onRenderOverlayPost(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        if (!lastFrameProjectionValid || labels.isEmpty() || !hasProjection) {
            return;
        }
        try {
            Minecraft mc = Minecraft.func_71410_x();
            FontRenderer fr = mc.field_71466_p;
            ScaledResolution sr = new ScaledResolution(mc, mc.field_71443_c, mc.field_71440_d);
            int scale = sr.func_78325_e();
            if (scale <= 0) {
                scale = 1;
            }
            FloatBuffer win = BufferUtils.createFloatBuffer(3);
            GL11.glPushMatrix();
            GL11.glLoadIdentity();
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPushMatrix();
            GL11.glLoadIdentity();
            GLU.gluOrtho2D(0, sr.func_78326_a(), sr.func_78328_b(), 0);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
            for (int i = 0; i < labels.size(); i++) {
                Label l = labels.get(i);
                win.clear();
                boolean ok = GLU.gluProject((float) (l.x - lastCamX), (float) (l.y - lastCamY), (float) (l.z - lastCamZ),
                    lastModel, lastProj, lastViewport, win);
                if (!ok) {
                    continue;
                }
                float wz = win.get(2);
                if (wz < 0.0f || wz > 1.0f) {
                    continue;
                }
                int sx = (int) (win.get(0) / scale);
                int sy = (int) ((mc.field_71440_d - win.get(1)) / scale);
                int tw = com.blockscope.client.gui.UiFont.width(fr, l.text);
                int bx = sx - tw / 2;
                int by = sy - 10;
                com.blockscope.client.gui.UiFont.draw(fr, l.text, bx, by, 0xFFFFFF);
            }
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPopMatrix();
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPopMatrix();
        } catch (Throwable t) {
            // labels are cosmetic; never break HUD rendering
        }
    }
}
