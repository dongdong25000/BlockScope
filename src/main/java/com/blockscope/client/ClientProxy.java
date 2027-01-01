package com.blockscope.client;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.blockscope.client.render.WorldOverlayRenderer;
import com.blockscope.client.scan.ScanManager;
import com.blockscope.client.xray.XrayController;
import com.blockscope.db.BlockDatabase;
import com.blockscope.proxy.CommonProxy;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import net.minecraft.client.Minecraft;
import net.minecraftforge.common.MinecraftForge;

/**
 * Physical-client side of BlockScope. Every client-only class (GUI, renderer, scanner, key
 * handling) is touched only from here, so a dedicated server never loads them.
 */
public class ClientProxy extends CommonProxy {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");
    private static ClientProxy instance;

    public final ScanManager scan = new ScanManager();
    public final WorldOverlayRenderer overlay = new WorldOverlayRenderer();
    public final ClientEvents events = new ClientEvents(this);

    public static ClientProxy get() {
        return instance;
    }

    @Override
    public void preInit(FMLPreInitializationEvent event) {
        instance = this;
        KeyHandler.register();
        MinecraftForge.EVENT_BUS.register(events);
        MinecraftForge.EVENT_BUS.register(overlay);
        FMLCommonHandler.instance().bus().register(events);
        LOGGER.info("[BlockScope] client preInit done (keybindings registered)");
    }

    @Override
    public void init(FMLInitializationEvent event) {
        XrayController.INSTANCE.init();
    }

    @Override
    public void postInit(FMLPostInitializationEvent event) {
        ensureDatabase();
    }

    public void ensureDatabase() {
        BlockDatabase db = BlockDatabase.instance();
        if (db.isReady()) {
            return;
        }
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null) {
            return;
        }
        db.build(mc, currentLanguage());
    }

    public void onLanguageChanged(String newLang) {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null) {
            return;
        }
        BlockDatabase db = BlockDatabase.instance();
        if (!db.isReady() || newLang == null || newLang.equalsIgnoreCase(db.currentLang())) {
            return;
        }
        LOGGER.info("[BlockScope] language changed to " + newLang + ", rebuilding block database");
        db.build(mc, newLang);
        com.blockscope.ScopeState.selection.refreshIndex();
        scan.markCriteriaDirty();
    }

    /** Called after a profile was applied (settings and/or targets changed). */
    public void onProfileApplied() {
        XrayController.INSTANCE.refreshRuntime();
        scan.markCriteriaDirty();
    }

    public static String currentLanguage() {
        try {
            String l = FMLClientHandler.instance().getCurrentLanguage();
            if (l != null && !l.isEmpty()) {
                return l;
            }
        } catch (Throwable ignored) {
            // fall through
        }
        try {
            Minecraft mc = Minecraft.func_71410_x();
            if (mc != null && mc.func_135016_M() != null && mc.func_135016_M().func_135041_c() != null) {
                String l = mc.func_135016_M().func_135041_c().func_135034_a();
                if (l != null && !l.isEmpty()) {
                    return l;
                }
            }
        } catch (Throwable ignored) {
            // fall through
        }
        return "en_US";
    }
}
