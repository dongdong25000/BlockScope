package com.blockscope.db;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.registry.LanguageRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

/**
 * Loads zh_CN and en_US translation maps for every loaded resource domain (vanilla + mods),
 * independent of the language currently selected in game. Uses the 1.7.10 resource manager
 * (the same lookup path Locale uses), plus the FML LanguageRegistry for dynamically registered names.
 */
public class LangData {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    private volatile Map<String, String> zh = new HashMap<String, String>();
    private volatile Map<String, String> en = new HashMap<String, String>();
    private volatile boolean loaded;

    public boolean isLoaded() {
        return loaded;
    }

    public void reload(Minecraft mc) {
        Map<String, String> newZh = new HashMap<String, String>();
        Map<String, String> newEn = new HashMap<String, String>();
        try {
            IResourceManager rm = mc.func_110442_L();
            Set<String> domains = new HashSet<String>();
            if (rm != null) {
                Set<?> d = rm.func_135055_a();
                if (d != null) {
                    for (Object o : d) {
                        if (o instanceof String) {
                            domains.add((String) o);
                        }
                    }
                }
            }
            domains.add("minecraft");
            domains.add("forge");
            java.util.List<String> sorted = new java.util.ArrayList<String>(domains);
            java.util.Collections.sort(sorted);
            for (String domain : sorted) {
                loadInto(rm, domain, "zh_CN", newZh);
                loadInto(rm, domain, "en_US", newEn);
            }
        } catch (Throwable t) {
            LOGGER.warn("[BlockScope] Language resource scan failed: " + t);
        }

        // Vanilla always ships en_US inside the jar; keep a minimal safety net if the
        // resource manager returned nothing (e.g. unusual dev/launcher setups).
        if (newEn.isEmpty()) {
            try {
                InputStream in = LangData.class.getResourceAsStream("/assets/minecraft/lang/en_US.lang");
                if (in != null) {
                    parse(in, newEn);
                }
            } catch (Throwable t) {
                // ignore
            }
        }
        zh = newZh;
        en = newEn;
        loaded = true;
        if (newZh.isEmpty()) {
            LOGGER.warn("[BlockScope] No zh_CN language data found in loaded resource packs");
        }
    }

    private void loadInto(IResourceManager rm, String domain, String lang, Map<String, String> out) {
        if (rm == null) {
            return;
        }
        String[] candidates = lang.equals("zh_CN") ? new String[] { "zh_CN", "zh_cn" } : new String[] { "en_US", "en_us" };
        for (int c = 0; c < candidates.length; c++) {
            try {
                List<?> list = rm.func_135056_b(new ResourceLocation(domain, "lang/" + candidates[c] + ".lang"));
                if (list == null) {
                    continue;
                }
                boolean any = false;
                for (Object o : list) {
                    if (o instanceof IResource) {
                        InputStream in = ((IResource) o).func_110527_b();
                        if (in != null) {
                            parse(in, out);
                            any = true;
                        }
                    }
                }
                if (any) {
                    break;
                }
            } catch (Throwable t) {
                // Missing language file for this domain is normal.
            }
        }
    }

    private void parse(InputStream in, Map<String, String> out) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0 || eq >= line.length() - 1) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                if (!key.isEmpty() && !value.isEmpty()) {
                    out.put(key, value);
                }
            }
            r.close();
        } catch (Throwable t) {
            // partial language files must not break the database
        }
    }

    public String resolve(String key, String lang) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        Map<String, String> map = "zh_CN".equals(lang) ? zh : en;
        String v = map.get(key);
        if (v != null && !v.isEmpty()) {
            return v;
        }
        try {
            String lr = LanguageRegistry.instance().getStringLocalization(key, lang);
            if (lr != null && !lr.isEmpty() && !lr.equals(key)) {
                return lr;
            }
        } catch (Throwable t) {
            // LanguageRegistry unavailable (dedicated server) - ignore
        }
        return null;
    }

    public String resolveAny(String key, String lang) {
        String v = resolve(key, lang);
        if (v != null) {
            return v;
        }
        return resolve(key, "zh_CN".equals(lang) ? "en_US" : "zh_CN");
    }

    public int zhCount() {
        return zh.size();
    }

    public int enCount() {
        return en.size();
    }

    public static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
