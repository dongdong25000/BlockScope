package com.blockscope;

import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.blockscope.config.ScopeConfig;
import com.blockscope.config.ScopeSettings;
import com.blockscope.profile.Defaults;
import com.blockscope.profile.FavoriteStore;
import com.blockscope.profile.Profile;
import com.blockscope.profile.ProfileApplier;
import com.blockscope.profile.ProfileManager;
import com.blockscope.proxy.CommonProxy;
import com.blockscope.selection.SelectionManager;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.SidedProxy;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/**
 * BlockScope (方块视界) - Block Search &amp; X-Ray Manager for Minecraft 1.7.10.
 * The common entry point only touches common (both-side) classes; every client GUI/render class
 * lives in com.blockscope.client and is only loaded through ClientProxy on the physical client.
 */
@Mod(modid = BlockScope.MODID, name = BlockScope.NAME, version = BlockScope.VERSION,
    acceptableRemoteVersions = "*", acceptedMinecraftVersions = "[1.7.10]")
public class BlockScope {
    public static final String MODID = "blockscope";
    public static final String NAME = "BlockScope";
    public static final String VERSION = "1.0.0";
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    @Mod.Instance(MODID)
    public static BlockScope instance;

    @SidedProxy(clientSide = "com.blockscope.client.ClientProxy", serverSide = "com.blockscope.proxy.CommonProxy")
    public static CommonProxy proxy;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        ScopeConfig.init(event.getModConfigurationDirectory());
        ScopeSettings settings = ScopeSettings.load(ScopeConfig.settingsFile());
        ProfileManager pm = new ProfileManager(ScopeConfig.profilesDir());
        if (pm.getLastLoadFailures() > 0) {
            LOGGER.warn("[BlockScope] " + pm.getLastLoadFailures() + " profile file(s) failed to load and were skipped.");
        }
        List<Profile> all = pm.list();
        if (!pm.exists(settings.activeProfile) && !all.isEmpty()) {
            settings.activeProfile = all.get(0).name;
        }
        Profile active = pm.get(settings.activeProfile);
        SelectionManager sel = new SelectionManager();
        if (active != null) {
            ProfileApplier.applyToSettings(active, settings);
            ProfileApplier.loadInto(active, sel);
        } else {
            sel.replaceAll(Defaults.defaultTargets());
        }
        sel.setFavorites(FavoriteStore.load(ScopeConfig.favoritesFile()));
        ScopeState.settings = settings;
        ScopeState.profiles = pm;
        ScopeState.selection = sel;
        LOGGER.info("[BlockScope] preInit: profile='" + settings.activeProfile + "', targets=" + sel.size()
            + ", favorites=" + sel.getFavorites().size() + ", mode=" + settings.mode + ", enabled=" + settings.enabled
            + ", scanRange=" + settings.scanRange);
        proxy.preInit(event);
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        proxy.init(event);
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        proxy.postInit(event);
    }
}
