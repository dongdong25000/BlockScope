package com.blockscope.client.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import org.lwjgl.opengl.GL11;

import com.blockscope.db.BlockInfo;
import com.blockscope.db.Variant;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.IIcon;
import net.minecraft.util.ResourceLocation;

/**
 * Block preview rendering for the GUI:
 *  - 2D: real inventory icon through vanilla RenderItem (original item renderer), with an explicit
 *        "fallback" path (atlas icon / missing icon) flagged so the GUI can show the 备用预览 marker
 *  - 3D: textured box built from the block's real icons and bounds, rotated by the caller
 *        (drag + auto-rotate). Unsupported render types / missing icons return false so the
 *        caller falls back to 2D with the 备用预览 marker.
 */
public final class BlockPreview {
    private static final RenderItem RENDER_ITEM = new RenderItem();
    private static final ResourceLocation BLOCK_ATLAS = TextureMap.field_110575_b;
    private static java.lang.reflect.Field textureManagerField;

    private BlockPreview() {
    }

    /** Resolves the vanilla TextureManager without relying on a MCP field name. */
    public static net.minecraft.client.renderer.texture.TextureManager textureManager(Minecraft mc) {
        if (mc == null) {
            return null;
        }
        try {
            if (textureManagerField == null) {
                java.lang.reflect.Field[] fields = Minecraft.class.getDeclaredFields();
                for (int i = 0; i < fields.length; i++) {
                    if (fields[i].getType() == net.minecraft.client.renderer.texture.TextureManager.class) {
                        fields[i].setAccessible(true);
                        textureManagerField = fields[i];
                        break;
                    }
                }
            }
            if (textureManagerField != null) {
                return (net.minecraft.client.renderer.texture.TextureManager) textureManagerField.get(mc);
            }
        } catch (Throwable t) {
            // fall through
        }
        return null;
    }

    // ---------------- 2D ----------------

    /** Returns true when the real item renderer drew the icon; false when the fallback path was used. */
    public static boolean render2D(BlockInfo info, Variant variant, int x, int y, int size) {
        if (info == null) {
            return false;
        }
        ItemStack stack = stackOf(variant);
        if (stack != null) {
            try {
                drawStack(stack, x, y, size);
                return true;
            } catch (Throwable t) {
                // item renderer failure: isolated fallback below
            }
        }
        drawIconFallback(info, variant != null ? variant.meta : info.defaultMeta, x, y, size);
        return false;
    }

    public static ItemStack stackOf(Variant v) {
        if (v == null || v.stack == null) {
            return null;
        }
        Object o = v.stack;
        return o instanceof ItemStack ? (ItemStack) o : null;
    }

    private static void drawStack(ItemStack stack, int x, int y, int size) {
        Minecraft mc = Minecraft.func_71410_x();
        net.minecraft.client.renderer.texture.TextureManager tm = textureManager(mc);
        if (tm == null) {
            throw new IllegalStateException("no texture manager");
        }
        float scale = size / 16.0f;
        RenderHelper.func_74520_c();
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT
            | GL11.GL_LIGHTING_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_LINE_BIT | GL11.GL_TEXTURE_BIT);
        GL11.glPushMatrix();
        try {
            GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
            GL11.glTranslatef(x, y, 0.0f);
            GL11.glScalef(scale, scale, 1.0f);
            RENDER_ITEM.func_82406_b(mc.field_71466_p, tm, stack, 0, 0);
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
            RenderHelper.func_74518_a();
        }
    }

    private static void drawIconFallback(BlockInfo info, int meta, int x, int y, int size) {
        IIcon icon = null;
        try {
            icon = info.block.func_149691_a(2, meta);
            if (icon == null) {
                icon = info.block.func_149691_a(0, meta);
            }
            if (icon == null) {
                icon = info.block.func_149691_a(1, meta);
            }
        } catch (Throwable t) {
            icon = null;
        }
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT
            | GL11.GL_LIGHTING_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        try {
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
            Minecraft mc = Minecraft.func_71410_x();
            net.minecraft.client.renderer.texture.TextureManager tm = textureManager(mc);
            if (icon == null) {
                // missing texture icon from the block atlas
                try {
                    TextureMap atlas = mc.func_147117_R();
                    if (atlas != null) {
                        icon = atlas.func_110572_b("missingno");
                    }
                } catch (Throwable ignored) {
                    icon = null;
                }
            }
            if (icon == null || tm == null) {
                // last resort: dark placeholder tile
                drawRect(x, y, x + size, y + size, 0xFF3A3F4B);
                return;
            }
            tm.func_110577_a(BLOCK_ATLAS);
            Tessellator t = Tessellator.field_78398_a;
            float u0 = icon.func_94209_e();
            float u1 = icon.func_94212_f();
            float v0 = icon.func_94206_g();
            float v1 = icon.func_94210_h();
            t.func_78382_b();
            t.func_78374_a(x, y + size, 0.0, u0, v1);
            t.func_78374_a(x + size, y + size, 0.0, u1, v1);
            t.func_78374_a(x + size, y, 0.0, u1, v0);
            t.func_78374_a(x, y, 0.0, u0, v0);
            t.func_78381_a();
        } catch (Throwable ignored) {
            // never let preview failures break the GUI
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static void drawRect(int x1, int y1, int x2, int y2, int argb) {
        net.minecraft.client.gui.Gui.func_73734_a(x1, y1, x2, y2, argb);
    }

    // ---------------- 3D ----------------

    private static final class Face {
        double[] vx = new double[4];
        double[] vy = new double[4];
        double[] vz = new double[4];
        double nx, ny, nz;
        double cx, cy, cz;
        IIcon icon;
        double shade;
        double centroidZ;
    }

    /** True if the block can be drawn as a 3D icon model (standard render type + icons available). */
    public static boolean canRender3D(BlockInfo info, int meta) {
        if (info == null || info.block == null) {
            return false;
        }
        try {
            if (info.block.func_149645_b() != 0) {
                return false;
            }
            for (int side = 0; side <= 5; side++) {
                IIcon ic = info.block.func_149691_a(side, meta);
                if (ic == null && side == 2) {
                    return false;
                }
            }
            return info.block.func_149691_a(2, meta) != null || info.block.func_149691_a(0, meta) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Draws a textured box model of the block inside the given GUI rect, rotated by yaw/pitch (degrees).
     * Returns false if the block cannot be drawn in 3D (caller should show the 2D fallback).
     */
    public static boolean render3D(BlockInfo info, int meta, int rx, int ry, int rw, int rh, float yawDeg,
        float pitchDeg) {
        if (!canRender3D(info, meta)) {
            return false;
        }
        try {
            Block block = info.block;
            double x0 = 0.0, y0 = 0.0, z0 = 0.0, x1 = 1.0, y1 = 1.0, z1 = 1.0;
            AxisAlignedBB bb = null;
            try {
                bb = block.func_149633_g(null, 0, 0, 0);
            } catch (Throwable ignored) {
                bb = null;
            }
            if (bb != null) {
                double bx = bb.field_72336_d - bb.field_72340_a;
                double by = bb.field_72337_e - bb.field_72338_b;
                double bz = bb.field_72334_f - bb.field_72339_c;
                if (bx > 0.001 && by > 0.001 && bz > 0.001 && bx <= 1.001 && by <= 1.001 && bz <= 1.001) {
                    x0 = bb.field_72340_a - 0.5;
                    x1 = bb.field_72336_d - 0.5;
                    y0 = bb.field_72338_b - 0.5;
                    y1 = bb.field_72337_e - 0.5;
                    z0 = bb.field_72339_c - 0.5;
                    z1 = bb.field_72334_f - 0.5;
                } else {
                    x0 = y0 = z0 = -0.5;
                    x1 = y1 = z1 = 0.5;
                }
            }

            IIcon[] icons = new IIcon[6];
            for (int s = 0; s < 6; s++) {
                IIcon ic = null;
                try {
                    ic = block.func_149691_a(s, meta);
                } catch (Throwable t) {
                    ic = null;
                }
                if (ic == null) {
                    try {
                        ic = block.func_149691_a(2, meta);
                    } catch (Throwable t) {
                        ic = null;
                    }
                }
                icons[s] = ic;
            }
            if (icons[2] == null && icons[0] == null && icons[1] == null) {
                return false;
            }

            List<Face> faces = new ArrayList<Face>(6);
            addFace(faces, icons[1], // up
                x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, 0, 1, 0);
            addFace(faces, icons[0], // down
                x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, 0, -1, 0);
            addFace(faces, icons[2], // north (-Z)
                x1, y1, z0, x0, y1, z0, x0, y0, z0, x1, y0, z0, 0, 0, -1);
            addFace(faces, icons[3], // south (+Z)
                x0, y1, z1, x1, y1, z1, x1, y0, z1, x0, y0, z1, 0, 0, 1);
            addFace(faces, icons[4], // west (-X)
                x0, y1, z1, x0, y1, z0, x0, y0, z0, x0, y0, z1, -1, 0, 0);
            addFace(faces, icons[5], // east (+X)
                x1, y1, z0, x1, y1, z1, x1, y0, z1, x1, y0, z0, 1, 0, 0);

            double yaw = Math.toRadians(yawDeg);
            double pitch = Math.toRadians(pitchDeg);
            double cy = Math.cos(yaw), sy = Math.sin(yaw);
            double cp = Math.cos(pitch), sp = Math.sin(pitch);
            // light direction in rotated (view) space
            double lx = 0.35, ly = 0.75, lz = 0.55;
            double ll = Math.sqrt(lx * lx + ly * ly + lz * lz);
            lx /= ll;
            ly /= ll;
            lz /= ll;

            List<Face> visible = new ArrayList<Face>(6);
            for (int fi = 0; fi < faces.size(); fi++) {
                Face f = faces.get(fi);
                if (f.icon == null) {
                    continue;
                }
                double[] n = rotate(f.nx, f.ny, f.nz, cy, sy, cp, sp);
                if (n[2] <= 0.001) {
                    continue; // back face
                }
                double[] c = rotate(f.cx, f.cy, f.cz, cy, sy, cp, sp);
                f.centroidZ = c[2];
                double nl = Math.max(0.0, n[0] * lx + n[1] * ly + n[2] * lz);
                f.shade = 0.58 + 0.42 * nl;
                visible.add(f);
            }
            if (visible.isEmpty()) {
                return false;
            }
            Collections.sort(visible, new Comparator<Face>() {
                @Override
                public int compare(Face a, Face b) {
                    return Double.compare(a.centroidZ, b.centroidZ);
                }
            });

            float scale = Math.min(rw, rh) * 0.60f;
            double cx = rx + rw / 2.0;
            double cyy = ry + rh / 2.0;

            Minecraft mc = Minecraft.func_71410_x();
            GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT
                | GL11.GL_LIGHTING_BIT | GL11.GL_DEPTH_BUFFER_BIT );
            try {
                GL11.glDisable(GL11.GL_DEPTH_TEST);
                GL11.glDisable(GL11.GL_LIGHTING);
                GL11.glDisable(GL11.GL_CULL_FACE);
                GL11.glDisable(GL11.GL_BLEND);
                GL11.glEnable(GL11.GL_TEXTURE_2D);
                GL11.glEnable(GL11.GL_ALPHA_TEST);
                GL11.glAlphaFunc(GL11.GL_GREATER, 0.08f);
                GL11.glColor4f(1.0f, 1.0f, 1.0f, 1.0f);
                net.minecraft.client.renderer.texture.TextureManager tm = textureManager(mc);
                if (tm == null) {
                    return false;
                }
                tm.func_110577_a(BLOCK_ATLAS);

                Tessellator t = Tessellator.field_78398_a;
                for (int i = 0; i < visible.size(); i++) {
                    Face f = visible.get(i);
                    IIcon ic = f.icon;
                    float u0 = ic.func_94209_e();
                    float u1 = ic.func_94212_f();
                    float v0 = ic.func_94206_g();
                    float v1 = ic.func_94210_h();
                    t.func_78382_b();
                    t.func_78369_a((float) f.shade, (float) f.shade, (float) f.shade, 1.0f);
                    double[] us = { u0, u1, u1, u0 };
                    double[] vs = { v0, v0, v1, v1 };
                    for (int k = 0; k < 4; k++) {
                        double[] p = rotate(f.vx[k], f.vy[k], f.vz[k], cy, sy, cp, sp);
                        double sx = cx + p[0] * scale;
                        double sy2 = cyy - p[1] * scale;
                        t.func_78374_a(sx, sy2, 0.0, us[k], vs[k]);
                    }
                    t.func_78381_a();
                }
            } finally {
                GL11.glPopAttrib();
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void addFace(List<Face> out, IIcon icon, double ax, double ay, double az, double bx, double by,
        double bz, double cxx, double cyy, double czz, double dx, double dy, double dz, double nx, double ny, double nz) {
        if (icon == null) {
            return;
        }
        Face f = new Face();
        f.vx[0] = ax; f.vy[0] = ay; f.vz[0] = az;
        f.vx[1] = bx; f.vy[1] = by; f.vz[1] = bz;
        f.vx[2] = cxx; f.vy[2] = cyy; f.vz[2] = czz;
        f.vx[3] = dx; f.vy[3] = dy; f.vz[3] = dz;
        f.icon = icon;
        f.nx = nx; f.ny = ny; f.nz = nz;
        f.cx = (ax + bx + cxx + dx) / 4.0;
        f.cy = (ay + by + cyy + dy) / 4.0;
        f.cz = (az + bz + czz + dz) / 4.0;
        out.add(f);
    }

    private static double[] rotate(double x, double y, double z, double cy, double sy, double cp, double sp) {
        double x1 = x * cy + z * sy;
        double z1 = -x * sy + z * cy;
        double y2 = y * cp - z1 * sp;
        double z2 = y * sp + z1 * cp;
        return new double[] { x1, y2, z2 };
    }
}
