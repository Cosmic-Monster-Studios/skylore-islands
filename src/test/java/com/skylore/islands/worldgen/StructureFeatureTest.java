package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Structures keep off island features: a structure start whose pieces stand in the island's surface layer over a
 * feature footprint (the footprint index behind {@link IslandFeatures#featureNear}) is rejected, in the Overworld and
 * the Nether, and so is a buried piece that reaches into a sinkhole, gorge, river bed or waterfall ledge. Pieces wholly
 * above the surface layer (a fortress bridge), buried pieces under a pond, spring or tor or below a deep feature's
 * floor, and pieces on clear ground pass.
 */
class StructureFeatureTest {

    @AfterEach
    void restoreSalt() {
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
    }

    @Test
    void piecesOnEveryFeatureTypeAreRejected() {
        checkFeatures(EnumSet.of(Type.POND, Type.RIVER, Type.WATERFALL, Type.SPRING, Type.SINKHOLE, Type.GORGE));
    }

    /** A piece over a volcano's crater is rejected; the same piece out on the flank passes, as nothing else stands there. */
    @Test
    void structuresAvoidCrater() {
        int checked = 0;
        for (int cx = -60; cx < 60 && checked < 5; cx++) {
            for (int cz = -60; cz < 60 && checked < 5; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !Volcano.isVolcano(l)) {
                    continue;
                }
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                long[] f = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + 0.7 * l.baseRadius, l.centerZ);
                if (com.skylore.islands.worldgen.IslandLayout.layoutContaining((int) c[0], (int) c[1]) != l
                        || com.skylore.islands.worldgen.IslandLayout.layoutContaining((int) f[0], (int) f[1]) != l) {
                    continue;
                }
                int ground = 100;
                int x = (int) c[0];
                int z = (int) c[1];
                assertTrue(StructureIslandPolicy.piecesMeetFeature(List.of(piece(x - 2, ground - 3, z - 2, x + 2, ground + 4, z + 2)),
                        (px, pz) -> ground, -64), "crater of cell " + cx + "," + cz);
                assertTrue(StructureIslandPolicy.boxMeetsFeature(x - 2, z - 2, x + 2, z + 2), "box over crater");
                int fx = (int) f[0];
                int fz = (int) f[1];
                assertFalse(StructureIslandPolicy.piecesMeetFeature(List.of(piece(fx - 2, ground - 3, fz - 2, fx + 2, ground + 4, fz + 2)),
                        (px, pz) -> ground, -64), "flank of cell " + cx + "," + cz);
                checked++;
            }
        }
        assertEquals(5, checked);
    }

    @Test
    void piecesOverTorsAreRejected() {
        // Tors stay out of the footprint index; the structure check asks for them separately.
        checkFeatures(EnumSet.of(Type.TOR));
    }

    @Test
    void netherPiecesOnFeaturesAreRejected() {
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.NETHER_SALT);
        checkFeatures(EnumSet.of(Type.POND, Type.RIVER, Type.SPRING));
        assertTrue(CellularIslandDensityFunction.usingNetherLayout(), "the search must keep the Nether layout");
    }

    /** For each wanted type, a small piece on one of its sites is rejected; a piece on clear island ground passes. */
    private static void checkFeatures(Set<Type> wanted) {
        long salt = CellularIslandDensityFunction.layoutSalt();
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        CellularIslandDensityFunction.setLayoutSalt(salt);
        Set<Type> seen = EnumSet.noneOf(Type.class);
        int clear = 0;
        for (int r = 0; r <= 60 && (!seen.containsAll(wanted) || clear < 20); r++) {
            for (int cx = -r; cx <= r; cx++) {
                for (int cz = -r; cz <= r; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null) {
                        continue;
                    }
                    double[] s = IslandFeatures.sites(l);
                    double[][] paths = IslandFeatures.paths(l);
                    for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                        Type t = Type.of(s[o + IslandFeatures.TYPE]);
                        int[] at = featureColumn(t, s, o, paths);
                        if (at == null || !wanted.contains(t)) {
                            continue;
                        }
                        seen.add(t);
                        // A 5 by 5 piece on the feature, at the ground: rejected.
                        int ground = 100;
                        List<StructurePiece> on = List.of(piece(at[0] - 2, ground - 3, at[1] - 2, at[0] + 2, ground + 4, at[1] + 2));
                        assertTrue(StructureIslandPolicy.piecesMeetFeature(on, (x, z) -> ground, -64),
                                t + " at " + at[0] + "," + at[1] + " not rejected");
                        // The same piece far above the surface layer (a bridge) passes.
                        List<StructurePiece> high = List.of(piece(at[0] - 2, ground + 20, at[1] - 2, at[0] + 2, ground + 30, at[1] + 2));
                        assertFalse(StructureIslandPolicy.piecesMeetFeature(high, (x, z) -> ground, -64), "a bridge over " + t);
                        checkBuried(l, t, s, o, paths, at);
                        // Uneven ground: the box's centre over the feature's hole (25 down, or void), its corners on the
                        // rim. The piece stands on the rim, so it still counts.
                        int cx0 = at[0];
                        int cz0 = at[1];
                        StructureIslandPolicy.SurfaceSampler hole = (x, z) -> x == cx0 && z == cz0 ? ground - 25 : ground;
                        StructureIslandPolicy.SurfaceSampler voidHole = (x, z) -> x == cx0 && z == cz0 ? -64 : ground;
                        List<StructurePiece> rim = List.of(piece(at[0] - 2, ground, at[1] - 2, at[0] + 2, ground + 6, at[1] + 2));
                        assertTrue(StructureIslandPolicy.piecesMeetFeature(rim, hole, -64), "a piece on the rim over " + t + "'s hole");
                        assertTrue(StructureIslandPolicy.piecesMeetFeature(rim, voidHole, -64), "a piece over void at its centre on " + t);
                    }
                    // Clear ground: the island's centre column when no footprint comes near it.
                    long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                    int x = (int) c[0];
                    int z = (int) c[1];
                    if (com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) == l && !IslandType.keepsStructuresOff(l)
                            && !IslandFeatures.featureNear(x, z, 12.0) && !IslandFeatures.torNear(x, z, 12.0)
                            && !Volcano.craterNear(x, z, 12.0)) {
                        List<StructurePiece> ok = List.of(piece(x - 3, 97, z - 3, x + 3, 104, z + 3));
                        // No feature near the piece, so the ground (a full noise column each in game) is never sampled.
                        int[] samples = {0};
                        assertFalse(StructureIslandPolicy.piecesMeetFeature(ok, (px, pz) -> {
                            samples[0]++;
                            return 100;
                        }, -64), "clear ground at " + x + "," + z);
                        assertEquals(0, samples[0], "ground sampled for a piece no feature comes near");
                        clear++;
                    }
                }
            }
        }
        assertTrue(seen.containsAll(wanted), "feature types found: " + seen);
        if (wanted.contains(Type.RIVER) && CellularIslandDensityFunction.layoutSalt() == CellularIslandDensityFunction.OVERWORLD_SALT) {
            assertTrue(riverSourcesChecked > 0, "no river source stood clear of its lowest bed");
        }
        assertTrue(clear >= 20, "clear islands checked: " + clear);
        // Open void (ground at the floor) never counts.
        assertFalse(StructureIslandPolicy.piecesMeetFeature(List.of(piece(0, 90, 0, 4, 99, 4)), (x, z) -> -64, -64));
    }

    /** Types whose carve or ledge reaches below the surface layer, which buried pieces must keep clear of. */
    private static final Set<Type> DEEP = EnumSet.of(Type.SINKHOLE, Type.GORGE, Type.RIVER, Type.WATERFALL);

    /**
     * Buried pieces under the feature's column, the ground 40 blocks over the feature's lowest point (so every piece
     * here is under the surface layer). A deep feature rejects a box that reaches its lowest point and passes one wholly
     * below it (past the margin); a pond, spring or tor never rejects a buried piece.
     */
    private static void checkBuried(IslandLayout l, Type t, double[] s, int o, double[][] paths, int[] at) {
        if (!DEEP.contains(t)) {
            List<StructurePiece> deep = List.of(piece(at[0] - 2, -64, at[1] - 2, at[0] + 2, -50, at[1] + 2));
            assertFalse(StructureIslandPolicy.piecesMeetFeature(deep, (x, z) -> 100, -64), "a buried piece under " + t);
            return;
        }
        double floor = IslandFeatures.deepFloorY(l, s, o, paths);
        assertFalse(Double.isNaN(floor), "no floor for " + t);
        // The floor is at least as deep as the feature's own numbers say.
        switch (t) {
            case SINKHOLE -> assertTrue(floor <= s[o + IslandFeatures.LEVEL] - IslandFeatures.SINKHOLE_WATER_DEPTH, "sinkhole floor " + floor);
            case GORGE -> assertTrue(floor <= l.altitude + IslandFeatures.gorgeData(s, o, paths)[IslandFeatures.GD_FLOOR] + 0.5,
                    "gorge floor " + floor);
            case RIVER -> assertTrue(floor < IslandFeatures.riverData(s, o, paths)[IslandFeatures.RD_POOL_LEVEL], "river floor " + floor);
            default -> assertTrue(floor < paths[(int) s[o + IslandFeatures.EXTRA_B]][
                    (int) paths[(int) s[o + IslandFeatures.EXTRA_B]][IslandFeatures.RD_FALL] + IslandFeatures.FD_LEDGE_BASE], "ledge floor " + floor);
        }
        if (t == Type.RIVER) {
            // A river is measured at the box's own stretch: its bed there, not its lowest bed downstream.
            double[] d = IslandFeatures.riverData(s, o, paths);
            double local = IslandFeatures.riverFloorNear(d, at[0], at[1], PIECE_REACH);
            assertTrue(local >= floor, "local river bed " + local + " under the lowest " + floor);
            checkRiverSource(d, floor);
            floor = local;
        }
        int f = (int) Math.floor(floor);
        int ground = f + 40;
        StructureIslandPolicy.SurfaceSampler g = (x, z) -> ground;
        List<StructurePiece> reaches = List.of(piece(at[0] - 2, f - 8, at[1] - 2, at[0] + 2, f + 4, at[1] + 2));
        assertTrue(StructureIslandPolicy.piecesMeetFeature(reaches, g, -64),
                "a buried piece reaching " + t + "'s floor " + f + " at " + at[0] + "," + at[1] + " not rejected");
        int under = (int) Math.floor(floor - IslandFeatures.DEEP_FEATURE_MARGIN) - 1;
        List<StructurePiece> below = List.of(piece(at[0] - 2, under - 12, at[1] - 2, at[0] + 2, under, at[1] + 2));
        assertFalse(StructureIslandPolicy.piecesMeetFeature(below, g, -64), "a buried piece wholly under " + t + "'s floor");
    }

    /** The reach piecesMeetFeature gives the 5 by 5 pieces here: half the diagonal plus the margin. */
    private static final double PIECE_REACH = Math.hypot(5, 5) * 0.5 + StructureIslandPolicy.FEATURE_MARGIN;
    private static int riverSourcesChecked;

    /**
     * A buried piece at a river's source, under the bed there but above the river's lowest bed downstream, passes:
     * only the bed along the piece's own stretch counts. Checked where the source stands at least 4 blocks over the
     * lowest bed and no other deep feature is near.
     */
    private static void checkRiverSource(double[] d, double lowest) {
        int sx = (int) Math.round(d[IslandFeatures.RD_HEADER]);
        int sz = (int) Math.round(d[IslandFeatures.RD_HEADER + 1]);
        double local = IslandFeatures.riverFloorNear(d, sx, sz, PIECE_REACH);
        int top = (int) Math.floor(local - IslandFeatures.DEEP_FEATURE_MARGIN) - 1;
        int bottom = (int) Math.ceil(lowest) + 1;
        if (top - bottom < 2 || IslandFeatures.deepFeatureNear(sx, sz, PIECE_REACH, -64, bottom - 1)) {
            return;
        }
        List<StructurePiece> under = List.of(piece(sx - 2, bottom, sz - 2, sx + 2, top, sz + 2));
        assertFalse(StructureIslandPolicy.piecesMeetFeature(under, (x, z) -> top + 40, -64),
                "a buried piece under the source's bed at " + sx + "," + sz + " (bed " + local + ", lowest " + lowest + ")");
        riverSourcesChecked++;
    }

    /** A column on the site's footprint (block space), or null for types without one. */
    private static int[] featureColumn(Type t, double[] s, int o, double[][] paths) {
        switch (t) {
            case POND, SINKHOLE, TOR:
                return new int[] {(int) s[o + IslandFeatures.HEADING], (int) s[o + IslandFeatures.EXTRA_B]};
            case RIVER: {
                double[] d = IslandFeatures.riverData(s, o, paths);
                int v = IslandFeatures.RD_HEADER + 3 * ((int) d[IslandFeatures.RD_VERTS] / 2);
                return new int[] {(int) d[v], (int) d[v + 1]};
            }
            case WATERFALL: {
                double[] d = paths[(int) s[o + IslandFeatures.EXTRA_B]];
                int fo = (int) d[IslandFeatures.RD_FALL];
                return new int[] {(int) Math.round(d[fo + IslandFeatures.FD_LEDGE_X]), (int) Math.round(d[fo + IslandFeatures.FD_LEDGE_Z])};
            }
            case SPRING: {
                double[] d = IslandFeatures.springData(s, o, paths);
                return new int[] {(int) d[IslandFeatures.SD_HEADER + IslandFeatures.SP_X], (int) d[IslandFeatures.SD_HEADER + IslandFeatures.SP_Z]};
            }
            case GORGE: {
                double[] a = IslandFeatures.gorgeActivePath(IslandFeatures.gorgeData(s, o, paths));
                int k = (a.length / 4) * 2;
                return new int[] {(int) Math.round(a[k]), (int) Math.round(a[k + 1])};
            }
            default:
                return null;
        }
    }

    private static StructurePiece piece(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        return new StructurePiece(StructurePieceType.MINE_SHAFT_ROOM, 0, new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ)) {
            @Override
            protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
            }

            @Override
            public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator, RandomSource random,
                    BoundingBox box, ChunkPos chunk, BlockPos pivot) {
            }
        };
    }
}
