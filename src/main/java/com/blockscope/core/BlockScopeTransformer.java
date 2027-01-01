package com.blockscope.core;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;

import cpw.mods.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import cpw.mods.fml.relauncher.FMLLaunchHandler;

import net.minecraft.launchwrapper.IClassTransformer;

/**
 * Minimal ASM hooks used ONLY for the Traditional X-Ray mode (client side):
 *  - RenderBlocks.func_147805_b (renderBlockByRenderType): skip non-target blocks while rebuilding chunks
 *  - Block.func_149646_a (shouldSideBeRendered): force all faces of target blocks
 *  - TileEntityRendererDispatcher.func_147544_a (renderTileEntity): skip non-target tile entities
 * On a dedicated server (not client) no class is touched. Every failure is logged and leaves the class unchanged.
 */
public class BlockScopeTransformer implements IClassTransformer {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    private static final String HOOKS = "com/blockscope/client/xray/XrayRuntimeHooks";

    public static final String CLS_RENDER_BLOCKS = "net/minecraft/client/renderer/RenderBlocks";
    public static final String CLS_BLOCK = "net/minecraft/block/Block";
    public static final String CLS_TED = "net/minecraft/client/renderer/tileentity/TileEntityRendererDispatcher";

    private static final String M_RENDER_BY_TYPE = "func_147805_b";
    private static final String M_RENDER_BY_TYPE_ALT = "renderBlockByRenderType";
    private static final String D_RENDER_BY_TYPE = "(Lnet/minecraft/block/Block;III)Z";

    private static final String M_SIDE_RENDERED = "func_149646_a";
    private static final String M_SIDE_RENDERED_ALT = "shouldSideBeRendered";
    private static final String D_SIDE_RENDERED = "(Lnet/minecraft/world/IBlockAccess;IIII)Z";

    private static final String M_RENDER_TILE = "func_147544_a";
    private static final String M_RENDER_TILE_ALT = "renderTileEntity";
    private static final String D_RENDER_TILE = "(Lnet/minecraft/tileentity/TileEntity;F)V";

    private static volatile boolean clientSide;
    private static volatile boolean renderBlocksHooked;
    private static volatile boolean sideRenderedHooked;
    private static volatile boolean tileEntityHooked;
    private static volatile boolean renderBlocksSeen;
    private static volatile boolean blockSeen;
    private static volatile boolean tileEntitySeen;

    private static String lastFailure = "";

    // ---- status (read by XrayController to verify the hooks actually landed) ----
    public static boolean isRenderBlocksHooked() {
        return renderBlocksHooked;
    }

    public static boolean isSideRenderedHooked() {
        return sideRenderedHooked;
    }

    public static boolean isTileEntityHooked() {
        return tileEntityHooked;
    }

    public static boolean isCoreXrayReady() {
        return renderBlocksHooked && sideRenderedHooked;
    }

    public static String getLastFailure() {
        return lastFailure;
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] basicClass) {
        if (basicClass == null) {
            return null;
        }
        String internal = internalName(name, transformedName);
        boolean isRenderBlocks = CLS_RENDER_BLOCKS.equals(internal);
        boolean isBlock = CLS_BLOCK.equals(internal);
        boolean isTed = CLS_TED.equals(internal);
        if (!isRenderBlocks && !isBlock && !isTed) {
            return basicClass;
        }
        if (!isClientSide()) {
            return basicClass;
        }
        try {
            ClassReader reader = new ClassReader(basicClass);
            ClassNode cn = new ClassNode();
            reader.accept(cn, 0);
            boolean changed = false;
            if (isRenderBlocks) {
                renderBlocksSeen = true;
                changed = patchRenderBlocks(cn);
            } else if (isBlock) {
                blockSeen = true;
                changed = patchBlock(cn);
            } else {
                tileEntitySeen = true;
                changed = patchTed(cn);
            }
            if (!changed) {
                return basicClass;
            }
            ClassWriter writer = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            cn.accept(writer);
            return writer.toByteArray();
        } catch (Throwable t) {
            lastFailure = String.valueOf(t);
            LOGGER.error("[BlockScope] ASM hook failed for " + internal + "; class left unchanged: " + t, t);
            return basicClass;
        }
    }

    private static boolean isClientSide() {
        try {
            boolean side = FMLLaunchHandler.side().isClient();
            clientSide = side;
            return side;
        } catch (Throwable t) {
            return clientSide;
        }
    }

    private static String internalName(String name, String transformedName) {
        String n = transformedName != null ? transformedName : name;
        if (n != null) {
            n = n.replace('.', '/');
        }
        if (n != null && (n.startsWith("net/minecraft/") || n.startsWith("cpw/mods/"))) {
            return n;
        }
        if (name != null && (name.startsWith("net.minecraft.") || name.startsWith("cpw.mods."))) {
            return name.replace('.', '/');
        }
        return n == null ? "" : n;
    }

    private static boolean patchRenderBlocks(ClassNode cn) {
        MethodNode target = findMethod(cn, M_RENDER_BY_TYPE, M_RENDER_BY_TYPE_ALT, D_RENDER_BY_TYPE);
        if (target == null) {
            lastFailure = "RenderBlocks.renderBlockByRenderType not found";
            LOGGER.error("[BlockScope] ASM hook failed: " + lastFailure + " in " + cn.name);
            return false;
        }
        if (hasHookCall(target, "shouldSkipBlock")) {
            renderBlocksHooked = true;
            return false;
        }
        FieldNode accessField = findFieldByDesc(cn, "Lnet/minecraft/world/IBlockAccess;");
        if (accessField == null) {
            lastFailure = "RenderBlocks.IBlockAccess field not found";
            LOGGER.error("[BlockScope] ASM hook failed: " + lastFailure + " in " + cn.name);
            return false;
        }
        InsnList insns = new InsnList();
        LabelNode cont = new LabelNode();
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new FieldInsnNode(Opcodes.GETFIELD, cn.name, accessField.name, accessField.desc));
        insns.add(new VarInsnNode(Opcodes.ALOAD, 1));
        insns.add(new VarInsnNode(Opcodes.ILOAD, 2));
        insns.add(new VarInsnNode(Opcodes.ILOAD, 3));
        insns.add(new VarInsnNode(Opcodes.ILOAD, 4));
        insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, "shouldSkipBlock",
            "(Lnet/minecraft/world/IBlockAccess;Lnet/minecraft/block/Block;III)Z", false));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, cont));
        insns.add(new InsnNode(Opcodes.ICONST_0));
        insns.add(new InsnNode(Opcodes.IRETURN));
        insns.add(cont);
        target.instructions.insert(insns);
        renderBlocksHooked = true;
        LOGGER.info("[BlockScope] Hooked RenderBlocks.renderBlockByRenderType (Traditional X-Ray block skip).");
        return true;
    }

    private static boolean patchBlock(ClassNode cn) {
        MethodNode target = findMethod(cn, M_SIDE_RENDERED, M_SIDE_RENDERED_ALT, D_SIDE_RENDERED);
        if (target == null) {
            lastFailure = "Block.shouldSideBeRendered not found";
            LOGGER.error("[BlockScope] ASM hook failed: " + lastFailure + " in " + cn.name);
            return false;
        }
        if (hasHookCall(target, "forceRenderFace")) {
            sideRenderedHooked = true;
            return false;
        }
        InsnList insns = new InsnList();
        LabelNode cont = new LabelNode();
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, "forceRenderFace",
            "(Lnet/minecraft/block/Block;)Z", false));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, cont));
        insns.add(new InsnNode(Opcodes.ICONST_1));
        insns.add(new InsnNode(Opcodes.IRETURN));
        insns.add(cont);
        target.instructions.insert(insns);
        sideRenderedHooked = true;
        LOGGER.info("[BlockScope] Hooked Block.shouldSideBeRendered (Traditional X-Ray face forcing).");
        return true;
    }

    private static boolean patchTed(ClassNode cn) {
        MethodNode target = findMethod(cn, M_RENDER_TILE, M_RENDER_TILE_ALT, D_RENDER_TILE);
        if (target == null) {
            lastFailure = "TileEntityRendererDispatcher.renderTileEntity not found";
            LOGGER.error("[BlockScope] ASM hook failed: " + lastFailure + " in " + cn.name);
            return false;
        }
        if (hasHookCall(target, "skipTileEntity")) {
            tileEntityHooked = true;
            return false;
        }
        InsnList insns = new InsnList();
        LabelNode cont = new LabelNode();
        insns.add(new VarInsnNode(Opcodes.ALOAD, 1));
        insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, "skipTileEntity",
            "(Lnet/minecraft/tileentity/TileEntity;)Z", false));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, cont));
        insns.add(new InsnNode(Opcodes.RETURN));
        insns.add(cont);
        target.instructions.insert(insns);
        tileEntityHooked = true;
        LOGGER.info("[BlockScope] Hooked TileEntityRendererDispatcher.renderTileEntity (Traditional X-Ray TESR skip).");
        return true;
    }

    private static MethodNode findMethod(ClassNode cn, String srg, String alt, String desc) {
        MethodNode nameOnlyMismatch = null;
        for (Object o : cn.methods) {
            MethodNode m = (MethodNode) o;
            String mappedName = mapMethodName(cn.name, m);
            boolean nameMatch = srg.equals(m.name) || alt.equals(m.name)
                || srg.equals(mappedName) || alt.equals(mappedName);
            if (!nameMatch) {
                continue;
            }
            if (desc.equals(m.desc) || desc.equals(mapDesc(m.desc))) {
                return m;
            }
            if (nameOnlyMismatch == null) {
                nameOnlyMismatch = m;
            }
        }
        if (nameOnlyMismatch != null) {
            lastFailure = cn.name + "." + nameOnlyMismatch.name + " descriptor mismatch: expected " + desc
                + " got " + nameOnlyMismatch.desc + " (mapped " + mapDesc(nameOnlyMismatch.desc) + ")";
        }
        return null;
    }

    /** Maps a runtime (obfuscated) method name to its SRG/deobfuscated name through FML's remapper. */
    private static String mapMethodName(String owner, MethodNode m) {
        try {
            String n = FMLDeobfuscatingRemapper.INSTANCE.mapMethodName(owner, m.name, m.desc);
            return n == null ? m.name : n;
        } catch (Throwable t) {
            return m.name;
        }
    }

    /**
     * Maps a runtime (obfuscated) descriptor to SRG class names. FML's Remapper.mapDesc is unreliable
     * for coremod-time ClassNodes (returns the input unchanged), so class tokens are mapped one by one.
     */
    private static String mapDesc(String desc) {
        if (desc == null || desc.indexOf('L') < 0) {
            return desc;
        }
        try {
            FMLDeobfuscatingRemapper r = FMLDeobfuscatingRemapper.INSTANCE;
            StringBuilder sb = new StringBuilder();
            int i = 0;
            while (i < desc.length()) {
                char c = desc.charAt(i);
                if (c == 'L') {
                    int end = desc.indexOf(';', i);
                    if (end < 0) {
                        sb.append(desc.substring(i));
                        break;
                    }
                    String cls = desc.substring(i + 1, end);
                    String mapped = r.map(cls);
                    sb.append('L').append(mapped == null ? cls : mapped).append(';');
                    i = end + 1;
                } else {
                    sb.append(c);
                    i++;
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return desc;
        }
    }

    private static FieldNode findFieldByDesc(ClassNode cn, String srgDesc) {
        for (Object o : cn.fields) {
            FieldNode f = (FieldNode) o;
            if (srgDesc.equals(f.desc) || srgDesc.equals(mapDesc(f.desc))) {
                return f;
            }
        }
        return null;
    }

    private static boolean hasHookCall(MethodNode m, String hookMethod) {
        for (org.objectweb.asm.tree.AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode mi = (MethodInsnNode) insn;
                if (HOOKS.equals(mi.owner) && hookMethod.equals(mi.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final class SafeClassWriter extends ClassWriter {
        SafeClassWriter(int flags) {
            super(flags);
        }

        @Override
        protected String getCommonSuperClass(String type1, String type2) {
            return "java/lang/Object";
        }
    }
}
