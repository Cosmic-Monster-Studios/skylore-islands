package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

import java.util.function.Predicate;

/**
 * Test-only sampler that reads island terrain the way chunk generation does: the game's final_density is
 * minecraft:interpolated with size_horizontal 1 and size_vertical 2, so density is sampled at corners every
 * 4 blocks in X/Z and 8 in Y, and everything between is trilinear.
 */
public final class TerrainProbe {
    public static final long SEED = 20261121L;
    public static final int MIN_Y = -64;
    public static final int HEIGHT = 384;
    /** Exclusive top of the world: MIN_Y + HEIGHT. */
    public static final int MAX_Y = MIN_Y + HEIGHT;
    public static final int CELL_H = 4;
    public static final int CELL_V = 8;

    private TerrainProbe() {
    }

    public static void useSeed(long seed) {
        CellularIslandDensityFunction.setWorldSeed(seed);
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
    }

    public static double corner(int x, int y, int z) {
        return IslandVolume.compute(x, y, z, SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(), SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
    }

    public static double density(int x, int y, int z) {
        int x0 = Math.floorDiv(x, CELL_H) * CELL_H;
        int z0 = Math.floorDiv(z, CELL_H) * CELL_H;
        int y0 = MIN_Y + Math.floorDiv(y - MIN_Y, CELL_V) * CELL_V;
        double tx = (x - x0) / (double) CELL_H;
        double ty = (y - y0) / (double) CELL_V;
        double tz = (z - z0) / (double) CELL_H;
        double c000 = corner(x0, y0, z0);
        double c100 = corner(x0 + CELL_H, y0, z0);
        double c001 = corner(x0, y0, z0 + CELL_H);
        double c101 = corner(x0 + CELL_H, y0, z0 + CELL_H);
        double c010 = corner(x0, y0 + CELL_V, z0);
        double c110 = corner(x0 + CELL_H, y0 + CELL_V, z0);
        double c011 = corner(x0, y0 + CELL_V, z0 + CELL_H);
        double c111 = corner(x0 + CELL_H, y0 + CELL_V, z0 + CELL_H);
        double bottom = lerp(tz, lerp(tx, c000, c100), lerp(tx, c001, c101));
        double top = lerp(tz, lerp(tx, c010, c110), lerp(tx, c011, c111));
        return lerp(ty, bottom, top);
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    public static boolean solid(int x, int y, int z) {
        return density(x, y, z) > 0;
    }

    /** Highest solid y in [MIN_Y, MAX_Y) = [-64, 320), or Integer.MIN_VALUE. */
    public static int surfaceY(int x, int z) {
        for (int y = MAX_Y - 1; y >= MIN_Y; y--) {
            if (solid(x, y, z)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    public static IslandLayout layoutOfCell(int cx, int cz) {
        return com.skylore.islands.worldgen.IslandLayout.layoutForCell(cx, cz, SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
    }

    /** Scans cells in growing square rings from 0,0 and returns the first layout matching p, or null. */
    public static IslandLayout findLayout(Predicate<IslandLayout> p, int searchCells) {
        for (int r = 0; r <= searchCells; r++) {
            for (int cx = -r; cx <= r; cx++) {
                for (int cz = -r; cz <= r; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = layoutOfCell(cx, cz);
                    if (l != null && l.archetype >= 0 && p.test(l)) {
                        return l;
                    }
                }
            }
        }
        return null;
    }

    /** The plain archetype-0 island the surface tests walk across (a transect from the centre outward along +X). */
    public static IslandLayout findTransectIsland() {
        return findLayout(i -> i.archetype == 0 && !i.mega && i.baseRadius >= 90 && !IslandVolume.islandHasRiver(i)
                && !IslandType.reshapesBody(i), 40);
    }
}
