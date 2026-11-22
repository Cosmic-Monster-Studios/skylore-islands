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
 * Structures keep off island features (Task 11b): a structure start whose pieces stand in the island's surface layer
 * over a feature footprint (the footprint index behind {@link IslandFeatures#featureNear}) is rejected, in the
 * Overworld and the Nether, while pieces wholly above or below the surface layer (a fortress bridge, a mineshaft)
 * and pieces on clear ground pass.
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
                        // The same piece far above the surface layer (a bridge) or deep under it passes the band test.
                        List<StructurePiece> high = List.of(piece(at[0] - 2, ground + 20, at[1] - 2, at[0] + 2, ground + 30, at[1] + 2));
                        List<StructurePiece> deep = List.of(piece(at[0] - 2, ground - 40, at[1] - 2, at[0] + 2, ground - 20, at[1] + 2));
                        assertFalse(StructureIslandPolicy.piecesMeetFeature(high, (x, z) -> ground, -64), "a bridge over " + t);
                        assertFalse(StructureIslandPolicy.piecesMeetFeature(deep, (x, z) -> ground, -64), "a buried piece under " + t);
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
                    if (com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) == l
                            && !IslandFeatures.featureNear(x, z, 12.0) && !IslandFeatures.torNear(x, z, 12.0)) {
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
        assertTrue(clear >= 20, "clear islands checked: " + clear);
        // Open void (ground at the floor) never counts.
        assertFalse(StructureIslandPolicy.piecesMeetFeature(List.of(piece(0, 90, 0, 4, 99, 4)), (x, z) -> -64, -64));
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
