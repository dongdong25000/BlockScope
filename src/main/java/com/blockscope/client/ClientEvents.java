package com.blockscope.client;

import com.blockscope.ScopeState;
import com.blockscope.client.xray.XrayRuntimeHooks;
import com.blockscope.client.xray.XrayController;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

/**
 * Client-side tick / world / chunk event bridge. Registered on both the Forge bus and the FML bus.
 */
public class ClientEvents {
    private final ClientProxy proxy;
    private World lastWorld;
    private int langCounter;

    ClientEvents(ClientProxy proxy) {
        this.proxy = proxy;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            try {
                XrayController.INSTANCE.tickRebuildQueue();
            } catch (Throwable t) {
                // chunk rebuild pump must never crash the client
            }
            return;
        }
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null) {
            return;
        }
        try {
            KeyHandler.poll(mc);
        } catch (Throwable t) {
            // key handling must never crash the client
        }
        try {
            proxy.scan.enabledHook = XrayController.INSTANCE.isEnabled();
            World w = mc.field_71441_e;
            if (w != lastWorld) {
                lastWorld = w;
                if (w != null) {
                    ScopeState.selection.refreshIndex();
                    XrayController.INSTANCE.refreshRuntime();
                }
            }
            proxy.scan.tick(mc);
        } catch (Throwable t) {
            org.apache.logging.log4j.LogManager.getLogger("BlockScope").error("[BlockScope] scan tick error: " + t, t);
        }
        if (++langCounter >= 40) {
            langCounter = 0;
            try {
                if (mc.field_71441_e != null && com.blockscope.db.BlockDatabase.instance().isReady()) {
                    proxy.onLanguageChanged(ClientProxy.currentLanguage());
                }
            } catch (Throwable ignored) {
                // ignore
            }
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.world != null && !event.world.field_72995_K) {
            return;
        }
        proxy.scan.onWorldUnloaded();
        proxy.overlay.clearState();
        XrayRuntimeHooks.set(false, null);
        XrayController.INSTANCE.clearRebuildQueue();
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (event.world != null && event.world.field_72995_K && event.getChunk() != null) {
            proxy.scan.onChunkLoad(event.getChunk().field_76635_g, event.getChunk().field_76647_h);
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.world != null && event.world.field_72995_K && event.getChunk() != null) {
            proxy.scan.onChunkUnload(event.getChunk().field_76635_g, event.getChunk().field_76647_h);
        }
    }

    @SubscribeEvent
    public void onDisconnect(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        proxy.scan.onWorldUnloaded();
        proxy.overlay.clearState();
        XrayController.INSTANCE.clearRebuildQueue();
        lastWorld = null;
    }
}
