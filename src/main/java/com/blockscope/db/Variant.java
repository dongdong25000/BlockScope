package com.blockscope.db;

/** One metadata variant of a block (child level of the two-level structure). */
public class Variant {
    public final BlockInfo parent;
    public final int meta;
    public final boolean synthetic;
    public final boolean hasItem;
    public final Object stack; // net.minecraft.item.ItemStack or null (kept as Object to make accidental client-class use explicit)

    public String zhName;
    public String enName;
    public String currentName;
    public boolean hasZhTranslation;
    public boolean hasEnTranslation;
    public String searchName;
    public String searchRegistry;
    public String searchAll;

    public Variant(BlockInfo parent, int meta, boolean synthetic, boolean hasItem, Object stack) {
        this.parent = parent;
        this.meta = meta;
        this.synthetic = synthetic;
        this.hasItem = hasItem;
        this.stack = stack;
    }

    public String label() {
        return currentName + " #" + meta;
    }
}
