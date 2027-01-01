package com.blockscope.client;

import org.lwjgl.input.Keyboard;

import com.blockscope.ScopeState;
import com.blockscope.client.gui.GuiBlockScope;
import com.blockscope.client.xray.XrayController;
import com.blockscope.config.ScopeSettings;
import com.blockscope.db.BlockDatabase;
import com.blockscope.db.BlockInfo;
import com.blockscope.selection.BlockRegistryNames;
import com.blockscope.selection.SelectionManager;
import com.blockscope.selection.TargetEntry;

import cpw.mods.fml.client.registry.ClientRegistry;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

/**
 * Key bindings and the actions they trigger. Bindings are registered through ClientRegistry so
 * they show up in the vanilla Controls menu and are saved with options.txt.
 */
public final class KeyHandler {
    public static final String CATEGORY = "key.categories.blockscope";

    public static KeyBinding keyOpenGui;
    public static KeyBinding keyToggle;
    public static KeyBinding keyNextMode;
    public static KeyBinding keyPickCrosshair;
    public static KeyBinding keyPickHeld;

    private KeyHandler() {
    }

    public static void register() {
        keyOpenGui = new KeyBinding("key.blockscope.open_gui", Keyboard.KEY_B, CATEGORY);
        keyToggle = new KeyBinding("key.blockscope.toggle", Keyboard.KEY_X, CATEGORY);
        keyNextMode = new KeyBinding("key.blockscope.next_mode", Keyboard.KEY_N, CATEGORY);
        keyPickCrosshair = new KeyBinding("key.blockscope.pick_crosshair", Keyboard.KEY_P, CATEGORY);
        keyPickHeld = new KeyBinding("key.blockscope.pick_held", Keyboard.KEY_H, CATEGORY);
        ClientRegistry.registerKeyBinding(keyOpenGui);
        ClientRegistry.registerKeyBinding(keyToggle);
        ClientRegistry.registerKeyBinding(keyNextMode);
        ClientRegistry.registerKeyBinding(keyPickCrosshair);
        ClientRegistry.registerKeyBinding(keyPickHeld);
    }

    /** Polled once per client tick; KeyBinding.isPressed() consumes a single press. */
    public static void poll(Minecraft mc) {
        if (keyOpenGui == null) {
            return;
        }
        boolean guiOpen = mc.field_71462_r != null;
        while (keyOpenGui.func_151468_f()) {
            if (!guiOpen && mc.field_71441_e != null) {
                mc.func_147108_a(new GuiBlockScope());
            }
        }
        while (keyToggle.func_151468_f()) {
            if (!guiOpen) {
                if (XrayController.INSTANCE.toggle()) {
                    chat(mc, (XrayController.INSTANCE.isEnabled() ? EnumChatFormatting.GREEN : EnumChatFormatting.GRAY)
                        + "[方块视界] 透视" + (XrayController.INSTANCE.isEnabled() ? "已开启" : "已关闭")
                        + EnumChatFormatting.RESET + " · 模式: "
                        + XrayController.modeLabel(XrayController.INSTANCE.getMode()));
                } else {
                    chat(mc, EnumChatFormatting.RED + "[方块视界] 切换透视失败: " + XrayController.INSTANCE.getLastError());
                }
            }
        }
        while (keyNextMode.func_151468_f()) {
            if (!guiOpen) {
                boolean wasEnabled = XrayController.INSTANCE.isEnabled();
                if (XrayController.INSTANCE.cycleMode()) {
                    chat(mc, EnumChatFormatting.AQUA + "[方块视界] 当前模式: "
                        + XrayController.modeLabel(XrayController.INSTANCE.getMode())
                        + (wasEnabled ? "" : " (透视尚未开启，按 X 开启)"));
                } else {
                    chat(mc, EnumChatFormatting.RED + "[方块视界] 切换模式失败: " + XrayController.INSTANCE.getLastError());
                }
            }
        }
        while (keyPickCrosshair.func_151468_f()) {
            if (!guiOpen) {
                pickCrosshair(mc);
            }
        }
        while (keyPickHeld.func_151468_f()) {
            if (!guiOpen) {
                pickHeld(mc);
            }
        }
    }

    private static void chat(Minecraft mc, String msg) {
        if (mc.field_71439_g == null) {
            return;
        }
        try {
            mc.field_71439_g.func_146105_b(new ChatComponentText(msg));
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /** Crosshair pick: adds the block under the crosshair with its real metadata. */
    public static void pickCrosshair(Minecraft mc) {
        try {
            World world = mc.field_71441_e;
            EntityPlayer player = mc.field_71439_g;
            if (world == null || player == null) {
                return;
            }
            MovingObjectPosition mop = mc.field_71476_x;
            if (mop == null || mop.field_72313_a != net.minecraft.util.MovingObjectPosition$MovingObjectType.BLOCK) {
                chat(mc, EnumChatFormatting.YELLOW + "[方块视界] 准星没有对准方块");
                return;
            }
            int x = mop.field_72311_b;
            int y = mop.field_72312_c;
            int z = mop.field_72309_d;
            Block block = world.func_147439_a(x, y, z);
            if (block == null || Block.func_149682_b(block) <= 0) {
                chat(mc, EnumChatFormatting.YELLOW + "[方块视界] 该位置不是可添加的方块");
                return;
            }
            int meta = world.func_72805_g(x, y, z);
            String registry = BlockRegistryNames.nameOf(block);
            if (registry == null || registry.isEmpty() || "minecraft:air".equals(registry)) {
                chat(mc, EnumChatFormatting.YELLOW + "[方块视界] 无法识别该方块");
                return;
            }
            addTarget(mc, registry, Block.func_149682_b(block), meta, "准星选取");
        } catch (Throwable t) {
            chat(mc, EnumChatFormatting.RED + "[方块视界] 准星选取失败: " + t);
        }
    }

    /** Held-item pick: adds the block of the item held in the main hand (with item damage meta). */
    public static void pickHeld(Minecraft mc) {
        try {
            EntityPlayer player = mc.field_71439_g;
            if (player == null) {
                return;
            }
            ItemStack stack = player.func_70694_bm();
            if (stack == null || stack.func_77973_b() == null) {
                chat(mc, EnumChatFormatting.YELLOW + "[方块视界] 当前没有手持物品");
                return;
            }
            Item item = stack.func_77973_b();
            Block block = Block.func_149634_a(item);
            if (block == null) {
                chat(mc, EnumChatFormatting.YELLOW + "[方块视界] 手持物品不是方块: "
                    + stack.func_82833_r());
                return;
            }
            String registry = BlockRegistryNames.nameOf(block);
            if (registry == null || registry.isEmpty() || "minecraft:air".equals(registry)) {
                chat(mc, EnumChatFormatting.YELLOW + "[方块视界] 无法识别该方块");
                return;
            }
            int meta = stack.func_77960_j();
            if (meta < 0) {
                meta = 0;
            }
            addTarget(mc, registry, Block.func_149682_b(block), meta, "手持选取");
        } catch (Throwable t) {
            chat(mc, EnumChatFormatting.RED + "[方块视界] 手持选取失败: " + t);
        }
    }

    /** Adds a single block with a specific meta; duplicates are detected by registry name + meta, never by display name. */
    public static void addTarget(Minecraft mc, String registry, int blockId, int meta, String source) {
        SelectionManager sel = ScopeState.selection;
        ScopeSettings settings = ScopeState.settings;
        BlockDatabase db = BlockDatabase.instance();
        if (!db.isReady()) {
            ClientProxy.get().ensureDatabase();
        }
        BlockInfo info = db.byRegistry(registry);
        String label = info != null ? info.displayName() : registry;
        TargetEntry e = sel.get(registry);
        if (e == null) {
            e = sel.put(registry, blockId, false, settings.defaultColor);
            e.metas.add(Integer.valueOf(meta));
            promoteIfAllMetas(e, info);
            sel.notifyMutated();
            chat(mc, EnumChatFormatting.GREEN + "[方块视界] " + source + ": 已添加 " + EnumChatFormatting.WHITE + label
                + " #" + meta + EnumChatFormatting.GREEN + " (仅 Meta " + meta + ")");
            return;
        }
        if (e.allMetas) {
            chat(mc, EnumChatFormatting.YELLOW + "[方块视界] " + label + " 已在目标中（包含全部变种）");
            return;
        }
        if (e.metas.contains(Integer.valueOf(meta))) {
            chat(mc, EnumChatFormatting.YELLOW + "[方块视界] " + label + " #" + meta + " 已在目标中");
            return;
        }
        e.metas.add(Integer.valueOf(meta));
        promoteIfAllMetas(e, info);
        sel.notifyMutated();
        chat(mc, EnumChatFormatting.GREEN + "[方块视界] " + source + ": 已添加 " + EnumChatFormatting.WHITE + label
            + " #" + meta + EnumChatFormatting.GREEN + (e.allMetas ? " (已覆盖全部变种)" : " (Meta " + meta + ")"));
    }

    private static void promoteIfAllMetas(TargetEntry e, BlockInfo info) {
        if (info == null) {
            return;
        }
        java.util.List<Integer> valid = info.validMetas();
        if (valid != null && !valid.isEmpty() && e.metas.size() == valid.size() && e.metas.containsAll(valid)) {
            e.allMetas = true;
            e.metas.clear();
        }
    }
}
