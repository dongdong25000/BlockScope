package com.blockscope.client.xray;

import com.blockscope.selection.SelectionManager;
import com.blockscope.selection.TargetEntry;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

/**
 * Runtime hooks called from bytecode injected by BlockScopeTransformer.
 * Only active while the Traditional X-Ray mode (mode A) is enabled.
 */
public final class XrayRuntimeHooks {
    private static volatile boolean active;
    private static volatile SelectionManager.Index index;

    private XrayRuntimeHooks() {
    }

    public static void set(boolean on, SelectionManager.Index idx) {
        index = idx;
        active = on;
    }

    public static boolean isActive() {
        return active;
    }

    /** RenderBlocks.renderBlockByRenderType: skip any block that is not a selected xray target. */
    public static boolean shouldSkipBlock(IBlockAccess access, Block block, int x, int y, int z) {
        if (!active || block == null) {
            return false;
        }
        // Only apply to world chunk rendering; GUI item rendering and entity/item passes use other access types.
        if (!(access instanceof ChunkCache)) {
            return false;
        }
        try {
            int id = Block.func_149682_b(block);
            if (id <= 0) {
                return false;
            }
            SelectionManager.Index idx = index;
            if (idx == null) {
                return true;
            }
            int meta = 0;
            try {
                meta = access.func_72805_g(x, y, z);
            } catch (Throwable ignored) {
                meta = -1;
            }
            if (meta < 0) {
                // metadata unreadable: keep the block only if any target covers this block id
                TargetEntry e = idx.entryForBlock(id);
                return e == null || !e.enabled || !e.hasAnyMeta();
            }
            return idx.entryFor(id, meta) == null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Block.shouldSideBeRendered: force all faces of xray target blocks so they look solid. */
    public static boolean forceRenderFace(Block block) {
        if (!active || block == null) {
            return false;
        }
        try {
            int id = Block.func_149682_b(block);
            if (id <= 0) {
                return false;
            }
            SelectionManager.Index idx = index;
            if (idx == null) {
                return true;
            }
            return idx.hasBlock(id);
        } catch (Throwable t) {
            return false;
        }
    }

    /** TileEntityRendererDispatcher.renderTileEntity: hide tile entities that are not xray targets. */
    public static boolean skipTileEntity(TileEntity tile) {
        if (!active || tile == null) {
            return false;
        }
        try {
            World world = tile.func_145831_w();
            if (world == null) {
                return false;
            }
            int x = tile.field_145851_c;
            int y = tile.field_145848_d;
            int z = tile.field_145849_e;
            Block block = world.func_147439_a(x, y, z);
            if (block == null) {
                return true;
            }
            int id = Block.func_149682_b(block);
            if (id <= 0) {
                return true;
            }
            int meta = world.func_72805_g(x, y, z);
            SelectionManager.Index idx = index;
            if (idx == null) {
                return true;
            }
            return idx.entryFor(id, meta) == null;
        } catch (Throwable t) {
            return false;
        }
    }
}
