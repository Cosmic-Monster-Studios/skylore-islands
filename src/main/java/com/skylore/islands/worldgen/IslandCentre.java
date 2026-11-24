package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;

/**
 * The covered-centre check shared by every island type that builds something at its centre: volcanoes and the island
 * types that reshape the body.
 */
public final class IslandCentre {
    private IslandCentre() {
    }

    /**
     * True unless another island's main body covers the block column at this island's centre: then that body buries the
     * crater (or whatever else the island builds at its centre), so the island keeps no reshaped body. Another island's
     * islets and satellites don't count; they are small, and the crater's water columns carry their own lava flag
     * wherever another island reaches in.
     *
     * <p>Only the bodies' outlines are read (the 3x3 layouts around the column, then the far ones that reach it), never
     * the full column lookup: its waterfall ledges read feature sites, whose build asks whether the island is a volcano,
     * so it would come back here before an answer exists, and its shared per-thread arrays may be mid-use further up.
     */
    public static boolean ownsItsCentre(CellularIslandDensityFunction.IslandLayout l) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        long[] col = IslandLayout.unwarp(l.centerX, l.centerZ);
        int x = (int) col[0];
        int z = (int) col[1];
        double wx = x + IslandLayout.warpOffsetX(x, z);
        double wz = z + IslandLayout.warpOffsetZ(x, z);
        int cellX = Math.floorDiv((int) wx, cellSize);
        int cellZ = Math.floorDiv((int) wz, cellSize);
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                CellularIslandDensityFunction.IslandLayout other = IslandLayout.layoutForCell(cellX + ox, cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (other != null && bodyCovers(other, l, wx, wz)) {
                    return false;
                }
            }
        }
        for (CellularIslandDensityFunction.IslandLayout other : IslandLayout.farLayoutsForCell(cellX, cellZ,
                cellSize, minAlt, maxAlt, minRad, maxRad)) {
            if (bodyCovers(other, l, wx, wz)) {
                return false;
            }
        }
        return true;
    }

    /**
     * {@link #ownsItsCentre} worked out from the neighbours' outlines alone, never their layouts: the same answer, for
     * use while {@code l}'s own altitude is being decided, when asking for a neighbour's layout could come back round to
     * this one. The same cells are read, the far ones kept only where their reach meets the centre's cell.
     */
    static boolean ownsItsCentreByOutline(CellularIslandDensityFunction.IslandLayout l) {
        int cellSize = SkyloreConfig.cellSize();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        long[] col = IslandLayout.unwarp(l.centerX, l.centerZ);
        int x = (int) col[0];
        int z = (int) col[1];
        double wx = x + IslandLayout.warpOffsetX(x, z);
        double wz = z + IslandLayout.warpOffsetZ(x, z);
        int cellX = Math.floorDiv((int) wx, cellSize);
        int cellZ = Math.floorDiv((int) wz, cellSize);
        int ring = Math.max(1, IslandLayout.farCellRing(cellSize, minRad, maxRad));
        for (int ox = -ring; ox <= ring; ox++) {
            for (int oz = -ring; oz <= ring; oz++) {
                if (cellX + ox == l.cellX && cellZ + oz == l.cellZ) {
                    continue;
                }
                CellularIslandDensityFunction.IslandLayout other = IslandLayout.outlineForCell(cellX + ox, cellZ + oz,
                        cellSize, minRad, maxRad);
                if (other == null) {
                    continue;
                }
                boolean inner = Math.abs(ox) <= 1 && Math.abs(oz) <= 1;
                if ((inner || IslandLayout.reachesCell(other, cellX, cellZ, cellSize)) && bodyCovers(other, l, wx, wz)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** True when {@code other}, a different island from {@code l}, has warped point (wx, wz) on its main body. */
    private static boolean bodyCovers(CellularIslandDensityFunction.IslandLayout other,
            CellularIslandDensityFunction.IslandLayout l, double wx, double wz) {
        if (other.cellX == l.cellX && other.cellZ == l.cellZ) {
            return false;
        }
        double dx = wx - other.centerX;
        double dz = wz - other.centerZ;
        return Volcano.bodyNorm(other, dx, dz, Math.atan2(dz, dx)) >= 0.0;
    }
}
