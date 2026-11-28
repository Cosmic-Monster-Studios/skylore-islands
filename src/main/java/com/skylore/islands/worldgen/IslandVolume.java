package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;

/**
 * 3D island stone density.
 */
public final class IslandVolume {

    private static final ThreadLocal<ColumnDensityCache> COLUMN_DENSITY_CACHE = ThreadLocal.withInitial(ColumnDensityCache::new);

    /** Shared read-only result for columns with no island; never mutated after construction. */
    private static final ColumnDensity INACTIVE_COLUMN = new ColumnDensity();

    /** Hanging spires under large islands: noise above this threshold grows a spire. */
    private static final double SPIRE_THRESHOLD = 0.30;
    private static final double SPIRE_MAX_DEPTH = 42.0;

    private IslandVolume() {
    }

    public static double compute(int x, int y, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        // A spire can stand over maxAlt's pad when maxAlt is set low; the second compare runs only up there.
        if (y < minAlt - IslandLayout.Y_PAD_BELOW
                || (y > maxAlt + IslandLayout.Y_PAD_ABOVE && y > SpireIsland.CEILING + (int) FADE_BLOCKS)) {
            return -1.0;
        }

        int density = SkyloreConfig.islandDensity();
        long worldSeed = CellularIslandDensityFunction.worldSeed();
        ColumnDensityCache cache = COLUMN_DENSITY_CACHE.get();

        ColumnDensity column = cache.get(x, z, cellSize, minAlt, maxAlt, minRad, maxRad, density, worldSeed, cache.salt[0]);
        if (!column.active) {
            return -1.0;
        }
        // Interpolation samples each corner once, so a per-sample cache would never hit.
        return evaluateColumnDensity(column, x, y, z);
    }

    public static double calculateIslandDensity(int x, int y, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        return evaluateColumnDensity(columnDensityAt(x, z, cellSize, minAlt, maxAlt, minRad, maxRad), x, y, z);
    }

    public static ColumnDensity columnDensityAt(int x, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        return COLUMN_DENSITY_CACHE.get().get(x, z, cellSize, minAlt, maxAlt, minRad, maxRad,
                SkyloreConfig.islandDensity(), CellularIslandDensityFunction.worldSeed(), CellularIslandDensityFunction.layoutSalt());
    }

    public static ColumnDensity buildColumnDensity(int x, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        IslandLayout.WarpedPoint warp = IslandLayout.warpedPoint(x, z, cellSize);
        double wx = warp.wx;
        double wz = warp.wz;
        int nearbyCount = IslandLayout.nearbyLayoutsForColumn(x, z, warp.cellX, warp.cellZ, cellSize, minAlt, maxAlt, minRad, maxRad);
        CellularIslandDensityFunction.IslandLayout[] nearby = IslandLayout.nearbyLayouts();
        boolean onFootprint = IslandLayout.columnOnFootprintCached(x, z, wx, wz, nearby, nearbyCount);

        ColumnDensity column = new ColumnDensity();
        column.onFootprint = onFootprint;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;

        for (int i = 0; i < nearbyCount; i++) {
            CellularIslandDensityFunction.IslandLayout layout = nearby[i];
            double dx = wx - layout.centerX;
            double dz = wz - layout.centerZ;
            double distSq = dx * dx + dz * dz;
            double skipR = IslandLayout.layoutSkipRadius(layout);
            if (distSq > skipR * skipR) {
                continue;
            }

            ColumnContrib contrib = new ColumnContrib();
            contrib.altitude = layout.altitude;
            contrib.archetype = layout.archetype;
            contrib.minY = layout.altitude - IslandLayout.Y_PAD_BELOW;
            contrib.maxY = layout.altitude + IslandLayout.Y_PAD_ABOVE;
            minY = Math.min(minY, contrib.minY);
            maxY = Math.max(maxY, contrib.maxY);

            if (IslandLayout.hasSatellites(layout)) {
                double inner = layout.baseRadius * 1.10;
                if (distSq >= inner * inner) {
                    fillSatellites(contrib, layout, wx, wz);
                }
            }
            if (IslandFeatures.mayHaveLedge(layout, distSq)) {
                fillLedges(contrib, layout, x, z);
            }
            if (layout.islets.length > 0) {
                double inner = layout.baseRadius * 0.50;
                if (distSq >= inner * inner) {
                    fillIslets(contrib, layout, wx, wz);
                }
            }

            double dist = Math.sqrt(distSq);
            if (dist >= layout.baseRadius * IslandLayout.MAX_SHAPE_SCALE) {
                // Outside any shape: only the satellites and islets above can contribute.
                if (contrib.satCount > 0 && column.contribCount < column.contribs.length) {
                    if (IslandType.of(layout) == IslandType.ARCHWAY) {
                        // An archway's gap runs out past the edge through its own satellites and islets.
                        ArchwayIsland.mouthColumn(contrib, layout, x, z, nearby, nearbyCount);
                    }
                    column.contribs[column.contribCount++] = contrib;
                }
                continue;
            }
            double angle = Math.atan2(dz, dx);
            long cellHash = layout.cellHash;
            double phase1 = ((cellHash >> 16) & 0xFF) * 0.025;
            double phase2 = ((cellHash >> 24) & 0xFF) * 0.025;
            double effectiveRadius = layout.baseRadius * getShapeMod(layout.archetype, angle, phase1, phase2);

            if (hasHangingShelf(layout) && dist < effectiveRadius * 0.50) {
                contrib.shelfHoriz = true;
                contrib.shelfAlt = layout.altitude - 42.0;
                contrib.shelfSmooth = Math.cos((dist / Math.max(1.0, effectiveRadius * 0.50)) * (Math.PI / 2.0));
                contrib.shelfGap = true;
            }

            if (dist < effectiveRadius) {
                contrib.onBody = true;
                double normDist = dist / effectiveRadius;
                contrib.normDist = normDist;
                contrib.smoothHoriz = Math.cos(normDist * (Math.PI / 2.0));
                fillBodyThickness(contrib, layout, wx, wz, x, z, angle, phase1, normDist);
                contrib.setNoiseScale(IslandFeatures.noiseDamping(layout, x, z, wx, wz));
                contrib.deepRamp = Math.max(rimDeepRamp(normDist), IslandFeatures.deepRamp(layout, x, z));
                IslandFeatures.carve(layout, x, z, contrib.topThickness, contrib);
                int type = IslandType.of(layout);
                // One compare for ordinary islands.
                if (type != IslandType.NONE) {
                    if (type == IslandType.GEODE) {
                        contrib.chamber = GeodeIsland.chamberFor(layout, x, z, normDist, effectiveRadius,
                                contrib.topThickness);
                        if (contrib.chamber != null) {
                            // Full density through the middle of the column, as at the rim: the plain profile thins to
                            // about 0.1 a few blocks under a tall top, where noise alone would hole the chamber's roof.
                            contrib.deepRamp = 1.0;
                        }
                    } else if (type == IslandType.SPIRE) {
                        // The column stands far over the usual pad; its ledge and fade must stay inside the contrib's
                        // band.
                        contrib.maxY = Math.max(contrib.maxY, SpireIsland.reachTopY(layout));
                        maxY = Math.max(maxY, contrib.maxY);
                        if (SpireIsland.inColumn(layout, x, z)) {
                            // Full density through the column's middle: under a top this tall the plain profile is about
                            // 0.06 halfway up, where noise alone would hole the walls.
                            contrib.deepRamp = 1.0;
                            contrib.setNoiseScale(Math.min(contrib.noiseScale, SpireIsland.noiseScale(layout, x, z)));
                            SpireIsland.fillLedges(contrib, layout, x, z);
                        }
                    } else if (type == IslandType.SHATTERED) {
                        ShatteredIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.CAPSIZED) {
                        CapsizedIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.HONEYCOMB) {
                        contrib.chamber = HoneycombIsland.tubesFor(layout, x, z);
                        if (contrib.chamber != null) {
                            // Full density through the middle of the column, as at the rim, so a thin wall between two
                            // tunnels or a rim column with a mouth through it does not pinch.
                            contrib.deepRamp = 1.0;
                        }
                    } else if (type == IslandType.FOSSIL) {
                        contrib.chamber = FossilIsland.skullFor(layout, x, z);
                        if (contrib.chamber != null) {
                            // Full density through the middle of the column, as at the rim, so the skull's walls and a
                            // rim column with an eye socket through it do not pinch.
                            contrib.deepRamp = 1.0;
                        }
                    } else if (type == IslandType.CASCADE) {
                        CascadeIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.MESA) {
                        MesaIsland.shapeColumn(contrib, layout, x, z, nearby, nearbyCount);
                    } else if (type == IslandType.TOADSTOOL) {
                        ToadstoolIsland.shapeColumn(contrib, layout, x, z, nearby, nearbyCount);
                    } else if (type == IslandType.STORMCAP) {
                        StormcapIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.ARCHWAY) {
                        ArchwayIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.CENOTE) {
                        CenoteIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.PADDY) {
                        PaddyIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.ATOLL) {
                        AtollIsland.shapeColumn(contrib, layout, x, z);
                    } else if (type == IslandType.CHAINED) {
                        ChainedIsland.shapeColumn(contrib, layout, x, z);
                    }
                }
                contrib.archColumn = isArchColumn(layout, dx, dz, effectiveRadius);
                contrib.bowlRim4 = layout.archetype == 4 && normDist >= 0.68 && normDist <= 0.90;
                contrib.bowlDeep4 = layout.archetype == 4 && normDist < 0.72;
                contrib.bowlRim1 = layout.archetype == 1 && normDist >= 0.42 && normDist <= 0.58;
            } else {
                // Just past a mesa's or a toadstool's outline, where nothing else stands: density shaped from 0 down to
                // -1, so its cap (and a mesa's ledge) keep their edge on the outline. Past an archway's outline its gap
                // runs on through its own satellites and islets.
                int type = IslandType.of(layout);
                // One compare for ordinary islands.
                if (type != IslandType.NONE) {
                    if (type == IslandType.MESA) {
                        MesaIsland.shellColumn(contrib, layout, x, z, nearby, nearbyCount);
                    } else if (type == IslandType.TOADSTOOL) {
                        ToadstoolIsland.shellColumn(contrib, layout, x, z, nearby, nearbyCount);
                    } else if (type == IslandType.ARCHWAY) {
                        ArchwayIsland.mouthColumn(contrib, layout, x, z, nearby, nearbyCount);
                    }
                }
            }

            if (contrib.onBody || contrib.satCount > 0 || contrib.shelfHoriz) {
                if (column.contribCount < column.contribs.length) {
                    column.contribs[column.contribCount++] = contrib;
                }
            }
        }

        if (!onFootprint) {
            fillBridges(column, nearby, nearbyCount, wx, wz);
            for (int i = 0; i < column.bridgeCount; i++) {
                minY = Math.min(minY, column.bridges[i].botY);
                maxY = Math.max(maxY, column.bridges[i].topY + 4);
            }
        }

        column.active = onFootprint || column.contribCount > 0 || column.bridgeCount > 0;
        if (!column.active) {
            return INACTIVE_COLUMN;
        }
        column.minY = minY;
        column.maxY = maxY;
        return column;
    }

    /** Rim columns carry the edge ramp through their middle: none inside RIM_RAMP_FROM, all of it from RIM_RAMP_TO. */
    static final double RIM_RAMP_FROM = 0.75;
    static final double RIM_RAMP_TO = 0.9;

    /** {@link ColumnContrib#deepRamp} for a body column at this normDist, eased in with a smoothstep. */
    static double rimDeepRamp(double normDist) {
        if (normDist <= RIM_RAMP_FROM) {
            return 0.0;
        }
        double t = Math.min(1.0, (normDist - RIM_RAMP_FROM) / (RIM_RAMP_TO - RIM_RAMP_FROM));
        return t * t * (3.0 - 2.0 * t);
    }

    public static void fillBodyThickness(ColumnContrib contrib, CellularIslandDensityFunction.IslandLayout layout, double wx, double wz,
            int x, int z, double angle, double phase1, double normDist) {
        double smoothHoriz = contrib.smoothHoriz;
        double macroNoise = surfaceNoise2D(x, z);

        contrib.topThickness = IslandSurface.top(layout, wx, wz, normDist, angle, smoothHoriz, macroNoise,
                IslandSurface.topSurfaceNoise(x, z), x, z);
        contrib.bottomBase = bottomBase(layout, smoothHoriz, macroNoise);
        if (IslandLayout.isLargeLand(layout)) {
            contrib.bottomBase += spireDepth(x, z, smoothHoriz, contrib.bottomBase);
        }
        contrib.maxBottom = contrib.bottomBase + 5.5 * smoothHoriz;
    }

    /**
     * Underside depth below the altitude before spires and the per-sample detail noise (which moves it by up to
     * {@link #DETAIL_NOISE} times smoothHoriz either way). Feature planning reads it to keep clear of the underside.
     */
    static double bottomBase(CellularIslandDensityFunction.IslandLayout layout, double smoothHoriz, double macroNoise) {
        double islandDepth = layout.mega ? 160.0 : (layout.archetype == 4 ? 110.0 : 95.0 + ((layout.cellHash >> 7) & 31));
        return islandDepth * Math.pow(smoothHoriz, 1.35) + macroNoise * smoothHoriz;
    }

    public static void fillSatellites(ColumnContrib contrib, CellularIslandDensityFunction.IslandLayout layout, double wx, double wz) {
        double[] sats = layout.satellites;
        for (int o = 0; o < sats.length; o += IslandLayout.SATELLITE_STRIDE) {
            double rad = sats[o + 2];
            double sdx = wx - sats[o];
            double sdz = wz - sats[o + 1];
            double distSq = sdx * sdx + sdz * sdz;
            if (distSq >= rad * rad) {
                continue;
            }
            double dist = Math.sqrt(distSq);
            ColumnSat sat = new ColumnSat();
            sat.smooth = Math.cos((dist / rad) * (Math.PI / 2.0));
            sat.top = 10.0 * Math.pow(sat.smooth, 0.7);
            sat.bot = 22.0 * Math.pow(sat.smooth, 1.2);
            contrib.sats[contrib.satCount++] = sat;
        }
    }

    /**
     * Rim waterfall ledges (block space, see IslandFeatures' waterfall notes): a satellite-like body with top
     * LEDGE_TOP smooth^0.7 over its base and bottom LEDGE_BOTTOM smooth^1.2 under it.
     */
    static void fillLedges(ColumnContrib contrib, CellularIslandDensityFunction.IslandLayout layout, int x, int z) {
        double[] g = IslandFeatures.ledgesOf(layout);
        for (int o = 0; o < g.length && contrib.satCount < contrib.sats.length; o += IslandFeatures.LEDGE_STRIDE) {
            double rad = g[o + IslandFeatures.LG_R];
            double dx = x - g[o + IslandFeatures.LG_X];
            double dz = z - g[o + IslandFeatures.LG_Z];
            if (dx * dx + dz * dz >= rad * rad) {
                continue;
            }
            // Outward (along the chute axis) the disc is squeezed to its outer radius, so the ledge stands out from the
            // cliff no further than the catch pool needs.
            double along = dx * g[o + IslandFeatures.LG_AXIS_X] + dz * g[o + IslandFeatures.LG_AXIS_Z];
            double across = dx * g[o + IslandFeatures.LG_AXIS_Z] - dz * g[o + IslandFeatures.LG_AXIS_X];
            double a = along > 0.0 ? along * rad / IslandFeatures.ledgeOuterRadius(g, o) : along;
            double distSq = a * a + across * across;
            if (distSq >= rad * rad) {
                continue;
            }
            ColumnSat sat = new ColumnSat();
            sat.smooth = Math.cos((Math.sqrt(distSq) / rad) * (Math.PI / 2.0));
            sat.top = IslandFeatures.LEDGE_TOP * Math.pow(sat.smooth, 0.7);
            // Deep at the cliff side, thin at the outer rim: a shelf growing out of the cliff.
            double out = 0.5 + 0.5 * Math.max(-1.0, Math.min(1.0, a / rad));
            sat.bot = IslandFeatures.LEDGE_BOTTOM * Math.pow(sat.smooth, 1.2)
                    * (IslandFeatures.LEDGE_BOTTOM_IN + (IslandFeatures.LEDGE_BOTTOM_OUT - IslandFeatures.LEDGE_BOTTOM_IN) * out);
            sat.yOffset = g[o + IslandFeatures.LG_BASE] - contrib.altitude;
            contrib.sats[contrib.satCount++] = sat;
        }
    }

    /** Extra underside depth for a stalactite spire at this column; 0 for most columns. */
    public static double spireDepth(int x, int z, double smoothHoriz, double bottomBase) {
        double n = FastNoise.noise2D(x * 0.07, z * 0.07, 901);
        if (n <= SPIRE_THRESHOLD) {
            return 0.0;
        }
        double t = Math.min(1.0, (n - SPIRE_THRESHOLD) / 0.35);
        double depth = SPIRE_MAX_DEPTH * t * t * Math.sqrt(smoothHoriz);
        // Stay inside the Y_PAD_BELOW band, including maxBottom's +5.5 detail slack.
        return Math.max(0.0, Math.min(depth, IslandLayout.Y_PAD_BELOW - 12.0 - bottomBase));
    }

    /** Small rock islets: low mound on top, a hanging cone below. */
    public static void fillIslets(ColumnContrib contrib, CellularIslandDensityFunction.IslandLayout layout, double wx, double wz) {
        double[] islets = layout.islets;
        for (int o = 0; o < islets.length && contrib.satCount < contrib.sats.length; o += IslandLayout.ISLET_STRIDE) {
            double dx = wx - islets[o];
            double dz = wz - islets[o + 1];
            double rad = islets[o + 2];
            double distSq = dx * dx + dz * dz;
            if (distSq >= rad * rad) {
                continue;
            }
            ColumnSat sat = new ColumnSat();
            sat.smooth = Math.cos((Math.sqrt(distSq) / rad) * (Math.PI / 2.0));
            sat.top = 5.0 * Math.pow(sat.smooth, 0.7);
            sat.bot = rad * 1.6 * Math.pow(sat.smooth, 1.2);
            sat.yOffset = islets[o + 3];
            contrib.sats[contrib.satCount++] = sat;
        }
    }

    public static void fillBridges(ColumnDensity column, CellularIslandDensityFunction.IslandLayout[] nearby, int n, double wx, double wz) {
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                CellularIslandDensityFunction.IslandLayout a = nearby[i];
                CellularIslandDensityFunction.IslandLayout b = nearby[j];
                if (!IslandLayout.isLandBridge(a, b)) {
                    continue;
                }
                double dist = IslandLayout.distanceToSegment(wx, wz, a.centerX, a.centerZ, b.centerX, b.centerZ);
                if (dist > IslandLayout.LAND_BRIDGE_HALF_WIDTH) {
                    continue;
                }
                ColumnBridge bridge = new ColumnBridge();
                bridge.horiz = 1.0 - dist / IslandLayout.LAND_BRIDGE_HALF_WIDTH;
                int lowEnd = lowEnd(a, b);
                bridge.topY = bridgeTopY(a, b, lowEnd);
                bridge.botY = bridge.topY - bridgeDepth(lowEnd);
                if (column.bridgeCount < column.bridges.length) {
                    column.bridges[column.bridgeCount++] = bridge;
                }
            }
        }
    }

    /** Top of a land bridge's deck over its lower island's altitude, unless that island is a mesa or a toadstool. */
    private static final int BRIDGE_RISE = 6;
    /** A land bridge's rock reaches this far under its top, unless its lower island is a toadstool. */
    private static final int BRIDGE_DEPTH = 28;
    /**
     * A bridge to a mesa's ledge stands this much under the open space over the ledge: the deck's top block comes out a
     * couple of blocks over the bridge's top between the density corners, level with the ledge's ground or a block up.
     */
    private static final int MESA_BRIDGE_DROP = 2;

    /**
     * A bridge to a toadstool's rim stands this much under the rim's top block, so the deck's top block comes out level
     * with the rim's ground or a block off.
     */
    private static final int TOADSTOOL_BRIDGE_DROP = 1;
    /** A bridge to a toadstool's rim reaches this far under its top, about as deep as the lip, so it hangs no lower. */
    private static final int TOADSTOOL_BRIDGE_DEPTH = 10;

    /**
     * The y of land bridge a-b's top: BRIDGE_RISE over the lower island's altitude; where the lower island is a mesa, at
     * its ledge, so the bridge ends on the ledge under the cap rather than against the wall or high over the ledge;
     * where it is a toadstool, at its rim, which stands under the altitude.
     */
    static int bridgeTopY(CellularIslandDensityFunction.IslandLayout a, CellularIslandDensityFunction.IslandLayout b) {
        return bridgeTopY(a, b, lowEnd(a, b));
    }

    /** How far under its top land bridge a-b's rock reaches: BRIDGE_DEPTH, or less to a toadstool's thin rim. */
    static int bridgeDepth(CellularIslandDensityFunction.IslandLayout a, CellularIslandDensityFunction.IslandLayout b) {
        return bridgeDepth(lowEnd(a, b));
    }

    private static int bridgeTopY(CellularIslandDensityFunction.IslandLayout a,
            CellularIslandDensityFunction.IslandLayout b, int lowEnd) {
        int low = Math.min(a.altitude, b.altitude);
        return low + (lowEnd == IslandType.MESA ? MesaIsland.LEDGE_DY - MESA_BRIDGE_DROP
                : lowEnd == IslandType.TOADSTOOL ? ToadstoolIsland.RIM_TOP - TOADSTOOL_BRIDGE_DROP : BRIDGE_RISE);
    }

    private static int bridgeDepth(int lowEnd) {
        return lowEnd == IslandType.TOADSTOOL ? TOADSTOOL_BRIDGE_DEPTH : BRIDGE_DEPTH;
    }

    /**
     * The type at the lower end of bridge a-b that shapes the bridge: MESA when a mesa is at the lower end, else
     * TOADSTOOL when a toadstool is, else the lower island's type, which the bridge treats as ordinary. One type read,
     * two only when both ends stand at one altitude.
     */
    private static int lowEnd(CellularIslandDensityFunction.IslandLayout a, CellularIslandDensityFunction.IslandLayout b) {
        if (a.altitude != b.altitude) {
            return IslandType.of(a.altitude < b.altitude ? a : b);
        }
        int ta = IslandType.of(a);
        if (ta == IslandType.MESA) {
            return ta;
        }
        int tb = IslandType.of(b);
        return tb == IslandType.MESA || tb == IslandType.TOADSTOOL ? tb : ta;
    }

    public static boolean isArchColumn(CellularIslandDensityFunction.IslandLayout layout, double dx, double dz, double effectiveRadius) {
        // Rivers never share an island with a through-arch, so no river check is needed here.
        if (!hasThroughArch(layout)) {
            return false;
        }
        double heading = ((layout.cellHash >> 20) & 255) * (Math.PI * 2.0 / 256.0);
        double hx = Math.cos(heading);
        double hz = Math.sin(heading);
        double along = Math.abs(dx * hx + dz * hz);
        double perp = Math.abs(dx * (-hz) + dz * hx);
        return perp <= 9.0 && along >= 0.52 * effectiveRadius && along <= 0.82 * effectiveRadius;
    }

    /** Blocks over which density fades from the designed surface to -1, so interpolation cannot snap it to 8-block steps. */
    public static final double FADE_BLOCKS = 8.0;
    /** Noise is at most 0.14, so fade plus noise stays positive for under 1.2 blocks above the designed top. */
    private static final double FADE_TOP_SLACK = 2.0;

    /**
     * Inside a shape the designed vertical profile is almost flat near the surface, while the fade outside is steep.
     * Interpolating between a barely positive corner and a strongly negative one parks the surface on the lower
     * corner, so within FADE_BLOCKS of an edge the density is lifted to the same slope the fade has outside.
     */
    private static double edgeRamp(double inner, double noise, double distTop, double distBottom) {
        double edge = Math.min(distTop, distBottom);
        return edge < FADE_BLOCKS ? Math.max(inner, noise + edge * (1.0 / FADE_BLOCKS)) : inner;
    }

    /**
     * {@link #edgeRamp} for the island body, with the ramp's top value carried on through the middle of the column
     * by deepRamp (0 to 1, per column). In thin rim columns smoothHoriz is small, so without it the middle sits
     * barely over zero while the ramp lifts the top and bottom; interpolated against the -1 corners just outside
     * the shape, the wall pinches in at the middle and leaves overhanging lips and floating chips.
     */
    private static double bodyRamp(double inner, double noise, double distTop, double distBottom, double deepRamp) {
        double edge = Math.min(distTop, distBottom);
        return Math.max(inner, noise + (edge < FADE_BLOCKS ? edge * (1.0 / FADE_BLOCKS) : deepRamp));
    }

    /**
     * Highest Y where this column's density can be positive, or Integer.MIN_VALUE if nowhere.
     * Mirrors the upper gates in {@link #evaluateColumnDensity}; above it every sample is -1.
     */
    public static int solidTopY(int x, int z) {
        ColumnDensity column = columnDensityAt(x, z, SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(), SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
        if (!column.active) {
            return Integer.MIN_VALUE;
        }
        double top = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < column.contribCount; i++) {
            ColumnContrib c = column.contribs[i];
            double contribTop = Double.NEGATIVE_INFINITY;
            for (int s = 0; s < c.satCount; s++) {
                contribTop = Math.max(contribTop, c.altitude + c.sats[s].yOffset + c.sats[s].top + FADE_TOP_SLACK);
            }
            if (c.shelfHoriz) {
                contribTop = Math.max(contribTop, c.shelfAlt + 6.0 + FADE_TOP_SLACK);
            }
            if (c.onBody) {
                contribTop = Math.max(contribTop, c.altitude + Math.max(c.topThickness + FADE_TOP_SLACK, 4.0));
            }
            top = Math.max(top, Math.min(contribTop, c.maxY));
        }
        for (int i = 0; i < column.bridgeCount; i++) {
            top = Math.max(top, column.bridges[i].topY + 4);
        }
        if (top == Double.NEGATIVE_INFINITY) {
            return Integer.MIN_VALUE;
        }
        return Math.min((int) Math.ceil(top) + 1, column.maxY);
    }

    public static double evaluateColumnDensity(ColumnDensity column, int x, int y, int z) {
        if (!column.active || y < column.minY || y > column.maxY) {
            return -1.0;
        }
        double bestDensity = -1.0;
        for (int i = 0; i < column.contribCount; i++) {
            ColumnContrib c = column.contribs[i];
            if (y < c.minY || y > c.maxY) {
                continue;
            }
            double dy = y - c.altitude;
            for (int s = 0; s < c.satCount; s++) {
                ColumnSat sat = c.sats[s];
                double sdy = dy - sat.yOffset;
                if (sdy < -sat.bot - FADE_BLOCKS || sdy > sat.top + FADE_BLOCKS) {
                    continue;
                }
                double satNoise = FastNoise.noise3D(x * 0.05, y * 0.05, z * 0.05, 521) * 0.10;
                double satDensity;
                if (sdy > sat.top) {
                    satDensity = satNoise - (sdy - sat.top) * (1.0 / FADE_BLOCKS);
                } else if (sdy < -sat.bot) {
                    satDensity = satNoise - (-sdy - sat.bot) * (1.0 / FADE_BLOCKS);
                } else {
                    double vert = sdy > 0.0 ? 1.0 - sdy / Math.max(1.0, sat.top) : 1.0 - (-sdy) / Math.max(1.0, sat.bot);
                    satDensity = edgeRamp(sat.smooth * vert + satNoise, satNoise, sat.top - sdy, sdy + sat.bot);
                }
                // A geode's crack, a shattered island's crack, a honeycomb island's tunnel or a fossil island's eye
                // socket cuts through a satellite or islet over the body too.
                GeodeIsland.Chamber room = c.chamber;
                if (room != null && dy <= room.reachTopDy && dy >= room.reachBottomDy) {
                    satDensity = Math.min(satDensity, room.carveAt(dy));
                }
                bestDensity = Math.max(bestDensity, satDensity);
            }
            if (c.shelfHoriz) {
                double shelfDy = y - c.shelfAlt;
                if (shelfDy >= -14.0 - FADE_BLOCKS && shelfDy <= 6.0 + FADE_BLOCKS) {
                    double shelfNoise = FastNoise.noise3D(x * 0.04, y * 0.04, z * 0.04, 511) * 0.10;
                    if (shelfDy > 6.0) {
                        bestDensity = Math.max(bestDensity, shelfNoise - (shelfDy - 6.0) * (1.0 / FADE_BLOCKS));
                    } else if (shelfDy < -14.0) {
                        bestDensity = Math.max(bestDensity, shelfNoise - (-shelfDy - 14.0) * (1.0 / FADE_BLOCKS));
                    } else {
                        double vert = shelfDy > 0.0 ? 1.0 - shelfDy / 6.0 : 1.0 - (-shelfDy) / 14.0;
                        bestDensity = Math.max(bestDensity, edgeRamp(c.shelfSmooth * vert + shelfNoise, shelfNoise, 6.0 - shelfDy, shelfDy + 14.0));
                    }
                }
            }
            if (c.onBody) {
                boolean skipBody = (c.archColumn && Math.abs(dy) <= 8.0)
                        || (c.shelfGap && dy <= -18.0 && dy >= -36.0);
                if (!skipBody && dy <= c.topThickness + FADE_BLOCKS && dy >= -c.maxBottom - FADE_BLOCKS) {
                    double bodyNoise = FastNoise.noise3D(x * 0.04, y * 0.04, z * 0.04, 501) * c.bodyNoiseAmp;
                    double body;
                    double detailNoise = 0.0;
                    if (dy > c.topThickness) {
                        body = bodyNoise - (dy - c.topThickness) * (1.0 / FADE_BLOCKS);
                    } else {
                        detailNoise = FastNoise.noise3D(x * 0.06, y * 0.06, z * 0.06, 301) * c.detailNoiseAmp;
                        double bottomThickness = c.bottomBase + detailNoise * c.smoothHoriz;
                        if (dy >= -bottomThickness) {
                            double vertFactor = dy > 0.0
                                    ? 1.0 - (dy / Math.max(1.0, c.topThickness))
                                    : 1.0 - (-dy / Math.max(1.0, bottomThickness));
                            body = bodyRamp(c.smoothHoriz * vertFactor + bodyNoise, bodyNoise,
                                    c.topThickness - dy, dy + bottomThickness, c.deepRamp);
                        } else {
                            body = bodyNoise - (-dy - bottomThickness) * (1.0 / FADE_BLOCKS);
                        }
                    }
                    // A sinkhole shaft: one compare for every other column (carveTopDy is -infinity there).
                    if (dy <= c.carveTopDy && dy >= c.carveBottomDy - CARVE_FLOOR_REACH) {
                        double wall = c.carveHoriz;
                        double rise = dy - c.carveBottomDy - CARVE_JAG_FROM;
                        if (rise > 0.0) {
                            // The 3D noises this sample already has push the wall in and out: ledges and bulges that
                            // change with depth, faded out just over the water so no bulge hangs over the pond.
                            // Ridged (|noise|): the wall stands SINKHOLE_JAG_IN in where the noise crosses zero, a crease
                            // that reads as a ledge, and recesses on both sides of it.
                            double jag = IslandFeatures.SINKHOLE_JAG_IN_REACH
                                    - Math.abs(bodyNoise * CARVE_JAG_BODY + detailNoise * CARVE_JAG_DETAIL);
                            jag = Math.max(-IslandFeatures.SINKHOLE_JAG_REACH, jag);
                            wall += jag * Math.min(1.0, rise * (1.0 / CARVE_JAG_RAMP));
                        }
                        body = Math.min(body, Math.max(wall, (c.carveBottomDy - dy) * (1.0 / IslandFeatures.SINKHOLE_FLOOR_SOFT)));
                    }
                    // A geode's chamber and cracks, a shattered island's crack, a capsized island's face, a honeycomb
                    // island's tunnels or a fossil island's skull: one compare for every other column (chamber is null
                    // there).
                    GeodeIsland.Chamber room = c.chamber;
                    if (room != null && dy <= room.reachTopDy && dy >= room.reachBottomDy) {
                        body = room.cut(body, dy);
                    }
                    bestDensity = Math.max(bestDensity, body);
                }
                if (c.bowlRim4 && dy >= -32 && dy <= 4) {
                    bestDensity = Math.max(bestDensity, 0.28);
                }
                if (c.bowlDeep4 && dy >= -32 && dy <= -22) {
                    bestDensity = Math.max(bestDensity, 0.28);
                }
                if (c.bowlRim1 && dy >= -24 && dy <= 4) {
                    bestDensity = Math.max(bestDensity, 0.28);
                }
            }
        }
        for (int i = 0; i < column.bridgeCount; i++) {
            ColumnBridge bridge = column.bridges[i];
            if (y < bridge.botY || y > bridge.topY + 4) {
                continue;
            }
            double vert = y > bridge.topY ? 1.0 - (y - bridge.topY) / 4.0 : 1.0 - (bridge.topY - y) / 28.0;
            bestDensity = Math.max(bestDensity, bridge.horiz * Math.max(0.0, vert) * 0.55);
        }
        return bestDensity;
    }

    public static double getShapeMod(int archetype, double angle, double phase1, double phase2) {
        switch (archetype) {
            case 0:
                return 1.0 + 0.30 * Math.sin(3.0 * angle + phase1) + 0.18 * Math.cos(5.0 * angle + phase2) + 0.10 * Math.sin(2.0 * angle + phase1);
            case 1:
                return 1.0 + 0.18 * Math.sin(4.0 * angle + phase1) + 0.12 * Math.cos(2.0 * angle + phase2);
            case 2:
                return 0.92 + 0.35 * Math.abs(Math.sin(angle + phase1)) + 0.20 * Math.cos(3.0 * angle + phase2);
            case 3:
                return 1.0 + 0.22 * Math.sin(2.0 * angle + phase1) + 0.15 * Math.cos(4.0 * angle + phase2);
            case 5:
                return 1.0 + 0.25 * Math.sin(3.0 * angle + phase1) + 0.20 * Math.cos(2.0 * angle + phase2);
            default:
                return 1.02 + 0.12 * Math.sin(3.0 * angle + phase1) + 0.08 * Math.cos(4.0 * angle + phase2);
        }
    }

    public static boolean isInsideIslandStone(int x, int y, int z) {
        return calculateIslandDensity(
                x, y, z,
                SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(),
                SkyloreConfig.maxIslandRadius()) > 0.12;
    }

    public static boolean allowsStructureBlock(int x, int y, int z) {
        return IslandLayout.hasIslandColumn(x, z) || isInsideIslandStone(x, y, z);
    }

    public static boolean hasRidge(CellularIslandDensityFunction.IslandLayout layout) {
        return layout.archetype == 2 && !layout.mega && ((layout.cellHash >> 11) & 3) == 0;
    }

    public static boolean hasThroughArch(CellularIslandDensityFunction.IslandLayout layout) {
        if (!IslandLayout.isLargeLand(layout)) {
            return false;
        }
        // A geode's dome or a spire's column takes the middle of the island, where the arch would cut through it, and a
        // shattered island's pieces would leave it in bits.
        return (Math.floorMod(layout.cellHash >> 13, 7) == 0
                || Math.floorMod(layout.cellHash >> 28, 15) == 0) && !IslandType.keepsArchAndShelfOff(layout);
    }

    public static boolean hasHangingShelf(CellularIslandDensityFunction.IslandLayout layout) {
        if (!IslandLayout.isLargeLand(layout)) {
            return false;
        }
        // The shelf's gap would hollow the floor under a geode's chamber or the foot of a spire's column, and hang
        // under a shattered island's pieces as one slab.
        return (Math.floorMod(layout.cellHash >> 15, 8) == 0
                || Math.floorMod(layout.cellHash >> 27, 15) == 0) && !IslandType.keepsArchAndShelfOff(layout);
    }

    public static boolean hasTwinPeak(CellularIslandDensityFunction.IslandLayout layout) {
        return layout.archetype == 0 && IslandLayout.isLargeLand(layout)
                && ((layout.cellHash >> 25) & 7) == 0;
    }

    public static boolean hasStrongTerrace(CellularIslandDensityFunction.IslandLayout layout) {
        return layout.archetype == 3 && !layout.mega && ((layout.cellHash >> 26) & 3) == 0;
    }

    public static boolean hasNetherSpine(CellularIslandDensityFunction.IslandLayout layout) {
        return CellularIslandDensityFunction.usingNetherLayout()
                && layout.archetype == 2
                && ((layout.cellHash >> 25) & 3) == 0;
    }

    public static boolean hasAshPlateau(CellularIslandDensityFunction.IslandLayout layout) {
        return CellularIslandDensityFunction.usingNetherLayout()
                && layout.archetype == 3
                && ((layout.cellHash >> 26) & 1) == 0;
    }

    /**
     * True when the layout has a RIVER feature site. Rivers never go on islands with a through-arch, so on those
     * (and on any layout that cannot carry one) this answers without building the sites.
     */
    public static boolean islandHasRiver(CellularIslandDensityFunction.IslandLayout layout) {
        return IslandFeatures.eligible(IslandFeatures.Type.RIVER, layout) && IslandFeatures.hasSite(layout, IslandFeatures.Type.RIVER);
    }

    public static double surfaceNoise2D(int x, int z) {
        return FastNoise.noise2D(x * 0.015, z * 0.015, 201) * 20.0;
    }

    static final class ColumnDensityCache {
        final LongKeyedCache<ColumnDensity> cache = new LongKeyedCache<>(4096);
        /** This thread's salt cell, read per sample instead of a second thread-local lookup. */
        final long[] salt = CellularIslandDensityFunction.layoutSaltCell();
        /**
         * The inputs of the last validated stamp: while they hold, the stamp is the same and validate is a no-op, so
         * the per-sample path skips the stamp hash. Density is sampled a whole column at a time, so the last column is
         * kept too.
         */
        private boolean seen;
        private int lastCellSize;
        private int lastMinAlt;
        private int lastMaxAlt;
        private int lastMinRad;
        private int lastMaxRad;
        private int lastDensity;
        private long lastSeed;
        private long lastSalt;
        private int lastGeneration;
        private int lastX;
        private int lastZ;
        private ColumnDensity lastColumn;

        ColumnDensity get(int x, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad,
                int density, long worldSeed, long layoutSalt) {
            int generation = com.skylore.islands.config.SkyloreConfig.generation();
            if (!seen || worldSeed != lastSeed || layoutSalt != lastSalt || density != lastDensity || cellSize != lastCellSize
                    || minAlt != lastMinAlt || maxAlt != lastMaxAlt || minRad != lastMinRad || maxRad != lastMaxRad
                    || generation != lastGeneration) {
                cache.validate(LongKeyedCache.stamp(worldSeed, layoutSalt, cellSize, minAlt, maxAlt, minRad, maxRad, density));
                seen = true;
                lastGeneration = generation;
                lastSeed = worldSeed;
                lastSalt = layoutSalt;
                lastDensity = density;
                lastCellSize = cellSize;
                lastMinAlt = minAlt;
                lastMaxAlt = maxAlt;
                lastMinRad = minRad;
                lastMaxRad = maxRad;
                lastColumn = null;
            } else if (lastColumn != null && x == lastX && z == lastZ) {
                return lastColumn;
            }
            long key = IslandLayout.packedXZ(x, z);
            ColumnDensity column = cache.get(key);
            if (column == null) {
                column = buildColumnDensity(x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
                cache.put(key, column);
            }
            lastX = x;
            lastZ = z;
            lastColumn = column;
            return column;
        }
    }

    static final class ColumnDensity {
        boolean active;
        boolean onFootprint;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        int contribCount;
        final ColumnContrib[] contribs = new ColumnContrib[9];
        int bridgeCount;
        final ColumnBridge[] bridges = new ColumnBridge[8];
    }

    /**
     * Under a sinkhole's floor the carve rises 1/{@link IslandFeatures#SINKHOLE_FLOOR_SOFT} per block; past this
     * many blocks it stands over any body density (at most about 1.14), so the min is skipped there.
     */
    private static final double CARVE_FLOOR_REACH = 5.0;

    /** Amplitudes of the body's surface noise and its underside detail noise, before pond damping. */
    static final double BODY_NOISE = 0.14;
    static final double DETAIL_NOISE = 5.5;

    /**
     * Wall jag: {@link IslandFeatures#SINKHOLE_WALL_JAG_BODY} and {@link IslandFeatures#SINKHOLE_WALL_JAG_DETAIL} blocks per unit of each normalised noise (body noise over
     * {@link #BODY_NOISE}, detail noise over {@link #DETAIL_NOISE}), in carve units (blocks / wall softness).
     */
    private static final double CARVE_JAG_BODY = IslandFeatures.SINKHOLE_WALL_JAG_BODY / (IslandFeatures.SINKHOLE_WALL_SOFT * BODY_NOISE);
    private static final double CARVE_JAG_DETAIL = IslandFeatures.SINKHOLE_WALL_JAG_DETAIL / (IslandFeatures.SINKHOLE_WALL_SOFT * DETAIL_NOISE);
    /** No jag up to this far over the carve floor (the water's surface plus a block), full jag CARVE_JAG_RAMP higher. */
    private static final double CARVE_JAG_FROM = IslandFeatures.SINKHOLE_FLOOR_SINK + IslandFeatures.SINKHOLE_WATER_DEPTH + 1.0;
    private static final double CARVE_JAG_RAMP = 6.0;

    /** Carries the sinkhole carve range ({@link IslandFeatures.CarveOut}) on top of the body's profile. */
    static final class ColumnContrib extends IslandFeatures.CarveOut {
        int altitude;
        int archetype;
        int minY;
        int maxY;
        boolean onBody;
        boolean archColumn;
        boolean shelfHoriz;
        boolean shelfGap;
        boolean bowlRim4;
        boolean bowlDeep4;
        boolean bowlRim1;
        double normDist;
        double smoothHoriz;
        double topThickness;
        double bottomBase;
        double maxBottom;
        double shelfAlt;
        double shelfSmooth;
        /**
         * The geode chamber, crack, capsized face, honeycomb tunnels, fossil skull, cascade cliff and cave, mesa cap,
         * wall, canyon or rim shell, toadstool cap, archway gap or mouth, cenote pit, atoll ledge or hole cut, or
         * chained slot reaching this column, null on every other column.
         */
        GeodeIsland.Chamber chamber;
        /** Scale on the body's 3D noise, 1 for full noise; damped near ponds. Set through {@link #setNoiseScale}. */
        double noiseScale = 1.0;
        /** 0.14 and 5.5 times noiseScale, kept ready so a sample pays no extra multiply. */
        double bodyNoiseAmp = BODY_NOISE;
        double detailNoiseAmp = DETAIL_NOISE;
        /** Density floor over noise in the middle of the column, past the edge ramp: 0 inland, 1 at the rim. */
        double deepRamp;
        int satCount;
        /** Up to 3 satellites first, then waterfall ledges, then islets fill the remaining slots. */
        final ColumnSat[] sats = new ColumnSat[7];

        void setNoiseScale(double scale) {
            noiseScale = scale;
            bodyNoiseAmp = BODY_NOISE * scale;
            detailNoiseAmp = DETAIL_NOISE * scale;
        }
    }

    static final class ColumnSat {
        double smooth;
        double top;
        double bot;
        /** Vertical offset from the island altitude; 0 for satellites, varied for islets. */
        double yOffset;
    }

    static final class ColumnBridge {
        double horiz;
        int topY;
        int botY;
    }
}
