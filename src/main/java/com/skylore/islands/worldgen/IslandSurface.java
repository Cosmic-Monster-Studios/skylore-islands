package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;

/**
 * The one definition of an island's top surface, as thickness above {@code layout.altitude}. Terrain
 * ({@link IslandVolume}) and water ({@link IslandWater}) both read it, so they cannot drift apart.
 */
public final class IslandSurface {

    private IslandSurface() {
    }

    public static double topSurfaceNoise(int x, int z) {
        return FastNoise.noise2D(x * 0.035, z * 0.035, 401) * 6.5;
    }

    /** Peak top thickness of a regular island (not mega, not an ocean bowl), before noise and modifiers. */
    public static int plainIslandHeight(CellularIslandDensityFunction.IslandLayout layout) {
        return 34 + (int) ((layout.cellHash >> 3) & 15);
    }

    /**
     * Top thickness with every archetype modifier (basins, ridge, twin peak, spine, terrace, ash plateau),
     * but without the swamp-pool carving and feature shaping (ponds, rivers) that {@link #top} adds.
     */
    public static double baseTop(CellularIslandDensityFunction.IslandLayout layout, int x, int z, double wx, double wz,
            double normDist, double angle, double smoothHoriz) {
        return baseTop(layout, normDist, angle, smoothHoriz, IslandVolume.surfaceNoise2D(x, z), topSurfaceNoise(x, z), x, z);
    }

    /** Same as the public overload with both surface noises already computed by the caller. */
    static double baseTop(CellularIslandDensityFunction.IslandLayout layout, double normDist, double angle,
            double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        int archetype = layout.archetype;
        long cellHash = layout.cellHash;
        double islandHeight = layout.mega ? 80.0 : (archetype == 4 ? 48.0 : plainIslandHeight(layout));
        double detail = topSurfaceNoise + macroNoise * 0.3;

        if (archetype == 4) {
            // Ocean bowls are never stepped.
            if (normDist < 0.70) {
                double seabedRatio = normDist / 0.70;
                double basinDepth = 26.0 * (1.0 - Math.pow(seabedRatio, 1.5));
                return -4.0 - basinDepth + detail * smoothHoriz;
            } else if (normDist < 0.88) {
                double beachRatio = (normDist - 0.70) / 0.18;
                double coastalHeight = -4.0 + 20.0 * Math.sin(beachRatio * (Math.PI / 2.0));
                return coastalHeight + detail * smoothHoriz;
            } else {
                double cliffRatio = (normDist - 0.88) / 0.12;
                double cliffHeight = 16.0 * Math.cos(cliffRatio * (Math.PI / 2.0));
                return cliffHeight + detail * smoothHoriz;
            }
        } else if (archetype == 1) {
            if (normDist < 0.45) {
                double lakeRatio = normDist / 0.45;
                double lakeDepth = 16.0 * (1.0 - Math.pow(lakeRatio, 1.6));
                return -4.0 - lakeDepth + detail * smoothHoriz;
            } else if (normDist < 0.78) {
                double mountainRatio = (normDist - 0.45) / 0.33;
                double mountainHeight = -4.0 + 36.0 * Math.sin(mountainRatio * (Math.PI / 2.0));
                return applySteps(layout, x, z, mountainHeight + detail * smoothHoriz, smoothHoriz);
            } else {
                double outerRatio = (normDist - 0.78) / 0.22;
                double outerHeight = 32.0 * Math.cos(outerRatio * (Math.PI / 2.0));
                return applySteps(layout, x, z, outerHeight + detail * smoothHoriz, smoothHoriz);
            }
        } else if (archetype == 5) {
            return applySteps(layout, x, z,
                    (islandHeight * 0.6) * Math.pow(smoothHoriz, 0.7) + (topSurfaceNoise + macroNoise * 0.4) * smoothHoriz,
                    smoothHoriz);
        }

        if (Volcano.isVolcano(layout)) {
            // The cone replaces ridge, twin peak and terrace.
            double c = Volcano.craterNorm(layout, angle);
            double cone = Volcano.coneTop(layout, c, normDist, angle, smoothHoriz, topSurfaceNoise + macroNoise * 0.5);
            return Volcano.underCeiling(layout, normDist < c ? cone : applyVolcanoSteps(x, z, cone, smoothHoriz, normDist, c));
        }
        int type = IslandType.of(layout);
        // One compare for ordinary islands.
        if (type != IslandType.NONE) {
            if (type == IslandType.GEODE) {
                // The dome replaces ridge, twin peak and terrace; the ring round it keeps the plain top with steps.
                return GeodeIsland.top(layout, normDist, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.SPIRE) {
                // The column replaces ridge, twin peak and terrace; the skirt keeps the plain top with plain steps.
                return SpireIsland.top(layout, normDist, angle, x, z,
                        SpireIsland.plainTop(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z));
            }
            if (type == IslandType.SHATTERED) {
                // Each piece keeps the plain top with plain steps, moved by its lift and tilt.
                return ShatteredIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.CAPSIZED) {
                // A flat slab tilted as a plane, with a sheer face on the high side; no ridge, twin peak, terrace or steps.
                return CapsizedIsland.top(layout, normDist, angle, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.HONEYCOMB) {
                // The plain top with plain steps over the tunnels; no ridge, twin peak or terrace.
                return HoneycombIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.FOSSIL) {
                // The plain top with plain steps over the skeleton; no ridge, twin peak or terrace.
                return FossilIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.ROOTED) {
                // The plain top with plain steps under the tree; no ridge, twin peak or terrace.
                return RootedIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.CASCADE) {
                // The plain top with plain steps, banks round the lake, the lake and notch sunk, the shelf lowered.
                return CascadeIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.MESA) {
                // A level table out to the outline, the canyon and bay sunk into it; no ridge, twin peak, terrace or steps.
                return MesaIsland.top(layout, normDist, angle, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.TOADSTOOL) {
                // A low dome over the thin cap, the plain steps on it; no ridge, twin peak or terrace.
                return ToadstoolIsland.top(layout, normDist, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.STORMCAP) {
                // The plain top with plain steps, drawn up into the horn in the middle; no ridge, twin peak or terrace.
                return StormcapIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.ARCHWAY) {
                // The plain top with plain steps, never over the lobes' table; no ridge, twin peak or terrace.
                return ArchwayIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.CENOTE) {
                // The plain top with plain steps, dipped round the pit's mouth; no ridge, twin peak or terrace.
                return CenoteIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.PADDY) {
                // The plain rim rising to the lowest dyke, a smooth cone inside it for the terraces' water columns.
                return PaddyIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.ATOLL) {
                // A low ring round the hole, the lagoon sunk into its crest between banks; no ridge, twin peak or
                // terrace.
                return AtollIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
            if (type == IslandType.CHAINED) {
                // A thin slab, a share of the plain top terraced as it is, cut down to the floor of each chain's slot;
                // no ridge, twin peak or terrace.
                return ChainedIsland.top(layout, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
            }
        }

        double phase1 = ((cellHash >> 16) & 0xFF) * 0.025;
        double baseTop = islandHeight * Math.pow(smoothHoriz, 0.7) + (topSurfaceNoise + macroNoise * 0.5) * smoothHoriz;
        if (archetype == 2 && IslandVolume.hasRidge(layout)) {
            baseTop *= 1.0 + 0.55 * Math.abs(Math.sin(angle - phase1));
        }
        if (archetype == 0 && IslandVolume.hasTwinPeak(layout)) {
            baseTop *= 1.0 + 0.40 * Math.abs(Math.sin(2.0 * angle + phase1));
        }
        if (archetype == 2 && IslandVolume.hasNetherSpine(layout)) {
            baseTop *= 1.0 + 0.70 * Math.abs(Math.sin(5.0 * angle + phase1));
        }
        if (IslandVolume.hasAshPlateau(layout)) {
            baseTop *= 0.55;
        }
        return applySteps(layout, x, z, baseTop, smoothHoriz);
    }

    /**
     * Soft ledges on land (never below water level). Archetype 3 always steps strongly. Callers pass the
     * archetype 1 and 5 land tops only; archetype 4 never reaches here.
     */
    static double applySteps(CellularIslandDensityFunction.IslandLayout layout, int x, int z, double top,
            double smoothHoriz) {
        return applySteps(layout, x, z, top, smoothHoriz, 1.0);
    }

    /** {@link #applySteps} with the step strength scaled by {@code scale} (0 leaves the top as it is). */
    static double applySteps(CellularIslandDensityFunction.IslandLayout layout, int x, int z, double top,
            double smoothHoriz, double scale) {
        if (top <= 0.0 || scale <= 0.0) {
            return top;
        }
        boolean terraced = layout.archetype == 3;
        double h = TerrainSteps.stepHeightAt(x, z);
        if (terraced) {
            double t = (h - TerrainSteps.MIN_STEP) / (TerrainSteps.MAX_STEP - TerrainSteps.MIN_STEP);
            h = IslandVolume.hasStrongTerrace(layout) ? 3.0 + t : 4.0 + 2.0 * t;
        }
        double strength = scale * TerrainSteps.strengthAt(x, z, 1.0 - smoothHoriz * smoothHoriz, terraced);
        return TerrainSteps.apply(top, h, strength);
    }

    /**
     * Faint ledges on a volcano's flanks: the plain step shaping at half strength, never the terrace. The strength
     * ramps from nothing at the crater rim (so the surface does not jump there) to full at 1.15 times the rim radius.
     */
    private static double applyVolcanoSteps(int x, int z, double top, double smoothHoriz, double normDist, double c) {
        if (top <= 0.0) {
            return top;
        }
        double t = Math.min(1.0, (normDist - c) / (0.15 * c));
        double ramp = t * t * (3.0 - 2.0 * t);
        double strength = 0.5 * ramp * TerrainSteps.strengthAt(x, z, 1.0 - smoothHoriz * smoothHoriz, false);
        return TerrainSteps.apply(top, TerrainSteps.stepHeightAt(x, z), strength);
    }

    /** {@link #baseTop} plus swamp-pool carving, then the feature shaping (ponds, rivers). */
    public static double top(CellularIslandDensityFunction.IslandLayout layout, int x, int z, double wx, double wz,
            double normDist, double angle, double smoothHoriz) {
        return top(layout, wx, wz, normDist, angle, smoothHoriz, IslandVolume.surfaceNoise2D(x, z), topSurfaceNoise(x, z), x, z);
    }

    static double top(CellularIslandDensityFunction.IslandLayout layout, double wx, double wz, double normDist,
            double angle, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double baseTop = baseTop(layout, normDist, angle, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
        return IslandFeatures.surfaceAdjust(layout, x, z, wx, wz, carved(layout, wx, wz, normDist, baseTop),
                macroNoise, topSurfaceNoise);
    }

    private static double carved(CellularIslandDensityFunction.IslandLayout layout, double wx, double wz, double normDist,
            double baseTop) {
        int archetype = layout.archetype;
        if (archetype == 5) {
            if (normDist < 0.60) {
                double swampNoise = FastNoise.noise2D(wx * 0.04, wz * 0.04, 801);
                if (swampNoise < -0.15) {
                    return baseTop - 3.0 * (-0.15 - swampNoise) * (1.0 - normDist / 0.60);
                }
            }
            return baseTop;
        }
        return baseTop;
    }
}
