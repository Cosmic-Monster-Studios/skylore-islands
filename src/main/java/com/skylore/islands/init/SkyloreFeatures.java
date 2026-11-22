package com.skylore.islands.init;

import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.feature.IslandDecorFeature;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class SkyloreFeatures {

    public static final DeferredRegister<Feature<?>> FEATURES =
            DeferredRegister.create(Registries.FEATURE, SkyloreIslands.MOD_ID);

    /** Rock tors now; spring rims and waterfall water join it later. Data: configured_feature, placed_feature, biome modifier. */
    public static final DeferredHolder<Feature<?>, IslandDecorFeature> ISLAND_DECOR =
            FEATURES.register("island_decor", () -> new IslandDecorFeature(NoneFeatureConfiguration.CODEC));

    public static void register(IEventBus eventBus) {
        FEATURES.register(eventBus);
    }
}
