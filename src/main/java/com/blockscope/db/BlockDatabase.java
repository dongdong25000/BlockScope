package com.blockscope.db;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.blockscope.selection.BlockRegistryNames;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.StatCollector;

/**
 * Live database of every registered block in the current modpack, built at runtime from
 * the Forge/Minecraft 1.7.10 block registry. Nothing is hardcoded: vanilla, Nevermine 2,
 * Thaumcraft 4 and any other Forge mod blocks are discovered automatically.
 */
public class BlockDatabase {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");
    private static final BlockDatabase INSTANCE = new BlockDatabase();

    public static final String SCOPE_ALL = "all";
    public static final String SCOPE_NAME = "name";
    public static final String SCOPE_REGISTRY = "registry";

    private final LangData langData = new LangData();
    private volatile List<BlockInfo> blocks = new ArrayList<BlockInfo>();
    private final Map<String, BlockInfo> byRegistry = new LinkedHashMap<String, BlockInfo>();
    private final Map<Integer, BlockInfo> byId = new HashMap<Integer, BlockInfo>();
    private final LinkedHashMap<String, String> modNames = new LinkedHashMap<String, String>();
    private final LinkedHashMap<String, Integer> modBlockCounts = new LinkedHashMap<String, Integer>();
    private volatile String currentLang = "en_US";
    private volatile int buildWarnings;
    private volatile boolean ready;

    private BlockDatabase() {
    }

    public static BlockDatabase instance() {
        return INSTANCE;
    }

    public boolean isReady() {
        return ready;
    }

    public LangData lang() {
        return langData;
    }

    public List<BlockInfo> blocks() {
        return blocks;
    }

    public BlockInfo byRegistry(String registry) {
        return registry == null ? null : byRegistry.get(registry);
    }

    public BlockInfo byId(int id) {
        return byId.get(Integer.valueOf(id));
    }

    public String modName(String modId) {
        String n = modNames.get(modId);
        return n != null ? n : modId;
    }

    public Map<String, String> modNames() {
        return modNames;
    }

    public Map<String, Integer> modBlockCounts() {
        return modBlockCounts;
    }

    public String currentLang() {
        return currentLang;
    }

    public int buildWarnings() {
        return buildWarnings;
    }

    public int variantCount() {
        int n = 0;
        for (BlockInfo b : blocks) {
            n += b.variants.size();
        }
        return n;
    }

    /** Builds (or rebuilds) the entire database. Must be called on the client thread. */
    public synchronized boolean build(Minecraft mc, String language) {
        long start = System.currentTimeMillis();
        if (language != null && !language.isEmpty()) {
            currentLang = language;
        }
        langData.reload(mc);
        modNames.clear();
        modBlockCounts.clear();
        try {
            List<?> mods = Loader.instance().getActiveModList();
            for (Object o : mods) {
                if (o instanceof ModContainer) {
                    ModContainer c = (ModContainer) o;
                    modNames.put(c.getModId(), c.getName());
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[BlockScope] Could not read mod list: " + t);
        }
        modNames.put("minecraft", "Minecraft");

        List<BlockInfo> built = new ArrayList<BlockInfo>();
        Map<String, BlockInfo> regMap = new LinkedHashMap<String, BlockInfo>();
        Map<Integer, BlockInfo> idMap = new HashMap<Integer, BlockInfo>();
        int warnings = 0;

        Set<String> keys = new LinkedHashSet<String>();
        try {
            Set<?> raw = Block.field_149771_c.func_148742_b();
            for (Object o : raw) {
                if (o instanceof String) {
                    keys.add((String) o);
                }
            }
        } catch (Throwable t) {
            LOGGER.error("[BlockScope] Failed to enumerate block registry: " + t);
            return false;
        }
        // Also backfill by numeric id in case some mod registered a block without a key.
        Map<Integer, Block> idBackfill = new HashMap<Integer, Block>();
        for (int id = 0; id < 4096; id++) {
            try {
                Block b = Block.func_149729_e(id);
                if (b != null && BlockRegistryNames.nameOf(b) == null) {
                    idBackfill.put(Integer.valueOf(id), b);
                }
            } catch (Throwable t) {
                // ignore holes in registry
            }
        }

        List<String> sortedKeys = new ArrayList<String>(keys);
        Collections.sort(sortedKeys);
        for (String key : sortedKeys) {
            Block block;
            try {
                block = Block.func_149684_b(key);
            } catch (Throwable t) {
                block = null;
            }
            if (block == null) {
                continue;
            }
            BlockInfo info;
            try {
                info = buildBlock(block, key);
            } catch (Throwable t) {
                warnings++;
                LOGGER.warn("[BlockScope] Failed to index block " + key + ": " + t);
                continue;
            }
            if (info == null) {
                continue;
            }
            if (regMap.containsKey(info.registry) || idMap.containsKey(Integer.valueOf(info.id))) {
                continue;
            }
            built.add(info);
            regMap.put(info.registry, info);
            idMap.put(Integer.valueOf(info.id), info);
            Integer c = modBlockCounts.get(info.modId);
            modBlockCounts.put(info.modId, Integer.valueOf(c == null ? 1 : c.intValue() + 1));
        }
        for (Map.Entry<Integer, Block> e : idBackfill.entrySet()) {
            if (idMap.containsKey(e.getKey())) {
                continue;
            }
            Block b = e.getValue();
            String reg = "unknown:" + e.getKey();
            try {
                BlockInfo info = buildBlock(b, reg);
                if (info != null) {
                    built.add(info);
                    regMap.put(info.registry, info);
                    idMap.put(Integer.valueOf(info.id), info);
                }
            } catch (Throwable t) {
                warnings++;
            }
        }
        Collections.sort(built, new java.util.Comparator<BlockInfo>() {
            @Override
            public int compare(BlockInfo a, BlockInfo b) {
                int c = a.registry.compareToIgnoreCase(b.registry);
                return c != 0 ? c : (a.id - b.id);
            }
        });

        blocks = Collections.unmodifiableList(built);
        byRegistry.clear();
        byRegistry.putAll(regMap);
        byId.clear();
        byId.putAll(idMap);
        buildWarnings = warnings;
        ready = true;
        LOGGER.info("[BlockScope] Block database built: " + built.size() + " blocks, " + variantCount()
            + " variants, " + modBlockCounts.size() + " mods, zh entries=" + langData.zhCount() + ", en entries="
            + langData.enCount() + ", language=" + currentLang + ", " + (System.currentTimeMillis() - start) + " ms"
            + (warnings > 0 ? ", warnings=" + warnings : ""));
        return true;
    }

    private static class NameTriple {
        String zh;
        String en;
        String cur;
        boolean hasZh;
        boolean hasEn;
    }

    private NameTriple resolveNames(String key, String fallback) {
        NameTriple t = new NameTriple();
        String zh = langData.resolve(key, "zh_CN");
        String en = langData.resolve(key, "en_US");
        t.hasZh = zh != null;
        t.hasEn = en != null;
        // Also try the vanilla runtime translation map (covers dynamically injected names
        // in the language that is currently active).
        String runtime = null;
        try {
            if (StatCollector.func_94522_b(key)) {
                runtime = StatCollector.func_74838_a(key);
                if (runtime != null && (runtime.isEmpty() || runtime.equals(key))) {
                    runtime = null;
                }
            }
        } catch (Throwable ignored) {
            runtime = null;
        }
        if (zh == null && runtime != null && !runtime.equals(en) && containsCjk(runtime)) {
            zh = runtime;
            t.hasZh = true;
        }
        if (en == null && runtime != null && !containsCjk(runtime)) {
            en = runtime;
            t.hasEn = true;
        }
        t.zh = zh != null ? zh : (en != null ? en : fallback);
        t.en = en != null ? en : (zh != null ? zh : fallback);
        if ("zh_CN".equalsIgnoreCase(currentLang)) {
            t.cur = zh != null ? zh : (en != null ? en : fallback);
        } else {
            t.cur = en != null ? en : (zh != null ? zh : fallback);
        }
        if (runtime != null) {
            t.cur = runtime;
        }
        if (t.cur == null || t.cur.isEmpty()) {
            t.cur = fallback;
        }
        return t;
    }

    private static boolean containsCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x4E00 && s.charAt(i) <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    private BlockInfo buildBlock(Block block, String registry) {
        int id;
        try {
            id = Block.func_149682_b(block);
        } catch (Throwable t) {
            return null;
        }
        if (id == 0 || "minecraft:air".equals(registry) || registry.endsWith(":air")) {
            return null;
        }
        String modId = BlockRegistryNames.modIdOf(registry);
        String modName = modName(modId);
        BlockInfo info = new BlockInfo(block, id, registry, modId, modName);

        String blockKey;
        try {
            blockKey = block.func_149739_a(); // getUnlocalizedName()
        } catch (Throwable t) {
            blockKey = null;
        }
        String parentKey = blockKey != null ? blockKey + ".name" : null;
        NameTriple parentNames = resolveNames(parentKey, registry);

        // ---- enumerate metadata variants through the 1.7.10 getSubBlocks API ----
        LinkedHashMap<Integer, ItemStack> found = new LinkedHashMap<Integer, ItemStack>();
        Item item = null;
        try {
            item = Item.func_150898_a(block); // getItemFromBlock
        } catch (Throwable t) {
            item = null;
        }
        boolean enumerated = enumerateVariants(block, item, found);

        if (!found.isEmpty()) {
            List<Integer> sorted = new ArrayList<Integer>(found.keySet());
            Collections.sort(sorted);
            for (Integer m : sorted) {
                ItemStack st = found.get(m);
                Variant v = new Variant(info, m.intValue(), false, true, st);
                applyVariantNames(v, st, parentKey, registry, m.intValue());
                info.variants.add(v);
                if (m.intValue() == 0) {
                    info.defaultMeta = 0;
                }
            }
            info.variantsComplete = enumerated;
        } else {
            // No ItemBlock / getSubBlocks returned nothing: keep a base entry with meta 0.
            ItemStack syntheticStack = item != null ? new ItemStack(block, 1, 0) : null;
            Variant v = new Variant(info, 0, true, syntheticStack != null, syntheticStack);
            applyVariantNames(v, null, parentKey, registry, 0);
            info.variants.add(v);
            info.variantsComplete = false;
            info.defaultMeta = 0;
        }

        // parent-level names: prefer block-level translation, else the first variant's name
        Variant first = info.variants.get(0);
        String fallback = registry;
        if (parentNames.hasZh || parentNames.hasEn) {
            info.zhName = parentNames.zh;
            info.enName = parentNames.en;
            info.currentName = parentNames.cur;
            info.hasZhTranslation = parentNames.hasZh;
            info.hasEnTranslation = parentNames.hasEn;
        } else {
            info.zhName = first.zhName;
            info.enName = first.enName;
            info.currentName = first.currentName;
            info.hasZhTranslation = first.hasZhTranslation;
            info.hasEnTranslation = first.hasEnTranslation;
        }
        if (info.currentName == null || info.currentName.isEmpty()) {
            info.currentName = fallback;
        }
        if (info.zhName == null || info.zhName.isEmpty()) {
            info.zhName = info.enName != null ? info.enName : fallback;
        }
        if (info.enName == null || info.enName.isEmpty()) {
            info.enName = info.zhName != null ? info.zhName : fallback;
        }

        StringBuilder nameLower = new StringBuilder();
        StringBuilder regLower = new StringBuilder();
        nameLower.append(LangData.lower(info.currentName)).append(' ')
            .append(LangData.lower(info.zhName)).append(' ')
            .append(LangData.lower(info.enName));
        for (Variant v : info.variants) {
            nameLower.append(' ').append(LangData.lower(v.currentName)).append(' ')
                .append(LangData.lower(v.zhName)).append(' ').append(LangData.lower(v.enName));
            regLower.append(' ').append(LangData.lower(v.searchRegistry));
        }
        regLower.append(' ').append(LangData.lower(registry)).append(' ')
            .append(LangData.lower(info.resourcePath)).append(' ').append(LangData.lower(modId)).append(' ')
            .append(LangData.lower(modName)).append(' ').append(id).append(' ')
            .append(LangData.lower(modId + ":" + info.resourcePath)).append(' ').append(LangData.lower(info.resourcePath));
        info.searchName = nameLower.toString();
        info.searchRegistry = regLower.toString();
        info.searchAll = info.searchName + " " + info.searchRegistry;
        return info;
    }

    private void applyVariantNames(Variant v, ItemStack stack, String parentKey, String registry, int meta) {
        String key = null;
        if (stack != null) {
            try {
                key = stack.func_77977_a() + ".name"; // ItemStack.getUnlocalizedName() + ".name"
            } catch (Throwable t) {
                key = null;
            }
        }
        String fallback = registry + "#" + meta;
        NameTriple t = null;
        if (key != null && !key.equals("null.name")) {
            t = resolveNames(key, null);
            if (!t.hasZh && !t.hasEn) {
                t = null; // no real translation for this variant key
            }
        }
        if (t == null && parentKey != null) {
            NameTriple p = resolveNames(parentKey, null);
            if (p.hasZh || p.hasEn) {
                t = p;
            }
        }
        if (t == null) {
            v.hasZhTranslation = false;
            v.hasEnTranslation = false;
            String base = registry + "#" + meta;
            v.zhName = base;
            v.enName = base;
            v.currentName = base;
        } else {
            v.hasZhTranslation = t.hasZh;
            v.hasEnTranslation = t.hasEn;
            v.zhName = t.zh != null ? t.zh : fallback;
            v.enName = t.en != null ? t.en : fallback;
            v.currentName = t.cur != null ? t.cur : fallback;
        }
        v.searchName = LangData.lower(v.currentName + " " + v.zhName + " " + v.enName);
        StringBuilder reg = new StringBuilder();
        reg.append(LangData.lower(registry));
        if (meta != 0) {
            reg.append('#').append(meta);
        }
        reg.append(' ').append(LangData.lower(registry + ":" + meta)).append(' ').append(meta);
        v.searchRegistry = reg.toString();
        v.searchAll = v.searchName + " " + v.searchRegistry;
    }

    /**
     * Calls Block.getSubBlocks(Item, CreativeTabs, List) across all creative tabs (mods filter by tab)
     * and deduplicates results by metadata. Returns true if at least one real variant was produced.
     */
    private boolean enumerateVariants(Block block, Item item, LinkedHashMap<Integer, ItemStack> found) {
        CreativeTabs[] tabs = CreativeTabs.field_78032_a;
        for (int pass = 0; pass < 2; pass++) {
            for (int t = 0; t < tabs.length; t++) {
                CreativeTabs tab = tabs[t];
                if (tab == null) {
                    continue;
                }
                if (pass == 1 && t > 0) {
                    break; // second pass only retries with null tab
                }
                List<Object> list = new ArrayList<Object>();
                try {
                    if (pass == 0) {
                        block.func_149666_a(item, tab, list);
                    } else {
                        block.func_149666_a(item, null, list);
                    }
                } catch (Throwable ex) {
                    continue;
                }
                for (Object o : list) {
                    if (!(o instanceof ItemStack)) {
                        continue;
                    }
                    ItemStack st = (ItemStack) o;
                    Item stItem;
                    try {
                        stItem = st.func_77973_b();
                    } catch (Throwable ex) {
                        continue;
                    }
                    if (stItem == null) {
                        continue;
                    }
                    boolean belongs;
                    try {
                        belongs = Block.func_149634_a(stItem) == block;
                    } catch (Throwable ex) {
                        belongs = false;
                    }
                    if (!belongs) {
                        continue;
                    }
                    int meta;
                    try {
                        meta = st.func_77960_j();
                    } catch (Throwable ex) {
                        continue;
                    }
                    if (meta < 0 || meta > 15) {
                        continue;
                    }
                    if (!found.containsKey(Integer.valueOf(meta))) {
                        found.put(Integer.valueOf(meta), st);
                    }
                }
            }
            if (!found.isEmpty()) {
                return true;
            }
        }
        return !found.isEmpty();
    }

    // ---------------- search ----------------

    public boolean matches(BlockInfo info, Variant variant, String[] tokensLower, String scope) {
        if (tokensLower == null || tokensLower.length == 0) {
            return true;
        }
        String hayName = variant != null ? variant.searchName : info.searchName;
        String hayReg = variant != null ? variant.searchRegistry : info.searchRegistry;
        boolean all = SCOPE_ALL.equals(scope);
        String hayAll = variant != null ? variant.searchAll : info.searchAll;
        for (int i = 0; i < tokensLower.length; i++) {
            String tok = tokensLower[i];
            boolean ok;
            if (all) {
                ok = hayAll.indexOf(tok) >= 0;
            } else if (SCOPE_REGISTRY.equals(scope)) {
                ok = hayReg.indexOf(tok) >= 0;
            } else {
                ok = hayName.indexOf(tok) >= 0;
            }
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    public boolean blockMatches(BlockInfo info, String[] tokensLower, String scope) {
        if (tokensLower == null || tokensLower.length == 0) {
            return true;
        }
        if (matches(info, null, tokensLower, scope)) {
            return true;
        }
        for (Variant v : info.variants) {
            if (matches(info, v, tokensLower, scope)) {
                return true;
            }
        }
        return false;
    }

    public static String[] tokenize(String query) {
        if (query == null) {
            return new String[0];
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return new String[0];
        }
        String[] parts = q.split("\\s+");
        List<String> out = new ArrayList<String>();
        for (String p : parts) {
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
        return out.toArray(new String[out.size()]);
    }
}
