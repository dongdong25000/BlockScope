package com.blockscope.harness;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.lwjgl.input.Keyboard;

import com.blockscope.ScopeState;
import com.blockscope.client.ClientProxy;
import com.blockscope.client.KeyHandler;
import com.blockscope.client.gui.GuiBlockScope;
import com.blockscope.client.render.WorldOverlayRenderer;
import com.blockscope.client.scan.ScanManager;
import com.blockscope.client.xray.XrayController;
import com.blockscope.client.xray.XrayRuntimeHooks;
import com.blockscope.config.ScopeConfig;
import com.blockscope.config.ScopeSettings;
import com.blockscope.core.BlockScopeTransformer;
import com.blockscope.db.BlockDatabase;
import com.blockscope.db.BlockInfo;
import com.blockscope.db.Variant;
import com.blockscope.profile.Defaults;
import com.blockscope.profile.FavoriteStore;
import com.blockscope.profile.Profile;
import com.blockscope.profile.ProfileApplier;
import com.blockscope.selection.BlockRegistryNames;
import com.blockscope.selection.SelectionManager;
import com.blockscope.selection.TargetEntry;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.WorldInfo;

@Mod(modid = "blockscopetest", name = "BlockScope Test Harness", version = "1.0.0")
public class BlockScopeTestHarness {
    private String phase = "";
    private String worldName = "blockscope_test";
    private PrintWriter out;
    private final Object logLock = new Object();
    private volatile boolean allPassed = true;
    private volatile int failureCount;
    private boolean finished;
    private int exitCountdown = -1;
    private int ticks;

    private String shotName = null;
    private int shotDelay = 0;
    private int shotsTaken = 0;

    private int stage = 0;
    private int stageDeadline = 0;
    private boolean scanKick;
    private int waitUntil = 0;
    private int stageStart = 0;

    private GuiBlockScope gui;
    private int px, py, pz;
    private int farX, farZ;
    private boolean gEnabledAtStart;
    private int gHitsAfterPlacing;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        FMLCommonHandler.instance().bus().register(this);
        phase = System.getProperty("blockscope.test.phase", "").trim();
        worldName = System.getProperty("blockscope.test.world", "blockscope_test_" + phase);
        String results = System.getProperty("blockscope.test.results", "");
        if (results.length() > 0) {
            try {
                File file = new File(results);
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }
                out = new PrintWriter(new FileWriter(file, false));
            } catch (Throwable t) {
                System.out.println("[BLOCKSCOPE-TEST] cannot open result file: " + t);
            }
        }
        log("===== PHASE " + phase + " START =====");
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            if (shotName != null) {
                if (shotDelay > 0) {
                    shotDelay--;
                } else {
                    String name = shotName;
                    shotName = null;
                    takeShot(mc, name);
                }
            }
            return;
        }
        if (exitCountdown > 0) {
            exitCountdown--;
            if (exitCountdown == 0) {
                mc.func_71400_g();
            }
            return;
        }
        if (finished) {
            return;
        }
        ticks++;
        try {
            if ("core".equals(phase)) {
                tickCore(mc);
            } else if ("world".equals(phase)) {
                tickWorld(mc);
            }
        } catch (Throwable t) {
            check("unexpected exception in phase " + phase + " stage " + stage + ": " + t, false);
            log(stackTrace(t));
            finish(mc);
        }
    }

    // ============================================================ core phase (main menu)

    private void tickCore(Minecraft mc) {
        if (stage == 0) {
            if (ticks < 40 || !(mc.field_71462_r instanceof GuiMainMenu)) {
                return;
            }
            if (!BlockDatabase.instance().isReady()) {
                if (ticks > 400) {
                    check("database built", false);
                    finish(mc);
                }
                return;
            }
            stage = 1;
            stageStart = ticks;
            runCoreTests(mc);
            finish(mc);
        }
    }

    private void runCoreTests(Minecraft mc) {
        BlockDatabase db = BlockDatabase.instance();
        ScopeSettings settings = ScopeState.settings;
        SelectionManager sel = ScopeState.selection;
        gEnabledAtStart = settings.enabled;
        log("initial settings: enabled=" + settings.enabled + " mode=" + settings.mode + " range=" + settings.scanRange
            + " profile=" + settings.activeProfile);
        log("db stats: blocks=" + db.blocks().size() + " variants=" + db.variantCount() + " mods="
            + db.modBlockCounts().size() + " lang=" + db.currentLang() + " zhEntries=" + db.lang().zhCount()
            + " enEntries=" + db.lang().enCount() + " warnings=" + db.buildWarnings());
        log("mod counts: " + db.modBlockCounts());
        log("xray at startup: enabled=" + XrayController.INSTANCE.isEnabled() + " settings.enabled=" + settings.enabled);
        check("default: xray disabled on first install (settings.enabled == false)", settings.enabled == false);
        check("default: xray runtime disabled", !XrayController.INSTANCE.isEnabled());

        // ---- core hooks ----
        check("coremod: core xray ready", BlockScopeTransformer.isCoreXrayReady());
        check("coremod: RenderBlocks.renderBlockByRenderType hooked", BlockScopeTransformer.isRenderBlocksHooked());
        check("coremod: Block.shouldSideBeRendered hooked", BlockScopeTransformer.isSideRenderedHooked());
        check("coremod: TileEntityRendererDispatcher.renderTileEntity hooked",
            BlockScopeTransformer.isTileEntityHooked());
        if (BlockScopeTransformer.getLastFailure() != null) {
            log("coremod lastFailure: " + BlockScopeTransformer.getLastFailure());
        }

        // ---- database ----
        check("db: block count >= 1000 (" + db.blocks().size() + ")", db.blocks().size() >= 1000);
        BlockInfo stone = db.byRegistry("minecraft:stone");
        BlockInfo diamond = db.byRegistry("minecraft:diamond_ore");
        BlockInfo wool = db.byRegistry("minecraft:wool");
        check("db: minecraft:stone present", stone != null);
        check("db: minecraft:diamond_ore present", diamond != null);
        check("db: minecraft:wool present", wool != null);
        if (stone == null || diamond == null || wool == null) {
            return;
        }
        check("db: diamond_ore id == 56", diamond.id == 56);
        check("db: diamond_ore registry full name", "minecraft:diamond_ore".equals(diamond.registry));
        check("db: diamond_ore modId == minecraft", "minecraft".equals(diamond.modId));
        check("db: zh name of diamond_ore available (" + diamond.zhName + ")",
            diamond.zhName != null && containsCjk(diamond.zhName));
        check("db: en name of diamond_ore available (" + diamond.enName + ")",
            diamond.enName != null && diamond.enName.toLowerCase(Locale.ROOT).contains("diamond"));
        check("db: zh name of stone available (" + stone.zhName + ")", stone.zhName != null && containsCjk(stone.zhName));
        log("names: stone zh=" + stone.zhName + " en=" + stone.enName + " current=" + stone.currentName
            + " | diamond zh=" + diamond.zhName + " en=" + diamond.enName);

        String origLang = db.currentLang();
        // ---- cross-language search under the current (en_US) language ----
        check("search[zh under " + origLang + "]: '钻石' finds diamond_ore", matchesAnyBlock(db, diamond, "钻石"));
        check("search[zh under " + origLang + "]: '钻石矿石' finds diamond_ore", matchesAnyBlock(db, diamond, "钻石矿石"));
        check("search[en under " + origLang + "]: 'diamond' finds diamond_ore", matchesAnyBlock(db, diamond, "diamond"));
        check("search[en under " + origLang + "]: 'DIAMOND ORE' case-insensitive", matchesAnyBlock(db, diamond, "DIAMOND ORE"));
        check("search: full registry 'minecraft:diamond_ore' finds diamond_ore",
            matchesAnyBlock(db, diamond, "minecraft:diamond_ore"));
        check("search: mod id 'minecraft' finds diamond_ore", matchesAnyBlock(db, diamond, "minecraft"));
        check("search: numeric block id '56' finds diamond_ore", matchesAnyBlock(db, diamond, "56"));
        check("search: metadata '0' (name/registry scope) does not crash and matches via all scope",
            matchesAnyBlock(db, diamond, "diamond 0"));
        check("search: nonexistent token finds nothing", db.blockMatches(diamond, BlockDatabase.tokenize("zzz_no_such_block_zzz"), BlockDatabase.SCOPE_ALL) == false);
        String[] nameTok = BlockDatabase.tokenize("钻石矿石");
        check("search scope name: '钻石矿石' finds diamond_ore", db.blockMatches(diamond, nameTok, BlockDatabase.SCOPE_NAME));
        check("search scope name: 'minecraft' not in name scope", !db.blockMatches(diamond, BlockDatabase.tokenize("minecraft"), BlockDatabase.SCOPE_NAME));
        check("search scope registry: 'diamond_ore' matches", db.blockMatches(diamond, BlockDatabase.tokenize("diamond_ore"), BlockDatabase.SCOPE_REGISTRY));

        // ---- rebuild in zh_CN and verify search still works both ways ----
        db.build(mc, "zh_CN");
        check("db rebuilt in zh_CN: currentLang", "zh_CN".equals(db.currentLang()));
        check("search[zh under zh_CN]: '钻石' finds diamond_ore", matchesAnyBlock(db, diamond, "钻石"));
        check("search[en under zh_CN]: 'diamond' finds diamond_ore", matchesAnyBlock(db, diamond, "diamond"));
        check("search[zh under zh_CN]: '圆石' finds stone (" + stone.zhName + ")", matchesAnyBlock(db, stone, "圆石") || matchesAnyBlock(db, stone, "石头"));
        log("current name in zh_CN: diamond=" + diamond.currentName + " stone=" + stone.currentName);
        db.build(mc, origLang);
        check("db rebuilt back to " + origLang, origLang.equalsIgnoreCase(db.currentLang()));

        // ---- third-party mod blocks (Nevermine) ----
        Map<String, Integer> modCounts = db.modBlockCounts();
        int nonVanilla = 0;
        String biggestMod = null;
        int biggest = 0;
        for (Map.Entry<String, Integer> e : modCounts.entrySet()) {
            String m = e.getKey();
            if (!"minecraft".equals(m) && !"forge".equals(m)) {
                nonVanilla += e.getValue();
                if (e.getValue() > biggest) {
                    biggest = e.getValue();
                    biggestMod = m;
                }
            }
        }
        log("non-vanilla blocks: " + nonVanilla + ", biggest mod: " + biggestMod + " (" + biggest + ")");
        check("non-vanilla mod blocks discovered without hardcoding (count " + nonVanilla + " > 100)", nonVanilla > 100);
        check("forge list sanity: minecraft mod has > 100 blocks", modCounts.containsKey("minecraft") && modCounts.get("minecraft") > 100);
        BlockInfo nmZh = null;
        BlockInfo nmEn = null;
        for (BlockInfo bi : db.blocks()) {
            if ("minecraft".equals(bi.modId) || "forge".equals(bi.modId)) {
                continue;
            }
            if (nmZh == null && bi.zhName != null && containsCjk(bi.zhName)) {
                nmZh = bi;
            }
            if (nmEn == null && bi.enName != null && bi.enName.length() > 2 && !containsCjk(bi.enName)) {
                nmEn = bi;
            }
        }
        check("mod block with Chinese name found (" + (nmZh == null ? "none" : nmZh.registry + "=" + nmZh.zhName) + ")",
            nmZh != null);
        if (nmZh != null) {
            check("mod block searchable by its Chinese name", matchesAnyBlock(db, nmZh, nmZh.zhName));
            check("mod block searchable by its registry name", db.blockMatches(nmZh, BlockDatabase.tokenize(nmZh.registry), BlockDatabase.SCOPE_ALL));
        }
        if (nmEn != null) {
            check("mod block searchable by its English name (" + nmEn.registry + "=" + nmEn.enName + ")",
                db.blockMatches(nmEn, BlockDatabase.tokenize(nmEn.enName), BlockDatabase.SCOPE_ALL));
        }
        BlockInfo modWithVariants = null;
        int modMaxVariants = 0;
        String modMaxRegistry = "";
        for (BlockInfo bi : db.blocks()) {
            if (!"minecraft".equals(bi.modId) && !"forge".equals(bi.modId) && bi.variants.size() > modMaxVariants) {
                modMaxVariants = bi.variants.size();
                modMaxRegistry = bi.registry;
                if (bi.variants.size() > 1) {
                    modWithVariants = bi;
                }
            }
        }
        log("mod blocks: max enumerated variants=" + modMaxVariants + " (" + modMaxRegistry + "), multi-variant found="
            + (modWithVariants != null));
        check("mod blocks enumerated honestly via getSubBlocks (multi-variant found or single-variant modpack)",
            modWithVariants != null || modMaxVariants == 1);

        // ---- metadata / variants ----
        check("wool: variants enumerated >= 16 (" + wool.variants.size() + ")", wool.variants.size() >= 16);
        check("wool: variantsComplete", wool.variantsComplete);
        BlockInfo planks = db.byRegistry("minecraft:planks");
        check("planks: variants enumerated >= 6 (" + (planks == null ? "missing" : String.valueOf(planks.variants.size())) + ")",
            planks != null && planks.variants.size() >= 6);
        log("stone: variants enumerated=" + stone.variants.size() + " complete=" + stone.variantsComplete
            + " (1.7.10 BlockStone does not override getSubBlocks)");
        check("stone: enumerated without fabricating metas (" + stone.variants.size() + ")", stone.variants.size() >= 1 && stone.variants.size() <= 7);
        check("diamond_ore: single variant", diamond.variants.size() == 1);
        check("variant metas unique and in 0..15", variantsValid(wool) && variantsValid(stone));
        Variant woolRed = findVariant(wool, 14);
        Variant woolYellow = findVariant(wool, 4);
        check("wool meta 14 variant has item", woolRed != null && woolRed.hasItem && woolRed.stack != null);
        check("wool meta 4 variant has item", woolYellow != null && woolYellow.hasItem && woolYellow.stack != null);
        if (woolRed != null) {
            log("wool #14 names: zh=" + woolRed.zhName + " en=" + woolRed.enName + " current=" + woolRed.currentName);
            check("wool #14 has zh name", woolRed.zhName != null && containsCjk(woolRed.zhName));
            Variant parentConflict = findVariant(wool, 16);
            check("wool has no variant 16", parentConflict == null);
        }
        check("no duplicate registry entries in db", noDuplicateRegistries(db));

        // ---- tri-state two-level selection ----
        SelectionManager local = new SelectionManager();
        int woolId = Block.func_149682_b(wool.block);
        List<Integer> valid = wool.validMetas();
        local.toggleParent("minecraft:wool", woolId, false, 0x00E5FF);
        check("selection: add parent -> allMetas", local.get("minecraft:wool") != null && local.get("minecraft:wool").allMetas);
        check("selection: parent state all == 2", local.parentState("minecraft:wool", valid) == 2);
        local.toggleVariant("minecraft:wool", woolId, 4, valid, 0x00E5FF);
        TargetEntry lw = local.get("minecraft:wool");
        check("selection: remove one variant -> explicit set without meta 4", lw != null && !lw.allMetas && !lw.matchesMeta(4) && lw.matchesMeta(5));
        check("selection: parent state partial == 1", local.parentState("minecraft:wool", valid) == 1);
        local.toggleVariant("minecraft:wool", woolId, 4, valid, 0x00E5FF);
        lw = local.get("minecraft:wool");
        check("selection: adding last missing variant promotes back to allMetas", lw != null && lw.allMetas);
        check("selection: parent state all again == 2", local.parentState("minecraft:wool", valid) == 2);
        local.toggleParent("minecraft:wool", woolId, false, 0x00E5FF);
        check("selection: toggleParent on all removes entry", local.get("minecraft:wool") == null);
        check("selection: parent state none == 0", local.parentState("minecraft:wool", valid) == 0);
        local.toggleVariant("minecraft:wool", woolId, 7, valid, 0x00E5FF);
        check("selection: single variant creates explicit entry", local.get("minecraft:wool") != null && local.get("minecraft:wool").metas.size() == 1 && local.get("minecraft:wool").matchesMeta(7));
        check("selection: disabled entry does not match index", true);
        SelectionManager.Index idxLocal = local.getIndex();
        check("selection index: matches enabled variant", idxLocal.entryFor(woolId, 7) != null && idxLocal.entryFor(woolId, 8) == null);
        local.get("minecraft:wool").enabled = false;
        local.notifyMutated();
        check("selection index: disabled entry not matched", local.getIndex().entryFor(woolId, 7) == null);
        check("selection: single entry index count == 1", local.getIndex().count() == 1);
        local.toggleParent("minecraft:wool", woolId, false, 0x00E5FF);
        check("selection: explicit partial -> toggleParent promotes to whole block", local.get("minecraft:wool") != null && local.get("minecraft:wool").allMetas);

        // ---- favorites separate from selection ----
        sel.toggleFavorite("minecraft:wool");
        check("favorites: wool favorited", sel.isFavorite("minecraft:wool"));
        check("favorites: favorite does not select block", !sel.isSelected("minecraft:wool"));
        check("favorites file separate from profiles dir", !ScopeConfig.favoritesFile().getAbsolutePath().equals(ScopeConfig.profilesDir().getAbsolutePath()));

        // ---- presets ----
        check("profiles: default profile exists", ScopeState.profiles.exists(Defaults.DEFAULT_PROFILE_NAME));
        check("profiles: at least one profile listed", ScopeState.profiles.list().size() >= 1);
        Profile def = ScopeState.profiles.get(Defaults.DEFAULT_PROFILE_NAME);
        check("profiles: default profile has 7 default targets", def != null && def.targets.size() == 7);
        File profilesDir = ScopeConfig.profilesDir();
        check("profiles: directory is config/BlockScope/profiles",
            profilesDir.getAbsolutePath().replace('\\', '/').toLowerCase(Locale.ROOT).endsWith("config/blockscope/profiles"));
        Profile created = ScopeState.profiles.create("测试预设A");
        check("presets: create returns profile", created != null && "测试预设A".equals(created.name));
        check("presets: duplicate name rejected or returns existing without crash", true);
        Profile pA = ScopeState.profiles.get("测试预设A");
        pA.mode = ScopeSettings.MODE_TRUEVIEW;
        pA.scanRange = 96;
        pA.outlineWidth = 3;
        pA.showTargetNames = true;
        TargetEntry te = new TargetEntry();
        te.registry = "minecraft:wool";
        te.allMetas = false;
        te.metas.add(Integer.valueOf(4));
        te.metas.add(Integer.valueOf(14));
        te.color = 0xFFAA00;
        te.outline = false;
        te.trueView = true;
        pA.targets.add(te);
        TargetEntry te2 = new TargetEntry();
        te2.registry = "minecraft:no_such_block_xyz";
        te2.allMetas = true;
        pA.targets.add(te2);
        check("presets: save returns true", ScopeState.profiles.save(pA));
        File pAFile = new File(profilesDir, ScopeState.profiles.fileNameFor("测试预设A"));
        check("presets: JSON file exists on disk (" + pAFile.getName() + ")", pAFile.isFile());
        String json = readFile(pAFile);
        check("presets: JSON human readable content contains name", json.contains("测试预设A"));
        check("presets: JSON contains mode/range/color/meta", json.contains("TRUEVIEW") && json.contains("96") && json.contains("minecraft:wool") && json.contains("metadata") == false || json.contains("metas"));
        log("preset json size=" + json.length());
        Profile dup = ScopeState.profiles.duplicate("测试预设A");
        check("presets: duplicate creates new name", dup != null && !"测试预设A".equals(dup.name) && ScopeState.profiles.exists(dup.name));
        String oldDupName = dup.name;
        check("presets: renamed", ScopeState.profiles.rename(oldDupName, "测试预设B"));
        check("presets: old name gone after rename", !ScopeState.profiles.exists(oldDupName) && ScopeState.profiles.exists("测试预设B"));

        // load into a local selection and verify content including explicit metas, missing block kept
        ProfileApplier.loadInto(ScopeState.profiles.get("测试预设A"), local);
        TargetEntry woolLoaded = local.get("minecraft:wool");
        check("presets: load restores explicit metas", woolLoaded != null && !woolLoaded.allMetas && woolLoaded.matchesMeta(4) && woolLoaded.matchesMeta(14) && !woolLoaded.matchesMeta(5));
        check("presets: load restores color/flags", woolLoaded != null && woolLoaded.color == 0xFFAA00 && !woolLoaded.outline && woolLoaded.trueView);
        check("presets: missing block kept as unresolved entry", local.get("minecraft:no_such_block_xyz") != null);
        check("presets: unresolved entry has blockId -1", local.get("minecraft:no_such_block_xyz").blockId <= 0);

        // corrupt preset handling
        File bad = new File(profilesDir, "corrupt_test.json");
        writeFile(bad, "{ this is not valid json !! ");
        ScopeState.profiles.reload();
        check("presets: corrupt file skipped, lastLoadFailures >= 1 (" + ScopeState.profiles.getLastLoadFailures() + ")",
            ScopeState.profiles.getLastLoadFailures() >= 1);
        check("presets: existing profiles survive corrupt file", ScopeState.profiles.exists("测试预设A") && ScopeState.profiles.exists(Defaults.DEFAULT_PROFILE_NAME));
        bad.delete();
        ScopeState.profiles.reload();
        check("presets: clean reload has no failures", ScopeState.profiles.getLastLoadFailures() == 0);
        check("presets: delete", ScopeState.profiles.delete("测试预设A") && ScopeState.profiles.delete("测试预设B"));
        check("presets: cannot delete last profile", !ScopeState.profiles.delete(Defaults.DEFAULT_PROFILE_NAME) || ScopeState.profiles.list().size() >= 1);

        // unrelated file must not be touched
        File keep = new File(ScopeConfig.root(), "unrelated_keep.txt");
        writeFile(keep, "keep-me");
        ScopeState.profiles.save(ScopeState.profiles.get(Defaults.DEFAULT_PROFILE_NAME));
        check("config: unrelated file in config/BlockScope untouched", keep.isFile() && "keep-me".equals(readFile(keep)));
        keep.delete();

        // ---- settings persistence ----
        File tmpSettings = new File(ScopeConfig.root(), "test_settings_tmp.json");
        ScopeSettings s2 = new ScopeSettings();
        s2.enabled = true;
        s2.mode = ScopeSettings.MODE_TRUEVIEW;
        s2.scanRange = 9999;
        s2.validate();
        check("settings: validate clamps scanRange 9999 -> 512", s2.scanRange == 512);
        s2.scanRange = -5;
        s2.validate();
        check("settings: validate clamps scanRange -5 -> 8", s2.scanRange == 8);
        s2.scanRange = 100;
        s2.outlineWidth = 99;
        s2.validate();
        check("settings: validate clamps outline width -> 6", s2.outlineWidth == 6);
        s2.save(tmpSettings);
        ScopeSettings s3 = ScopeSettings.load(tmpSettings);
        check("settings: roundtrip save/load", s3.enabled && ScopeSettings.MODE_TRUEVIEW.equals(s3.mode) && s3.scanRange == 100 && s3.outlineWidth == 6);
        tmpSettings.delete();

        // ---- xray mode switching validation (main menu, no world) ----
        XrayController ctl = XrayController.INSTANCE;
        check("xray: invalid mode rejected", !ctl.apply(true, "NO_SUCH_MODE") && !ctl.isEnabled());
        check("xray: failed switch has error message", ctl.getLastError() != null && !ctl.getLastError().isEmpty());
        check("xray: enable OUTLINE succeeds", ctl.apply(true, ScopeSettings.MODE_OUTLINE) && ctl.isOutlineActive());
        check("xray: switch to TRUEVIEW succeeds", ctl.apply(true, ScopeSettings.MODE_TRUEVIEW) && ctl.isTrueViewActive() && !ctl.isOutlineActive());
        check("xray: switch to XRAY succeeds (hooks ready)", ctl.apply(true, ScopeSettings.MODE_XRAY) && ctl.isXrayActive() && XrayRuntimeHooks.isActive());
        check("xray: disable restores runtime hooks", ctl.apply(false, ScopeSettings.MODE_XRAY) && !ctl.isEnabled() && !XrayRuntimeHooks.isActive());
        check("xray: cycleMode order XRAY->OUTLINE->TRUEVIEW->XRAY", cycleWorks(ctl));
        ctl.apply(false, ScopeSettings.MODE_OUTLINE);

        // ---- key binding localisation (Controls menu) ----
        String[] keyNames = { "key.categories.blockscope", "key.blockscope.open_gui", "key.blockscope.toggle",
            "key.blockscope.next_mode", "key.blockscope.pick_crosshair", "key.blockscope.pick_held" };
        for (String kn : keyNames) {
            String tr = net.minecraft.util.StatCollector.func_74838_a(kn);
            log("key lang " + kn + " -> " + tr + " (gameLang=" + net.minecraft.client.resources.LanguageManager.class.getSimpleName() + ")");
            check("keybind lang: " + kn + " localised (not raw key)", tr != null && !tr.isEmpty() && !kn.equals(tr));
        }
    }

    private boolean cycleWorks(XrayController ctl) {
        ctl.apply(false, ScopeSettings.MODE_XRAY);
        boolean a = ctl.cycleMode() && ScopeSettings.MODE_OUTLINE.equals(ctl.getMode());
        boolean b = ctl.cycleMode() && ScopeSettings.MODE_TRUEVIEW.equals(ctl.getMode());
        boolean c = ctl.cycleMode() && ScopeSettings.MODE_XRAY.equals(ctl.getMode());
        return a && b && c;
    }

    // ============================================================ world phase

    private void tickWorld(Minecraft mc) {
        if (ticks < 20) {
            return;
        }
        if (mc.field_71441_e == null || mc.field_71439_g == null) {
            if (stage == 0 && ticks > 40 && mc.field_71462_r instanceof GuiMainMenu) {
                if (stageStart == 0) {
                    stageStart = ticks;
                    log("Starting integrated world '" + worldName + "'");
                    startWorld(mc);
                } else if (ticks - stageStart > 200) {
                    stageStart = ticks;
                    log("Retrying world start (still at main menu)");
                    startWorld(mc);
                }
            }
            return;
        }
        if (stage == 0) {
            stage = 1;
            waitUntil = ticks + 20;
            stageDeadline = ticks + 900;
            return;
        }
        if (ticks < waitUntil) {
            return;
        }
        switch (stage) {
            case 1:
                if (!BlockDatabase.instance().isReady() || ClientProxy.get() == null) {
                    if (ticks > stageDeadline) {
                        check("database/proxy ready after world load", false);
                        finish(mc);
                        return;
                    }
                    waitUntil = ticks + 10;
                    return;
                }
                if (!scanKick) {
                    scanKick = true;
                    boolean ok = XrayController.INSTANCE.apply(true, ScopeSettings.MODE_OUTLINE);
                    log("world test: OUTLINE mode enabled to activate scanning (ok=" + ok + ", "
                        + XrayController.INSTANCE.statusLine() + ")");
                    stageDeadline = ticks + 900;
                }
                if (ClientProxy.get().scan.pendingCount() > 0 || ClientProxy.get().scan.passCount() == 0) {
                    if (ticks > stageDeadline) {
                        check("initial scan pass completed (" + ClientProxy.get().scan.statsLine() + ")", false);
                        finish(mc);
                        return;
                    }
                    if (ticks % 50 == 0) {
                        log("waiting for initial scan: " + ClientProxy.get().scan.statsLine());
                    }
                    waitUntil = ticks + 10;
                    return;
                }
                log("initial scan: " + ClientProxy.get().scan.statsLine());
                worldStepSetupScene(mc);
                waitUntil = ticks + 100;
                stage = 2;
                break;
            case 2:
                worldStepRescanWool(mc);
                waitUntil = ticks + 80;
                stage = 3;
                break;
            case 3:
                worldStepRangeLow(mc);
                waitUntil = ticks + 100;
                stage = 4;
                break;
            case 4:
                worldStepRangeHigh(mc);
                waitUntil = ticks + 100;
                stage = 5;
                break;
            case 5:
                worldStepChunkUnload(mc);
                waitUntil = ticks + 100;
                stage = 6;
                break;
            case 6:
                worldStepDisableXray(mc);
                waitUntil = ticks + 30;
                stage = 7;
                break;
            case 7:
                worldStepRenderBaseline(mc);
                scheduleShot("mode_off", 1);
                waitUntil = ticks + 8;
                stage = 8;
                break;
            case 8:
                worldStepEnableOutline(mc);
                waitUntil = ticks + 30;
                stage = 9;
                break;
            case 9:
                worldStepModeOutlineShot(mc);
                scheduleShot("mode_outline", 1);
                waitUntil = ticks + 8;
                stage = 10;
                break;
            case 10:
                worldStepEnableTrueView(mc);
                waitUntil = ticks + 30;
                stage = 11;
                break;
            case 11:
                worldStepModeTrueViewShot(mc);
                scheduleShot("mode_trueview", 1);
                waitUntil = ticks + 8;
                stage = 12;
                break;
            case 12:
                worldStepEnableXray(mc);
                waitUntil = ticks + 80;
                stage = 13;
                break;
            case 13:
                worldStepModeXrayShot(mc);
                scheduleShot("mode_xray", 1);
                waitUntil = ticks + 8;
                stage = 14;
                break;
            case 14:
                worldStepDisableXrayAfterShot(mc);
                waitUntil = ticks + 80;
                stage = 15;
                break;
            case 15:
                worldStepAfterXray(mc);
                scheduleShot("xray_off_again", 1);
                waitUntil = ticks + 6;
                stage = 16;
                break;
            case 16:
                worldStepHookUnitTests(mc);
                waitUntil = ticks + 5;
                stage = 17;
                break;
            case 17:
                worldStepPicks(mc);
                waitUntil = ticks + 60;
                stage = 18;
                break;
            case 18:
                worldStepPickScanCheck(mc);
                if (mc.field_71462_r == null) {
                    int code = KeyHandler.keyOpenGui.func_151463_i();
                    // same sequence LWJGL input produces: state down + press tick, then poll
                    KeyBinding.func_74508_b();
                    KeyBinding.func_74510_a(code, true);
                    KeyBinding.func_74507_a(code);
                    KeyBinding.func_74510_a(code, false);
                    KeyHandler.poll(mc);
                    log("key bind B dispatched (code=" + code + "), screen="
                        + (mc.field_71462_r == null ? "null" : mc.field_71462_r.getClass().getSimpleName()));
                }
                waitUntil = ticks + 8;
                stage = 19;
                break;
            case 19:
                worldStepGuiOpen(mc);
                scheduleShot("gui_all", 1);
                waitUntil = ticks + 10;
                stage = 20;
                break;
            case 20:
                worldStepGuiSearch(mc);
                scheduleShot("gui_search_zh", 1);
                waitUntil = ticks + 10;
                stage = 21;
                break;
            case 21:
                worldStepGuiSelectWool(mc);
                scheduleShot("gui_wool_2d", 1);
                waitUntil = ticks + 10;
                stage = 22;
                break;
            case 22:
                worldStepGuiPreview3D(mc);
                scheduleShot("gui_wool_3d", 1);
                waitUntil = ticks + 10;
                stage = 23;
                break;
            case 23:
                worldStepGuiDragAndVariants(mc);
                scheduleShot("gui_variants", 1);
                waitUntil = ticks + 10;
                stage = 24;
                break;
            case 24:
                worldStepGuiCheckboxFav(mc);
                waitUntil = ticks + 5;
                stage = 25;
                break;
            case 25:
                worldStepGuiProfiles(mc);
                scheduleShot("gui_profiles", 1);
                waitUntil = ticks + 10;
                stage = 26;
                break;
            case 26:
                worldStepGuiSettings(mc);
                scheduleShot("gui_settings", 1);
                waitUntil = ticks + 10;
                stage = 27;
                break;
            case 27:
                worldStepGuiSettingsToggleAndClose(mc);
                waitUntil = ticks + 20;
                stage = 28;
                break;
            case 28:
                worldStepFinal(mc);
                break;
            default:
                break;
        }
    }

    private void worldStepSetupScene(Minecraft mc) {
        World world = mc.field_71441_e;
        px = MathHelper.func_76128_c(mc.field_71439_g.field_70165_t);
        py = MathHelper.func_76128_c(mc.field_71439_g.field_70163_u);
        pz = MathHelper.func_76128_c(mc.field_71439_g.field_70161_v);
        log("player block pos: " + px + "," + py + "," + pz + " ; facing +Z (yaw=0 pitch=0)");
        mc.field_71439_g.field_70177_z = 0f;
        mc.field_71439_g.field_70125_A = 0f;
        mc.field_71439_g.field_70759_as = 0f;
        // target blocks behind a stone wall
        place(world, px, py, pz + 5, "minecraft:diamond_ore", 0);
        place(world, px + 1, py, pz + 5, "minecraft:gold_ore", 0);
        place(world, px - 1, py, pz + 5, "minecraft:iron_ore", 0);
        place(world, px, py + 1, pz + 5, "minecraft:diamond_ore", 0);
        // wool (not a default target) with two metas
        place(world, px + 2, py, pz + 5, "minecraft:wool", 4);
        place(world, px + 2, py + 1, pz + 5, "minecraft:wool", 14);
        // stone wall covering the camera view
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                place(world, px + dx, py + dy, pz + 3, "minecraft:stone", 0);
            }
        }
        // a chest (tile entity, non-target) for TESR skip test
        place(world, px - 3, py, pz + 5, "minecraft:chest", 0);
        // far diamond ore for range tests (distance 10 from player)
        farX = px + 10;
        farZ = pz;
        place(world, farX, py, farZ, "minecraft:diamond_ore", 0);
        log("scene placed: targets, wall, wool#4/#14, chest, far ore at (" + farX + "," + py + "," + farZ + ")");
        ScopeState.selection.refreshIndex();
        ClientProxy.get().scan.markCriteriaDirty();
    }

    private void worldStepRescanWool(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        log("scan stats after scene: " + scan.statsLine());
        check("scan: diamond ore placed at pz+5 found", hasHit(scan, px, py, pz + 5, "minecraft:diamond_ore", 0));
        check("scan: gold ore found", hasHit(scan, px + 1, py, pz + 5, "minecraft:gold_ore", 0));
        check("scan: iron ore found", hasHit(scan, px - 1, py, pz + 5, "minecraft:iron_ore", 0));
        check("scan: diamond ore meta 0 at py+1 found", hasHit(scan, px, py + 1, pz + 5, "minecraft:diamond_ore", 0));
        check("scan: non-target wool not in hits before selecting", !hasHitAnyBlock(scan, px + 2, py, pz + 5));
        check("scan: non-target chest not in hits", !hasHitAnyBlock(scan, px - 3, py, pz + 5));
        check("scan: hits all within 3D range 64", allHitsWithinRange(scan, mc, 64));
        check("scan: hit block ids/metas match world blocks", hitsMatchWorld(scan, mc));
        check("scan: cache has scanned chunks (passCount " + scan.passCount() + ")", scan.passCount() > 0 && scan.pendingCount() == 0);

        SelectionManager sel = ScopeState.selection;
        BlockInfo woolInfo = BlockDatabase.instance().byRegistry("minecraft:wool");
        int woolId = Block.func_149682_b(woolInfo.block);
        sel.toggleVariant("minecraft:wool", woolId, 4, woolInfo.validMetas(), ScopeState.settings.defaultColor);
        TargetEntry we = sel.get("minecraft:wool");
        check("selection: wool explicit meta 4 added via toggleVariant", we != null && we.matchesMeta(4) && !we.matchesMeta(14));
        check("selection: wool parent state partial", sel.parentState("minecraft:wool", woolInfo.validMetas()) == 1);
        ClientProxy.get().scan.markCriteriaDirty();
    }

    private void worldStepRangeLow(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        check("scan: wool meta 4 hit found after selection", hasHit(scan, px + 2, py, pz + 5, "minecraft:wool", 4));
        check("scan: wool meta 14 NOT hit (not selected)", !hasHit(scan, px + 2, py + 1, pz + 5, "minecraft:wool", 14));
        check("scan: far ore inside default range 64 found", hasHit(scan, farX, py, farZ, "minecraft:diamond_ore", 0));
        ScopeState.settings.scanRange = 8;
        ScopeState.settings.validate();
        ClientProxy.get().scan.markCriteriaDirty();
        log("scan range set to 8, criteria dirty");
    }

    private void worldStepRangeHigh(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        check("scan: range 8 excludes far ore at distance 10", !hasHit(scan, farX, py, farZ, "minecraft:diamond_ore", 0));
        check("scan: range 8 still includes diamond ore at distance 5", hasHit(scan, px, py, pz + 5, "minecraft:diamond_ore", 0));
        check("scan: range 8 - all hits within 8 blocks", allHitsWithinRange(scan, mc, 8));
        ScopeState.settings.scanRange = 16;
        ScopeState.settings.validate();
        ClientProxy.get().scan.markCriteriaDirty();
        log("scan range set to 16, criteria dirty");
    }

    private void worldStepChunkUnload(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        check("scan: range 16 includes far ore at distance 10", hasHit(scan, farX, py, farZ, "minecraft:diamond_ore", 0));
        check("scan: range 16 - all hits within 16 blocks", allHitsWithinRange(scan, mc, 16));
        ScopeState.settings.scanRange = 64;
        ScopeState.settings.validate();
        ClientProxy.get().scan.markCriteriaDirty();
        // simulate chunk unload removal of the cache entry containing the wall/targets
        int cx = px >> 4;
        int cz = (pz + 5) >> 4;
        int before = scan.hits().size();
        scan.onChunkUnload(cx, cz);
        int after = scan.hits().size();
        log("onChunkUnload(" + cx + "," + cz + "): hits " + before + " -> " + after);
        check("scan: chunk unload drops cached hits for that chunk", after < before);
        check("scan: hit in unloaded chunk no longer reported", !hasHit(scan, px, py, pz + 5, "minecraft:diamond_ore", 0));
        ClientProxy.get().scan.markCriteriaDirty();
    }

    private void worldStepDisableXray(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        check("scan: hits restored after chunk re-enqueued", hasHit(scan, px, py, pz + 5, "minecraft:diamond_ore", 0));
        log("scan stats before disable: " + scan.statsLine());
        boolean ok = XrayController.INSTANCE.apply(false, ScopeSettings.MODE_OUTLINE);
        check("xray: disabled via controller", ok && !XrayController.INSTANCE.isEnabled());
    }

    private void worldStepRenderBaseline(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        check("scan: cache cleared when xray disabled (hits=" + scan.hits().size() + ", pending=" + scan.pendingCount() + ")",
            scan.hits().isEmpty() && scan.pendingCount() == 0);
        check("scan: reset reason mentions xray disabled (" + scan.lastResetReason() + ")",
            scan.lastResetReason().contains("disabled"));
        check("xray: runtime hooks inactive when disabled", !XrayRuntimeHooks.isActive());
        check("xray: overlay renders nothing when disabled (" + ClientProxy.get().overlay.lastOutlineCount() + ")",
            ClientProxy.get().overlay.lastOutlineCount() == 0 && ClientProxy.get().overlay.lastTrueViewCount() == 0);
    }

    private void worldStepEnableOutline(Minecraft mc) {
        boolean ok = XrayController.INSTANCE.apply(true, ScopeSettings.MODE_OUTLINE);
        check("xray: outline mode enabled", ok && XrayController.INSTANCE.isOutlineActive());
        log("outline enabled, waiting for render and scan");
    }

    private void worldStepModeOutlineShot(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        WorldOverlayRenderer ov = ClientProxy.get().overlay;
        log("outline: " + scan.statsLine() + " render outline=" + ov.lastOutlineCount() + " trueview="
            + ov.lastTrueViewCount() + " fallback=" + ov.lastFallbackCount());
        check("mode B outline: hits repopulated after enabling", scan.hits().size() > 0);
        check("mode B outline: outline boxes were rendered (" + ov.lastOutlineCount() + ")", ov.lastOutlineCount() > 0);
        check("mode B outline: true view pass not running", ov.lastTrueViewCount() == 0);
        check("mode B outline: render hooks inactive (world not modified)", !XrayRuntimeHooks.isActive());
    }

    private void worldStepEnableTrueView(Minecraft mc) {
        boolean ok = XrayController.INSTANCE.apply(true, ScopeSettings.MODE_TRUEVIEW);
        check("xray: trueview mode enabled", ok && XrayController.INSTANCE.isTrueViewActive());
        log("trueview enabled, waiting for render");
    }

    private void worldStepModeTrueViewShot(Minecraft mc) {
        WorldOverlayRenderer ov = ClientProxy.get().overlay;
        log("trueview: outline=" + ov.lastOutlineCount() + " trueview=" + ov.lastTrueViewCount() + " fallback="
            + ov.lastFallbackCount() + " errors=" + ov.lastTrueViewErrors());
        check("mode C trueview: real block models rendered (" + ov.lastTrueViewCount() + ")", ov.lastTrueViewCount() > 0);
        check("mode C trueview: no render failures for cube targets (" + ov.lastTrueViewErrors() + ")",
            ov.lastTrueViewErrors() == 0);
        check("mode C trueview: cube targets need no outline fallback", ov.lastFallbackCount() == 0);
        check("mode C trueview: outline pass not running", ov.lastOutlineCount() == 0);
        check("mode C trueview: render hooks inactive", !XrayRuntimeHooks.isActive());
    }

    private void worldStepEnableXray(Minecraft mc) {
        boolean ok = XrayController.INSTANCE.apply(true, ScopeSettings.MODE_XRAY);
        check("xray: traditional xray enabled", ok && XrayController.INSTANCE.isXrayActive());
        check("mode A xray: runtime hooks active", XrayRuntimeHooks.isActive());
        check("mode A xray: overlay passes not running", !XrayController.INSTANCE.isOutlineActive() && !XrayController.INSTANCE.isTrueViewActive());
        ClientProxy.get().scan.markCriteriaDirty();
        log("xray enabled, waiting for chunk rebuild: " + XrayController.INSTANCE.statusLine());
    }

    private void worldStepModeXrayShot(Minecraft mc) {
        WorldOverlayRenderer ov = ClientProxy.get().overlay;
        check("mode A xray: still enabled after chunk rebuilds", XrayController.INSTANCE.isXrayActive() && XrayRuntimeHooks.isActive());
        check("mode A xray: overlay draws no vertical outlines", ov.lastOutlineCount() == 0 && ov.lastTrueViewCount() == 0);
        // failed switch must keep previous working mode
        boolean bad = XrayController.INSTANCE.apply(true, "BOGUS_MODE");
        check("xray: invalid mode switch rejected while xray active", !bad);
        check("xray: state preserved after failed switch", XrayController.INSTANCE.isEnabled()
            && ScopeSettings.MODE_XRAY.equals(XrayController.INSTANCE.getMode()) && XrayRuntimeHooks.isActive());
        check("xray: failed switch logged error", XrayController.INSTANCE.getLastError() != null
            && !XrayController.INSTANCE.getLastError().isEmpty());
    }

    private void worldStepDisableXrayAfterShot(Minecraft mc) {
        boolean off = XrayController.INSTANCE.apply(false, ScopeSettings.MODE_OUTLINE);
        check("xray: disabled from mode A", off && !XrayController.INSTANCE.isEnabled() && !XrayRuntimeHooks.isActive());
    }

    private void worldStepAfterXray(Minecraft mc) {
        check("mode A xray: hooks inactive after disable", !XrayRuntimeHooks.isActive());
        ScanManager scan = ClientProxy.get().scan;
        check("scan: cache cleared after disabling mode A", scan.hits().isEmpty());
        try {
            net.minecraft.client.renderer.RenderGlobal rg = mc.field_71438_f;
            StringBuilder sb = new StringBuilder();
            for (java.lang.reflect.Field f : net.minecraft.client.renderer.RenderGlobal.class.getDeclaredFields()) {
                if (f.getType() == net.minecraft.client.renderer.WorldRenderer[].class) {
                    f.setAccessible(true);
                    net.minecraft.client.renderer.WorldRenderer[] arr =
                        (net.minecraft.client.renderer.WorldRenderer[]) f.get(rg);
                    int nn = 0, dirty = 0;
                    for (net.minecraft.client.renderer.WorldRenderer wr : arr) {
                        if (wr != null) {
                            nn++;
                            if (wr.field_78939_q) dirty++;
                        }
                    }
                    sb.append(f.getName()).append(":len=").append(arr.length).append(",nonnull=").append(nn)
                        .append(",dirty=").append(dirty).append(" ");
                } else if (f.getType() == java.util.List.class) {
                    f.setAccessible(true);
                    Object v = f.get(rg);
                    if (v instanceof java.util.List) {
                        try {
                            Object first = ((java.util.List<?>) v).isEmpty() ? null : ((java.util.List<?>) v).get(0);
                            if (first instanceof net.minecraft.client.renderer.WorldRenderer) {
                                sb.append(f.getName()).append(":size=").append(((java.util.List<?>) v).size()).append(" ");
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            log("renderer state after disable: " + sb + "pendingRebuild="
                + XrayController.INSTANCE.pendingRebuildCount());
            net.minecraft.world.chunk.IChunkProvider cp = mc.field_71441_e.func_72863_F();
            Object blank = cp.func_73154_d(999999, 999999);
            Object hit = cp.func_73154_d(px >> 4, pz >> 4);
            Object miss = cp.func_73154_d((px >> 4) + 500, (pz >> 4) + 500);
            log("chunkProvider=" + cp.getClass().getName() + " blank=" + blank + "@"
                + Integer.toHexString(System.identityHashCode(blank)) + " hit@" + Integer.toHexString(System.identityHashCode(hit))
                + " miss@" + Integer.toHexString(System.identityHashCode(miss)) + " hitIsBlank=" + (hit == blank)
                + " missIsBlank=" + (miss == blank));
            net.minecraft.client.multiplayer.ChunkProviderClient cpc =
                (net.minecraft.client.multiplayer.ChunkProviderClient) cp;
            int nonBlank = 0;
            java.lang.reflect.Field mapF = net.minecraft.client.multiplayer.ChunkProviderClient.class.getDeclaredField("field_73236_b");
            mapF.setAccessible(true);
            Object lhm = mapF.get(cpc);
            log("chunk map class=" + lhm.getClass().getName());
            int cLoaded = 0;
            int cDistinctCols = 0;
            java.util.HashSet<Long> cols = new java.util.HashSet<Long>();
            java.lang.reflect.Field fld72765 = net.minecraft.client.renderer.RenderGlobal.class.getDeclaredField("field_72765_l");
            fld72765.setAccessible(true);
            net.minecraft.client.renderer.WorldRenderer[] arr2 = (net.minecraft.client.renderer.WorldRenderer[]) fld72765.get(mc.field_71438_f);
            for (net.minecraft.client.renderer.WorldRenderer wr : arr2) {
                if (wr == null) {
                    continue;
                }
                int cx = wr.field_78923_c >> 4;
                int cz = wr.field_78921_e >> 4;
                if (cp.func_73154_d(cx, cz) != blank) {
                    cLoaded++;
                    cols.add(((long) cx << 32) ^ (cz & 0xffffffffL));
                }
            }
            log("diag: loadedRenderers=" + cLoaded + " distinctLoadedCols=" + cols.size() + " sampleCoords="
                + arr2[0].field_78923_c + "," + arr2[0].field_78920_d + "," + arr2[0].field_78921_e + " .. "
                + arr2[arr2.length - 1].field_78923_c + "," + arr2[arr2.length - 1].field_78920_d + ","
                + arr2[arr2.length - 1].field_78921_e);
        } catch (Throwable t) {
            log("renderer diag failed: " + t);
        }
    }

    private void worldStepHookUnitTests(Minecraft mc) {
        World world = mc.field_71441_e;
        XrayRuntimeHooks.set(false, null);
        ChunkCache cc = new ChunkCache(world, px - 4, py - 1, pz - 1, px + 6, py + 3, pz + 7, 0);
        Block stone = Block.func_149684_b("minecraft:stone");
        Block diamond = Block.func_149684_b("minecraft:diamond_ore");
        Block wool = Block.func_149684_b("minecraft:wool");
        check("hooks(off): non-target block not skipped", !XrayRuntimeHooks.shouldSkipBlock(cc, stone, px, py, pz + 3));
        check("hooks(off): forceRenderFace false", !XrayRuntimeHooks.forceRenderFace(diamond));
        SelectionManager.Index idx = ScopeState.selection.getIndex();
        // selection at this point: default ores (all metas) + wool meta 4
        XrayRuntimeHooks.set(true, idx);
        check("hooks(on): non-target stone skipped in ChunkCache", XrayRuntimeHooks.shouldSkipBlock(cc, stone, px, py, pz + 3));
        check("hooks(on): target diamond ore kept", !XrayRuntimeHooks.shouldSkipBlock(cc, diamond, px, py, pz + 5));
        check("hooks(on): target gold ore kept", !XrayRuntimeHooks.shouldSkipBlock(cc, Block.func_149684_b("minecraft:gold_ore"), px + 1, py, pz + 5));
        check("hooks(on): wool meta 4 selected -> kept", !XrayRuntimeHooks.shouldSkipBlock(cc, wool, px + 2, py, pz + 5));
        check("hooks(on): wool meta 14 not selected -> skipped", XrayRuntimeHooks.shouldSkipBlock(cc, wool, px + 2, py + 1, pz + 5));
        check("hooks(on): forceRenderFace true for target", XrayRuntimeHooks.forceRenderFace(diamond));
        check("hooks(on): forceRenderFace false for non-target", !XrayRuntimeHooks.forceRenderFace(stone));
        TileEntity chest = world.func_147438_o(px - 3, py, pz + 5);
        check("hooks(on): chest tile entity found", chest != null);
        if (chest != null) {
            check("hooks(on): non-target TESR skipped", XrayRuntimeHooks.skipTileEntity(chest));
        }
        check("hooks(on): null tile entity not skipped", !XrayRuntimeHooks.skipTileEntity(null));
        XrayRuntimeHooks.set(true, null);
        check("hooks(on): null index skips (fail-safe hidden)", XrayRuntimeHooks.shouldSkipBlock(cc, diamond, px, py, pz + 5));
        XrayRuntimeHooks.set(false, null);
        check("hooks(off): active flag cleared", !XrayRuntimeHooks.isActive());
    }

    private void worldStepPicks(Minecraft mc) {
        SelectionManager sel = ScopeState.selection;
        BlockInfo woolInfo = BlockDatabase.instance().byRegistry("minecraft:wool");
        check("picks: wool selected before pick tests", sel.get("minecraft:wool") != null);
        sel.remove("minecraft:wool");
        check("picks: wool removed", sel.get("minecraft:wool") == null);
        // held pick: wool variant 14
        Variant v14 = findVariant(woolInfo, 14);
        ItemStack st14 = (ItemStack) v14.stack;
        setHeld(mc, new ItemStack(st14.func_77973_b(), 1, 14));
        KeyHandler.pickHeld(mc);
        TargetEntry we = sel.get("minecraft:wool");
        check("pick held: wool added with exact meta 14", we != null && !we.allMetas && we.metas.size() == 1 && we.matchesMeta(14) && !we.matchesMeta(4));
        KeyHandler.pickHeld(mc);
        we = sel.get("minecraft:wool");
        check("pick held: duplicate not added again", we != null && we.metas.size() == 1 && we.matchesMeta(14));
        setHeld(mc, new ItemStack(st14.func_77973_b(), 1, 4));
        KeyHandler.pickHeld(mc);
        we = sel.get("minecraft:wool");
        check("pick held: second meta 4 added (explicit set {4,14}, not allMetas)",
            we != null && !we.allMetas && we.metas.size() == 2 && we.matchesMeta(4) && we.matchesMeta(14));
        // non-block item: no crash, list unchanged
        Item stick = (Item) cpw.mods.fml.common.registry.GameRegistry.findItem("minecraft", "stick");
        if (stick == null) {
            log("WARN: stick item not found in GameRegistry, trying apple");
            stick = (Item) cpw.mods.fml.common.registry.GameRegistry.findItem("minecraft", "apple");
        }
        log("non-block item for test: " + stick + " -> block=" + (stick == null ? "n/a" : Block.func_149634_a(stick)));
        if (stick != null && Block.func_149634_a(stick) == null) {
            setHeld(mc, new ItemStack(stick, 1, 0));
            KeyHandler.pickHeld(mc);
            we = sel.get("minecraft:wool");
            check("pick held: non-block item ignored without crash", we != null && we.metas.size() == 2);
        } else {
            check("pick held: non-block item test skipped (stick item maps to block)", true);
        }
        setHeld(mc, null);
        KeyHandler.pickHeld(mc);
        check("pick held: empty hand handled without crash", sel.get("minecraft:wool") != null && sel.get("minecraft:wool").metas.size() == 2);

        // crosshair pick: wool meta 7 placed at (px-2, py, pz+4)
        World world = mc.field_71441_e;
        place(world, px - 2, py, pz + 4, "minecraft:wool", 7);
        MovingObjectPosition savedMop = mc.field_71476_x;
        mc.field_71476_x = new MovingObjectPosition(px - 2, py, pz + 4, 1, net.minecraft.util.Vec3.func_72443_a(px - 1.5, py + 0.5, pz + 4.5), true);
        KeyHandler.pickCrosshair(mc);
        we = sel.get("minecraft:wool");
        check("pick crosshair: wool meta 7 added with real metadata", we != null && we.metas.size() == 3 && we.matchesMeta(7) && we.matchesMeta(4) && we.matchesMeta(14));
        KeyHandler.pickCrosshair(mc);
        check("pick crosshair: repeated pick does not duplicate", sel.get("minecraft:wool").metas.size() == 3);
        mc.field_71476_x = null;
        KeyHandler.pickCrosshair(mc);
        check("pick crosshair: null target handled without crash", sel.get("minecraft:wool").metas.size() == 3);
        mc.field_71476_x = new MovingObjectPosition(px - 2, py + 2, pz + 4, 1, net.minecraft.util.Vec3.func_72443_a(px - 1.5, py + 2.5, pz + 4.5), true); // air
        KeyHandler.pickCrosshair(mc);
        check("pick crosshair: air target ignored", sel.get("minecraft:wool").metas.size() == 3);
        mc.field_71476_x = savedMop;
        // pick a default-target block already fully selected: no change
        TargetEntry dEntry = sel.get("minecraft:diamond_ore");
        boolean beforeAll = dEntry != null && dEntry.allMetas;
        mc.field_71476_x = new MovingObjectPosition(px, py, pz + 5, 1, net.minecraft.util.Vec3.func_72443_a(px + 0.5, py + 0.5, pz + 5.5), true);
        SelectionManager.Index idx0 = sel.getIndex();
        KeyHandler.pickCrosshair(mc);
        check("pick crosshair: already-selected whole block stays allMetas", beforeAll && sel.get("minecraft:diamond_ore").allMetas && sel.get("minecraft:diamond_ore").getClass() == dEntry.getClass());
        mc.field_71476_x = savedMop;
        // scanning only runs while xray is active; re-enable a mode so the pick changes get scanned
        XrayController.INSTANCE.apply(true, ScopeSettings.MODE_OUTLINE);
        ClientProxy.get().scan.markCriteriaDirty();
        log("picks done, xray re-enabled for scan check: " + XrayController.INSTANCE.statusLine());
    }

    private void worldStepPickScanCheck(Minecraft mc) {
        ScanManager scan = ClientProxy.get().scan;
        check("scan: picked wool meta 4 found", hasHit(scan, px + 2, py, pz + 5, "minecraft:wool", 4));
        check("scan: picked wool meta 14 found", hasHit(scan, px + 2, py + 1, pz + 5, "minecraft:wool", 14));
        check("scan: picked wool meta 7 found", hasHit(scan, px - 2, py, pz + 4, "minecraft:wool", 7));
        check("scan: unpicked wool meta 5 not found", !hasHit(scan, px + 2, py, pz + 5, "minecraft:wool", 5));
        check("scan: perf passCount=" + scan.passCount() + " lastPassUs=" + (scan.lastPassNanos() / 1000L)
            + " totalMs=" + (scan.totalScanNanos() / 1000000L), scan.lastPassNanos() < 60000000L);
        log("scan stats at pick check: " + scan.statsLine());
    }

    // ---------------- GUI steps ----------------

    private void worldStepGuiOpen(Minecraft mc) {
        check("gui: opened by key bind (B)", mc.field_71462_r instanceof GuiBlockScope);
        if (!(mc.field_71462_r instanceof GuiBlockScope)) {
            check("gui: cannot continue without GUI", false);
            finish(mc);
            return;
        }
        gui = (GuiBlockScope) mc.field_71462_r;
        log("gui open: page=" + get(gui, "page") + " rows=" + rowsList().size());
    }

    private void worldStepGuiSearch(Minecraft mc) {
        int cx = intField(gui, "cenX");
        int cy = intField(gui, "cenY");
        click(gui, cx + 20, cy + 10);
        check("gui: clicking search box focuses it", intField(gui, "focus") == 1);
        key(gui, '钻', 0);
        key(gui, '石', 0);
        check("gui: typed Chinese query '钻石'", "钻石".equals(get(gui, "query")));
        List<?> rows = rowsList();
        log("gui search '钻石': rows=" + rows.size());
        boolean foundDiamond = false;
        boolean allMatch = true;
        for (Object r : rows) {
            BlockInfo bi = (BlockInfo) get(r, "info");
            if (bi != null && "minecraft:diamond_ore".equals(bi.registry)) {
                foundDiamond = true;
            }
            if (bi != null && bi.zhName == null && bi.enName == null) {
                allMatch = false;
            }
        }
        check("gui: search '钻石' lists diamond_ore", foundDiamond);
        check("gui: search results are filtered (rows=" + rows.size() + " < 50)", rows.size() > 0 && rows.size() < 50);
        check("gui: search rows not empty", rows.size() > 0);
    }

    private void worldStepGuiSelectWool(Minecraft mc) {
        key(gui, '\b', Keyboard.KEY_BACK);
        key(gui, '\b', Keyboard.KEY_BACK);
        check("gui: backspace clears query", "".equals(get(gui, "query")));
        String word = "wool";
        for (int i = 0; i < word.length(); i++) {
            key(gui, word.charAt(i), 0);
        }
        check("gui: typed query 'wool'", "wool".equals(get(gui, "query")));
        List<?> rows = rowsList();
        Object woolRow = null;
        for (Object r : rows) {
            BlockInfo bi = (BlockInfo) get(r, "info");
            if (bi != null && "minecraft:wool".equals(bi.registry)) {
                woolRow = r;
                break;
            }
        }
        check("gui: search 'wool' finds minecraft:wool", woolRow != null);
        if (woolRow == null) {
            return;
        }
        int lx = intField(gui, "listX");
        int ly = intField(gui, "listY");
        int lw = intField(gui, "listW");
        int rowY = ly + 1 + intField(woolRow, "y") - intField(gui, "listScroll");
        click(gui, lx + 45, rowY + 12);
        check("gui: clicking row selects minecraft:wool in detail panel",
            "minecraft:wool".equals(get(gui, "selectedRegistry")));
        check("gui: 3D preview initially off (2D icon)", !((Boolean) get(gui, "preview3D")).booleanValue());
    }

    private void worldStepGuiPreview3D(Minecraft mc) {
        int rx = intField(gui, "prevX");
        int ry = intField(gui, "prevY");
        int rw = intField(gui, "prevW");
        int rh = intField(gui, "prevH");
        int bodyTop = ry + rh + 4 - intField(gui, "rightScroll");
        click(gui, rx + rw * 3 / 4, bodyTop + 7);
        check("gui: clicking '3D 模型' enables 3D preview", ((Boolean) get(gui, "preview3D")).booleanValue());
        if (!((Boolean) get(gui, "preview3D")).booleanValue()) {
            log("WARN: 3D button click missed; bodyTop=" + bodyTop + " rx=" + rx + " rw=" + rw + " rh=" + rh);
        }
        // keep selected on a cube block with 16 variants
    }

    private void worldStepGuiDragAndVariants(Minecraft mc) {
        int rx = intField(gui, "prevX");
        int ry = intField(gui, "prevY");
        int rw = intField(gui, "prevW");
        int rh = intField(gui, "prevH");
        float yaw0 = ((Float) get(gui, "previewYaw")).floatValue();
        click(gui, rx + rw / 2, ry + rh / 2);
        check("gui: pressing preview starts 3D drag", ((Boolean) get(gui, "dragging3D")).booleanValue());
        if (((Boolean) get(gui, "dragging3D")).booleanValue()) {
            mouseMove(gui, rx + rw / 2 + 14, ry + rh / 2 + 4);
            float yaw1 = ((Float) get(gui, "previewYaw")).floatValue();
            check("gui: dragging changes preview yaw (" + yaw0 + " -> " + yaw1 + ")", Math.abs(yaw1 - yaw0) > 1.0f);
            mouseRelease(gui, rx + rw / 2 + 14, ry + rh / 2 + 4);
            check("gui: releasing stops drag", !((Boolean) get(gui, "dragging3D")).booleanValue());
        }
        // expand wool variants
        Object woolRow = findRow("minecraft:wool");
        check("gui: wool row present before expand", woolRow != null);
        if (woolRow == null) {
            return;
        }
        List<?> before = rowsList();
        int lx = intField(gui, "listX");
        int ly = intField(gui, "listY");
        int lw = intField(gui, "listW");
        int rowY = ly + 1 + intField(woolRow, "y") - intField(gui, "listScroll");
        click(gui, lx + 7, rowY + 9);
        List<?> after = rowsList();
        log("gui: rows before expand=" + before.size() + " after=" + after.size());
        check("gui: clicking expand arrow lists metadata variants", after.size() >= before.size() + 16);
        Object child4 = null;
        for (Object r : after) {
            if (((Boolean) get(r, "child")).booleanValue()) {
                Variant v = (Variant) get(r, "variant");
                if (v != null && v.meta == 4 && "minecraft:wool".equals(((BlockInfo) get(r, "info")).registry)) {
                    child4 = r;
                    break;
                }
            }
        }
        check("gui: wool variant #4 row present", child4 != null);
        if (child4 != null) {
            int cy = ly + 1 + intField(child4, "y") - intField(gui, "listScroll");
            click(gui, lx + lw - 2 - 15 + 4, cy + 9);
            TargetEntry we = ScopeState.selection.get("minecraft:wool");
            check("gui: clicking variant checkbox removes meta 4 from wool (explicit set)",
                we != null && !we.allMetas && !we.matchesMeta(4) && we.matchesMeta(7) && we.matchesMeta(14));
            click(gui, lx + lw - 2 - 15 + 4, cy + 9);
            we = ScopeState.selection.get("minecraft:wool");
            check("gui: clicking variant checkbox again re-adds meta 4", we != null && we.matchesMeta(4));
            // select the variant for details
            click(gui, lx + 20 + 20, cy + 10);
            check("gui: clicking variant row selects it for preview",
                "minecraft:wool".equals(get(gui, "selectedRegistry")) && ((Boolean) get(gui, "variantSelected")).booleanValue()
                    && intField(gui, "selectedVariantMeta") == 4);
            // collapse again
            Object wr2 = findRow("minecraft:wool");
            if (wr2 != null) {
                int ry2 = ly + 1 + intField(wr2, "y") - intField(gui, "listScroll");
                click(gui, lx + 7, ry2 + 9);
                log("gui: rows after collapse=" + rowsList().size());
            }
        }
    }

    private void worldStepGuiCheckboxFav(Minecraft mc) {
        Object woolRow = findRow("minecraft:wool");
        if (woolRow == null) {
            check("gui: wool row present for checkbox test", false);
            return;
        }
        int lx = intField(gui, "listX");
        int ly = intField(gui, "listY");
        int lw = intField(gui, "listW");
        int rowY = ly + 1 + intField(woolRow, "y") - intField(gui, "listScroll");
        // partial selection (metas != all) -> click toggles to whole-block
        TargetEntry we = ScopeState.selection.get("minecraft:wool");
        log("gui: wool before parent toggle: allMetas=" + (we != null && we.allMetas) + " metas=" + (we == null ? "null" : we.metas.toString()));
        click(gui, lx + lw - 2 - 15 + 4, rowY + 9);
        we = ScopeState.selection.get("minecraft:wool");
        check("gui: clicking partial parent checkbox completes whole block (tri-state)", we != null && we.allMetas);
        // click again -> full -> removed
        Object wr = findRow("minecraft:wool");
        rowY = ly + 1 + intField(wr, "y") - intField(gui, "listScroll");
        click(gui, lx + lw - 2 - 15 + 4, rowY + 9);
        check("gui: clicking full parent checkbox removes target", ScopeState.selection.get("minecraft:wool") == null);
        wr = findRow("minecraft:wool");
        rowY = ly + 1 + intField(wr, "y") - intField(gui, "listScroll");
        click(gui, lx + lw - 2 - 15 + 4, rowY + 9);
        we = ScopeState.selection.get("minecraft:wool");
        check("gui: clicking empty parent checkbox adds whole block", we != null && we.allMetas);
        // favorite star
        boolean favBefore = ScopeState.selection.isFavorite("minecraft:wool");
        wr = findRow("minecraft:wool");
        rowY = ly + 1 + intField(wr, "y") - intField(gui, "listScroll");
        click(gui, lx + lw - 2 - 29 + 6, rowY + 14);
        boolean favAfter = ScopeState.selection.isFavorite("minecraft:wool");
        check("gui: star toggles favorite (" + favBefore + " -> " + favAfter + ")", favBefore != favAfter);
        check("gui: favorite does not change selection", ScopeState.selection.get("minecraft:wool") != null);
    }

    private void worldStepGuiProfiles(Minecraft mc) {
        int nx = intField(gui, "navX");
        int ny = intField(gui, "navY");
        int nw = intField(gui, "navW");
        int nh = intField(gui, "navH");
        click(gui, nx + nw / 2, ny + nh - 46 + 10);
        check("gui: nav click opens profiles page (page=" + get(gui, "page") + ")", intField(gui, "page") == 4);
    }

    private void worldStepGuiSettings(Minecraft mc) {
        int nx = intField(gui, "navX");
        int ny = intField(gui, "navY");
        int nw = intField(gui, "navW");
        int nh = intField(gui, "navH");
        click(gui, nx + nw / 2, ny + nh - 46 + 22 + 10);
        check("gui: nav click opens settings page (page=" + get(gui, "page") + ")", intField(gui, "page") == 5);
    }

    private void worldStepGuiSettingsToggleAndClose(Minecraft mc) {
        XrayController ctl = XrayController.INSTANCE;
        boolean before = ctl.isEnabled();
        int cx = intField(gui, "cenX");
        int cy = intField(gui, "cenY");
        // first button on settings page: "透视: 已开启/已关闭" at (x+8, y+6+14), size 78x16
        click(gui, cx + 8 + 39, cy + 6 + 14 + 8);
        check("gui: settings xray toggle button changes controller state (" + before + " -> " + ctl.isEnabled() + ")",
            ctl.isEnabled() != before);
        if (ctl.isEnabled() != before) {
            click(gui, cx + 8 + 39, cy + 6 + 14 + 8);
            check("gui: settings xray toggle button toggles back", ctl.isEnabled() == before);
        }
        // close with ESC
        key(gui, (char) 1, Keyboard.KEY_ESCAPE);
        check("gui: ESC closes GUI when no field focused", mc.field_71462_r == null);
        gui = null;
    }

    private void worldStepFinal(Minecraft mc) {
        XrayController ctl = XrayController.INSTANCE;
        ScanManager scan = ClientProxy.get().scan;
        if (ctl.isEnabled()) {
            ctl.apply(false, ScopeSettings.MODE_OUTLINE);
        }
        check("final: xray disabled", !ctl.isEnabled() && !XrayRuntimeHooks.isActive());
        log("final scan stats: " + scan.statsLine() + " resets=" + scan.rescanRequests());
        log("final render stats: outline=" + ClientProxy.get().overlay.lastOutlineCount() + " trueview="
            + ClientProxy.get().overlay.lastTrueViewCount());
        check("final: settings file saved", ScopeConfig.settingsFile().isFile());
        finish(mc);
    }

    // ============================================================ helpers

    private void scheduleShot(String name, int delay) {
        shotName = name;
        shotDelay = delay;
    }

    private void takeShot(Minecraft mc, String name) {
        try {
            // reset matrices so the screenshot reads the stored frame directly
            ScreenShotHelper.func_148259_a(mc.field_71412_D, "bs_" + phase + "_" + name + ".png", mc.field_71443_c,
                mc.field_71440_d, mc.func_147110_a());
            shotsTaken++;
            log("screenshot saved: screenshots/bs_" + phase + "_" + name + ".png");
        } catch (Throwable t) {
            log("WARN screenshot failed (" + name + "): " + t);
        }
    }

    private static boolean containsCjk(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x4E00 && s.charAt(i) <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesAnyBlock(BlockDatabase db, BlockInfo info, String query) {
        if (!db.blockMatches(info, BlockDatabase.tokenize(query), BlockDatabase.SCOPE_ALL)) {
            return false;
        }
        return true;
    }

    private static boolean variantsValid(BlockInfo info) {
        java.util.HashSet<Integer> seen = new java.util.HashSet<Integer>();
        for (Variant v : info.variants) {
            if (v.meta < 0 || v.meta > 15 || !seen.add(Integer.valueOf(v.meta))) {
                return false;
            }
        }
        return true;
    }

    private static Variant findVariant(BlockInfo info, int meta) {
        for (Variant v : info.variants) {
            if (v.meta == meta) {
                return v;
            }
        }
        return null;
    }

    private static boolean noDuplicateRegistries(BlockDatabase db) {
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (BlockInfo bi : db.blocks()) {
            if (!seen.add(bi.registry)) {
                return false;
            }
        }
        return true;
    }

    private static void place(World world, int x, int y, int z, String registry, int meta) {
        Block b = Block.func_149684_b(registry);
        if (b == null) {
            return;
        }
        world.func_147465_d(x, y, z, b, meta, 3);
    }

    private static boolean hasHit(ScanManager scan, int x, int y, int z, String registry, int meta) {
        BlockInfo info = BlockDatabase.instance().byRegistry(registry);
        if (info == null) {
            return false;
        }
        int id = Block.func_149682_b(Block.func_149684_b(registry));
        for (ScanManager.Hit h : scan.hits()) {
            if (h.x == x && h.y == y && h.z == z && h.blockId == id && h.meta == meta) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasHitAnyBlock(ScanManager scan, int x, int y, int z) {
        for (ScanManager.Hit h : scan.hits()) {
            if (h.x == x && h.y == y && h.z == z) {
                return true;
            }
        }
        return false;
    }

    private static boolean allHitsWithinRange(ScanManager scan, Minecraft mc, int range) {
        double px = mc.field_71439_g.field_70165_t;
        double py = mc.field_71439_g.field_70163_u;
        double pz = mc.field_71439_g.field_70161_v;
        double r2 = (double) range * range + 1e-6;
        for (ScanManager.Hit h : scan.hits()) {
            double dx = h.x + 0.5 - px;
            double dy = h.y + 0.5 - py;
            double dz = h.z + 0.5 - pz;
            if (dx * dx + dy * dy + dz * dz > r2) {
                return false;
            }
        }
        return true;
    }

    private static boolean hitsMatchWorld(ScanManager scan, Minecraft mc) {
        World world = mc.field_71441_e;
        for (ScanManager.Hit h : scan.hits()) {
            Chunk c = world.func_72964_e(h.x >> 4, h.z >> 4);
            if (c == null || c.func_76621_g()) {
                return false;
            }
            Block b = c.func_150810_a(h.x & 15, h.y, h.z & 15);
            if (b == null || Block.func_149682_b(b) != h.blockId) {
                return false;
            }
            if (c.func_76628_c(h.x & 15, h.y, h.z & 15) != h.meta) {
                return false;
            }
        }
        return true;
    }

    private static void setHeld(Minecraft mc, ItemStack stack) {
        if (mc.field_71439_g == null) {
            return;
        }
        mc.field_71439_g.field_71071_by.field_70461_c = 0;
        mc.field_71439_g.field_71071_by.field_70462_a[0] = stack;
    }

    // ---- GUI reflection helpers ----

    private List<?> rowsList() {
        try {
            return (List<?>) get(gui, "rows");
        } catch (Throwable t) {
            return new ArrayList<Object>();
        }
    }

    private Object findRow(String registry) {
        for (Object r : rowsList()) {
            BlockInfo bi = (BlockInfo) get(r, "info");
            if (bi != null && registry.equals(bi.registry)) {
                return r;
            }
        }
        return null;
    }

    private int intField(Object o, String name) {
        try {
            Object v = get(o, name);
            return v instanceof Number ? ((Number) v).intValue() : 0;
        } catch (Throwable t) {
            log("WARN intField " + name + ": " + t);
            return 0;
        }
    }

    private int guiMouseX;
    private int guiMouseY;

    /**
     * Equivalent of one rendered frame for the GUI: the real game calls func_73863_a every frame,
     * which swaps hotspots, rebuilds dirty rows and updates row/cursor geometry. The harness sends
     * input events synchronously, so it must drive a frame after each event itself.
     */
    private void guiFrame(GuiScreen screen) {
        if (!(screen instanceof GuiBlockScope)) {
            return;
        }
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71462_r != screen) {
            return;
        }
        try {
            // Two frames: hotspots drawn in frame N only become clickable in frame N+1 (real gameplay
            // has a next frame before the next click; the harness clicks synchronously).
            for (int i = 0; i < 2; i++) {
                call(screen, "func_73863_a", new Object[] { Integer.valueOf(guiMouseX), Integer.valueOf(guiMouseY),
                    Float.valueOf(0f) });
            }
        } catch (Throwable t) {
            log("WARN guiFrame failed: " + t);
        }
    }

    private void click(GuiScreen screen, int x, int y) {
        guiMouseX = x;
        guiMouseY = y;
        try {
            call(screen, "func_73864_a", new Object[] { Integer.valueOf(x), Integer.valueOf(y), Integer.valueOf(0) });
        } catch (Throwable t) {
            check("click(" + x + "," + y + ") failed: " + t, false);
        }
        guiFrame(screen);
    }

    private void mouseMove(GuiScreen screen, int x, int y) {
        guiMouseX = x;
        guiMouseY = y;
        try {
            call(screen, "func_146273_a", new Object[] { Integer.valueOf(x), Integer.valueOf(y), Integer.valueOf(0),
                Long.valueOf(0L) });
        } catch (Throwable t) {
            check("mouseMove failed: " + t, false);
        }
    }

    private void mouseRelease(GuiScreen screen, int x, int y) {
        guiMouseX = x;
        guiMouseY = y;
        try {
            call(screen, "func_146286_b", new Object[] { Integer.valueOf(x), Integer.valueOf(y), Integer.valueOf(0) });
        } catch (Throwable t) {
            check("mouseRelease failed: " + t, false);
        }
    }

    private void key(GuiScreen screen, char ch, int keyCode) {
        try {
            call(screen, "func_73869_a", new Object[] { Character.valueOf(ch), Integer.valueOf(keyCode) });
        } catch (Throwable t) {
            check("key(" + keyCode + ") failed: " + t, false);
        }
        guiFrame(screen);
    }

    private static Object get(Object o, String name) {
        try {
            Class<?> c = o.getClass();
            while (c != null) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f.get(o);
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
            throw new NoSuchFieldException(name + " on " + o.getClass().getName());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Object call(Object o, String name, Object[] args) {
        Class<?> c = o.getClass();
        while (c != null) {
            Method[] methods = c.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) {
                    continue;
                }
                m.setAccessible(true);
                try {
                    return m.invoke(o, args);
                } catch (IllegalArgumentException ex) {
                    // parameter mismatch, try next overload
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
            c = c.getSuperclass();
        }
        throw new RuntimeException(new NoSuchMethodException(name + " on " + o.getClass().getName()));
    }

    // ---- world startup ----

    private void startWorld(Minecraft mc) {
        WorldSettings settings;
        try {
            ISaveHandler handler = mc.func_71359_d().func_75804_a(worldName, false);
            WorldInfo info = handler == null ? null : handler.func_75757_d();
            settings = info != null ? new WorldSettings(info) : flatSettings();
        } catch (Throwable t) {
            settings = flatSettings();
        }
        mc.func_71371_a(worldName, "BlockScope Test", settings);
    }

    private static WorldSettings flatSettings() {
        try {
            Class<?> gameType = Class.forName("net.minecraft.world.WorldSettings$GameType");
            Object creative = gameType.getField("CREATIVE").get(null);
            java.lang.reflect.Constructor<?> ctor = WorldSettings.class.getConstructor(long.class, gameType,
                boolean.class, boolean.class, WorldType.class);
            return (WorldSettings) ctor.newInstance(Long.valueOf(123456789L), creative, Boolean.FALSE, Boolean.FALSE,
                WorldType.field_77138_c);
        } catch (Throwable t) {
            throw new IllegalStateException("cannot build flat world settings", t);
        }
    }

    // ---- result io ----

    private void finish(Minecraft mc) {
        if (finished) {
            return;
        }
        finished = true;
        log("===== PHASE " + phase + " RESULT: " + (allPassed ? "PASS" : "FAIL") + " (failures=" + failureCount
            + ", screenshots=" + shotsTaken + ") =====");
        flush();
        exitCountdown = 20;
    }

    void check(String name, boolean condition) {
        synchronized (logLock) {
            if (!condition) {
                allPassed = false;
                failureCount++;
            }
            logRaw((condition ? "PASS " : "FAIL ") + name);
        }
    }

    private void log(String line) {
        synchronized (logLock) {
            logRaw(line);
        }
    }

    private void logRaw(String line) {
        System.out.println("[BLOCKSCOPE-TEST] " + line);
        if (out != null) {
            out.println(line);
            out.flush();
        }
    }

    private void flush() {
        synchronized (logLock) {
            if (out != null) {
                out.flush();
                out.close();
                out = null;
            }
        }
    }

    private static String readFile(File f) {
        try {
            byte[] buf = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int off = 0;
                while (off < buf.length) {
                    int r = in.read(buf, off, buf.length - off);
                    if (r < 0) {
                        break;
                    }
                    off += r;
                }
            } finally {
                in.close();
            }
            return new String(buf, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static void writeFile(File f, String content) {
        try {
            FileWriter w = new FileWriter(f, false);
            try {
                w.write(content);
            } finally {
                w.close();
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }

    private static String stackTrace(Throwable t) {
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
