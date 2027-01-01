package com.blockscope.selection;

import cpw.mods.fml.common.registry.GameRegistry;
import net.minecraft.block.Block;

/** Registry-name helpers that only rely on common (both-side) Minecraft/Forge APIs. */
public final class BlockRegistryNames {
    private BlockRegistryNames() {
    }

    public static String nameOf(Block block) {
        if (block == null) {
            return null;
        }
        try {
            Object name = Block.field_149771_c.func_148750_c(block);
            if (name instanceof String && !((String) name).isEmpty()) {
                return (String) name;
            }
        } catch (Throwable t) {
            // fall through to FML lookup
        }
        try {
            GameRegistry.UniqueIdentifier ui = GameRegistry.findUniqueIdentifierFor(block);
            if (ui != null && ui.modId != null && ui.name != null) {
                return ui.modId + ":" + ui.name;
            }
        } catch (Throwable t) {
            // fall through
        }
        return null;
    }

    public static String modIdOf(String registry) {
        if (registry == null) {
            return "";
        }
        int i = registry.indexOf(':');
        return i > 0 ? registry.substring(0, i) : "minecraft";
    }

    public static String pathOf(String registry) {
        if (registry == null) {
            return "";
        }
        int i = registry.indexOf(':');
        return i >= 0 && i + 1 < registry.length() ? registry.substring(i + 1) : registry;
    }

    public static Block blockOf(String registry) {
        if (registry == null || registry.isEmpty()) {
            return null;
        }
        try {
            return Block.func_149684_b(registry);
        } catch (Throwable t) {
            return null;
        }
    }
}
