package com.blockscope.client.gui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import com.blockscope.ScopeState;
import com.blockscope.client.ClientProxy;
import com.blockscope.client.render.BlockPreview;
import com.blockscope.client.scan.ScanManager;
import com.blockscope.client.xray.XrayController;
import com.blockscope.config.ScopeConfig;
import com.blockscope.config.ScopeSettings;
import com.blockscope.core.BlockScopeTransformer;
import com.blockscope.db.BlockDatabase;
import com.blockscope.db.BlockInfo;
import com.blockscope.db.Variant;
import com.blockscope.profile.Defaults;
import com.blockscope.profile.Profile;
import com.blockscope.profile.ProfileApplier;
import com.blockscope.selection.SelectionManager;
import com.blockscope.selection.TargetEntry;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;

/**
 * BlockScope main GUI: left navigation / center virtualized block list / right preview + details.
 * Implemented as immediate-mode widgets with per-frame click hotspots (no per-row widgets).
 */
public class GuiBlockScope extends GuiScreen {
    static final int PAGE_ALL = 0;
    static final int PAGE_SELECTED = 1;
    static final int PAGE_FAVORITES = 2;
    static final int PAGE_MOD = 3;
    static final int PAGE_PROFILES = 4;
    static final int PAGE_SETTINGS = 5;

    // palette (ARGB)
    static final int C_PANEL = 0xF2141820;
    static final int C_PANEL2 = 0xFF1B212C;
    static final int C_PANEL3 = 0xFF232B38;
    static final int C_BORDER = 0xFF2E3848;
    static final int C_ACCENT = 0xFF3DA9FC;
    static final int C_ACCENT_D = 0xFF1D4F7A;
    static final int C_TEXT = 0xFFE6EDF3;
    static final int C_DIMTEXT = 0xFF8B98A9;
    static final int C_OK = 0xFF3FB950;
    static final int C_WARN = 0xFFD29922;
    static final int C_DANGER = 0xFFF85149;
    static final int C_ROW_HOVER = 0xFF1E2634;
    static final int C_ROW_SEL = 0xFF24344C;
    static final int C_INPUT = 0xFF0D1118;
    static final int C_MUTED = 0xFF56606E;

    static final int[] PALETTE = new int[] {
        0x00E5FF, 0x3FB950, 0xD29922, 0xF85149, 0xBC8CFF, 0xFF7B72, 0x58A6FF, 0xF0F6FC
    };

    private final XrayController ctl = XrayController.INSTANCE;
    private final SelectionManager sel = ScopeState.selection;
    private final ScopeSettings settings = ScopeState.settings;
    private final BlockDatabase db = BlockDatabase.instance();

    private int page = PAGE_ALL;
    private String modFilter = "";
    private String query = "";
    private int searchScope = 0; // 0 all, 1 name, 2 registry
    private final Set<String> expanded = new HashSet<String>();
    private String selectedRegistry = null;
    private boolean variantSelected = false;
    private int selectedVariantMeta = -1;

    private List<Row> rows = new ArrayList<Row>();
    private boolean rowsDirty = true;
    private int listScroll = 0;
    private int navScroll = 0;
    private int rightScroll = 0;
    private int pageScroll = 0;

    private int focus = 0; // 0 none 1 search 2 range 3 profile name
    private boolean focusHotspotHit = false;
    private String rangeText = "";
    private String profileNameText = "";
    private String renameTarget = null;

    private boolean preview3D = false;
    private float previewYaw = 35f;
    private float previewPitch = 18f;
    private boolean dragging3D = false;
    private float dragLastX;
    private float dragLastY;
    private long lastFrameNanos = 0L;

    private String draggingSlider = null;
    private String lastSliderId = null;
    private int lastSliderX;
    private int lastSliderW;

    private String toast = "";
    private int toastColor = C_TEXT;
    private long toastUntil = 0L;

    private final List<Hotspot> frameHotspots = new ArrayList<Hotspot>();
    private final List<Hotspot> clickHotspots = new ArrayList<Hotspot>();

    private int mouseX;
    private int mouseY;

    // layout rects computed each frame
    private int topW;
    private int navX, navY, navW, navH;
    private int cenX, cenY, cenW, cenH;
    private int rgtX, rgtY, rgtW, rgtH;
    private int listX, listY, listW, listH;
    private int prevX, prevY, prevW, prevH;
    private int navModsX, navModsY, navModsW, navModsH;
    private boolean listInView;
    private boolean clipping;
    private int clipX, clipY, clipW, clipH;

    private final Runnable selListener = new Runnable() {
        @Override
        public void run() {
            rowsDirty = true;
        }
    };
    private final Runnable ctlListener = new Runnable() {
        @Override
        public void run() {
            rowsDirty = true;
        }
    };

    private static final class Hotspot {
        final int x, y, w, h;
        final Runnable action;

        Hotspot(int x, int y, int w, int h, Runnable action) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.action = action;
        }
    }

    private static final class Row {
        final boolean child;
        final boolean unresolved;
        final BlockInfo info;
        final Variant variant;
        final TargetEntry unresolvedEntry;
        int y;
        final int h;

        Row(boolean child, BlockInfo info, Variant variant, TargetEntry unresolvedEntry, int h) {
            this.child = child;
            this.info = info;
            this.variant = variant;
            this.unresolvedEntry = unresolvedEntry;
            this.unresolved = unresolvedEntry != null;
            this.h = h;
        }
    }

    public GuiBlockScope() {
        sel.addListener(selListener);
        ctl.addListener(ctlListener);
        rangeText = String.valueOf(settings.scanRange);
    }

    @Override
    public void func_73866_w_() {
        super.func_73866_w_();
        rowsDirty = true;
        focus = 0;
        dragging3D = false;
        draggingSlider = null;
        rangeText = String.valueOf(settings.scanRange);
    }

    @Override
    public void func_146281_b() {
        sel.removeListener(selListener);
        ctl.removeListener(ctlListener);
        rows = new ArrayList<Row>();
        frameHotspots.clear();
        clickHotspots.clear();
        settings.save(ScopeConfig.settingsFile());
    }

    @Override
    public boolean func_73868_f() {
        return false;
    }

    // ============================================================ text / drawing helpers

    private void text(String s, int x, int y, int color) {
        UiFont.draw(this.field_146289_q, s, x, y, color);
    }

    private int textW(String s) {
        return UiFont.width(this.field_146289_q, s);
    }

    private void drawCentered(String s, int cx, int y, int color, int maxW) {
        String t = UiFont.trim(this.field_146289_q, s, maxW);
        text(t, cx - textW(t) / 2, y, color);
    }

    private boolean hover(int x, int y, int w, int h) {
        if (mouseX < x || mouseX >= x + w || mouseY < y || mouseY >= y + h) {
            return false;
        }
        if (clipping && (mouseX < clipX || mouseX >= clipX + clipW || mouseY < clipY || mouseY >= clipY + clipH)) {
            return false;
        }
        return true;
    }

    private void rect(int x1, int y1, int x2, int y2, int color) {
        if (x2 <= x1 || y2 <= y1) {
            return;
        }
        net.minecraft.client.gui.Gui.func_73734_a(x1, y1, x2, y2, color);
    }

    private void border(int x, int y, int w, int h, int color) {
        rect(x, y, x + w, y + 1, color);
        rect(x, y + h - 1, x + w, y + h, color);
        rect(x, y + 1, x + 1, y + h - 1, color);
        rect(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    private void hotspot(int x, int y, int w, int h, Runnable r) {
        int hx = x;
        int hy = y;
        int hw = w;
        int hh = h;
        if (clipping) {
            int x2 = Math.min(x + w, clipX + clipW);
            int y2 = Math.min(y + h, clipY + clipH);
            hx = Math.max(x, clipX);
            hy = Math.max(y, clipY);
            hw = x2 - hx;
            hh = y2 - hy;
            if (hw <= 0 || hh <= 0) {
                return;
            }
        }
        frameHotspots.add(new Hotspot(hx, hy, hw, hh, r));
    }

    private boolean button(int x, int y, int w, int h, String label, boolean active, boolean enabled, Runnable action) {
        boolean hov = enabled && hover(x, y, w, h);
        int bg = !enabled ? 0xFF1B2029 : active ? C_ACCENT : (hov ? C_PANEL3 : C_PANEL2);
        rect(x, y, x + w, y + h, bg);
        border(x, y, w, h, active ? 0xFF7CC8FF : (hov ? C_ACCENT : C_BORDER));
        int fg = !enabled ? C_MUTED : active ? 0xFF08111C : C_TEXT;
        drawCentered(label, x + w / 2, y + (h - 8) / 2, fg, w - 4);
        if (enabled && action != null) {
            hotspot(x, y, w, h, action);
        }
        return hov;
    }

    private void scissorOn(int x, int y, int w, int h) {
        Minecraft mc = this.field_146297_k;
        if (w <= 0 || h <= 0) {
            return;
        }
        ScaledResolution sr = new ScaledResolution(mc, mc.field_71443_c, mc.field_71440_d);
        int f = sr.func_78325_e();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(x * f, mc.field_71440_d - (y + h) * f, w * f, h * f);
        clipping = true;
        clipX = x;
        clipY = y;
        clipW = w;
        clipH = h;
    }

    private void scissorOff() {
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        clipping = false;
    }

    private void drawCheck(int x, int y, int size, int state) {
        rect(x, y, x + size, y + size, C_INPUT);
        border(x, y, size, size, state == 2 ? C_ACCENT : (state == 1 ? 0xFF7FB7E8 : C_BORDER));
        if (state == 2) {
            rect(x + 2, y + 2, x + size - 2, y + size - 2, C_ACCENT);
        } else if (state == 1) {
            rect(x + 2, y + size / 2 - 1, x + size - 2, y + size / 2 + 1, C_ACCENT);
        }
    }

    private void drawStar(int x, int y, boolean fav, int color) {
        int c = fav ? color : 0xFF46505E;
        rect(x + 2, y, x + 7, y + 1, c);
        rect(x, y + 2, x + 9, y + 3, c);
        rect(x + 1, y + 3, x + 8, y + 5, c);
        rect(x + 2, y + 5, x + 4, y + 8, c);
        rect(x + 5, y + 5, x + 7, y + 8, c);
    }

    // ============================================================ drawScreen

    @Override
    public void func_73863_a(int mx, int my, float partialTicks) {
        this.mouseX = mx;
        this.mouseY = my;
        clickHotspots.clear();
        clickHotspots.addAll(frameHotspots);
        frameHotspots.clear();
        clipping = false;

        Minecraft mc = this.field_146297_k;
        if (!db.isReady()) {
            ClientProxy.get().ensureDatabase();
            rowsDirty = true;
        }
        long now = System.nanoTime();
        if (lastFrameNanos != 0L) {
            float dt = (float) Math.min(0.1, (now - lastFrameNanos) / 1.0e9);
            if (preview3D && settings.autoRotatePreview && !dragging3D) {
                previewYaw += dt * 28.0f;
                if (previewYaw > 360f) {
                    previewYaw -= 360f;
                }
            }
        }
        lastFrameNanos = now;

        int w = this.field_146294_l;
        int h = this.field_146295_m;
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        rect(0, 0, w, h, 0xE80A0D12);
        rect(0, 0, w, 26, 0xFF10151E);
        rect(0, 26, w, 27, C_ACCENT_D);
        computeLayout(w, h);

        drawTopBar();
        drawNav();
        if (page == PAGE_PROFILES) {
            drawProfilesPage(cenX, cenY, w - cenX - 4, cenH);
        } else if (page == PAGE_SETTINGS) {
            drawSettingsPage(cenX, cenY, w - cenX - 4, cenH);
        } else {
            drawCenterList();
            drawRightPanel();
        }
        drawToast(w, h);
    }

    private void computeLayout(int w, int h) {
        topW = w;
        int navWid = w < 430 ? 86 : 116;
        int rgtWid = w < 430 ? 136 : 176;
        navX = 4;
        navY = 31;
        navW = navWid;
        navH = h - 35;
        if (navH < 60) {
            navH = 60;
        }
        cenX = navX + navW + 4;
        cenY = 31;
        cenW = w - cenX - rgtWid - 8;
        if (cenW < 110) {
            cenW = 110;
        }
        cenH = h - 35;
        rgtX = cenX + cenW + 4;
        rgtY = 31;
        rgtW = Math.max(80, w - rgtX - 4);
        rgtH = cenH;
    }

    private void drawTopBar() {
        text("方块视界", 8, 5, C_TEXT);
        int tw = textW("方块视界");
        text("BlockScope", 12 + tw, 7, C_ACCENT);
        String mode = XrayController.modeLabel(ctl.getMode());
        String status = ctl.isEnabled() ? ("● " + mode) : ("○ 已关闭 · " + mode);
        int sc = ctl.isEnabled() ? C_OK : C_DIMTEXT;
        int sw = textW(status);
        int cx = topW - sw - 66;
        if (cx > 160) {
            text(status, cx, 8, sc);
        }
        int bx = topW - 58;
        final GuiBlockScope self = this;
        button(bx, 4, 54, 18, "关闭", false, true, new Runnable() {
            @Override
            public void run() {
                self.field_146297_k.func_147108_a(null);
            }
        });
    }

    // ============================================================ left nav

    private void drawNav() {
        rect(navX, navY, navX + navW, navY + navH, C_PANEL);
        border(navX, navY, navW, navH, C_BORDER);
        int x = navX + 4;
        int y = navY + 5;
        int w = navW - 8;
        int total = db.blocks().size();
        y = navItem(x, y, w, 20, "全部方块", total > 0 ? String.valueOf(total) : "", page == PAGE_ALL, new Runnable() {
            @Override
            public void run() {
                page = PAGE_ALL;
                listScroll = 0;
                rowsDirty = true;
            }
        });
        y = navItem(x, y, w, 20, "已选目标", String.valueOf(sel.size()), page == PAGE_SELECTED, new Runnable() {
            @Override
            public void run() {
                page = PAGE_SELECTED;
                listScroll = 0;
                rowsDirty = true;
            }
        });
        y = navItem(x, y, w, 20, "收藏夹", String.valueOf(sel.getFavorites().size()), page == PAGE_FAVORITES,
            new Runnable() {
                @Override
                public void run() {
                    page = PAGE_FAVORITES;
                    listScroll = 0;
                    rowsDirty = true;
                }
            });
        y += 4;
        rect(x, y, x + w, y + 1, C_BORDER);
        y += 3;
        text("按模组", x + 2, y, C_DIMTEXT);
        y += 11;

        int bottomH = 46;
        int modsTop = y;
        int modsBottom = navY + navH - bottomH - 2;
        int modsH = Math.max(0, modsBottom - modsTop);
        navModsX = x;
        navModsY = modsTop;
        navModsW = w;
        navModsH = modsH;

        final List<String> mods = new ArrayList<String>(db.modBlockCounts().keySet());
        Collections.sort(mods, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                int ca = db.modBlockCounts().get(a);
                int cb = db.modBlockCounts().get(b);
                if (ca != cb) {
                    return cb - ca;
                }
                return a.compareToIgnoreCase(b);
            }
        });
        if (modsH > 0) {
            int totalModsH = mods.size() * 18;
            int maxScroll = Math.max(0, totalModsH - modsH);
            if (navScroll > maxScroll) {
                navScroll = maxScroll;
            }
            if (navScroll < 0) {
                navScroll = 0;
            }
            scissorOn(x, modsTop, w, modsH);
            int my = modsTop - navScroll;
            for (int i = 0; i < mods.size(); i++) {
                final String modId = mods.get(i);
                if (my + 18 >= modsTop && my <= modsTop + modsH) {
                    boolean active = page == PAGE_MOD && modFilter.equals(modId);
                    boolean hov = hover(x, my, w, 17);
                    if (active) {
                        rect(x, my, x + w, my + 17, C_ROW_SEL);
                        rect(x, my, x + 2, my + 17, C_ACCENT);
                    } else if (hov) {
                        rect(x, my, x + w, my + 17, C_ROW_HOVER);
                    }
                    String label = db.modName(modId) + " " + db.modBlockCounts().get(modId);
                    text(UiFont.trim(this.field_146289_q, label, w - 4), x + 4, my + 4, active ? C_TEXT : C_DIMTEXT);
                    hotspot(x, my, w, 17, new Runnable() {
                        @Override
                        public void run() {
                            page = PAGE_MOD;
                            modFilter = modId;
                            listScroll = 0;
                            rowsDirty = true;
                        }
                    });
                }
                my += 18;
            }
            scissorOff();
        }

        int by = navY + navH - bottomH;
        navItem(x, by, w, 20, "预设管理", String.valueOf(ScopeState.profiles.list().size()),
            page == PAGE_PROFILES, new Runnable() {
                @Override
                public void run() {
                    page = PAGE_PROFILES;
                    pageScroll = 0;
                    rowsDirty = true;
                }
            });
        navItem(x, by + 22, w, 20, "全局设置", "", page == PAGE_SETTINGS, new Runnable() {
            @Override
            public void run() {
                page = PAGE_SETTINGS;
                pageScroll = 0;
                rowsDirty = true;
            }
        });
    }

    private int navItem(int x, int y, int w, int h, final String label, String badge, boolean active, Runnable action) {
        boolean hov = hover(x, y, w, h);
        if (active) {
            rect(x, y, x + w, y + h, C_ROW_SEL);
            rect(x, y, x + 2, y + h, C_ACCENT);
        } else if (hov) {
            rect(x, y, x + w, y + h, C_ROW_HOVER);
        }
        int bw = badge.isEmpty() ? 0 : textW(badge) + 3;
        int bx = x + w - bw - 4;
        text(UiFont.trim(this.field_146289_q, label, Math.max(16, bx - x - 6)), x + 6, y + (h - 8) / 2,
            active ? C_TEXT : C_DIMTEXT);
        if (!badge.isEmpty()) {
            text(badge, bx, y + (h - 8) / 2, active ? C_ACCENT : C_DIMTEXT);
        }
        hotspot(x, y, w, h, action);
        return y + h + 2;
    }

    // ============================================================ center list

    private void drawCenterList() {
        rect(cenX, cenY, cenX + cenW, cenY + cenH, C_PANEL);
        border(cenX, cenY, cenW, cenH, C_BORDER);
        int x = cenX + 4;
        int w = cenW - 8;
        int y = cenY + 4;

        int sfH = 16;
        rect(x, y, x + w, y + sfH, C_INPUT);
        border(x, y, w, sfH, focus == 1 ? C_ACCENT : C_BORDER);
        String shown = query.isEmpty() && focus != 1 ? "搜索名称/英文/注册名/ID/Mod..." : query;
        text(UiFont.trim(this.field_146289_q, shown, w - 8), x + 4, y + 4,
            query.isEmpty() && focus != 1 ? C_MUTED : C_TEXT);
        hotspot(x, y, w, sfH, new Runnable() {
            @Override
            public void run() {
                focus = 1;
                focusHotspotHit = true;
            }
        });
        y += sfH + 3;

        if (rowsDirty) {
            rebuildRows();
        }

        int chipW = 26;
        String[] scopes = new String[] { "全部", "名称", "注册" };
        for (int i = 0; i < 3; i++) {
            final int si = i;
            button(x + i * (chipW + 2), y, chipW, 13, scopes[i], searchScope == i, true, new Runnable() {
                @Override
                public void run() {
                    searchScope = si;
                    rowsDirty = true;
                    listScroll = 0;
                }
            });
        }
        String countTxt = rows.size() + " 项";
        if (x + 3 * (chipW + 2) + 4 + textW(countTxt) <= x + w) {
            text(countTxt, x + w - textW(countTxt), y + 3, C_DIMTEXT);
        }
        y += 16;

        int bw = (w - 6) / 4;
        button(x, y, bw, 14, "全启用", false, !sel.entries().isEmpty(), new Runnable() {
            @Override
            public void run() {
                sel.setAllEnabled(true);
                toast("已启用全部目标", C_OK);
            }
        });
        button(x + (bw + 2), y, bw, 14, "全禁用", false, !sel.entries().isEmpty(), new Runnable() {
            @Override
            public void run() {
                sel.setAllEnabled(false);
                toast("已禁用全部目标", C_WARN);
            }
        });
        button(x + (bw + 2) * 2, y, bw, 14, "清空", false, !sel.entries().isEmpty(), new Runnable() {
            @Override
            public void run() {
                sel.clear();
                toast("已清空目标列表", C_WARN);
            }
        });
        button(x + (bw + 2) * 3, y, w - (bw + 2) * 3, 14, "恢复默认", false, true, new Runnable() {
            @Override
            public void run() {
                sel.replaceAll(Defaults.defaultTargets());
                toast("已恢复默认目标（矿物）", C_OK);
            }
        });
        y += 18;

        int statusH = 13;
        listX = x;
        listY = y;
        listW = w;
        listH = Math.max(20, cenY + cenH - 4 - statusH - listY);
        rect(listX, listY, listX + listW, listY + listH, 0xFF10151C);
        border(listX, listY, listW, listH, C_BORDER);

        int totalH = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            r.y = totalH;
            totalH += r.h;
        }
        int maxScroll = Math.max(0, totalH - listH + 2);
        if (listScroll > maxScroll) {
            listScroll = maxScroll;
        }
        if (listScroll < 0) {
            listScroll = 0;
        }
        listInView = false;

        scissorOn(listX + 1, listY + 1, listW - 2, listH - 2);
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int ry = listY + 1 + r.y - listScroll;
            if (ry + r.h < listY || ry > listY + listH) {
                continue;
            }
            if (r.unresolved) {
                drawUnresolvedRow(r, listX + 1, listW - 2, ry);
            } else if (r.child) {
                drawVariantRow(r, listX + 1, listW - 2, ry);
            } else {
                drawParentRow(r, listX + 1, listW - 2, ry);
            }
        }
        scissorOff();

        if (rows.isEmpty()) {
            String msg = rowsEmptyMessage();
            drawCentered(msg, listX + listW / 2, listY + listH / 2 - 4, C_DIMTEXT, listW - 8);
        }
        if (maxScroll > 0) {
            int barH = Math.max(10, listH * listH / Math.max(1, totalH));
            int barY = listY + 1 + (listH - 2 - barH) * listScroll / maxScroll;
            rect(listX + listW - 3, barY, listX + listW - 1, barY + barH, 0xFF3A4658);
        }

        int sy = listY + listH + 3;
        ScanManager scan = ClientProxy.get().scan;
        String scanLine = "目标 " + sel.size() + " · 命中 " + scan.hits().size() + " · 待扫区块 " + scan.pendingCount()
            + " · 上次 " + (scan.lastPassNanos() / 1000L) + "us";
        text(UiFont.trim(this.field_146289_q, scanLine, listW), x, sy, C_DIMTEXT);
    }

    private String rowsEmptyMessage() {
        switch (page) {
            case PAGE_SELECTED:
                return "尚未选择任何目标，勾选列表中的方块以添加";
            case PAGE_FAVORITES:
                return "还没有收藏任何方块";
            case PAGE_MOD:
                return "该模组下没有匹配的方块";
            default:
                return query.isEmpty() ? "没有可显示的方块" : "没有匹配搜索条件的方块";
        }
    }

    private void rebuildRows() {
        rowsDirty = false;
        List<Row> out = new ArrayList<Row>();
        String[] tokens = BlockDatabase.tokenize(query);
        String scope = searchScope == 0 ? BlockDatabase.SCOPE_ALL
            : (searchScope == 1 ? BlockDatabase.SCOPE_NAME : BlockDatabase.SCOPE_REGISTRY);
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < db.blocks().size(); i++) {
            BlockInfo info = db.blocks().get(i);
            if (page == PAGE_SELECTED) {
                if (!sel.isSelected(info.registry)) {
                    continue;
                }
            } else if (page == PAGE_FAVORITES) {
                if (!sel.isFavorite(info.registry)) {
                    continue;
                }
            } else if (page == PAGE_MOD) {
                if (!info.modId.equals(modFilter)) {
                    continue;
                }
            }
            if (tokens.length > 0 && !db.blockMatches(info, tokens, scope)) {
                continue;
            }
            seen.add(info.registry);
            out.add(new Row(false, info, null, null, 24));
            if (expanded.contains(info.registry)) {
                for (int v = 0; v < info.variants.size(); v++) {
                    out.add(new Row(true, info, info.variants.get(v), null, 20));
                }
            }
        }
        if (page == PAGE_SELECTED || page == PAGE_FAVORITES) {
            for (TargetEntry e : sel.entries()) {
                if (e == null || seen.contains(e.registry)) {
                    continue;
                }
                if (page == PAGE_FAVORITES && !sel.isFavorite(e.registry)) {
                    continue;
                }
                if (tokens.length > 0) {
                    boolean match = false;
                    String reg = e.registry.toLowerCase(Locale.ROOT);
                    for (int t = 0; t < tokens.length; t++) {
                        if (reg.indexOf(tokens[t]) >= 0) {
                            match = true;
                            break;
                        }
                    }
                    if (!match) {
                        continue;
                    }
                }
                out.add(new Row(false, null, null, e, 24));
            }
        }
        rows = out;
        if (out.isEmpty()) {
            listScroll = 0;
        }
    }

    private void drawParentRow(Row r, int x, int w, int y) {
        final BlockInfo info = r.info;
        boolean hov = hover(x, y, w, r.h);
        boolean selected = info.registry.equals(selectedRegistry);
        if (selected) {
            rect(x, y, x + w, y + r.h, C_ROW_SEL);
        } else if (hov) {
            rect(x, y, x + w, y + r.h, C_ROW_HOVER);
        }
        if (selected) {
            rect(x, y, x + 2, y + r.h, C_ACCENT);
        }
        rect(x, y + r.h - 1, x + w, y + r.h, 0xFF1A202B);
        boolean canExpand = info.variants.size() > 1;
        if (canExpand) {
            String arrow = expanded.contains(info.registry) ? "v" : ">";
            text(arrow, x + 4, y + 8, C_DIMTEXT);
            hotspot(x + 1, y, 12, r.h, new Runnable() {
                @Override
                public void run() {
                    if (!expanded.remove(info.registry)) {
                        expanded.add(info.registry);
                    }
                    rowsDirty = true;
                }
            });
        }
        Variant pv = info.primary();
        int iconX = x + 14;
        try {
            BlockPreview.render2D(info, pv, iconX, y + 4, 16);
        } catch (Throwable ignored) {
            // list icons must never break row rendering
        }
        int textX = iconX + 20;
        int rightPad = 30;
        int nameW = w - (textX - x) - rightPad;
        int state = sel.parentState(info.registry, info.validMetas());
        TargetEntry entry = sel.get(info.registry);
        int nameColor = entry != null && !entry.enabled ? 0xFF7A8696 : C_TEXT;
        text(UiFont.trim(this.field_146289_q, info.displayName(), nameW), textX, y + 2, nameColor);
        String sub = info.registry + " · " + info.modName + " · " + info.metaSummary();
        if (entry != null && !entry.allMetas && entry.hasAnyMeta()) {
            sub = sub + " · 变种" + entry.sortedMetas();
        }
        text(UiFont.trim(this.field_146289_q, sub, nameW), textX, y + 12, C_DIMTEXT);

        boolean fav = sel.isFavorite(info.registry);
        drawStar(x + w - 26, y + 8, fav, C_WARN);
        hotspot(x + w - 29, y + 4, 12, r.h - 8, new Runnable() {
            @Override
            public void run() {
                sel.toggleFavorite(info.registry);
                rowsDirty = true;
            }
        });
        drawCheck(x + w - 13, y + 6, 11, state);
        hotspot(x + w - 15, y + 3, 15, r.h - 6, new Runnable() {
            @Override
            public void run() {
                sel.toggleParent(info.registry, info.id, false, settings.defaultColor);
                rowsDirty = true;
            }
        });
        hotspot(x + 12, y, w - 12 - 30, r.h, new Runnable() {
            @Override
            public void run() {
                selectedRegistry = info.registry;
                variantSelected = false;
                selectedVariantMeta = -1;
                rightScroll = 0;
            }
        });
    }

    private void drawVariantRow(Row r, int x, int w, int y) {
        final BlockInfo info = r.info;
        final Variant v = r.variant;
        boolean hov = hover(x, y, w, r.h);
        boolean selected = info.registry.equals(selectedRegistry) && variantSelected && selectedVariantMeta == v.meta;
        if (selected) {
            rect(x, y, x + w, y + r.h, 0xFF203042);
        } else if (hov) {
            rect(x, y, x + w, y + r.h, C_ROW_HOVER);
        }
        rect(x + 14, y, x + 15, y + r.h, 0xFF27303D);
        int iconX = x + 20;
        try {
            BlockPreview.render2D(info, v, iconX, y + 2, 16);
        } catch (Throwable ignored) {
            // ignore
        }
        int textX = iconX + 20;
        int nameW = w - (textX - x) - 22;
        boolean vSel = sel.variantSelected(info.registry, v.meta);
        TargetEntry entry = sel.get(info.registry);
        int nameColor = entry != null && !entry.enabled ? 0xFF7A8696 : (v.hasItem ? C_TEXT : C_DIMTEXT);
        text(UiFont.trim(this.field_146289_q, v.currentName + " #" + v.meta, nameW), textX, y + 1, nameColor);
        String sub = "Meta " + v.meta + (v.synthetic ? " · 合成项" : "") + (v.hasItem ? "" : " · 无物品")
            + " · " + (vSel ? "已选" : "未选");
        text(UiFont.trim(this.field_146289_q, sub, nameW), textX, y + 10, C_DIMTEXT);
        drawCheck(x + w - 13, y + 4, 11, vSel ? 2 : 0);
        final int meta = v.meta;
        hotspot(x + w - 15, y + 1, 15, r.h - 2, new Runnable() {
            @Override
            public void run() {
                sel.toggleVariant(info.registry, info.id, meta, info.validMetas(), settings.defaultColor);
                rowsDirty = true;
            }
        });
        hotspot(x + 14, y, w - 14 - 16, r.h, new Runnable() {
            @Override
            public void run() {
                selectedRegistry = info.registry;
                variantSelected = true;
                selectedVariantMeta = meta;
                rightScroll = 0;
            }
        });
    }

    private void drawUnresolvedRow(Row r, int x, int w, int y) {
        final TargetEntry e = r.unresolvedEntry;
        boolean hov = hover(x, y, w, r.h);
        boolean selected = e.registry.equals(selectedRegistry);
        if (selected) {
            rect(x, y, x + w, y + r.h, C_ROW_SEL);
            rect(x, y, x + 2, y + r.h, C_WARN);
        } else if (hov) {
            rect(x, y, x + w, y + r.h, C_ROW_HOVER);
        }
        rect(x, y + r.h - 1, x + w, y + r.h, 0xFF1A202B);
        int textX = x + 16;
        int nameW = w - (textX - x) - 30;
        text(UiFont.trim(this.field_146289_q, e.registry, nameW), textX, y + 2, C_WARN);
        text(UiFont.trim(this.field_146289_q, "未找到该方块（模组未加载或已移除）", nameW), textX, y + 12, C_DIMTEXT);
        drawCheck(x + w - 13, y + 6, 11, 2);
        hotspot(x + w - 15, y + 3, 15, r.h - 6, new Runnable() {
            @Override
            public void run() {
                sel.remove(e.registry);
                rowsDirty = true;
                toast("已移除目标: " + e.registry, C_WARN);
            }
        });
        hotspot(x + 4, y, w - 22, r.h, new Runnable() {
            @Override
            public void run() {
                selectedRegistry = e.registry;
                variantSelected = false;
                selectedVariantMeta = -1;
                rightScroll = 0;
            }
        });
    }

    // ============================================================ right panel

    private void drawRightPanel() {
        rect(rgtX, rgtY, rgtX + rgtW, rgtY + rgtH, C_PANEL);
        border(rgtX, rgtY, rgtW, rgtH, C_BORDER);
        int x = rgtX + 4;
        int w = rgtW - 8;
        int top = rgtY + 4;

        final BlockInfo info = selectedRegistry == null ? null : db.byRegistry(selectedRegistry);
        final TargetEntry unresolved = info == null && selectedRegistry != null ? sel.get(selectedRegistry) : null;

        prevX = x;
        prevY = top;
        prevW = w;
        prevH = Math.min(96, Math.max(56, rgtH / 3));
        rect(prevX, prevY, prevX + prevW, prevY + prevH, 0xFF0C1016);
        border(prevX, prevY, prevW, prevH, C_BORDER);

        drawPreview(info, unresolved);

        int bodyTop = prevY + prevH + 4;
        int bodyH = rgtY + rgtH - 4 - bodyTop;
        int totalH = drawRightBody(false, x, bodyTop, w, info, unresolved);
        int maxScroll = Math.max(0, totalH - bodyH + 4);
        if (rightScroll > maxScroll) {
            rightScroll = maxScroll;
        }
        if (rightScroll < 0) {
            rightScroll = 0;
        }
        if (bodyH > 0) {
            scissorOn(x, bodyTop, w, bodyH);
            drawRightBody(true, x, bodyTop - rightScroll, w, info, unresolved);
            scissorOff();
            if (maxScroll > 0) {
                int barH = Math.max(8, bodyH * bodyH / Math.max(1, totalH));
                int barY = bodyTop + (bodyH - barH) * rightScroll / maxScroll;
                rect(rgtX + rgtW - 4, barY, rgtX + rgtW - 2, barY + barH, 0xFF3A4658);
            }
        }
    }

    private void drawPreview(final BlockInfo info, TargetEntry unresolved) {
        if (info == null) {
            drawCentered(unresolved != null ? "缺失方块" : "未选择方块", prevX + prevW / 2, prevY + prevH / 2 - 4,
                C_DIMTEXT, prevW - 8);
            return;
        }
        Variant v = currentVariant(info);
        int meta = v != null ? v.meta : info.defaultMeta;
        boolean fallback;
        if (preview3D) {
            boolean ok = false;
            try {
                ok = BlockPreview.render3D(info, meta, prevX + 2, prevY + 2, prevW - 4, prevH - 4, previewYaw,
                    previewPitch);
            } catch (Throwable t) {
                ok = false;
            }
            if (!ok) {
                int size = Math.min(48, Math.min(prevW, prevH) - 12);
                BlockPreview.render2D(info, v, prevX + (prevW - size) / 2, prevY + (prevH - size) / 2, size);
            }
            fallback = !ok;
        } else {
            int size = Math.min(64, Math.min(prevW, prevH) - 16);
            boolean real = false;
            try {
                real = BlockPreview.render2D(info, v, prevX + (prevW - size) / 2, prevY + (prevH - size) / 2, size);
            } catch (Throwable t) {
                real = false;
            }
            fallback = !real;
        }
        if (fallback) {
            int bw = textW("备用预览") + 8;
            rect(prevX + 2, prevY + 2, prevX + 2 + bw, prevY + 13, 0xCC3A2E12);
            border(prevX + 2, prevY + 2, bw, 11, C_WARN);
            text("备用预览", prevX + 6, prevY + 4, C_WARN);
        }
        hotspot(prevX, prevY, prevW, prevH, new Runnable() {
            @Override
            public void run() {
                if (preview3D) {
                    dragging3D = true;
                    dragLastX = mouseX;
                    dragLastY = mouseY;
                }
            }
        });
    }

    /**
     * Draws (or only measures) the right panel body. Returns total height.
     * Heights are collected through a tiny cursor so both passes are identical.
     */
    private int drawRightBody(boolean draw, int x, int y, int w, BlockInfo info, TargetEntry unresolved) {
        int cy = y;
        // preview mode buttons
        if (draw) {
            button(x, cy, (w - 2) / 2, 14, "2D 图标", !preview3D, true, new Runnable() {
                @Override
                public void run() {
                    preview3D = false;
                }
            });
            button(x + (w - 2) / 2 + 2, cy, w - (w - 2) / 2 - 2, 14, "3D 模型", preview3D, true, new Runnable() {
                @Override
                public void run() {
                    preview3D = true;
                }
            });
        }
        cy += 16;
        if (preview3D) {
            if (draw) {
                text("预览: 拖动旋转，自动旋转 " + (settings.autoRotatePreview ? "开" : "关"), x + 1, cy, C_DIMTEXT);
            }
            cy += 10;
        }
        if (info == null) {
            if (unresolved != null) {
                if (draw) {
                    infoLine(x, cy, w, "注册名", unresolved.registry, C_WARN);
                }
                cy += 12;
                if (draw) {
                    infoLine(x, cy, w, "状态", "未找到方块（模组未加载）", C_WARN);
                }
                cy += 12;
                if (draw) {
                    infoLine(x, cy, w, "Meta", unresolved.allMetas ? "全部变种" : unresolved.sortedMetas().toString(),
                        C_TEXT);
                }
                cy += 12;
                if (draw) {
                    infoLine(x, cy, w, "收藏", sel.isFavorite(unresolved.registry) ? "是" : "否", C_TEXT);
                }
                cy += 16;
                if (draw) {
                    button(x, cy, w, 15, "移除该目标", false, true, new Runnable() {
                        @Override
                        public void run() {
                            sel.remove(selectedRegistry);
                            rowsDirty = true;
                            selectedRegistry = null;
                        }
                    });
                }
                cy += 19;
            } else {
                if (draw) {
                    text("在左侧列表点击一个方块", x + 1, cy, C_DIMTEXT);
                }
                cy += 12;
                if (draw) {
                    text("即可查看预览与详细信息", x + 1, cy, C_DIMTEXT);
                }
                cy += 12;
            }
            return cy - y;
        }

        final BlockInfo fi = info;
        Variant v = currentVariant(info);
        int meta = v != null ? v.meta : info.defaultMeta;
        String curName = v != null ? v.currentName : info.currentName;

        // name rows with optional second-line wrap (mirror exactly between measure and draw)
        cy = infoWrapRow(draw, x, cy, w, "当前名称", curName, C_TEXT);
        cy = infoWrapRow(draw, x, cy, w, "英文名", info.enName, C_TEXT);
        cy = infoWrapRow(draw, x, cy, w, "中文名", info.zhName, C_TEXT);
        if (draw) {
            infoLine(x, cy, w, "注册名", info.registry, C_TEXT);
        }
        cy += 12;
        if (draw) {
            infoLine(x, cy, w, "Mod", info.modName + " (" + info.modId + ")", C_TEXT);
        }
        cy += 12;
        if (draw) {
            infoLine(x, cy, w, "方块 ID", String.valueOf(info.id), C_TEXT);
        }
        cy += 12;
        if (draw) {
            infoLine(x, cy, w, "Metadata", meta + (v != null && v.synthetic ? " (合成)" : ""), C_TEXT);
        }
        cy += 12;
        if (draw) {
            infoLine(x, cy, w, "变种", info.metaSummary() + (info.variantsComplete ? "" : " · 不确定"), C_TEXT);
        }
        cy += 12;
        TargetEntry entry = sel.get(info.registry);
        int pstate = sel.parentState(info.registry, info.validMetas());
        String stateTxt;
        int stateCol;
        if (entry == null) {
            stateTxt = "未选中";
            stateCol = C_DIMTEXT;
        } else {
            String base = entry.allMetas ? "已选全部变种" : ("已选变种 " + entry.sortedMetas());
            if (!entry.enabled) {
                stateTxt = base + " (已禁用)";
                stateCol = C_WARN;
            } else {
                stateTxt = base;
                stateCol = C_OK;
            }
        }
        if (draw) {
            text("选择状态", x + 1, cy, C_DIMTEXT);
            text(UiFont.trim(this.field_146289_q, stateTxt, w - 2), x + 1, cy + 10, stateCol);
        }
        cy += 23;

        if (draw) {
            String mainLabel = pstate == 2 ? "移除整块目标" : (pstate == 1 ? "补全为整块" : "添加整块目标");
            button(x, cy, w, 15, mainLabel, pstate == 2, true, new Runnable() {
                @Override
                public void run() {
                    sel.toggleParent(fi.registry, fi.id, false, settings.defaultColor);
                    rowsDirty = true;
                }
            });
        }
        cy += 18;

        entry = sel.get(info.registry);
        if (entry != null) {
            final TargetEntry fe = entry;
            int sw = 12;
            if (draw) {
                for (int i = 0; i < PALETTE.length; i++) {
                    final int color = PALETTE[i];
                    int sx = x + i * (sw + 2);
                    if (sx + sw > x + w) {
                        break;
                    }
                    boolean active = (fe.color & 0xFFFFFF) == (color & 0xFFFFFF);
                    rect(sx, cy, sx + sw, cy + sw, 0xFF000000 | color);
                    border(sx, cy, sw, sw, active ? 0xFFFFFFFF : 0xFF0A0D12);
                    if (active) {
                        border(sx - 1, cy - 1, sw + 2, sw + 2, C_ACCENT);
                    }
                    hotspot(sx, cy, sw, sw, new Runnable() {
                        @Override
                        public void run() {
                            fe.color = color;
                            sel.notifyMutated();
                            rowsDirty = true;
                        }
                    });
                }
            }
            cy += sw + 4;
            if (draw) {
                int cw = (w - 4) / 3;
                button(x, cy, cw, 14, "启用", fe.enabled, true, new Runnable() {
                    @Override
                    public void run() {
                        fe.enabled = !fe.enabled;
                        sel.notifyMutated();
                        rowsDirty = true;
                    }
                });
                button(x + cw + 2, cy, cw, 14, "轮廓", fe.outline, true, new Runnable() {
                    @Override
                    public void run() {
                        fe.outline = !fe.outline;
                        sel.notifyMutated();
                    }
                });
                button(x + (cw + 2) * 2, cy, w - (cw + 2) * 2, 14, "真视", fe.trueView, true, new Runnable() {
                    @Override
                    public void run() {
                        fe.trueView = !fe.trueView;
                        sel.notifyMutated();
                    }
                });
            }
            cy += 17;
            if (draw) {
                text(UiFont.trim(this.field_146289_q, "Meta: " + (fe.allMetas ? "全部" : fe.sortedMetas().toString()), w),
                    x + 1, cy, C_DIMTEXT);
            }
            cy += 12;
        }
        boolean fav = sel.isFavorite(info.registry);
        if (draw) {
            button(x, cy, w, 15, fav ? "★ 取消收藏" : "☆ 收藏方块", fav, true, new Runnable() {
                @Override
                public void run() {
                    sel.toggleFavorite(fi.registry);
                    rowsDirty = true;
                }
            });
        }
        cy += 18;
        return cy - y;
    }

    private int infoWrapRow(boolean draw, int x, int y, int w, String label, String value, int color) {
        int lw = textW(label) + 4;
        int maxW = Math.max(10, w - lw);
        boolean wrap = value != null && textW(value) > maxW;
        if (draw) {
            text(label, x, y, C_DIMTEXT);
            if (value == null) {
                value = "";
            }
            if (!wrap) {
                text(value, x + lw, y, color);
            } else {
                String first = UiFont.trim(this.field_146289_q, value, maxW);
                if (first.endsWith("...")) {
                    first = first.substring(0, first.length() - 3);
                }
                text(first, x + lw, y, color);
                String rest = value.substring(Math.min(value.length(), first.length()));
                text(UiFont.trim(this.field_146289_q, rest, w), x, y + 10, color);
            }
        }
        return y + (wrap ? 22 : 12);
    }

    private void infoLine(int x, int y, int w, String label, String value, int valueColor) {
        int lw = textW(label) + 4;
        text(label, x, y, C_DIMTEXT);
        text(UiFont.trim(this.field_146289_q, value == null ? "" : value, Math.max(10, w - lw)), x + lw, y, valueColor);
    }

    private Variant currentVariant(BlockInfo info) {
        if (info == null) {
            return null;
        }
        if (variantSelected && selectedVariantMeta >= 0) {
            Variant v = info.variantForMeta(selectedVariantMeta);
            if (v != null) {
                return v;
            }
        }
        return info.primary();
    }

    // ============================================================ profiles page

    private void drawProfilesPage(int x, int y, int w, int h) {
        rect(x, y, x + w, y + h, C_PANEL);
        border(x, y, w, h, C_BORDER);
        int px = x + 8;
        int pw = w - 16;
        int cy = y + 8;
        text("预设管理", px, cy, C_TEXT);
        cy += 13;
        text(UiFont.trim(this.field_146289_q, "预设以 JSON 保存于 config/BlockScope/profiles/ ，收藏夹独立保存，不属于预设。", pw), px,
            cy, C_DIMTEXT);
        cy += 13;
        text(UiFont.trim(this.field_146289_q, "当前预设: " + settings.activeProfile, pw), px, cy, C_ACCENT);
        cy += 15;

        int fieldW = Math.max(50, pw - 100);
        rect(px, cy, px + fieldW, cy + 16, C_INPUT);
        border(px, cy, fieldW, 16, focus == 3 ? C_ACCENT : C_BORDER);
        String shown = profileNameText.isEmpty() ? (focus == 3 ? "" : "输入新预设名称...") : profileNameText;
        text(UiFont.trim(this.field_146289_q, shown, fieldW - 8), px + 4, cy + 4,
            profileNameText.isEmpty() ? C_MUTED : C_TEXT);
        hotspot(px, cy, fieldW, 16, new Runnable() {
            @Override
            public void run() {
                focus = 3;
                focusHotspotHit = true;
            }
        });
        int bx = px + fieldW + 4;
        if (renameTarget == null) {
            button(bx, cy, Math.min(44, px + pw - bx), 16, "新建", false, true, new Runnable() {
                @Override
                public void run() {
                    String name = profileNameText.trim();
                    if (name.isEmpty()) {
                        name = "新预设";
                    }
                    Profile p = ScopeState.profiles.create(name);
                    profileNameText = "";
                    settings.activeProfile = p.name;
                    settings.save(ScopeConfig.settingsFile());
                    toast("已新建预设: " + p.name, C_OK);
                }
            });
        } else {
            int bw1 = Math.min(52, (px + pw - bx - 2) / 2);
            button(bx, cy, bw1, 16, "确认改名", false, true, new Runnable() {
                @Override
                public void run() {
                    String newName = profileNameText.trim();
                    if (newName.isEmpty()) {
                        toast("名称不能为空", C_WARN);
                        return;
                    }
                    String old = renameTarget;
                    if (ScopeState.profiles.rename(old, newName)) {
                        if (settings.activeProfile.equals(old)) {
                            settings.activeProfile = newName;
                            settings.save(ScopeConfig.settingsFile());
                        }
                        toast("已重命名: " + old + " -> " + newName, C_OK);
                    } else {
                        toast("重命名失败: 名称为空或已存在", C_WARN);
                    }
                    renameTarget = null;
                    profileNameText = "";
                }
            });
            button(bx + bw1 + 2, cy, Math.min(34, px + pw - bx - bw1 - 2), 16, "取消", false, true, new Runnable() {
                @Override
                public void run() {
                    renameTarget = null;
                    profileNameText = "";
                }
            });
        }
        cy += 20;
        button(px, cy, 76, 14, "重载磁盘预设", false, true, new Runnable() {
            @Override
            public void run() {
                ScopeState.profiles.reload();
                if (!ScopeState.profiles.exists(settings.activeProfile)) {
                    List<Profile> list = ScopeState.profiles.list();
                    if (!list.isEmpty()) {
                        settings.activeProfile = list.get(0).name;
                    }
                }
                rowsDirty = true;
                toast("已重载预设目录 (" + ScopeState.profiles.list().size() + " 个)", C_OK);
            }
        });
        if (ScopeState.profiles.getLastLoadFailures() > 0) {
            text(UiFont.trim(this.field_146289_q, ScopeState.profiles.getLastLoadFailures() + " 个损坏文件已跳过", pw - 82),
                px + 80, cy + 3, C_WARN);
        }
        cy += 19;

        int listTop = cy;
        int listH = Math.max(30, y + h - 8 - listTop);
        rect(px, listTop, px + pw, listTop + listH, 0xFF10151C);
        border(px, listTop, pw, listH, C_BORDER);
        final List<Profile> profiles = ScopeState.profiles.list();
        int rowH = 27;
        int totalH = profiles.size() * rowH;
        int maxScroll = Math.max(0, totalH - listH + 2);
        if (pageScroll > maxScroll) {
            pageScroll = maxScroll;
        }
        if (pageScroll < 0) {
            pageScroll = 0;
        }
        scissorOn(px + 1, listTop + 1, pw - 2, listH - 2);
        for (int i = 0; i < profiles.size(); i++) {
            final Profile p = profiles.get(i);
            int ry = listTop + 1 + i * rowH - pageScroll;
            if (ry + rowH < listTop || ry > listTop + listH) {
                continue;
            }
            boolean active = p.name.equals(settings.activeProfile);
            if (active) {
                rect(px + 1, ry, px + pw - 1, ry + rowH, C_ROW_SEL);
                rect(px + 1, ry, px + 3, ry + rowH, C_ACCENT);
            }
            int tx = px + 7;
            int textColW = Math.max(60, pw - 132);
            text(UiFont.trim(this.field_146289_q, (active ? "● " : "○ ") + p.name, textColW), tx, ry + 3, C_TEXT);
            int unresolvedCount = 0;
            for (int t = 0; t < p.targets.size(); t++) {
                TargetEntry e = p.targets.get(t);
                if (e != null && db.byRegistry(e.registry) == null) {
                    unresolvedCount++;
                }
            }
            String meta = p.targets.size() + " 目标" + (unresolvedCount > 0 ? " (" + unresolvedCount + " 缺失)" : "")
                + " · " + p.mode + " · 范围 " + p.scanRange;
            text(UiFont.trim(this.field_146289_q, meta, textColW), tx, ry + 14, unresolvedCount > 0 ? C_WARN : C_DIMTEXT);

            int bxx = px + pw - 5;
            final int b = 24;
            final String pn = p.name;
            bxx -= b;
            button(bxx, ry + 6, b, 14, "删除", false, profiles.size() > 1, new Runnable() {
                @Override
                public void run() {
                    if (!ScopeState.profiles.delete(pn)) {
                        toast("至少保留一个预设", C_WARN);
                        return;
                    }
                    if (settings.activeProfile.equals(pn)) {
                        List<Profile> rest = ScopeState.profiles.list();
                        if (!rest.isEmpty()) {
                            loadProfile(rest.get(0).name);
                        }
                    }
                    toast("已删除预设: " + pn, C_WARN);
                }
            });
            bxx -= b + 2;
            button(bxx, ry + 6, b, 14, "复制", false, true, new Runnable() {
                @Override
                public void run() {
                    Profile c = ScopeState.profiles.duplicate(pn);
                    if (c != null) {
                        toast("已复制为: " + c.name, C_OK);
                    }
                }
            });
            bxx -= b + 2;
            button(bxx, ry + 6, b, 14, "改名", false, true, new Runnable() {
                @Override
                public void run() {
                    renameTarget = pn;
                    profileNameText = pn;
                    focus = 3;
                    focusHotspotHit = true;
                }
            });
            bxx -= b + 2;
            button(bxx, ry + 6, b, 14, "保存", false, true, new Runnable() {
                @Override
                public void run() {
                    saveCurrentToProfile(pn);
                }
            });
            bxx -= b + 2;
            button(bxx, ry + 6, b, 14, "加载", true, true, new Runnable() {
                @Override
                public void run() {
                    loadProfile(pn);
                }
            });
        }
        scissorOff();
        if (maxScroll > 0) {
            int barH = Math.max(10, listH * listH / Math.max(1, totalH));
            int barY = listTop + 1 + (listH - 2 - barH) * pageScroll / maxScroll;
            rect(px + pw - 3, barY, px + pw - 1, barY + barH, 0xFF3A4658);
        }
    }

    private void saveCurrentToProfile(String name) {
        Profile p = ScopeState.profiles.get(name);
        if (p == null) {
            toast("预设不存在: " + name, C_DANGER);
            return;
        }
        ProfileApplier.capture(p, sel, settings);
        if (ScopeState.profiles.save(p)) {
            toast("已保存当前目标与显示设置到预设: " + name, C_OK);
        } else {
            toast("保存预设失败（详见日志）", C_DANGER);
        }
    }

    private void loadProfile(String name) {
        Profile p = ScopeState.profiles.get(name);
        if (p == null) {
            toast("加载失败: 预设不存在 " + name, C_DANGER);
            return;
        }
        try {
            ProfileApplier.applyToSettings(p, settings);
            settings.activeProfile = name;
            settings.save(ScopeConfig.settingsFile());
            ProfileApplier.loadInto(p, sel);
            int missing = 0;
            for (TargetEntry e : sel.entries()) {
                if (db.byRegistry(e.registry) == null) {
                    missing++;
                }
            }
            ClientProxy.get().onProfileApplied();
            rowsDirty = true;
            rangeText = String.valueOf(settings.scanRange);
            toast("已加载预设: " + name + " (" + sel.size() + " 目标" + (missing > 0 ? ", " + missing + " 个方块缺失" : "")
                + ")", missing > 0 ? C_WARN : C_OK);
        } catch (Throwable t) {
            toast("加载预设失败: " + t, C_DANGER);
        }
    }

    // ============================================================ settings page

    private static final int SETTINGS_HEIGHT = 412;

    private void drawSettingsPage(int x, int y, int w, int h) {
        rect(x, y, x + w, y + h, C_PANEL);
        border(x, y, w, h, C_BORDER);
        int px = x + 8;
        int pw = w - 16;
        int contentTop = y + 6;
        int viewH = h - 10;
        int maxScroll = Math.max(0, SETTINGS_HEIGHT - viewH);
        if (pageScroll > maxScroll) {
            pageScroll = maxScroll;
        }
        if (pageScroll < 0) {
            pageScroll = 0;
        }
        scissorOn(x + 1, contentTop, w - 2, viewH);
        int sy = contentTop - pageScroll;
        text("全局设置", px, sy, C_TEXT);
        sy += 14;

        final boolean en = ctl.isEnabled();
        button(px, sy, 78, 16, en ? "透视: 已开启" : "透视: 已关闭", en, true, new Runnable() {
            @Override
            public void run() {
                if (!ctl.toggle()) {
                    toast("切换失败: " + ctl.getLastError(), C_DANGER);
                }
                rowsDirty = true;
            }
        });
        String err = ctl.getLastError();
        if (err != null && !err.isEmpty()) {
            text(UiFont.trim(this.field_146289_q, err, pw - 84), px + 82, sy + 4, C_DANGER);
        }
        sy += 20;

        text("透视模式（切换立即生效）", px, sy, C_DIMTEXT);
        sy += 11;
        final String[] modes = new String[] { ScopeSettings.MODE_XRAY, ScopeSettings.MODE_OUTLINE,
            ScopeSettings.MODE_TRUEVIEW };
        final String[] mLabels = new String[] { "传统透视", "轮廓高亮", "真实外观" };
        int mw = (pw - 4) / 3;
        for (int i = 0; i < 3; i++) {
            final String m = modes[i];
            boolean active = m.equals(ctl.getMode());
            button(px + i * (mw + 2), sy, mw, 16, mLabels[i], active, true, new Runnable() {
                @Override
                public void run() {
                    if (!ctl.apply(ctl.isEnabled(), m)) {
                        toast("切换失败: " + ctl.getLastError(), C_DANGER);
                    }
                    rowsDirty = true;
                }
            });
        }
        sy += 20;
        String modeDesc;
        if (ScopeSettings.MODE_XRAY.equals(ctl.getMode())) {
            modeDesc = "隐藏非目标方块（ASM 钩子重写区块渲染，仅客户端）";
        } else if (ScopeSettings.MODE_OUTLINE.equals(ctl.getMode())) {
            modeDesc = "保留正常世界，在目标方块处绘制穿墙彩色轮廓";
        } else {
            modeDesc = "保留正常世界，在目标方块处叠加真实贴图/模型";
        }
        text(UiFont.trim(this.field_146289_q, modeDesc, pw), px, sy, C_DIMTEXT);
        sy += 13;

        sy = sliderRow(px, sy, pw, "扫描范围", settings.scanRange, ScopeSettings.MIN_RANGE, ScopeSettings.MAX_RANGE,
            "range");
        final int fieldW = 34;
        rect(px, sy - 1, px + fieldW, sy + 13, C_INPUT);
        border(px, sy - 1, fieldW, 13, focus == 2 ? C_ACCENT : C_BORDER);
        text(rangeText, px + 3, sy + 2, C_TEXT);
        hotspot(px, sy - 1, fieldW, 13, new Runnable() {
            @Override
            public void run() {
                focus = 2;
                rangeText = String.valueOf(settings.scanRange);
                focusHotspotHit = true;
            }
        });
        button(px + fieldW + 4, sy - 1, 30, 14, "应用", false, true, new Runnable() {
            @Override
            public void run() {
                applyRangeText();
            }
        });
        text("8 - 512", px + fieldW + 38, sy + 3, C_DIMTEXT);
        sy += 22;

        sy = sliderRow(px, sy, pw, "轮廓宽度", settings.outlineWidth, ScopeSettings.MIN_OUTLINE_WIDTH,
            ScopeSettings.MAX_OUTLINE_WIDTH, "width");
        sy += 6;

        text("默认轮廓颜色", px, sy, C_DIMTEXT);
        sy += 11;
        final int sw = 14;
        for (int i = 0; i < PALETTE.length; i++) {
            final int color = PALETTE[i];
            int sx = px + i * (sw + 3);
            if (sx + sw > px + pw) {
                break;
            }
            boolean active = (settings.defaultColor & 0xFFFFFF) == (color & 0xFFFFFF);
            rect(sx, sy, sx + sw, sy + sw, 0xFF000000 | color);
            border(sx, sy, sw, sw, active ? 0xFFFFFFFF : 0xFF0A0D12);
            if (active) {
                border(sx - 1, sy - 1, sw + 2, sw + 2, C_ACCENT);
            }
            hotspot(sx, sy, sw, sw, new Runnable() {
                @Override
                public void run() {
                    settings.defaultColor = color;
                    saveSettings();
                }
            });
        }
        sy += sw + 8;

        sy = toggleRow(px, sy, pw, "显示目标名称", settings.showTargetNames, new Runnable() {
            @Override
            public void run() {
                settings.showTargetNames = !settings.showTargetNames;
                saveSettings();
            }
        });
        sy = toggleRow(px, sy, pw, "扫描提示消息", settings.scanToast, new Runnable() {
            @Override
            public void run() {
                settings.scanToast = !settings.scanToast;
                saveSettings();
            }
        });
        sy = toggleRow(px, sy, pw, "预览自动旋转", settings.autoRotatePreview, new Runnable() {
            @Override
            public void run() {
                settings.autoRotatePreview = !settings.autoRotatePreview;
                saveSettings();
            }
        });
        sy = toggleRow(px, sy, pw, "OptiFine 兼容（检测: " + (ctl.isOptiFinePresent() ? "已安装" : "未安装") + "）",
            settings.optifineCompat, new Runnable() {
                @Override
                public void run() {
                    settings.optifineCompat = !settings.optifineCompat;
                    saveSettings();
                }
            });
        sy = toggleRow(px, sy, pw, "调试日志", settings.debug, new Runnable() {
            @Override
            public void run() {
                settings.debug = !settings.debug;
                saveSettings();
            }
        });
        sy += 2;
        rect(px, sy, px + pw, sy + 1, C_BORDER);
        sy += 5;
        text("运行状态", px, sy, C_TEXT);
        sy += 11;
        text(UiFont.trim(this.field_146289_q, "模式: " + XrayController.modeLabel(ctl.getMode()), pw), px, sy, C_DIMTEXT);
        sy += 10;
        text(UiFont.trim(this.field_146289_q, "核心钩子: block=" + BlockScopeTransformer.isRenderBlocksHooked()
            + " side=" + BlockScopeTransformer.isSideRenderedHooked() + " tesr="
            + BlockScopeTransformer.isTileEntityHooked(), pw), px, sy, C_DIMTEXT);
        sy += 10;
        ScanManager scan = ClientProxy.get().scan;
        text(UiFont.trim(this.field_146289_q, "扫描: " + scan.statsLine(), pw), px, sy, C_DIMTEXT);
        sy += 10;
        text(UiFont.trim(this.field_146289_q, "数据库: " + db.blocks().size() + " 方块 / " + db.variantCount() + " 变种 / "
            + db.modBlockCounts().size() + " 模组 / 语言 " + db.currentLang() + " / zh=" + db.lang().zhCount()
            + " en=" + db.lang().enCount(), pw), px, sy, C_DIMTEXT);
        sy += 10;
        text(UiFont.trim(this.field_146289_q, "渲染: 轮廓 " + ClientProxy.get().overlay.lastOutlineCount() + " · 真视 "
            + ClientProxy.get().overlay.lastTrueViewCount() + " · 回退 " + ClientProxy.get().overlay.lastFallbackCount(),
            pw), px, sy, C_DIMTEXT);
        sy += 10;
        if (db.buildWarnings() > 0) {
            text("数据库构建警告: " + db.buildWarnings() + " 个方块索引失败（详见日志）", px, sy, C_WARN);
            sy += 10;
        }
        scissorOff();
        if (maxScroll > 0) {
            int barH = Math.max(10, viewH * viewH / SETTINGS_HEIGHT);
            int barY = contentTop + (viewH - barH) * pageScroll / maxScroll;
            rect(x + w - 4, barY, x + w - 2, barY + barH, 0xFF3A4658);
        }
    }

    private void saveSettings() {
        settings.validate();
        settings.save(ScopeConfig.settingsFile());
        ClientProxy.get().scan.markCriteriaDirty();
        rowsDirty = true;
    }

    private int sliderRow(int px, int sy, final int pw, final String label, int value, final int min, final int max,
        final String id) {
        text(label, px, sy, C_DIMTEXT);
        text(String.valueOf(value), px + pw - textW(String.valueOf(value)), sy, C_ACCENT);
        sy += 11;
        final int sx = px;
        final int sw = pw;
        boolean hov = hover(sx, sy - 2, sw, 12);
        rect(sx, sy + 3, sx + sw, sy + 6, 0xFF2A3442);
        int kx = sx + (sw - 6) * (value - min) / Math.max(1, max - min);
        rect(sx, sy + 3, kx + 3, sy + 6, C_ACCENT);
        rect(kx, sy, kx + 6, sy + 10, hov || id.equals(draggingSlider) ? 0xFFFFFFFF : 0xFFB8D9F5);
        border(kx, sy, 6, 10, 0xFF0A0D12);
        hotspot(sx - 3, sy - 4, sw + 6, 18, new Runnable() {
            @Override
            public void run() {
                draggingSlider = id;
                lastSliderId = id;
                lastSliderX = sx;
                lastSliderW = sw;
                applySlider(id, sx, sw, min, max);
            }
        });
        return sy + 14;
    }

    private void applySlider(String id, int sx, int sw, int min, int max) {
        int rel = mouseX - sx;
        int val = min + (int) Math.round((double) Math.max(0, Math.min(sw, rel)) * (max - min) / (double) Math.max(1, sw));
        val = ScopeSettings.clamp(val, min, max);
        if ("range".equals(id)) {
            if (settings.scanRange != val) {
                settings.scanRange = val;
                rangeText = String.valueOf(val);
                saveSettings();
            }
        } else if ("width".equals(id)) {
            if (settings.outlineWidth != val) {
                settings.outlineWidth = val;
                saveSettings();
            }
        }
    }

    private void applyRangeText() {
        try {
            int v = Integer.parseInt(rangeText.trim());
            int clamped = ScopeSettings.clamp(v, ScopeSettings.MIN_RANGE, ScopeSettings.MAX_RANGE);
            settings.scanRange = clamped;
            rangeText = String.valueOf(clamped);
            if (v != clamped) {
                toast("扫描范围已限制为 " + clamped + " (允许 " + ScopeSettings.MIN_RANGE + "-" + ScopeSettings.MAX_RANGE
                    + ")", C_WARN);
            }
            saveSettings();
            focus = 0;
        } catch (Throwable t) {
            rangeText = String.valueOf(settings.scanRange);
            toast("请输入整数范围 8 - 512", C_WARN);
        }
    }

    private int toggleRow(int px, int sy, int pw, String label, boolean on, Runnable action) {
        boolean hov = hover(px, sy, pw, 15);
        if (hov) {
            rect(px, sy, px + pw, sy + 15, C_ROW_HOVER);
        }
        text(UiFont.trim(this.field_146289_q, label, pw - 34), px + 2, sy + 4, C_TEXT);
        int tx = px + pw - 28;
        rect(tx, sy + 2, tx + 24, sy + 13, on ? C_ACCENT_D : 0xFF2A3442);
        border(tx, sy + 2, 24, 11, on ? C_ACCENT : C_BORDER);
        rect(on ? tx + 13 : tx + 2, sy + 4, on ? tx + 22 : tx + 11, sy + 11, on ? C_ACCENT : C_DIMTEXT);
        hotspot(px, sy, pw, 15, action);
        return sy + 17;
    }

    // ============================================================ toast

    private void toast(String msg, int color) {
        toast = msg == null ? "" : msg;
        toastColor = color;
        toastUntil = System.currentTimeMillis() + 3500L;
    }

    private void drawToast(int w, int h) {
        if (toast.isEmpty() || System.currentTimeMillis() > toastUntil) {
            return;
        }
        String t = UiFont.trim(this.field_146289_q, toast, w - 24);
        int tw = textW(t);
        int bx = (w - tw) / 2 - 6;
        int by = h - 22;
        rect(bx, by, bx + tw + 12, by + 16, 0xEE10151E);
        border(bx, by, tw + 12, 16, toastColor);
        text(t, bx + 6, by + 4, toastColor);
    }

    // ============================================================ input

    @Override
    protected void func_73864_a(int mx, int my, int button) {
        if (button != 0) {
            return;
        }
        this.mouseX = mx;
        this.mouseY = my;
        boolean hitHotspot = false;
        focusHotspotHit = false;
        for (int i = 0; i < clickHotspots.size(); i++) {
            Hotspot hs = clickHotspots.get(i);
            if (mx >= hs.x && mx < hs.x + hs.w && my >= hs.y && my < hs.y + hs.h) {
                hitHotspot = true;
                if (hs.action != null) {
                    try {
                        hs.action.run();
                    } catch (Throwable t) {
                        toast("操作失败: " + t, C_DANGER);
                    }
                }
                break;
            }
        }
        if (focus != 0 && !focusHotspotHit) {
            focus = 0;
            if (page == PAGE_PROFILES) {
                renameTarget = null;
            }
        }
    }

    @Override
    protected void func_146273_a(int mx, int my, int button, long time) {
        this.mouseX = mx;
        this.mouseY = my;
        if (draggingSlider != null && lastSliderId != null) {
            if ("range".equals(lastSliderId)) {
                applySlider("range", lastSliderX, lastSliderW, ScopeSettings.MIN_RANGE, ScopeSettings.MAX_RANGE);
            } else if ("width".equals(lastSliderId)) {
                applySlider("width", lastSliderX, lastSliderW, ScopeSettings.MIN_OUTLINE_WIDTH,
                    ScopeSettings.MAX_OUTLINE_WIDTH);
            }
            return;
        }
        if (dragging3D) {
            float dx = mx - dragLastX;
            float dy = my - dragLastY;
            dragLastX = mx;
            dragLastY = my;
            previewYaw += dx * 1.6f;
            previewPitch = Math.max(-80f, Math.min(80f, previewPitch + dy * 1.6f));
        }
    }

    @Override
    protected void func_146286_b(int mx, int my, int button) {
        dragging3D = false;
        draggingSlider = null;
    }

    @Override
    public void func_146274_d() {
        super.func_146274_d();
        int wheel = Mouse.getEventDWheel();
        if (wheel == 0) {
            return;
        }
        int amt = (wheel > 0 ? -1 : 1) * 28;
        if (page == PAGE_PROFILES || page == PAGE_SETTINGS) {
            pageScroll += amt;
        } else if (mouseX >= navModsX && mouseX < navModsX + navModsW && mouseY >= navModsY
            && mouseY < navModsY + navModsH) {
            navScroll += amt;
        } else if (mouseX >= rgtX && mouseX < rgtX + rgtW) {
            rightScroll += amt;
        } else if (mouseX >= listX && mouseX < listX + listW && mouseY >= listY && mouseY < listY + listH) {
            listScroll += amt;
        }
    }

    @Override
    protected void func_73869_a(char c, int key) {
        if (key == Keyboard.KEY_ESCAPE) {
            if (dragging3D) {
                dragging3D = false;
                return;
            }
            if (focus != 0) {
                focus = 0;
                if (page == PAGE_PROFILES) {
                    renameTarget = null;
                }
                return;
            }
            super.func_73869_a(c, key);
            return;
        }
        if (focus == 0) {
            if (key == Keyboard.KEY_F
                && (Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL))) {
                focus = 1;
                return;
            }
            super.func_73869_a(c, key);
            return;
        }
        if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            if (focus == 2) {
                applyRangeText();
            } else {
                focus = 0;
            }
            return;
        }
        if (key == Keyboard.KEY_BACK) {
            if (focus == 1 && query.length() > 0) {
                query = query.substring(0, query.length() - 1);
                rowsDirty = true;
                listScroll = 0;
            } else if (focus == 2 && rangeText.length() > 0) {
                rangeText = rangeText.substring(0, rangeText.length() - 1);
            } else if (focus == 3 && profileNameText.length() > 0) {
                profileNameText = profileNameText.substring(0, profileNameText.length() - 1);
            }
            return;
        }
        if (key == Keyboard.KEY_DELETE && focus == 1) {
            query = "";
            rowsDirty = true;
            listScroll = 0;
            return;
        }
        if (c >= 32 && c != 127 && c != '§') {
            if (focus == 1) {
                if (query.length() < 48) {
                    query = query + c;
                    rowsDirty = true;
                    listScroll = 0;
                }
            } else if (focus == 2) {
                if (rangeText.length() < 4 && c >= '0' && c <= '9') {
                    rangeText = rangeText + c;
                }
            } else if (focus == 3) {
                if (profileNameText.length() < 24) {
                    profileNameText = profileNameText + c;
                }
            }
        }
    }
}
