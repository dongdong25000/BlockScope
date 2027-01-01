package com.blockscope.db;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;

/** Database entry for one registered block (parent level). */
public class BlockInfo {
    public final Block block;
    public final int id;
    public final String registry;
    public final String resourcePath;
    public final String modId;
    public final String modName;

    public String zhName;
    public String enName;
    public String currentName;
    public boolean hasZhTranslation;
    public boolean hasEnTranslation;

    public final List<Variant> variants = new ArrayList<Variant>();
    /** true when every usable metadata variant was enumerated through getSubBlocks. */
    public boolean variantsComplete;
    public int defaultMeta;

    public String searchName;
    public String searchRegistry;
    public String searchAll;

    public BlockInfo(Block block, int id, String registry, String modId, String modName) {
        this.block = block;
        this.id = id;
        this.registry = registry;
        this.resourcePath = com.blockscope.selection.BlockRegistryNames.pathOf(registry);
        this.modId = modId;
        this.modName = modName;
    }

    public boolean hasMultipleVariants() {
        return variants.size() > 1;
    }

    public List<Integer> validMetas() {
        List<Integer> list = new ArrayList<Integer>(variants.size());
        for (Variant v : variants) {
            list.add(Integer.valueOf(v.meta));
        }
        return list;
    }

    public Variant variantForMeta(int meta) {
        for (Variant v : variants) {
            if (v.meta == meta) {
                return v;
            }
        }
        // closest existing variant (metadata no longer present)
        Variant best = variants.isEmpty() ? null : variants.get(0);
        for (Variant v : variants) {
            if (v.meta == defaultMeta) {
                best = v;
                break;
            }
        }
        return best;
    }

    public Variant primary() {
        Variant v = variantForMeta(defaultMeta);
        return v != null ? v : (variants.isEmpty() ? null : variants.get(0));
    }

    public String displayName() {
        return currentName != null ? currentName : resourcePath;
    }

    public String metaSummary() {
        if (!variantsComplete) {
            return "变种未枚举";
        }
        if (variants.size() <= 1) {
            int m = variants.isEmpty() ? 0 : variants.get(0).meta;
            return "Meta " + m;
        }
        return variants.size() + " 个变种";
    }
}
