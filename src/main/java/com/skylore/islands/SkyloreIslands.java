package com.skylore.islands;

import com.mojang.logging.LogUtils;
import com.skylore.islands.command.TerrainDebugCommand;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.cutscene.ArrivalCutscene;
import com.skylore.islands.cutscene.CutscenePayloads;
import com.skylore.islands.cutscene.TitleCutscene;
import com.skylore.islands.event.ChunkOccupancyHandler;
import com.skylore.islands.event.CrashIslandHandler;
import com.skylore.islands.event.IslandSpawnHandler;
import com.skylore.islands.gameplay.PlayerTasks;
import com.skylore.islands.gameplay.VoidFallProtectionHandler;
import com.skylore.islands.init.SkyloreBlocks;
import com.skylore.islands.init.SkyloreDensityFunctions;
import com.skylore.islands.init.SkyloreFeatures;
import com.skylore.islands.worldgen.CrashSiteSearch;
import com.skylore.islands.worldgen.StructureRelocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(SkyloreIslands.MOD_ID)
public class SkyloreIslands {
    public static final String MOD_ID = "skylore_islands";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SkyloreIslands(IEventBus modEventBus, ModContainer modContainer) {
        SkyloreDensityFunctions.register(modEventBus);
        SkyloreBlocks.register(modEventBus);
        SkyloreFeatures.register(modEventBus);

        modEventBus.addListener(this::commonSetup);
        modEventBus.addListener(CutscenePayloads::register);

        modContainer.registerConfig(ModConfig.Type.SERVER, SkyloreConfig.SERVER_SPEC, "skylore_islands-server.toml");
        modEventBus.addListener(ModConfigEvent.Loading.class, SkyloreIslands::onConfig);
        modEventBus.addListener(ModConfigEvent.Reloading.class, SkyloreIslands::onConfig);
        modEventBus.addListener(ModConfigEvent.Unloading.class, SkyloreIslands::onConfig);
        NeoForge.EVENT_BUS.register(IslandSpawnHandler.class);
        NeoForge.EVENT_BUS.register(CrashIslandHandler.class);
        NeoForge.EVENT_BUS.register(CrashSiteSearch.class);
        NeoForge.EVENT_BUS.register(StructureRelocation.class);
        NeoForge.EVENT_BUS.register(ChunkOccupancyHandler.class);
        NeoForge.EVENT_BUS.register(VoidFallProtectionHandler.class);
        NeoForge.EVENT_BUS.register(PlayerTasks.class);
        NeoForge.EVENT_BUS.register(ArrivalCutscene.class);
        NeoForge.EVENT_BUS.register(TitleCutscene.class);
        NeoForge.EVENT_BUS.register(TerrainDebugCommand.class);

        LOGGER.info("Skylore Islands 1.21.1 initialized — expansive 3D cellular sky islands active.");
    }

    private static void onConfig(ModConfigEvent event) {
        if (event.getConfig().getSpec() == SkyloreConfig.SERVER_SPEC) {
            SkyloreConfig.configChanged();
        }
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        LOGGER.info("Skylore Islands 1.21.1 common setup complete.");
    }
}
