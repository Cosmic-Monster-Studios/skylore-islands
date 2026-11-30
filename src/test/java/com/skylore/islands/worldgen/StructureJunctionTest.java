package com.skylore.islands.worldgen;

import com.mojang.datafixers.util.Either;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.pools.EmptyPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The beardifier adds terrain density around every jigsaw junction of a structure with terrain adaptation, at the
 * junction's own coordinates. Moving a structure (sinking trial chambers into an island) must move its junctions
 * with its pieces, or the beard is built where the structure was first generated: in game that left a dirt lid at
 * y 189-193 over a pond above trial chambers that had been sunk 71 blocks.
 */
class StructureJunctionTest {

    private static PoolElementStructurePiece piece() {
        BoundingBox box = new BoundingBox(100, 190, 200, 110, 200, 210);
        PoolElementStructurePiece p = new PoolElementStructurePiece(null, EmptyPoolElement.INSTANCE,
                new BlockPos(100, 190, 200), 1, Rotation.NONE, box, LiquidSettings.IGNORE_WATERLOGGING);
        p.addJunction(new JigsawJunction(105, 191, 204, -3, StructureTemplatePool.Projection.RIGID));
        p.addJunction(new JigsawJunction(110, 194, 207, 2, StructureTemplatePool.Projection.TERRAIN_MATCHING));
        return p;
    }

    private static void assertJunction(JigsawJunction j, int x, int y, int z, int deltaY, StructureTemplatePool.Projection proj) {
        assertEquals(x, j.getSourceX(), "source x");
        assertEquals(y, j.getSourceGroundY(), "source ground y");
        assertEquals(z, j.getSourceZ(), "source z");
        assertEquals(deltaY, j.getDeltaY(), "delta y is relative and must not change");
        assertEquals(proj, j.getDestProjection());
    }

    @Test
    void junctionsMoveWithPieces() {
        PoolElementStructurePiece p = piece();
        StructurePiecesBuilder builder = new StructurePiecesBuilder();
        builder.addPiece(p);
        StructureStubMover.offsetPieces(builder, 3, -71, -5);
        assertEquals(119, p.getBoundingBox().minY());
        assertJunction(p.getJunctions().get(0), 108, 120, 199, -3, StructureTemplatePool.Projection.RIGID);
        assertJunction(p.getJunctions().get(1), 113, 123, 202, 2, StructureTemplatePool.Projection.TERRAIN_MATCHING);
    }

    /** The trial-chamber path: JigsawStructureMixin sinks the stub with topAtY, which moves pieces vertically. */
    @Test
    void junctionsFollowTopAtY() {
        PoolElementStructurePiece p = piece();
        StructurePiecesBuilder builder = new StructurePiecesBuilder();
        builder.addPiece(p);
        Structure.GenerationStub stub = new Structure.GenerationStub(new BlockPos(100, 190, 200), Either.right(builder));
        StructureStubMover.topAtY(stub, 129);
        assertEquals(129, p.getBoundingBox().maxY());
        assertJunction(p.getJunctions().get(0), 105, 120, 204, -3, StructureTemplatePool.Projection.RIGID);
        assertJunction(p.getJunctions().get(1), 110, 123, 207, 2, StructureTemplatePool.Projection.TERRAIN_MATCHING);
    }
}
