package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Per-island feature sites (ponds, rivers, hot springs, waterfalls, sinkholes, tors, gorges), planned once per
 * layout from its cell hash and stored on {@link CellularIslandDensityFunction.IslandLayout#features}.
 *
 * <p>Sites live in warped layout space, like islets: x and z are compared against
 * {@link IslandLayout#warpedPoint}, never against block coordinates. Each site packs {@link #STRIDE} doubles:
 * type ordinal, x, z, radius, level, heading, extraA, extraB. RIVER and GORGE keep a polyline in
 * {@link #paths} (flat x0, z0, x1, z1, ...), indexed by extraA, and their radius is the channel half-width.
 *
 * <p>Every candidate goes through one {@link Placer}, which applies the shared rules: no sites on bowl
 * archetypes (1, 4, 5), none in the arch band or the hanging-shelf zone, the anchor circle inside normDist
 * {@link #FOOTPRINT_MAX_NORM} (waterfall ledges excepted), the anchor centre inside the caller's normDist range,
 * and at least {@link #SITE_GAP} blocks between any two sites.
 *
 * <p>Rules for generators added by later tasks:
 * <ul>
 * <li>Building must not look up columns ({@code layoutContaining}, {@code nearbyLayoutsForColumn}): it can
 *     run while a caller is walking the shared thread-local nearby-layouts array.</li>
 * <li>Sample {@link IslandSurface#baseTop} only, never {@link IslandSurface#top}: once features shape the
 *     surface, {@code top} reads these sites and would recurse into the build.</li>
 * <li>Draw only from the generator's own split of the layout random, so adding a type never reshuffles
 *     the others.</li>
 * </ul>
 */
public final class IslandFeatures {

    /** Stored by ordinal in the site array, so the order is fixed. */
    public enum Type {
        POND, RIVER, SPRING, WATERFALL, SINKHOLE, TOR, GORGE;

        private static final Type[] VALUES = values();

        public static Type of(double ordinal) {
            return VALUES[(int) ordinal];
        }

        public boolean hasPath() {
            return this == RIVER || this == GORGE;
        }
    }

    /** Why the placer turned a candidate down. */
    public enum Reject {
        BOWL_ARCHETYPE, ARCH_BAND, SHELF_ZONE, NORM_RANGE, OUTSIDE_FOOTPRINT, OVERLAP
    }

    public static final int STRIDE = 8;
    public static final int TYPE = 0;
    public static final int X = 1;
    public static final int Z = 2;
    public static final int RADIUS = 3;
    public static final int LEVEL = 4;
    public static final int HEADING = 5;
    public static final int EXTRA_A = 6;
    public static final int EXTRA_B = 7;

    /** Blocks kept clear between any two sites, on top of both radii. */
    public static final double SITE_GAP = 8.0;
    /** Every site's anchor circle stays inside this normDist, except waterfall ledges. */
    public static final double FOOTPRINT_MAX_NORM = 0.85;
    /** Normdist range for the centre of a water feature. */
    public static final double WATER_MIN_NORM = 0.15;
    public static final double WATER_MAX_NORM = 0.6;
    /** Half-width of the band kept clear around the arch heading (the arch itself is 9). */
    public static final double ARCH_BAND_HALF_WIDTH = 14.0;
    /** Along-heading span of the arch as a fraction of the effective radius, as in {@link IslandVolume#isArchColumn}. */
    public static final double ARCH_ALONG_MIN = 0.52;
    public static final double ARCH_ALONG_MAX = 0.82;
    /** The hanging shelf covers normDist below this. */
    public static final double SHELF_NORM = 0.5;
    /** {@link #isFeatureColumn} pads sinkhole, gorge and spring footprints by this much. */
    public static final double FEATURE_COLUMN_PAD = 3.0;
    /** Default search radius in cells for {@link #nearest}. */
    public static final int NEAREST_CELLS = 8;
    /** Candidate positions a generator tries per rolled feature before giving the roll up. */
    static final int FEATURE_TRIES = 6;

    // Tors (Task 9). A tor's ellipsoids lie within TOR_REACH blocks of its centre column (see IslandDecorFeature.Tor);
    // TOR_CLEAR is the clearance kept from other features, two more so the ring the feature samples ground from is clear.
    /** Most tors rolled per island. */
    public static final int TOR_MAX_ROLL = 4;
    /** Block radius around its centre column that a tor's blocks stay within. */
    public static final double TOR_REACH = 7.0;
    public static final double TOR_CLEAR = TOR_REACH + 2.0;
    /** Blocks added around a decoration site's footprint when asking which sites touch a chunk. */
    public static final int DECOR_PAD = 8;

    // Ponds. The island warp stretches distances by 0.3x to 2x over a pond's width, so a pond is drawn in block
    // space around its centre column: HEADING and EXTRA_B hold that column's x and z, EXTRA_A the base radius.
    // X and Z are the column's warped position. RADIUS is the warped distance covering the pond out to the end
    // of its bank floor (r * 1.2 + POND_SHORE_RING + POND_BANK in blocks, see pondBankRadius): everything
    // containment relies on, so the placer's rules keep other sites off it. The fan beyond the bank (out to
    // POND_REACH) is not covered; pondTooClose keeps ponds' whole reaches apart. Depth and outline phase are hashed
    // from the column.
    //
    // Terrain is interpolated from corners 4 blocks apart, so the bed is carved under the level out to the end of the
    // shore ring and the ring's floor patch builds the bank column by column: the water's edge follows the outline,
    // not the corners. Bank distances (POND_BANK, POND_REACH, the cut) count from the ring's outer edge.
    /**
     * Smallest base radius. The narrowest lobe (r * 0.8 = 6.4) still spans more than three 4-block terrain cells
     * across, and with the ring the carve reaches a full cell past the water, so no outline is a corner-made box.
     */
    public static final double POND_MIN_RADIUS = 8.0;
    public static final double POND_MAX_RADIUS = 14.0;
    /** The outline swings this fraction either side of the base radius. */
    public static final double POND_WOBBLE = 0.2;
    public static final double POND_MIN_DEPTH = 2.0;
    public static final double POND_MAX_DEPTH = 5.0;
    /** Rim points, at this multiple of the outline, set the level one block under the lowest. */
    public static final double POND_RIM = 1.15;
    public static final int POND_RIM_POINTS = 24;
    /** Least depth of the carve under the level anywhere inside the outline, easing to 0 across the shore ring. */
    static final double POND_EDGE_DEPTH = 1.5;
    /** Dry columns this far past the shore still get a water column, for its floor patch. */
    public static final double POND_SHORE_RING = 2.0;
    /** Past the carve the ground stays at least a block over the level for this far, then falls away. */
    public static final double POND_BANK = 4.0;
    /** Ground higher than the bank is cut back to this slope (blocks up per block out) for POND_GENTLE_CUT blocks. */
    public static final double POND_CUT_SLOPE = 1.0;
    public static final double POND_GENTLE_CUT = 2.0;
    /**
     * Steepest step allowed along a bank ray, from the shore ring out through the fan to natural ground. Sites
     * that would need more (a wall where the slope is cut, or a drop past the bank floor) are rejected.
     */
    static final double POND_MAX_BANK_STEP = 1.5;
    /**
     * No tall artificial mounds: a pond's or river's built ground (the shaped surface, or a bank's floor patch) stands
     * at most this far over the natural surface anywhere in its reach. Sites that would need more are rejected.
     */
    static final double FEATURE_MAX_FILL = 3.0;
    /** The deep ramp covers a pond's reach plus one terrain cell of corners, then eases off over this many blocks. */
    private static final double POND_RAMP_CORNERS = 4.0;
    private static final double POND_RAMP_FALLOFF = 4.0;
    /** Bank rays tested per site; samples along each are a block apart. */
    private static final int POND_BANK_RAYS = 24;
    /** All pond shaping ends this far past the carve: room for the cut and the floor to fan out to natural ground. */
    public static final double POND_REACH = 14.0;
    /**
     * A river's terminal pool: its bank is the pond fan ({@link #shapeFan}) out to this far past its carve, where
     * the fan already spans more than a dozen blocks either way, so the pool shapes less ground than a pond.
     */
    static final double RIVER_POOL_REACH = 8.0;
    /** 3D noise scale near a pond: POND_DAMP inside POND_DAMP_INNER radii, back to 1 at POND_DAMP_OUTER radii. */
    public static final double POND_DAMP = 0.25;
    public static final double POND_DAMP_INNER = 1.6;
    public static final double POND_DAMP_OUTER = 2.2;
    private static final int POND_MAX_ROLL = 3;
    /**
     * Candidate positions per rolled pond (other features try FEATURE_TRIES). Controller ruling (Task 8): gorges cut
     * through the middle of large islands and ponds keep their whole reach clear of a gorge's, so ponds get more tries
     * to find the room that is left.
     */
    private static final int POND_TRIES = 10;
    /** How much the warp typically widens a pond's warped cover over its block radius (measured, about 1.6). */
    private static final double POND_TYPICAL_STRETCH = 1.6;
    private static final int POND_NOISE_SEED = 1201;
    /** Radius of the circle the outline noise is read around: about three lobes per pond. */
    private static final double POND_WOBBLE_FREQ = 1.3;
    /** noise2D seldom leaves +-0.7, so it is stretched to use the whole wobble. */
    private static final double POND_NOISE_SPAN = 0.7;

    // Rivers. Like ponds they are drawn in block space: the path is drawn in warped space (where normDist is
    // natural), each vertex is unwarped once, and every column measures its distance to the block polyline. The
    // site keeps a warped polyline (dense forward-warped samples of the block path, EXTRA_A) for the shared placer
    // rules, and a block-space data array (EXTRA_B, RD_* layout) with vertices, levels and the terminal pool.
    // X and Z are the source column's warped position, RADIUS the warped cover of the channel plus bank and the
    // pool's bank, LEVEL the source level, HEADING the half-width.
    //
    // The water level steps down along the path, and at every step the upper water spills over a short sill and
    // falls into the next stretch. Vanilla rules decide the arrangement (FlowingFluid.getNewLiquid): a non-source
    // cell turns into a source when two or more horizontal neighbours are sources and the block under it is solid
    // or a source. A sill is a band of arclength on the block grid, so on any diagonal reach it is a staircase whose
    // cells touch two upstream cells. Water has to stay put on the first fluid tick and on every one after, and noise
    // fill places it with no tick scheduled, so every placed cell is already what a tick makes of it.
    //
    // At a step from the upper level U to the lower level L = U - 2 (every drop is RIVER_MAX_DROP):
    // - Sill: channel columns within RIVER_SILL_WIDTH / 2 of the step's arclength, one block along the path. Its top
    //   is stone at U - 1 (the floor patch, U - 4 .. U - 1; the carve below is kept within its reach), and the upper
    //   water lies over it as sources at U: the column is WaterColumn(U - 1, U). A flowing cell there would turn
    //   into a source at every staircase corner anyway.
    // - Lip: each lower channel column that touches a sill column (4-neighbour). It holds a flowing cell of amount 7
    //   at U, and falling water from U - 1 down to the lower water at L. The flowing cell sits on falling water,
    //   which is neither solid nor a source, so it never turns into a source however many sill sources touch it;
    //   it can't spread down (water never replaces water) and, with water under it, it doesn't spread sideways. The
    //   falling cell has water above and no source beside it (the sill side is stone, the rest is air at U - 1), so
    //   it stays falling and, standing on water, doesn't spread either. That is why drops are always 2: over a
    //   1-block drop the cell at U sits on the lower water's sources, and on a diagonal it would turn into a source
    //   and creep down the whole lower reach.
    // - Sources never touch air: upstream they meet sources, sill columns, or the bank; a sill's sources meet the
    //   upper water, the lip, or the bank. Banks keep the upper level RIVER_BANK_LAG past the step, so every column
    //   beside sill or lip water is stone at U.
    // - The carve has no sill in it (interpolation would smear a raised sill into a dry dam several blocks long):
    //   the sill and the bank are built column by column by floor patches, and the bed stays within the sill's patch
    //   for RIVER_BELOW_SILL past the step.
    public static final double RIVER_MIN_HALF = 2.0;
    public static final double RIVER_MAX_HALF = 4.0;
    /** Depth below the level at the channel's centre line; 2 for the narrowest channel, 3 for the widest. */
    public static final double RIVER_MIN_DEPTH = 2.0;
    public static final double RIVER_MAX_DEPTH = 3.0;
    /** Smallest distance between two steps along the path (two step-grid cells). */
    public static final double RIVER_SAMPLE = 6.0;
    /**
     * Candidate step positions sit every RIVER_STEP_GRID blocks, and two steps are at least two grid cells
     * (RIVER_SAMPLE blocks) apart: a sill and then at least four blocks of water, never a staircase of sills.
     */
    public static final double RIVER_STEP_GRID = 3.0;
    /** Planner cost of a step, so it prefers fewer, bigger drops. */
    private static final double RIVER_STEP_COST = 3.0;
    /** Every step drops exactly this much: a 1-block drop can't spill without source creep (see above). */
    public static final int RIVER_MAX_DROP = 2;
    /**
     * The valley: past the carve the ground is held in the pond fan ({@link #shapeFan}, the 5b bank rule, at most
     * {@link #RIVER_MAX_BANK_STEP} per block) out to half + RIVER_VALLEY, and sites whose ground the fan doesn't meet
     * by then are rejected ({@link #riverBanksFit}).
     */
    public static final double RIVER_VALLEY = 12.0;
    /**
     * A river's fan falls and climbs at most this per block (ponds: {@link #POND_MAX_BANK_STEP}). Valleys run
     * beside water for dozens of blocks, so the fan keeps more margin under the 2-block bound that interpolation
     * eats into.
     */
    static final double RIVER_MAX_BANK_STEP = 1.4;
    /** Channel plus this much bank floor is what containment relies on (footprint and placer radius). */
    public static final double RIVER_BANK = 4.0;
    /** Dry columns this far past the channel edge still get a water column, for its floor patch. */
    public static final double RIVER_SHORE_RING = 2.0;
    /**
     * Dry columns this far past the water get the bank's floor patch: the shore ring and two blocks of the bank
     * floor, where the fan holds the ground at level + 1. Interpolation from the channel's deep corners would drag
     * the first valley columns a few blocks under the ring's patch; their own patch lifts them back. It stops two
     * blocks short of where the floor starts to fall ({@link #POND_BANK}), so interpolation there rounds the knee
     * against ground, not against a flat patch edge.
     */
    public static final double RIVER_BANK_RING = RIVER_SHORE_RING + POND_BANK - 2.0;
    /** Length, along the path, of the sill the upper water spills over. */
    public static final double RIVER_SILL_WIDTH = 1.0;
    /** Downstream of a step the bed stays within the sill's floor patch for this far: corners up to 4 blocks away in x and z. */
    public static final double RIVER_BELOW_SILL = 6.0;
    /** Banks keep the upper level this far past a step: past the sill (half its width) and the lip (one block), plus a block. */
    public static final double RIVER_BANK_LAG = 2.5;
    /** A path that does not suit the ground gets one more chance with its source this far down the first segment. */
    private static final double RIVER_HEAD_TRIM = 4.0;
    /** 3D noise scale: RIVER_DAMP within half + RIVER_DAMP_REACH, back to 1 at the valley's edge. */
    public static final double RIVER_DAMP = 0.25;
    public static final double RIVER_DAMP_REACH = 8.0;
    public static final double RIVER_SOURCE_MIN_NORM = 0.30;
    public static final double RIVER_SOURCE_MAX_NORM = 0.45;
    public static final double RIVER_END_MIN_NORM = 0.72;
    public static final double RIVER_END_MAX_NORM = 0.80;
    public static final int RIVER_MIN_SEGMENTS = 3;
    public static final int RIVER_MAX_SEGMENTS = 5;
    /** Heading change per segment, either way. */
    public static final double RIVER_JITTER = Math.toRadians(35.0);
    /** Shortest block path that still reads as a river (controller ruling: sources may start as far out as 0.45). */
    public static final double RIVER_MIN_LENGTH = 25.0;
    public static final double RIVER_POOL_MIN_RADIUS = 3.5;
    public static final double RIVER_POOL_MAX_RADIUS = 5.0;
    /** A segment may point at most this far off the outward direction, so the river keeps going downhill. */
    private static final double RIVER_MAX_OFF_RADIAL = Math.toRadians(65.0);
    /** The first segment leaves the source up to this far off the outward direction: a slanting river is longer and gentler. */
    private static final double RIVER_START_SLANT = Math.toRadians(30.0);
    /** Centre-line ground may stand at most this far over the water (the valley is cut that deep). */
    private static final double RIVER_MAX_CUT = 12.0;
    private static final double RIVER_GROUND_STEP = 2.0;
    /** The pool's bank stays inside this normDist, clear of the rim. */
    private static final double RIVER_POOL_MAX_NORM = 0.92;

    // Sinkholes. Drawn in block space like ponds: HEADING and EXTRA_B hold the centre column, EXTRA_A the base radius,
    // LEVEL the water level of the pond at the bottom (its bed is SINKHOLE_WATER_DEPTH under it). X and Z are the
    // centre column's warped position and RADIUS the warped cover of the lip (sinkholeReach). The wall's outline and
    // phase are hashed from the column.
    //
    // The shaft is a density carve, not a surface: within the carve range of a shaft column (from the floor up past
    // the surface) IslandVolume takes min(body, carveSoft), with carveSoft = max((d - r(theta)) / SINKHOLE_WALL_SOFT,
    // (floorDy - dy) / SINKHOLE_FLOOR_SOFT). Terrain is interpolated from corners 4 blocks apart and 8 high, so both
    // terms are linear ramps rather than steps: a corner on either side of the wall or floor gives the interpolation
    // a straight line to cross, and the crossing lands within about a block of the designed wall and floor.
    /**
     * Smallest base radius, inside the brief's 5 to 9. Corners 4 blocks apart flatten the wall's lobes by up to about
     * 2 blocks whatever the radius, so small shafts lose more of their shape: over 60 sinkholes per config
     * (SinkholeTest.shaftIsRound), r 5 to 9 put the open radius up to 2.1 off the designed wall (a third of a 6-block
     * lobe), r 7 to 9 at most 1.93 with a mean of -0.03. Neither reads square (diagonal / axis radii 0.99 to 1.01).
     */
    public static final double SINKHOLE_MIN_RADIUS = 7.0;
    public static final double SINKHOLE_MAX_RADIUS = 9.0;
    /** The wall swings this fraction either side of the base radius. */
    public static final double SINKHOLE_WOBBLE = 0.25;
    /** The funnel lip: over this many blocks past the wall the ground is lowered, by SINKHOLE_LIP_DROP at the wall. */
    public static final double SINKHOLE_LIP = 4.0;
    public static final double SINKHOLE_LIP_DROP = 3.0;
    /** Depth from the lowest natural ground on the wall down to the floor. */
    public static final double SINKHOLE_MIN_DEPTH = 20.0;
    public static final double SINKHOLE_MAX_DEPTH = 35.0;
    /** Sites whose depth the underside cap would cut under this are skipped. */
    public static final double SINKHOLE_LEAST_DEPTH = 15.0;
    /** The floor stays at least this far over the island's underside, at every column of the shaft. */
    public static final double SINKHOLE_UNDERSIDE = 15.0;
    public static final int SINKHOLE_WATER_DEPTH = 3;
    /** Blocks over which the wall and the floor carve ramp from open to the body's density (see above). */
    public static final double SINKHOLE_WALL_SOFT = 3.0;
    public static final double SINKHOLE_FLOOR_SOFT = 4.0;
    /**
     * Blocks the wall moves per unit of each of the body's two 3D noises (IslandVolume adds them to the carve), so the
     * shaft has ledges and bulges that change with depth instead of a machined bore. The detail noise (period about
     * 17 blocks) weighs more than the body noise (about 25) so the wall changes within the shaft's depth. The jag is
     * ridged: the wall stands SINKHOLE_JAG_IN in where the summed noise crosses zero (a crease that reads as a ledge)
     * and recesses by |noise| on both sides, by at most SINKHOLE_JAG_MAX. It never stands further in: the pond
     * columns stop SINKHOLE_WET_INSET inside the wall, and measured, a plain bulge of a block over the design already
     * hangs over edge water. Faded out just over the water.
     */
    public static final double SINKHOLE_WALL_JAG_BODY = 5.0;
    public static final double SINKHOLE_WALL_JAG_DETAIL = 5.0;
    public static final double SINKHOLE_JAG_MAX = 3.0;
    public static final double SINKHOLE_JAG_IN = 0.5;
    /** SINKHOLE_JAG_IN in carve units. */
    static final double SINKHOLE_JAG_IN_REACH = SINKHOLE_JAG_IN / SINKHOLE_WALL_SOFT;
    static final double SINKHOLE_JAG_REACH = SINKHOLE_JAG_MAX / SINKHOLE_WALL_SOFT;
    /**
     * The carve's floor lies this far under the pond's bed, and the bed's floor patch (4 deep) builds the bed on it.
     * The floor ramp rises 1/4 per block and corners are 8 apart vertically, so a carve floor at the bed would round
     * up into a fillet a few blocks high along the wall, standing over the edge of the water.
     */
    public static final double SINKHOLE_FLOOR_SINK = 2.0;
    /**
     * Pond columns stop this far inside the wall, so interpolation at the wall never puts stone over edge water; dry
     * columns from there to SINKHOLE_RING_OUT past the wall get the floor patch up to the level, building the pond's
     * edge column by column wherever the interpolated wall stands.
     */
    public static final double SINKHOLE_WET_INSET = 2.0;
    public static final double SINKHOLE_RING_OUT = 3.0;
    /**
     * 1 in this many eligible islands rolls a sinkhole (then tries up to FEATURE_TRIES positions). About a quarter
     * of the rolls find no room (mostly hanging-shelf islands, whose shelf zone covers the thick middle, and the arch
     * band), so a 1-in-4 roll gives the spec's 1 in 5 islands (measured 0.189 default, 0.188 pack).
     */
    public static final int SINKHOLE_ODDS = 4;
    /** Natural ground around the wall may vary this much at most: a shaft much deeper on one side looks odd. */
    public static final double SINKHOLE_MAX_RIM_SPREAD = 10.0;
    private static final int SINKHOLE_RIM_POINTS = 24;
    private static final int SINKHOLE_NOISE_SEED = 1301;

    // Gorges. Drawn like rivers: the path is drawn in warped space (where normDist is natural) from past the rim on one
    // side, through normDist GORGE_MID_NORM or less, to past the rim on the other; each vertex is unwarped once, and
    // every column measures its block distance to the block polyline. The site keeps a warped polyline (dense
    // forward-warped samples over the stretch the gorge cuts, EXTRA_A) for the shared placer rules, and a block-space
    // data array (EXTRA_B, GD_* layout). X and Z are the crossing point's warped position (the vertex drawn near the
    // centre), RADIUS the warped cover of the floor (the channel half-width, as the framework defines path radii),
    // LEVEL the floor's y there, HEADING the half-width. The walls reach further than RADIUS, so every later feature
    // keeps its own reach clear of the gorge's in blocks (gorgeTooClose), as ponds keep clear of rivers.
    //
    // The floor is one straight line along the path, floorDy(s) = GD_FLOOR + GD_SLOPE * (s - GD_MID_S), anchored at the
    // crossing point (controller ruling, Task 8). The brief's literal rule, baseTop(entry) - depth at the entry, can't
    // hold: baseTop and the underside (bottomBase) both go to about dy 0 at the rim, so an entry at the rim would put
    // the floor under the island's underside (a hole through the bottom), and a line between two rim-level ends would
    // cut the whole dome height in the middle. Anchored here, it lies
    // depth under the ground 30 blocks to either side of the crossing point and falls gently toward the end whose
    // outer slope is lower. Island domes fall toward the rim much faster than the floor does, so the floor meets the
    // ground (daylights) before the rim on both sides and the gorge opens onto the outer slope: no closed end. Sites
    // where it doesn't, or where a cut comes within GORGE_UNDERSIDE of the thin rim's underside, are rejected. Walls: top = min(top, floor + TerrainSteps.apply(
    // (d - half) * 2.5, 4, 0.9)) past the half-width, the floor inside it. The floor and the walls move a little with
    // the column's own surface noises (already computed for the natural surface), so the gorge isn't a machined trench.
    // It is dry: no water columns.
    public static final double GORGE_MIN_HALF = 4.0;
    public static final double GORGE_MAX_HALF = 7.0;
    /** Floor depth under the ground 30 blocks to either side of the crossing point. */
    public static final double GORGE_MIN_DEPTH = 12.0;
    public static final double GORGE_MAX_DEPTH = 25.0;
    /** The depth is held this far inside its range at the crossing point, for the floor's noise and interpolation. */
    static final double GORGE_DEPTH_MARGIN = 2.0;
    /** Where the depth is measured: this far to either side of the crossing point. */
    public static final double GORGE_SIDE = 30.0;
    public static final int GORGE_MIN_POINTS = 3;
    public static final int GORGE_MAX_POINTS = 5;
    /** The path passes through normDist this or less (at its crossing point). */
    public static final double GORGE_MID_NORM = 0.35;
    /** The crossing point is drawn inside this normDist, leaving room for the unwarp to move it. */
    private static final double GORGE_MID_DRAW = 0.25;
    /** Both ends are drawn out to this normDist (past the rim). */
    private static final double GORGE_END_NORM = 1.05;
    /** Walls: floor + TerrainSteps.apply((d - half) * GORGE_WALL_SLOPE, GORGE_WALL_STEP, GORGE_WALL_STRENGTH). */
    public static final double GORGE_WALL_SLOPE = 2.5;
    public static final double GORGE_WALL_STEP = 4.0;
    public static final double GORGE_WALL_STRENGTH = 0.9;
    /**
     * The walls must meet the ground within this far past the half-width (they stand about 56 blocks over the floor
     * there). Each site's own reach (GD_REACH) is its widest cut plus slack, usually much less.
     */
    public static final double GORGE_WALL_REACH = 22.0;
    /**
     * A column's wall distance moves by up to this many blocks with its macro noise (period about 65 blocks): the
     * gorge narrows and widens along its length. The body's 3D noise roughens the wall face on top of that.
     */
    public static final double GORGE_WALL_JITTER = 2.0;
    /** A column's floor moves by up to this many blocks with its top surface noise (period about 28 blocks): low humps and dips. */
    public static final double GORGE_FLOOR_JITTER = 1.5;
    /** The floor falls this much per block along the path toward the lower end. */
    public static final double GORGE_MIN_GRADE = 0.02;
    public static final double GORGE_MAX_GRADE = 0.06;
    /** The floor stays at least this far over the island's underside at every column the gorge cuts. */
    public static final double GORGE_UNDERSIDE = 15.0;
    /** Rivers keep at least this far from a gorge (their valley and the gorge's walls never meet in any case). */
    public static final double GORGE_RIVER_GAP = 20.0;
    /** At the crossing point the ground is cut at least this deep, so the gorge is not a shallow ditch in a dip. */
    private static final double GORGE_MIN_CUT = 8.0;
    /**
     * 1 in this many eligible islands rolls a gorge (then tries up to FEATURE_TRIES paths). Hanging-shelf islands
     * (about a fifth) can never take one, since the shelf zone covers normDist under 0.5, nor can through-arch islands
     * (another fifth, see placeGorges), and on low domes the cut reaches the thin rim and is turned down, so the roll
     * is raised to land near the spec's 1 in 6.
     */
    public static final int GORGE_ODDS = 3;
    /** An extra vertex sits off the straight line by up to this fraction of its segment's length. */
    private static final double GORGE_BEND = 0.12;
    private static final double GORGE_GROUND_STEP = 2.0;
    private static final double GORGE_LATERAL_STEP = 4.0;
    private static final double GORGE_ACROSS_STEP = 3.0;

    // Hot springs (Task 10). A chain of SPRING_MIN_POOLS to SPRING_MAX_POOLS small pools stepping down a slope, each 1
    // or 2 blocks under the one before, held apart by dry rims. Drawn in block space like ponds. One SPRING site owns
    // the whole chain: X and Z are the first pool's centre column's warped position, RADIUS the largest warped cover of
    // a pool's bank (the placer's path radius), LEVEL the first pool's level, HEADING the first pool's block x, EXTRA_A
    // the placer's core (forward-warped pool centres as a polyline; SPRING is not a path type for coreDistance, its
    // footprint is in blocks), EXTRA_B the block-space data array (SD_* layout, pools x, z, r, level, gap). Outline
    // phase and bed depth are hashed from each pool's centre column.
    //
    // Water arrangement. A pool column (inside its outline) holds sources from its bed (1 or 2 under the level) up to
    // the level, on the floor patch. Every column within SPRING_RIM past an outline is a dry rim column whose floor
    // patch stands a block over the highest level among the pools it rims: the brief's berm, top = level + 1. Outlines
    // stay SPRING_GAP apart, so a pool column's 4-neighbours are its own pool's columns or rim columns, never another
    // pool's water. Between two consecutive pools the rim also takes the saddle, the strip where the two outlines are
    // closer than their centre-line gap plus SPRING_RIM (out_i + out_j < gap + SPRING_RIM), at the nearer pool's rim
    // top: left as ground, that strip between two carves is narrower than a terrain cell and interpolation drags it 3
    // to 5 blocks under the rims. For the same reason dry columns out to SPRING_PATCH_OUT past the rims get a floor
    // patch up to their own designed surface (springWater). Water never touches across a rim, so no flowing cell ever
    // forms between pools and a drop of 1 is as safe as 2 (Task 6b's source creep needs a flowing cell beside two
    // sources; SpringTest checks with FluidSim). The rim is a floor patch, not shaping: a raised shape this narrow
    // would smear across the 4-block terrain corners and roof the lower pool. So surfaceAdjust only carves the bed under the level out to the rim's outer edge, and past it
    // holds ground between the pond fan's floor and cut (the cut of any pool wins over a raise, so a higher pool's bank
    // never stands over a lower pool).
    public static final int SPRING_MIN_POOLS = 3;
    public static final int SPRING_MAX_POOLS = 6;
    public static final double SPRING_MIN_RADIUS = 3.0;
    public static final double SPRING_MAX_RADIUS = 5.0;
    /** The outline swings this fraction either side of the base radius, so pools are not stamped circles. */
    public static final double SPRING_WOBBLE = 0.15;
    /** The rim (berm) band: columns from the outline to this far past it are dry, their floor patch at level + 1. */
    public static final double SPRING_RIM = 1.5;
    /** Smallest block distance between two pools' outlines: the rims between them always hold a dry column. */
    public static final double SPRING_GAP = 2.0;
    public static final int SPRING_MIN_DROP = 1;
    public static final int SPRING_MAX_DROP = 2;
    /** Deepest bed under the level, hashed per pool (1 or 2); columns within a block of the outline are 1 deep. */
    public static final int SPRING_MIN_DEPTH = 1;
    public static final int SPRING_MAX_DEPTH = 2;
    /** The chain heads down the steepest descent of baseTop measured this many blocks either side of a pool centre. */
    public static final double SPRING_HEADING_PROBE = 8.0;
    /** 3D noise scale over a spring: SPRING_DAMP within r + SPRING_DAMP_REACH of a pool centre, back to 1 over SPRING_DAMP_FALLOFF. */
    public static final double SPRING_DAMP = 0.2;
    public static final double SPRING_DAMP_REACH = 3.0;
    static final double SPRING_DAMP_FALLOFF = 3.0;
    /** Past the rim, the fan's floor holds level + 1 this far before falling (the pond fan holds POND_BANK). */
    static final double SPRING_BANK = 1.0;
    /** All shaping ends this far past the rim. */
    static final double SPRING_REACH = 8.0;
    /**
     * Dry columns out to this far past the rim get a floor patch up to their designed surface: within about a terrain
     * cell of a carved pool the 4-block interpolation drags the ground up to 3 blocks under its design (the Task 6b
     * lesson), so the patch holds it column by column. It never stands over the designed surface.
     */
    static final double SPRING_PATCH_OUT = SPRING_BANK + 4.0;
    /** The carve under the level: a block under the deepest bed inside the outline, SPRING_EDGE_CARVE at it, easing to SPRING_RIM_CARVE across the rim. */
    static final double SPRING_EDGE_CARVE = 1.5;
    static final double SPRING_RIM_CARVE = 0.5;
    /** The fan's floor falls and its cut climbs this much per block of distance past the rim (the pond fan's slope). */
    static final double SPRING_FAN_STEP = POND_MAX_BANK_STEP;
    /**
     * Steepest step the generator allows between built 4-neighbours, the bank rule itself. Neighbours sit up to a block
     * apart in distance but the wobbled outline moves the fan with the angle too, so the 1.5 fan alone steps up to about
     * 1.65 between some neighbours (ponds check rays at a fixed angle, which never sees this).
     */
    static final double SPRING_MAX_STEP = 2.0;
    /**
     * The share of eligible islands that roll a spring chain (then try up to FEATURE_TRIES positions). Most rolls find
     * no slope that takes 3 pools within the fill cap and the bank rule, clear of the ponds placed before them, so the
     * roll is raised to land near 1 in 6 on both configs (measured over 3000 layouts: 0.8 gives 0.126 default and
     * 0.210 pack; 1.0 gives 0.157 and 0.260).
     */
    public static final double SPRING_CHANCE = 0.8;
    /** The heading turns at most this much from one pool to the next, plus a little jitter. */
    private static final double SPRING_MAX_TURN = Math.toRadians(35.0);
    private static final double SPRING_JITTER = Math.toRadians(15.0);
    private static final int SPRING_RIM_POINTS = 16;
    /**
     * A pool is not tried where the natural ground slopes more than this (blocks per block, over 16 blocks): measured
     * over 835 layouts per config, the ground grid passed 12 of 335 first pools and none of the second pools on
     * steeper ground. Skipping them saves their grids.
     */
    private static final double SPRING_MAX_SLOPE = 0.8;
    /** Rounding a pool centre to a column moves it up to sqrt(0.5) blocks, so the spacing gets this much slack. */
    private static final double SPRING_ROUNDING = 0.75;
    private static final int SPRING_NOISE_SEED = 1401;
    /**
     * The decoration's reach from a pool's centre column: the widest outline plus the rim, or half a saddle (a saddle
     * column is within half its width of one of its two pools' outlines), plus a block. It must stay within
     * TOR_REACH + DECOR_PAD, the reach sitesTouchingChunk grows records by. The decoration reads and writes only the
     * column it is on, inside the chunk, so it reads nothing in neighbouring chunks: the 3x3 read-range invariant holds
     * with the whole 16-block margin to spare (the tor kind leaves 1 block).
     */
    public static final double SPRING_DECOR_REACH = SPRING_MAX_RADIUS * (1.0 + SPRING_WOBBLE)
            + (springMaxGap() + SPRING_RIM) * 0.5 + 1.0;

    static {
        if (SPRING_DECOR_REACH > TOR_REACH + DECOR_PAD) {
            throw new AssertionError("spring rims reach past the decoration's chunk padding");
        }
        if (SPRING_GAP < SPRING_RIM + 0.5) {
            throw new AssertionError("spring rims must leave a dry column between pools");
        }
    }

    /** The widest centre-line gap between two consecutive outlines: the step between centres less the narrowest outlines. */
    private static double springMaxGap() {
        return 2.0 * SPRING_MAX_RADIUS * (1.0 + SPRING_WOBBLE) + SPRING_GAP + SPRING_ROUNDING + Math.sqrt(0.5)
                - 2.0 * SPRING_MAX_RADIUS * (1.0 - SPRING_WOBBLE);
    }

    /** Spring data layout (block space): bounds of the whole shaping, the pool count, then pools (x, z, r, level, gap). */
    public static final int SD_MIN_X = 0;
    public static final int SD_MIN_Z = 1;
    public static final int SD_MAX_X = 2;
    public static final int SD_MAX_Z = 3;
    public static final int SD_POOLS = 4;
    public static final int SD_HEADER = 8;
    public static final int SD_STRIDE = 5;
    public static final int SP_X = 0;
    public static final int SP_Z = 1;
    public static final int SP_R = 2;
    public static final int SP_LEVEL = 3;
    /** The centre-line gap between this pool's outline and the next one's (NaN on the last pool): the saddle's measure. */
    public static final int SP_GAP = 4;

    /** Gorge data layout (block space). Vertices (x, z, arclength) start at GD_HEADER. */
    public static final int GD_MIN_X = 0;
    public static final int GD_MIN_Z = 1;
    public static final int GD_MAX_X = 2;
    public static final int GD_MAX_Z = 3;
    public static final int GD_HALF = 4;
    /** Block distance from the path at which all shaping has ended: the widest cut plus slack (see gorgeCrossSectionsFit). */
    public static final int GD_REACH = 5;
    /** The floor line's dy at GD_MID_S, and its slope along the path. */
    public static final int GD_FLOOR = 6;
    public static final int GD_SLOPE = 7;
    /** Arclength of the crossing point, and the side direction (unit) used for the depth there. */
    public static final int GD_MID_S = 8;
    public static final int GD_VERTS = 9;
    public static final int GD_LENGTH = 10;
    /** Arclength range the gorge cuts in (padded by its reach); outside it the floor stands over the ground. */
    public static final int GD_ACTIVE_FROM = 11;
    public static final int GD_ACTIVE_TO = 12;
    public static final int GD_DEPTH = 13;
    public static final int GD_MID_NX = 14;
    public static final int GD_MID_NZ = 15;
    public static final int GD_HEADER = 16;

    /**
     * A column's sinkhole carve, filled by {@link #carve}. {@code carveTopDy} is negative infinity on every other
     * column, so the density sample pays one compare there.
     */
    public static class CarveOut {
        /** Highest dy (above the altitude) the carve applies to. */
        public double carveTopDy = Double.NEGATIVE_INFINITY;
        /** The floor's dy: open above it, the carve rising 1 / SINKHOLE_FLOOR_SOFT per block under it. */
        public double carveBottomDy;
        /** (d - r(theta)) / SINKHOLE_WALL_SOFT: negative in the shaft, positive in the wall. */
        public double carveHoriz;
    }

    /** {@link #riverPart} results. */
    public static final int RIVER_NONE = 0;
    public static final int RIVER_CHANNEL = 1;
    public static final int RIVER_SILL = 2;
    public static final int RIVER_POOL = 3;
    public static final int RIVER_SHORE = 4;
    /** A channel column just past a sill that holds the spill: flowing water at the upper level, falling below it. */
    public static final int RIVER_LIP = 5;

    /** River data layout (block space). Vertices (x, z, arclength) start at RD_HEADER; steps (arclength, level after) follow. */
    public static final int RD_MIN_X = 0;
    public static final int RD_MIN_Z = 1;
    public static final int RD_MAX_X = 2;
    public static final int RD_MAX_Z = 3;
    public static final int RD_HALF = 4;
    public static final int RD_DEPTH = 5;
    public static final int RD_POOL_X = 6;
    public static final int RD_POOL_Z = 7;
    public static final int RD_POOL_R = 8;
    public static final int RD_POOL_LEVEL = 9;
    public static final int RD_VERTS = 10;
    public static final int RD_STEPS = 11;
    public static final int RD_LEVEL0 = 12;
    public static final int RD_LENGTH = 13;
    public static final int RD_POOL_DEPTH = 14;
    public static final int RD_HEADER = 16;

    private static final long SITE_SALT = 0x5EEDF00DL;
    private static final double[] NO_SITES = new double[0];
    private static final double[][] NO_PATHS = new double[0][];
    /** Points sampled on a circle's edge; the edge is pushed out half a block to cover the chords between them. */
    private static final int CIRCLE_SAMPLES = 32;
    private static final double CIRCLE_SLACK = 0.5;
    /** Spacing of the samples taken along a path for the arch and shelf rules. */
    private static final double PATH_STEP = 1.0;

    private IslandFeatures() {
    }

    // ---- sites --------------------------------------------------------------------------------------------

    /** The layout's packed sites, built on first call. Never null; empty for bowls and absent layouts. */
    public static double[] sites(CellularIslandDensityFunction.IslandLayout l) {
        double[] f = l.features;
        if (f != null) {
            return f;
        }
        build(l);
        return l.features;
    }

    /** Polylines of the layout's path sites, indexed by a site's {@link #EXTRA_A}. Never null. */
    public static double[][] paths(CellularIslandDensityFunction.IslandLayout l) {
        sites(l);
        double[][] p = l.featurePaths;
        return p == null ? NO_PATHS : p;
    }

    /** True when the layout has at least one site of this type (builds the sites if needed). */
    public static boolean hasSite(CellularIslandDensityFunction.IslandLayout l, Type t) {
        double[] s = sites(l);
        for (int o = 0; o < s.length; o += STRIDE) {
            if ((int) s[o + TYPE] == t.ordinal()) {
                return true;
            }
        }
        return false;
    }

    /** Whether a layout may carry this type at all; the per-type rates are measured over these layouts. */
    public static boolean eligible(Type t, CellularIslandDensityFunction.IslandLayout l) {
        if (l == null || l.archetype < 0 || IslandLayout.isBowlArchetype(l.archetype)) {
            return false;
        }
        return switch (t) {
            case POND, SPRING, TOR -> true;
            case SINKHOLE -> IslandLayout.isLargeLand(l);
            case GORGE -> IslandLayout.isLargeLand(l) || l.mega;
            // Ruling R2: rivers and the through-arch stay mutually exclusive.
            case RIVER, WATERFALL -> l.baseRadius >= 75 && !IslandVolume.hasThroughArch(l);
        };
    }

    private static void build(CellularIslandDensityFunction.IslandLayout l) {
        if (l.archetype < 0 || IslandLayout.isBowlArchetype(l.archetype)) {
            publish(l, NO_SITES, NO_PATHS);
            return;
        }
        SplittableRandom rng = new SplittableRandom(l.cellHash ^ SITE_SALT);
        // One split per type, all taken up front in a fixed order, so a type's draws never shift another's.
        SplittableRandom gorgeRng = rng.split();
        SplittableRandom riverRng = rng.split();
        SplittableRandom sinkholeRng = rng.split();
        SplittableRandom springRng = rng.split();
        SplittableRandom pondRng = rng.split();
        SplittableRandom torRng = rng.split();
        SplittableRandom waterfallRng = rng.split();

        // Big features first: later, smaller ones fit around them. Springs go after ponds (Task 10): placed before,
        // their chains took the room that pushed the default-config pond mean under its floor (0.335 against 0.35);
        // after, ponds are exactly as before and springs keep their own 1-in-6 band (see SPRING_CHANCE).
        Placer p = new Placer(l);
        placeGorges(p, gorgeRng);
        placeRivers(p, riverRng);
        placeSinkholes(p, sinkholeRng);
        placePonds(p, pondRng);
        placeSprings(p, springRng);
        placeTors(p, torRng);
        placeWaterfalls(p, waterfallRng);

        publish(l, p.sites(), p.paths());
    }

    /**
     * Stores sites on the layout with their paths and footprint index. Paths and footprints are written before
     * the volatile {@code features}, so a reader that sees features also sees the rest.
     */
    static void publish(CellularIslandDensityFunction.IslandLayout l, double[] sites, double[][] paths) {
        l.featurePaths = paths.length == 0 ? NO_PATHS : paths;
        l.featureFootprints = footprints(sites, paths);
        l.features = sites.length == 0 ? NO_SITES : sites;
    }

    /**
     * Footprint packing: min x, min z, max x, max z (core bounds grown by the radius), radius, site offset. Warped
     * coordinates, except for POND, SINKHOLE, RIVER, GORGE and SPRING entries, which are in blocks like the features
     * themselves: a pond's centre column with the outline at its widest plus the bank as radius; a sinkhole's centre
     * column with its widest wall plus the lip ({@link #sinkholeReach}); a river's block bounds, with the
     * channel half-width plus the bank as radius (its pool is checked from the river data); a gorge's block bounds
     * over the stretch it cuts, with its whole reach (floor and walls) as radius; a spring chain's block bounds over
     * every pool's bank (featureNear measures each pool, springFootprintDistance).
     */
    static final int FOOTPRINT_STRIDE = 6;

    /**
     * True for the types {@link #featureNear} reports: the ones you can't build, land or dig on. Ponds and rivers
     * count out to their banks, because cutting into a bank lets the water out, and sinkholes out to the end of the lip.
     */
    private static boolean isFootprintType(Type t) {
        return t == Type.SINKHOLE || t == Type.GORGE || t == Type.SPRING || t == Type.POND || t == Type.RIVER;
    }

    /** The footprint-type sites with their bounding boxes, so column queries skip the rest cheaply. */
    private static double[] footprints(double[] s, double[][] paths) {
        int n = 0;
        for (int o = 0; o < s.length; o += STRIDE) {
            if (isFootprintType(Type.of(s[o + TYPE]))) {
                n++;
            }
        }
        if (n == 0) {
            return NO_SITES;
        }
        double[] out = new double[n * FOOTPRINT_STRIDE];
        int f = 0;
        for (int o = 0; o < s.length; o += STRIDE) {
            if (!isFootprintType(Type.of(s[o + TYPE]))) {
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.POND || Type.of(s[o + TYPE]) == Type.SINKHOLE) {
                double r = Type.of(s[o + TYPE]) == Type.POND ? pondBankRadius(s[o + EXTRA_A]) : sinkholeReach(s[o + EXTRA_A]);
                out[f] = s[o + HEADING] - r;
                out[f + 1] = s[o + EXTRA_B] - r;
                out[f + 2] = s[o + HEADING] + r;
                out[f + 3] = s[o + EXTRA_B] + r;
                out[f + 4] = r;
                out[f + 5] = o;
                f += FOOTPRINT_STRIDE;
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.GORGE) {
                // The whole cut in blocks: the bounds of the stretch it cuts, with its reach as radius.
                double[] d = gorgeData(s, o, paths);
                out[f] = d[GD_MIN_X];
                out[f + 1] = d[GD_MIN_Z];
                out[f + 2] = d[GD_MAX_X];
                out[f + 3] = d[GD_MAX_Z];
                out[f + 4] = d[GD_REACH];
                out[f + 5] = o;
                f += FOOTPRINT_STRIDE;
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.SPRING) {
                // The whole chain in blocks: each pool out to the end of its bank (springFootprintDistance).
                double[] d = springData(s, o, paths);
                double grow = springBankRadius(SPRING_MAX_RADIUS);
                out[f] = Double.MAX_VALUE;
                out[f + 1] = Double.MAX_VALUE;
                out[f + 2] = -Double.MAX_VALUE;
                out[f + 3] = -Double.MAX_VALUE;
                for (int i = 0; i < (int) d[SD_POOLS]; i++) {
                    int q = SD_HEADER + i * SD_STRIDE;
                    out[f] = Math.min(out[f], d[q + SP_X] - grow);
                    out[f + 1] = Math.min(out[f + 1], d[q + SP_Z] - grow);
                    out[f + 2] = Math.max(out[f + 2], d[q + SP_X] + grow);
                    out[f + 3] = Math.max(out[f + 3], d[q + SP_Z] + grow);
                }
                out[f + 4] = 0.0;
                out[f + 5] = o;
                f += FOOTPRINT_STRIDE;
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.RIVER) {
                double[] d = riverData(s, o, paths);
                out[f] = d[RD_MIN_X];
                out[f + 1] = d[RD_MIN_Z];
                out[f + 2] = d[RD_MAX_X];
                out[f + 3] = d[RD_MAX_Z];
                out[f + 4] = d[RD_HALF] + RIVER_BANK;
                out[f + 5] = o;
                f += FOOTPRINT_STRIDE;
                continue;
            }
            double r = s[o + RADIUS];
            double[] path = pathOf(s, o, paths);
            double minX = s[o + X];
            double minZ = s[o + Z];
            double maxX = minX;
            double maxZ = minZ;
            if (path != null) {
                for (int i = 0; i + 1 < path.length; i += 2) {
                    minX = Math.min(minX, path[i]);
                    maxX = Math.max(maxX, path[i]);
                    minZ = Math.min(minZ, path[i + 1]);
                    maxZ = Math.max(maxZ, path[i + 1]);
                }
            }
            out[f] = minX - r;
            out[f + 1] = minZ - r;
            out[f + 2] = maxX + r;
            out[f + 3] = maxZ + r;
            out[f + 4] = r;
            out[f + 5] = o;
            f += FOOTPRINT_STRIDE;
        }
        return out;
    }

    /**
     * 1 in {@link #GORGE_ODDS} eligible islands ({@code isLargeLand || mega}) rolls a gorge and tries up to
     * {@link #FEATURE_TRIES} paths for it (see the gorge notes and {@link #tryGorge}).
     */
    private static void placeGorges(Placer p, SplittableRandom rng) {
        if (!eligible(Type.GORGE, p.layout) || rng.nextInt(GORGE_ODDS) != 0 || p.arch || p.shelf) {
            // Hanging-shelf islands are skipped: the shelf zone covers normDist under 0.5, which every gorge crosses.
            // Through-arch islands are skipped: a cut through the middle, its walls covered in the placer's warped
            // radius, always meets the arch band's padding (measured with gorges crossing at right angles to the arch:
            // 1 of 85 arch islands default, 5 of 187 pack, after six full tries each).
            return;
        }
        for (int t = 0; t < FEATURE_TRIES; t++) {
            if (tryGorge(p, rng)) {
                return;
            }
        }
    }

    /**
     * One gorge try. The path is drawn in warped space: a crossing point inside normDist {@link #GORGE_MID_DRAW},
     * straight out both ways past the rim, with up to two extra vertices nudged off the line. Each vertex is unwarped
     * once. The floor line is set from the ground {@link #GORGE_SIDE} blocks to either side of the crossing point; the
     * stretch it cuts must daylight on both sides before the rim, its walls must meet the ground within their reach,
     * its floor must stay {@link #GORGE_UNDERSIDE} over the underside, and nothing of another island may lie in it.
     */
    private static boolean tryGorge(Placer p, SplittableRandom rng) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        // Every draw up front, so a try always takes the same numbers whatever rejects it.
        double half = GORGE_MIN_HALF + rng.nextDouble() * (GORGE_MAX_HALF - GORGE_MIN_HALF);
        double depth = GORGE_MIN_DEPTH + rng.nextDouble() * (GORGE_MAX_DEPTH - GORGE_MIN_DEPTH);
        int points = GORGE_MIN_POINTS + rng.nextInt(GORGE_MAX_POINTS - GORGE_MIN_POINTS + 1);
        double heading = rng.nextDouble() * (Math.PI * 2.0);
        double midAngle = rng.nextDouble() * (Math.PI * 2.0);
        double midNorm = rng.nextDouble() * GORGE_MID_DRAW;
        double grade = GORGE_MIN_GRADE + rng.nextDouble() * (GORGE_MAX_GRADE - GORGE_MIN_GRADE);
        double bendA = rng.nextDouble() * 2.0 - 1.0;
        double bendB = rng.nextDouble() * 2.0 - 1.0;

        // Path in warped space.
        double mx = l.centerX + Math.cos(midAngle) * midNorm * p.effectiveRadius(Math.cos(midAngle), Math.sin(midAngle));
        double mz = l.centerZ + Math.sin(midAngle) * midNorm * p.effectiveRadius(Math.cos(midAngle), Math.sin(midAngle));
        double hx = Math.cos(heading);
        double hz = Math.sin(heading);
        double[] endA = marchToRim(p, mx, mz, -hx, -hz);
        double[] endB = marchToRim(p, mx, mz, hx, hz);
        if (endA == null || endB == null) {
            return false;
        }
        double[] warped = new double[points * 2];
        int k = 0;
        warped[k++] = endA[0];
        warped[k++] = endA[1];
        if (points >= 4) {
            k = putBent(warped, k, endA[0], endA[1], mx, mz, bendA);
        }
        int mid = k / 2;
        warped[k++] = mx;
        warped[k++] = mz;
        if (points == 5) {
            k = putBent(warped, k, mx, mz, endB[0], endB[1], bendB);
        }
        warped[k++] = endB[0];
        warped[k] = endB[1];
        // Cheap rules first, before any unwarp.
        if (p.check(Type.GORGE, mx, mz, half, 0.0, GORGE_MID_NORM, warped) != null) {
            return false;
        }

        // Vertices in blocks: each unwarped once.
        double[] verts = new double[points * 3];
        double length = 0.0;
        for (int i = 0; i < points; i++) {
            long[] c = IslandLayout.unwarp(warped[2 * i], warped[2 * i + 1]);
            verts[3 * i] = c[0];
            verts[3 * i + 1] = c[1];
            if (i > 0) {
                double seg = Math.hypot(verts[3 * i] - verts[3 * i - 3], verts[3 * i + 1] - verts[3 * i - 2]);
                if (seg < 8.0) {
                    return false;
                }
                length += seg;
            }
            verts[3 * i + 2] = length;
        }
        // Both ends past the rim and the crossing point inside GORGE_MID_NORM, on the block path itself.
        if (warpedNorm(p, verts[0], verts[1]) <= 1.0
                || warpedNorm(p, verts[3 * points - 3], verts[3 * points - 2]) <= 1.0) {
            return false;
        }
        int bx = (int) verts[3 * mid];
        int bz = (int) verts[3 * mid + 1];
        double midS = verts[3 * mid + 2];
        double midN = warpedNorm(p, bx, bz);
        if (midN > GORGE_MID_NORM) {
            return false;
        }

        // Ground along the centre line.
        int samples = (int) Math.ceil(length / GORGE_GROUND_STEP) + 1;
        double[] at = new double[samples];
        double[] ground = new double[samples];
        for (int i = 0; i < samples; i++) {
            at[i] = Math.min(length, i * GORGE_GROUND_STEP);
            double[] pt = pointAt(verts, at[i]);
            ground[i] = p.baseTopAt(pt[0], pt[1]);
        }

        // The floor line: depth under the ground GORGE_SIDE blocks to either side of the crossing point.
        double[] before = pointAt(verts, Math.max(0.0, midS - 1.0));
        double[] after = pointAt(verts, Math.min(length, midS + 1.0));
        double tx = before[2] + after[2];
        double tz = before[3] + after[3];
        double tl = Math.hypot(tx, tz);
        double nx = -tz / tl;
        double nz = tx / tl;
        double sideA = p.baseTopAt(bx + nx * GORGE_SIDE, bz + nz * GORGE_SIDE);
        double sideB = p.baseTopAt(bx - nx * GORGE_SIDE, bz - nz * GORGE_SIDE);
        if (sideA == Double.NEGATIVE_INFINITY || sideB == Double.NEGATIVE_INFINITY) {
            return false;
        }
        double jitterAtMid = gorgeFloorJitter(IslandSurface.topSurfaceNoise(bx, bz));
        double lo = Math.max(sideA, sideB) - (GORGE_MAX_DEPTH - GORGE_DEPTH_MARGIN);
        double hi = Math.min(sideA, sideB) - (GORGE_MIN_DEPTH + GORGE_DEPTH_MARGIN);
        if (lo > hi) {
            return false;
        }
        // floor + its jitter at the crossing point: the drawn depth under the sides, held in range.
        double floorAtMid = Math.max(lo, Math.min(hi, (sideA + sideB) * 0.5 - depth)) - jitterAtMid;
        double groundAtMid = p.baseTopAt(bx, bz);
        if (groundAtMid - (floorAtMid + jitterAtMid) < GORGE_MIN_CUT) {
            return false;
        }
        // Falling toward the end whose outer slope is lower.
        double outerA = 0.0;
        double outerB = 0.0;
        int countA = 0;
        int countB = 0;
        for (int i = 0; i < samples; i++) {
            if (ground[i] == Double.NEGATIVE_INFINITY) {
                continue;
            }
            double[] pt = pointAt(verts, at[i]);
            double n = warpedNorm(p, Math.round(pt[0]), Math.round(pt[1]));
            if (n < 0.55 || n > 0.85) {
                continue;
            }
            if (at[i] < midS) {
                outerA += ground[i];
                countA++;
            } else {
                outerB += ground[i];
                countB++;
            }
        }
        if (countA == 0 || countB == 0) {
            return false;
        }
        double slope = outerB / countB < outerA / countA ? -grade : grade;

        // The stretch the floor cuts (centre line over the lowest floor, plus a block), padded by the reach.
        double maxReach = half + GORGE_WALL_REACH + GORGE_WALL_JITTER;
        int first = -1;
        int last = -1;
        for (int i = 0; i < samples; i++) {
            double f = floorAtMid + slope * (at[i] - midS);
            if (ground[i] != Double.NEGATIVE_INFINITY && ground[i] > f - GORGE_FLOOR_JITTER - 1.0) {
                if (first < 0) {
                    first = i;
                }
                last = i;
            }
        }
        if (first < 0 || at[first] > midS || at[last] < midS) {
            return false;
        }
        // No closed end: on each side the last centre-line sample the floor cuts is followed by one it doesn't, on the island.
        if (!daylights(ground, at, floorAtMid, slope, midS, true) || !daylights(ground, at, floorAtMid, slope, midS, false)) {
            return false;
        }
        double scanFrom = Math.max(0.0, at[first] - maxReach - 4.0);
        double scanTo = Math.min(length, at[last] + maxReach + 4.0);
        double[] fit = gorgeCrossSectionsFit(p, verts, half, floorAtMid, slope, midS, scanFrom, scanTo);
        if (fit == null) {
            return false;
        }
        double reach = fit[0];
        // Never past what the fit and underside checks sampled.
        double activeFrom = Math.max(scanFrom, fit[1] - reach);
        double activeTo = Math.min(scanTo, fit[2] + reach);

        double[] data = new double[GD_HEADER + 3 * points];
        System.arraycopy(verts, 0, data, GD_HEADER, verts.length);
        data[GD_HALF] = half;
        data[GD_REACH] = reach;
        data[GD_FLOOR] = floorAtMid;
        data[GD_SLOPE] = slope;
        data[GD_MID_S] = midS;
        data[GD_VERTS] = points;
        data[GD_LENGTH] = length;
        data[GD_ACTIVE_FROM] = activeFrom;
        data[GD_ACTIVE_TO] = activeTo;
        data[GD_DEPTH] = depth;
        data[GD_MID_NX] = nx;
        data[GD_MID_NZ] = nz;
        gorgeBounds(data);

        // The placer's warped view: dense forward-warped samples over the stretch it cuts. The full reach goes through
        // the shared rules (arch band, shelf, footprint) here; the stored radius is the floor's, as for any path site,
        // and later features keep clear of the walls in blocks (gorgeTooClose).
        int coreSamples = Math.max(2, (int) Math.ceil((activeTo - activeFrom) / GORGE_LATERAL_STEP) + 1);
        double[] core = new double[coreSamples * 2];
        double coverFull = 0.0;
        double coverHalf = 0.0;
        for (int i = 0; i < coreSamples; i++) {
            double[] pt = pointAt(verts, activeFrom + (activeTo - activeFrom) * i / (coreSamples - 1));
            int cx = (int) Math.round(pt[0]);
            int cz = (int) Math.round(pt[1]);
            double wx = cx + IslandLayout.warpOffsetX(cx, cz);
            double wz = cz + IslandLayout.warpOffsetZ(cx, cz);
            core[2 * i] = wx;
            core[2 * i + 1] = wz;
            // The warp is smooth over a few blocks (and warpedCover adds 2 blocks of slack): every other sample.
            if (i % 2 == 0 || i == coreSamples - 1) {
                coverFull = Math.max(coverFull, warpedCover(cx, cz, wx, wz, reach));
                coverHalf = Math.max(coverHalf, warpedCover(cx, cz, wx, wz, half));
            }
        }
        double swx = bx + IslandLayout.warpOffsetX(bx, bz);
        double swz = bz + IslandLayout.warpOffsetZ(bx, bz);
        if (p.check(Type.GORGE, swx, swz, coverFull, 0.0, GORGE_MID_NORM, core) != null) {
            return false;
        }
        if (gorgeTouchesOtherIsland(l, data, core, coverFull)) {
            return false;
        }
        if (!p.tryPlace(Type.GORGE, swx, swz, coverHalf, 0.0, GORGE_MID_NORM, l.altitude + floorAtMid + jitterAtMid, half,
                0, 0, core)) {
            return false;
        }
        p.attachData(data);
        return true;
    }

    /** From (x, z) along the unit direction until normDist reaches {@link #GORGE_END_NORM}; null if that never happens. */
    private static double[] marchToRim(Placer p, double x, double z, double dx, double dz) {
        for (double len = 0.0; len <= 4000.0; len += 1.0) {
            if (p.normDist(x + dx * len, z + dz * len) >= GORGE_END_NORM) {
                return new double[] {x + dx * len, z + dz * len};
            }
        }
        return null;
    }

    /** Puts the midpoint of (ax, az) - (bx, bz), pushed sideways by bend times {@link #GORGE_BEND} of the length, at k. */
    private static int putBent(double[] out, int k, double ax, double az, double bx, double bz, double bend) {
        double len = Math.hypot(bx - ax, bz - az);
        double off = bend * GORGE_BEND * len;
        out[k] = (ax + bx) * 0.5 - (bz - az) / len * off;
        out[k + 1] = (az + bz) * 0.5 + (bx - ax) / len * off;
        return k + 2;
    }

    /** normDist of the block column nearest (x, z), read at its warped position. */
    private static double warpedNorm(Placer p, double x, double z) {
        int bx = (int) Math.floor(x + 0.5);
        int bz = (int) Math.floor(z + 0.5);
        return p.normDist(bx + IslandLayout.warpOffsetX(bx, bz), bz + IslandLayout.warpOffsetZ(bx, bz));
    }

    /**
     * True when, walking out from the crossing point toward one end, the last centre-line sample the floor cuts is
     * followed by a sample on the island that it doesn't cut: the floor comes out onto the ground before the rim.
     */
    private static boolean daylights(double[] ground, double[] at, double floor, double slope, double midS, boolean towardStart) {
        int lastCut = -1;
        int n = at.length;
        for (int j = 0; j < n; j++) {
            int i = towardStart ? n - 1 - j : j;
            if (towardStart ? at[i] > midS : at[i] < midS) {
                continue;
            }
            if (ground[i] != Double.NEGATIVE_INFINITY && ground[i] > floor + slope * (at[i] - midS) - GORGE_FLOOR_JITTER) {
                lastCut = j;
            }
        }
        if (lastCut < 0) {
            return true;
        }
        for (int j = lastCut + 1; j < n; j++) {
            int i = towardStart ? n - 1 - j : j;
            if (ground[i] == Double.NEGATIVE_INFINITY) {
                return false;
            }
            if (ground[i] <= floor + slope * (at[i] - midS) - GORGE_FLOOR_JITTER) {
                return true;
            }
        }
        return false;
    }

    /**
     * Cross-sections every {@link #GORGE_LATERAL_STEP} blocks over a stretch of the path, sampled every
     * {@link #GORGE_ACROSS_STEP} blocks across out to the walls' full reach. Null unless the walls meet the ground
     * within that reach, nothing is cut at the stretch's two ends, and wherever the floor or a wall cuts in, the floor
     * stays {@link #GORGE_UNDERSIDE} over the underside out to a terrain cell (4 blocks) past the cut, across and along.
     * Jitter is taken at its worst: the floor lowered and the wall pushed out by their full amplitudes. Otherwise
     * {reach, arclength of the first cut section, of the last}: the reach is the widest cut plus a sample spacing, the
     * wall's jitter and a block, so the gorge shapes nothing past it.
     */
    private static double[] gorgeCrossSectionsFit(Placer p, double[] verts, double half, double floorAtMid,
            double slope, double midS, double from, double to) {
        int n = Math.max(2, (int) Math.ceil((to - from) / GORGE_LATERAL_STEP) + 1);
        double maxReach = half + GORGE_WALL_REACH;
        double widest = half;
        double firstCut = Double.NaN;
        double lastCut = Double.NaN;
        // Per cross-section, the offsets across that are cut (NaN when none).
        double[] cutLo = new double[n];
        double[] cutHi = new double[n];
        for (int i = 0; i < n; i++) {
            double s = from + (to - from) * i / (n - 1);
            double[] pt = pointAt(verts, s);
            double floor = floorAtMid + slope * (s - midS) - GORGE_FLOOR_JITTER;
            boolean end = i == 0 || i == n - 1;
            cutLo[i] = Double.NaN;
            cutHi[i] = Double.NaN;
            // Out from the path on each side, until two samples in a row past the floor are uncut: the wall has met
            // the ground (it climbs 2.5 per block, faster than island ground does away from the rim).
            for (int side = -1; side <= 1; side += 2) {
                int clear = 0;
                for (double d = side < 0 ? 0.0 : GORGE_ACROSS_STEP; d <= maxReach + 1e-9 && clear < 2; d += GORGE_ACROSS_STEP) {
                    double o = side * d;
                    double g = p.baseTopAt(pt[0] - pt[3] * o, pt[1] + pt[2] * o);
                    if (g == Double.NEGATIVE_INFINITY || g <= floor + gorgeWall(d - GORGE_WALL_JITTER, half)) {
                        if (d > half) {
                            clear++;
                        }
                        continue;
                    }
                    clear = 0;
                    if (end || d > maxReach - GORGE_ACROSS_STEP) {
                        return null;
                    }
                    cutLo[i] = Double.isNaN(cutLo[i]) ? o : Math.min(cutLo[i], o);
                    cutHi[i] = Double.isNaN(cutHi[i]) ? o : Math.max(cutHi[i], o);
                    widest = Math.max(widest, d);
                    firstCut = Double.isNaN(firstCut) ? s : firstCut;
                    lastCut = s;
                }
            }
        }
        if (Double.isNaN(firstCut)) {
            return null;
        }
        for (int i = 0; i < n; i++) {
            double lo = Double.MAX_VALUE;
            double hi = -Double.MAX_VALUE;
            for (int j = Math.max(0, i - 1); j <= Math.min(n - 1, i + 1); j++) {
                if (!Double.isNaN(cutLo[j])) {
                    lo = Math.min(lo, cutLo[j]);
                    hi = Math.max(hi, cutHi[j]);
                }
            }
            if (lo > hi) {
                continue;
            }
            double s = from + (to - from) * i / (n - 1);
            double[] pt = pointAt(verts, s);
            double floor = floorAtMid + slope * (s - midS) - GORGE_FLOOR_JITTER;
            for (double o = lo - 4.0; o <= hi + 4.0 + 1e-9; o += GORGE_ACROSS_STEP) {
                double under = p.undersideAt(pt[0] - pt[3] * o, pt[1] + pt[2] * o);
                if (under != Double.NEGATIVE_INFINITY && floor + under < GORGE_UNDERSIDE) {
                    return null;
                }
            }
        }
        return new double[] {widest + GORGE_ACROSS_STEP + GORGE_WALL_JITTER + 1.0, firstCut, lastCut};
    }

    /** Height of a gorge wall over the floor at block distance d from the path (0 on the floor). */
    static double gorgeWall(double d, double half) {
        if (d <= half) {
            return 0.0;
        }
        return TerrainSteps.apply((d - half) * GORGE_WALL_SLOPE, GORGE_WALL_STEP, GORGE_WALL_STRENGTH);
    }

    /** The floor's per-column offset from its line, from the column's top surface noise (amplitude 6.5). */
    static double gorgeFloorJitter(double topSurfaceNoise) {
        return GORGE_FLOOR_JITTER * Math.max(-1.0, Math.min(1.0, topSurfaceNoise * (1.0 / 6.5)));
    }

    /** The wall's per-column offset (blocks added to the distance), from the column's macro noise (amplitude 20). */
    static double gorgeWallJitter(double macroNoise) {
        return GORGE_WALL_JITTER * Math.max(-1.0, Math.min(1.0, macroNoise * (1.0 / 20.0)));
    }

    /** Fills a gorge data array's block bounds: its active stretch grown by the reach. */
    private static void gorgeBounds(double[] d) {
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        double[] active = gorgeActivePath(d);
        for (int i = 0; i + 1 < active.length; i += 2) {
            minX = Math.min(minX, active[i]);
            maxX = Math.max(maxX, active[i]);
            minZ = Math.min(minZ, active[i + 1]);
            maxZ = Math.max(maxZ, active[i + 1]);
        }
        double r = d[GD_REACH] + 1.0;
        d[GD_MIN_X] = Math.floor(minX - r);
        d[GD_MIN_Z] = Math.floor(minZ - r);
        d[GD_MAX_X] = Math.ceil(maxX + r);
        d[GD_MAX_Z] = Math.ceil(maxZ + r);
    }

    /**
     * A gorge data array for tests: a block path (flat x, z pairs) with the given half-width and a level floor at
     * floorDy, cutting along its whole length.
     */
    static double[] gorgeDataFor(double[] blockPath, double half, double floorDy) {
        int n = blockPath.length / 2;
        double[] d = new double[GD_HEADER + 3 * n];
        double length = 0.0;
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                length += Math.hypot(blockPath[2 * i] - blockPath[2 * i - 2], blockPath[2 * i + 1] - blockPath[2 * i - 1]);
            }
            d[GD_HEADER + 3 * i] = blockPath[2 * i];
            d[GD_HEADER + 3 * i + 1] = blockPath[2 * i + 1];
            d[GD_HEADER + 3 * i + 2] = length;
        }
        d[GD_HALF] = half;
        d[GD_REACH] = half + GORGE_WALL_REACH + GORGE_WALL_JITTER;
        d[GD_FLOOR] = floorDy;
        d[GD_VERTS] = n;
        d[GD_LENGTH] = length;
        d[GD_ACTIVE_TO] = length;
        d[GD_DEPTH] = GORGE_MIN_DEPTH;
        d[GD_MID_NX] = 1.0;
        gorgeBounds(d);
        return d;
    }

    /** The gorge data array of the GORGE site at offset o. */
    static double[] gorgeData(double[] s, int o, double[][] paths) {
        return paths[(int) s[o + EXTRA_B]];
    }

    /** The stretch of a gorge's block path it cuts in (GD_ACTIVE_FROM to GD_ACTIVE_TO), as flat x, z pairs. */
    static double[] gorgeActivePath(double[] d) {
        int n = (int) d[GD_VERTS];
        double from = d[GD_ACTIVE_FROM];
        double to = d[GD_ACTIVE_TO];
        double[] out = new double[2 * (n + 2)];
        int k = 0;
        for (int i = 0; i + 1 < n; i++) {
            int v = GD_HEADER + 3 * i;
            double s0 = d[v + 2];
            double s1 = d[v + 5];
            if (s1 < from || s0 > to || s1 <= s0) {
                continue;
            }
            double a = Math.max(0.0, (from - s0) / (s1 - s0));
            double b = Math.min(1.0, (to - s0) / (s1 - s0));
            if (k == 0) {
                out[k++] = d[v] + (d[v + 3] - d[v]) * a;
                out[k++] = d[v + 1] + (d[v + 4] - d[v + 1]) * a;
            }
            out[k++] = d[v] + (d[v + 3] - d[v]) * b;
            out[k++] = d[v + 1] + (d[v + 4] - d[v + 1]) * b;
        }
        return Arrays.copyOf(out, k);
    }

    /** Block distance from column (x, z) to the stretch of the gorge's path it cuts in. */
    static double gorgeActiveDistance(double[] d, double x, double z) {
        int n = (int) d[GD_VERTS];
        double from = d[GD_ACTIVE_FROM];
        double to = d[GD_ACTIVE_TO];
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < n; i++) {
            int v = GD_HEADER + 3 * i;
            double s0 = d[v + 2];
            double s1 = d[v + 5];
            if (s1 < from || s0 > to || s1 <= s0) {
                continue;
            }
            double a = Math.max(0.0, (from - s0) / (s1 - s0));
            double b = Math.min(1.0, (to - s0) / (s1 - s0));
            double vx = d[v + 3] - d[v];
            double vz = d[v + 4] - d[v + 1];
            best = Math.min(best, IslandLayout.distanceToSegment(x, z, d[v] + vx * a, d[v + 1] + vz * a, d[v] + vx * b, d[v + 1] + vz * b));
        }
        return best;
    }

    private static boolean inGorgeBounds(double[] d, int x, int z) {
        return x >= d[GD_MIN_X] && x <= d[GD_MAX_X] && z >= d[GD_MIN_Z] && z <= d[GD_MAX_Z];
    }

    /**
     * The gorge's surface at column (x, z), or NaN past its reach or off the stretch it cuts (whose bounds, footprint
     * and keep-clear distances all measure the same stretch). Nearest point on the block path without
     * allocating: the floor line at its arclength plus the floor's jitter, and past the half-width the stepped wall at
     * the jittered distance. Never above the natural top.
     */
    private static double gorgeTop(double[] d, int x, int z, double top, double macroNoise, double topNoise) {
        int n = (int) d[GD_VERTS];
        double best = Double.MAX_VALUE;
        double bestS = 0.0;
        for (int i = 0; i + 1 < n; i++) {
            int v = GD_HEADER + 3 * i;
            double ax = d[v];
            double az = d[v + 1];
            double vx = d[v + 3] - ax;
            double vz = d[v + 4] - az;
            double lenSq = vx * vx + vz * vz;
            double t = lenSq > 0 ? ((x - ax) * vx + (z - az) * vz) / lenSq : 0.0;
            t = Math.max(0.0, Math.min(1.0, t));
            double ex = x - (ax + vx * t);
            double ez = z - (az + vz * t);
            double dSq = ex * ex + ez * ez;
            if (dSq < best) {
                best = dSq;
                bestS = d[v + 2] + t * (d[v + 5] - d[v + 2]);
            }
        }
        double reach = d[GD_REACH];
        // Only the stretch it cuts: past it the floor stands over the ground, and other features may sit there.
        if (best >= reach * reach || bestS < d[GD_ACTIVE_FROM] || bestS > d[GD_ACTIVE_TO]) {
            return Double.NaN;
        }
        if (Double.isNaN(macroNoise)) {
            macroNoise = IslandVolume.surfaceNoise2D(x, z);
            topNoise = IslandSurface.topSurfaceNoise(x, z);
        }
        double floor = d[GD_FLOOR] + d[GD_SLOPE] * (bestS - d[GD_MID_S]) + gorgeFloorJitter(topNoise);
        double dist = Math.sqrt(best) + gorgeWallJitter(macroNoise);
        return Math.min(top, floor + gorgeWall(dist, d[GD_HALF]));
    }

    /** {@link #deepRamp} for one gorge: 1 out to its reach plus the corners, easing off past them. */
    private static double gorgeDeepRamp(double[] d, int x, int z) {
        double margin = POND_RAMP_CORNERS + POND_RAMP_FALLOFF;
        if (x < d[GD_MIN_X] - margin || x > d[GD_MAX_X] + margin || z < d[GD_MIN_Z] - margin || z > d[GD_MAX_Z] + margin) {
            return 0.0;
        }
        // The stretch it cuts, as its bounds and shaping measure it, so the ramp eases off smoothly past both ends too.
        double over = gorgeActiveDistance(d, x, z) - d[GD_REACH] - POND_RAMP_CORNERS;
        if (over <= 0.0) {
            return 1.0;
        }
        if (over >= POND_RAMP_FALLOFF) {
            return 0.0;
        }
        double t = (POND_RAMP_FALLOFF - over) / POND_RAMP_FALLOFF;
        return t * t * (3.0 - 2.0 * t);
    }

    /** True when a feature of the given reach at block column (bx, bz) would meet an earlier gorge's reach. */
    private static boolean gorgeTooClose(Placer p, int bx, int bz, double reach) {
        double[] s = p.sites;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.GORGE.ordinal()) {
                continue;
            }
            double[] d = p.paths.get((int) s[o + EXTRA_B]);
            if (gorgeActiveDistance(d, bx, bz) < reach + d[GD_REACH]) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when a river (block vertices as x, z, arclength triples, and its pool) would come near an earlier gorge:
     * within {@link #GORGE_RIVER_GAP}, or close enough that its valley or pool would meet the gorge's walls.
     */
    private static boolean riverMeetsGorge(Placer p, double[] verts, double valley, int poolX, int poolZ, double poolReach) {
        double[] s = p.sites;
        double[] riverPath = null;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.GORGE.ordinal()) {
                continue;
            }
            double[] d = p.paths.get((int) s[o + EXTRA_B]);
            if (riverPath == null) {
                riverPath = new double[verts.length / 3 * 2];
                for (int i = 0; i < verts.length / 3; i++) {
                    riverPath[2 * i] = verts[3 * i];
                    riverPath[2 * i + 1] = verts[3 * i + 1];
                }
            }
            double need = Math.max(GORGE_RIVER_GAP, valley + d[GD_REACH]);
            if (polylineGap(riverPath, gorgeActivePath(d)) < need
                    || gorgeActiveDistance(d, poolX, poolZ) < Math.max(GORGE_RIVER_GAP, poolReach + d[GD_REACH])) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when any sampled column of the gorge's cut (its active stretch out to the reach plus two blocks) lies on
     * another island's body, satellites or islets, on this island's own satellites or islets, or on a land bridge:
     * there the density merge would put another contribution's ground in the cut. Cell lookups only, safe in a build.
     */
    private static boolean gorgeTouchesOtherIsland(CellularIslandDensityFunction.IslandLayout l, double[] d,
            double[] core, double cover) {
        double grow = cover + 4.0;
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (int i = 0; i + 1 < core.length; i += 2) {
            minX = Math.min(minX, core[i]);
            maxX = Math.max(maxX, core[i]);
            minZ = Math.min(minZ, core[i + 1]);
            maxZ = Math.max(maxZ, core[i + 1]);
        }
        ArrayList<CellularIslandDensityFunction.IslandLayout> others = new ArrayList<>();
        ArrayList<CellularIslandDensityFunction.IslandLayout[]> bridges = new ArrayList<>();
        neighbours(l, minX - grow, minZ - grow, maxX + grow, maxZ + grow, others, bridges);
        if (others.isEmpty() && bridges.isEmpty() && l.islets.length == 0 && !IslandLayout.hasSatellites(l)) {
            return false;
        }
        double reach = d[GD_REACH] + 2.0;
        int n = (int) d[GD_VERTS];
        double[] verts = Arrays.copyOfRange(d, GD_HEADER, GD_HEADER + 3 * n);
        for (double s = d[GD_ACTIVE_FROM]; s <= d[GD_ACTIVE_TO] + 1e-9; s += GORGE_ACROSS_STEP) {
            double[] pt = pointAt(verts, s);
            for (double off = -reach; off <= reach + 1e-9; off += GORGE_ACROSS_STEP) {
                if (blocked(l, others, bridges, pt[0] - pt[3] * off, pt[1] + pt[2] * off)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 1 in {@link #SINKHOLE_ODDS} eligible islands ({@code isLargeLand}) rolls a sinkhole and tries up to
     * {@link #FEATURE_TRIES} positions for it. A candidate is drawn in warped space, moved onto its nearest column, and
     * must pass the shared rules with a radius covering its lip, keep its lip clear of rivers and of every other
     * contribution, and fit: ground around the wall within {@link #SINKHOLE_MAX_RIM_SPREAD}, and a floor at least
     * {@link #SINKHOLE_LEAST_DEPTH} down that stays {@link #SINKHOLE_UNDERSIDE} over the underside everywhere under it.
     */
    private static void placeSinkholes(Placer p, SplittableRandom rng) {
        if (!eligible(Type.SINKHOLE, p.layout) || rng.nextInt(SINKHOLE_ODDS) != 0) {
            return;
        }
        for (int t = 0; t < FEATURE_TRIES; t++) {
            if (trySinkhole(p, rng)) {
                return;
            }
        }
    }

    private static boolean trySinkhole(Placer p, SplittableRandom rng) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        // Every draw up front, so a try always takes the same numbers whatever rejects it.
        double r = SINKHOLE_MIN_RADIUS + rng.nextDouble() * (SINKHOLE_MAX_RADIUS - SINKHOLE_MIN_RADIUS);
        double a = rng.nextDouble() * (Math.PI * 2.0);
        double u = rng.nextDouble();
        double depth = SINKHOLE_MIN_DEPTH + rng.nextDouble() * (SINKHOLE_MAX_DEPTH - SINKHOLE_MIN_DEPTH);
        double reach = sinkholeReach(r);
        double eff = p.effectiveRadius(Math.cos(a), Math.sin(a));
        // Draw only where the footprint can fit (as ponds do); the placer still checks it exactly.
        double cover = POND_TYPICAL_STRETCH * reach + 2.0;
        double nearMin = eff;
        for (int k = -4; k <= 4; k++) {
            double b = a + k * 0.15;
            nearMin = Math.min(nearMin, p.effectiveRadius(Math.cos(b), Math.sin(b)));
        }
        double maxNorm = Math.min(WATER_MAX_NORM, (FOOTPRINT_MAX_NORM * nearMin - cover) / eff);
        if (maxNorm <= WATER_MIN_NORM) {
            return false;
        }
        double n = WATER_MIN_NORM + u * (maxNorm - WATER_MIN_NORM);
        double x = l.centerX + Math.cos(a) * n * eff;
        double z = l.centerZ + Math.sin(a) * n * eff;
        if (p.check(Type.SINKHOLE, x, z, reach * 0.5, WATER_MIN_NORM, WATER_MAX_NORM, null) != null) {
            return false;
        }
        long[] c = IslandLayout.unwarp(x, z);
        int bx = (int) c[0];
        int bz = (int) c[1];
        double wx = bx + IslandLayout.warpOffsetX(bx, bz);
        double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
        double radius = warpedCover(bx, bz, wx, wz, reach);
        if (p.check(Type.SINKHOLE, wx, wz, radius, WATER_MIN_NORM, WATER_MAX_NORM, null) != null) {
            return false;
        }
        if (gorgeTooClose(p, bx, bz, reach) || riverTooClose(p, bx, bz, reach)
                || sinkholeTouchesOtherIsland(l, bx, bz, wx, wz, radius, reach)) {
            return false;
        }
        double floorDy = sinkholeFloor(p, bx, bz, r, depth);
        if (Double.isNaN(floorDy)) {
            return false;
        }
        int seabed = l.altitude + (int) floorDy;
        int level = seabed + SINKHOLE_WATER_DEPTH;
        if (!IslandWater.couldHaveWaterAtY(seabed - CellularIslandDensityFunction.WaterColumn.FLOOR_PATCH_DEPTH)
                || !IslandWater.couldHaveWaterAtY(level + 1)) {
            return false;
        }
        return p.tryPlace(Type.SINKHOLE, wx, wz, radius, WATER_MIN_NORM, WATER_MAX_NORM, level, bx, r, bz, null);
    }

    /**
     * The floor's dy (a whole number) for a sinkhole at (bx, bz), or NaN when it doesn't fit. The floor lies depth
     * under the lowest natural ground on the wall, raised so it stays {@link #SINKHOLE_UNDERSIDE} over the underside
     * anywhere within a terrain cell of the carve (underside without spires, less the most the detail noise lifts it).
     */
    static double sinkholeFloor(Placer p, int bx, int bz, double r, double depth) {
        double phase = sinkholePhase(bx, bz);
        double rimMin = Double.MAX_VALUE;
        double rimMax = -Double.MAX_VALUE;
        for (int i = 0; i < SINKHOLE_RIM_POINTS; i++) {
            double a = i * (Math.PI * 2.0 / SINKHOLE_RIM_POINTS);
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double d = sinkholeOutline(r, phase, cos, sin);
            double t = p.baseTopAt(bx + cos * d, bz + sin * d);
            if (t == Double.NEGATIVE_INFINITY) {
                return Double.NaN;
            }
            rimMin = Math.min(rimMin, t);
            rimMax = Math.max(rimMax, t);
        }
        if (rimMax - rimMin > SINKHOLE_MAX_RIM_SPREAD) {
            return Double.NaN;
        }
        double under = Double.MAX_VALUE;
        double span = r * (1.0 + SINKHOLE_WOBBLE) + SINKHOLE_WALL_SOFT + 4.0;
        for (double ox = -span; ox <= span; ox += 2.0) {
            for (double oz = -span; oz <= span; oz += 2.0) {
                if (ox * ox + oz * oz > span * span) {
                    continue;
                }
                double b = p.undersideAt(bx + ox, bz + oz);
                if (b == Double.NEGATIVE_INFINITY) {
                    return Double.NaN;
                }
                under = Math.min(under, b);
            }
        }
        double floor = Math.max(Math.floor(rimMin - depth), Math.ceil(-(under - SINKHOLE_UNDERSIDE)));
        if (rimMin - floor < SINKHOLE_LEAST_DEPTH) {
            return Double.NaN;
        }
        return floor;
    }

    /** Block distance from a sinkhole's centre to the end of its lip, whatever the wall does. */
    static double sinkholeReach(double r) {
        return r * (1.0 + SINKHOLE_WOBBLE) + SINKHOLE_LIP;
    }

    private static double sinkholePhase(int bx, int bz) {
        return columnHash(bx, bz, 0xD6E8FEB86659FD93L) * 256.0;
    }

    /** The wall's radius toward the unit direction (cos, sin), in blocks: the base radius wobbled by up to {@link #SINKHOLE_WOBBLE}. */
    static double sinkholeOutline(double[] s, int o, double cos, double sin) {
        return sinkholeOutline(s[o + EXTRA_A], sinkholePhase((int) s[o + HEADING], (int) s[o + EXTRA_B]), cos, sin);
    }

    private static double sinkholeOutline(double r, double phase, double cos, double sin) {
        double n = CellularIslandDensityFunction.FastNoise.noise2D(cos * POND_WOBBLE_FREQ + phase,
                sin * POND_WOBBLE_FREQ + phase, SINKHOLE_NOISE_SEED) / POND_NOISE_SPAN;
        return r * (1.0 + SINKHOLE_WOBBLE * Math.max(-1.0, Math.min(1.0, n)));
    }

    /** The floor's dy of a sinkhole site. */
    static double sinkholeFloorDy(double[] s, int o, int altitude) {
        return s[o + LEVEL] - SINKHOLE_WATER_DEPTH - altitude;
    }

    /**
     * Fills the carve range for column (x, z) if it lies in a sinkhole's shaft or the soft band of its wall, and
     * returns whether it does. top is the column's shaped surface (dy), with the lip already cut in. Block space,
     * like ponds: the warped point is not needed.
     */
    public static boolean carve(CellularIslandDensityFunction.IslandLayout l, int x, int z, double top, CarveOut out) {
        double[] s = sites(l);
        if (s.length == 0) {
            return false;
        }
        for (int o = 0; o < s.length; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.SINKHOLE.ordinal()) {
                continue;
            }
            double dx = x - s[o + HEADING];
            double dz = z - s[o + EXTRA_B];
            double reach = s[o + EXTRA_A] * (1.0 + SINKHOLE_WOBBLE) + SINKHOLE_WALL_SOFT * (1.0 + SINKHOLE_JAG_REACH);
            double dSq = dx * dx + dz * dz;
            if (dSq >= reach * reach) {
                continue;
            }
            double d = Math.sqrt(dSq);
            double horiz = (d - sinkholeOutline(s, o, d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0)) / SINKHOLE_WALL_SOFT;
            if (horiz >= 1.0 + SINKHOLE_JAG_REACH) {
                continue;
            }
            out.carveHoriz = horiz;
            out.carveBottomDy = sinkholeFloorDy(s, o, l.altitude) - SINKHOLE_FLOOR_SINK;
            out.carveTopDy = top + IslandVolume.FADE_BLOCKS;
            return true;
        }
        return false;
    }

    /** The lip: ground lowered by {@link #SINKHOLE_LIP_DROP} at the wall (and inside it), easing to none over {@link #SINKHOLE_LIP}. NaN past the lip. */
    private static double sinkholeTop(double[] s, int o, int x, int z, double top) {
        double dx = x - s[o + HEADING];
        double dz = z - s[o + EXTRA_B];
        double dSq = dx * dx + dz * dz;
        double reach = sinkholeReach(s[o + EXTRA_A]);
        if (dSq >= reach * reach) {
            return Double.NaN;
        }
        double d = Math.sqrt(dSq);
        double out = d - sinkholeOutline(s, o, d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
        if (out >= SINKHOLE_LIP) {
            return Double.NaN;
        }
        return top - SINKHOLE_LIP_DROP * (out <= 0.0 ? 1.0 : 1.0 - out / SINKHOLE_LIP);
    }

    /**
     * The pond at the bottom of a sinkhole: columns more than {@link #SINKHOLE_WET_INSET} inside the wall hold
     * {@link #SINKHOLE_WATER_DEPTH} of water over the floor (whose patch fills any interpolation gap under it), and
     * dry columns out to {@link #SINKHOLE_RING_OUT} past the wall get the floor patch up to the level, which seals the
     * water's sides column by column and leaves a shore flush with the water. Null elsewhere.
     */
    private static CellularIslandDensityFunction.WaterColumn sinkholeWater(double[] s, int o, int x, int z) {
        double dx = x - s[o + HEADING];
        double dz = z - s[o + EXTRA_B];
        double outer = s[o + EXTRA_A] * (1.0 + SINKHOLE_WOBBLE) + SINKHOLE_RING_OUT;
        double dSq = dx * dx + dz * dz;
        if (dSq >= outer * outer) {
            return null;
        }
        double d = Math.sqrt(dSq);
        double rw = sinkholeOutline(s, o, d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
        int level = (int) s[o + LEVEL];
        if (d < rw - SINKHOLE_WET_INSET) {
            return new CellularIslandDensityFunction.WaterColumn(level - SINKHOLE_WATER_DEPTH, level, false);
        }
        if (d < rw + SINKHOLE_RING_OUT) {
            // Down to the pond columns' own patch: the interpolated floor meets the wall within a block of the bed.
            // Up to the level only, so where the wall stands back the shore is flush with the water, not a step over it.
            return new CellularIslandDensityFunction.WaterColumn(level, level, false,
                    level - SINKHOLE_WATER_DEPTH - CellularIslandDensityFunction.WaterColumn.FLOOR_PATCH_DEPTH,
                    CellularIslandDensityFunction.WaterColumn.NO_SPILL);
        }
        return null;
    }

    /** True when this pond's shaping would meet an earlier sinkhole's lip, in blocks. */
    private static boolean sinkholeTooClose(Placer p, int bx, int bz, double reach) {
        double[] s = p.sites;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.SINKHOLE.ordinal()) {
                continue;
            }
            double need = reach + sinkholeReach(s[o + EXTRA_A]);
            double dx = bx - s[o + HEADING];
            double dz = bz - s[o + EXTRA_B];
            if (dx * dx + dz * dz < need * need) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when any sampled column of the block disc of radius reach + 2 around (bx, bz) lies on another island's
     * body, satellites or islets, on this island's own satellites or islets, or on a land bridge: the density merge
     * could put that ground in the shaft or over its pond. Cell lookups only, safe during a build.
     */
    private static boolean sinkholeTouchesOtherIsland(CellularIslandDensityFunction.IslandLayout l, int bx, int bz,
            double wx, double wz, double warpedRadius, double reach) {
        double grow = warpedRadius + 4.0;
        ArrayList<CellularIslandDensityFunction.IslandLayout> others = new ArrayList<>();
        ArrayList<CellularIslandDensityFunction.IslandLayout[]> bridges = new ArrayList<>();
        neighbours(l, wx - grow, wz - grow, wx + grow, wz + grow, others, bridges);
        if (others.isEmpty() && bridges.isEmpty() && l.islets.length == 0 && !IslandLayout.hasSatellites(l)) {
            return false;
        }
        for (double rr = 0.0; rr <= reach + 2.0; rr += 2.0) {
            int m = Math.max(1, (int) Math.ceil(rr * Math.PI * 2.0 / 2.0));
            for (int i = 0; i < m; i++) {
                double b = i * (Math.PI * 2.0 / m);
                if (blocked(l, others, bridges, bx + Math.cos(b) * rr, bz + Math.sin(b) * rr)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- hot springs --------------------------------------------------------------------------------------

    /**
     * {@link #SPRING_CHANCE} of eligible islands roll a chain of hot-spring pools and try up to
     * {@link #FEATURE_TRIES} positions for it (see the spring notes and {@link #trySpring}).
     */
    private static void placeSprings(Placer p, SplittableRandom rng) {
        if (!eligible(Type.SPRING, p.layout) || rng.nextDouble() >= SPRING_CHANCE) {
            return;
        }
        for (int t = 0; t < FEATURE_TRIES; t++) {
            if (trySpring(p, rng)) {
                return;
            }
        }
    }

    /**
     * One try at a chain. The first pool is drawn in warped space (where normDist is natural) and moved onto its nearest
     * column; from there everything is in blocks. Each next pool sits down the steepest descent of the natural ground
     * from the one before, its outline {@link #SPRING_GAP} from the last, its level one block under its lowest rim
     * point but always 1 or 2 under the last (the first: its rim minimum - 1). A pool that doesn't fit ends the chain;
     * fewer than {@link #SPRING_MIN_POOLS} rejects the try. A pool fits when its ground slopes at most
     * {@link #SPRING_MAX_SLOPE}, its bank passes the shared rules, keeps clear of earlier gorges, rivers, sinkholes and
     * ponds and of other islands, and the chain's built ground with it stays within the fill cap and the bank rule
     * ({@link #springGroundFits}). The cheap checks run for the whole chain before any ground grid.
     */
    private static boolean trySpring(Placer p, SplittableRandom rng) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        // Every draw up front, so a try always takes the same numbers whatever rejects it.
        int wanted = SPRING_MIN_POOLS + rng.nextInt(SPRING_MAX_POOLS - SPRING_MIN_POOLS + 1);
        double[] radii = new double[SPRING_MAX_POOLS];
        double[] jitter = new double[SPRING_MAX_POOLS];
        for (int i = 0; i < SPRING_MAX_POOLS; i++) {
            radii[i] = SPRING_MIN_RADIUS + rng.nextDouble() * (SPRING_MAX_RADIUS - SPRING_MIN_RADIUS);
            jitter[i] = (rng.nextDouble() * 2.0 - 1.0) * SPRING_JITTER;
        }
        double a = rng.nextDouble() * (Math.PI * 2.0);
        double u = rng.nextDouble();

        double bank0 = springBankRadius(radii[0]);
        double eff = p.effectiveRadius(Math.cos(a), Math.sin(a));
        double cover = POND_TYPICAL_STRETCH * bank0 + 2.0;
        double nearMin = eff;
        for (int k = -4; k <= 4; k++) {
            double b = a + k * 0.15;
            nearMin = Math.min(nearMin, p.effectiveRadius(Math.cos(b), Math.sin(b)));
        }
        double maxNorm = Math.min(WATER_MAX_NORM, (FOOTPRINT_MAX_NORM * nearMin - cover) / eff);
        double minNorm = p.shelf ? Math.max(WATER_MIN_NORM, SHELF_NORM + cover / nearMin) : WATER_MIN_NORM;
        if (maxNorm <= minNorm) {
            return false;
        }
        double n = minNorm + u * (maxNorm - minNorm);
        double x = l.centerX + Math.cos(a) * n * eff;
        double z = l.centerZ + Math.sin(a) * n * eff;
        if (p.check(Type.SPRING, x, z, bank0 * 0.5, WATER_MIN_NORM, WATER_MAX_NORM, null) != null) {
            return false;
        }
        long[] c = IslandLayout.unwarp(x, z);
        int bx = (int) c[0];
        int bz = (int) c[1];

        SPRING_GROUND.get().clear();
        double[] pools = new double[SPRING_MAX_POOLS * SD_STRIDE];
        double[] core = new double[SPRING_MAX_POOLS * 2];
        double[] covers = new double[SPRING_MAX_POOLS];
        int count = 0;
        double heading = Double.NaN;
        int level = 0;
        SpringNeighbours others = null;
        // First the chain's layout with the cheap checks only, ending at the first pool that fails one; the ground
        // grids (most of a try's cost) run only once at least SPRING_MIN_POOLS pools have got that far.
        int laid = 0;
        for (int i = 0; i < wanted; i++) {
            double r = radii[i];
            if (i > 0) {
                int prev = (i - 1) * SD_STRIDE;
                double down = springDownhill(p, pools[prev + SP_X], pools[prev + SP_Z]);
                if (Double.isNaN(down)) {
                    break;
                }
                double turn = Math.IEEEremainder(down - heading, Math.PI * 2.0);
                heading += Math.max(-SPRING_MAX_TURN, Math.min(SPRING_MAX_TURN, turn)) + jitter[i];
                double step = radii[i - 1] * (1.0 + SPRING_WOBBLE) + r * (1.0 + SPRING_WOBBLE) + SPRING_GAP + SPRING_ROUNDING;
                bx = (int) Math.round(pools[prev + SP_X] + Math.cos(heading) * step);
                bz = (int) Math.round(pools[prev + SP_Z] + Math.sin(heading) * step);
            } else {
                heading = springDownhill(p, bx, bz);
                if (Double.isNaN(heading)) {
                    return false;
                }
            }
            if (springSlope(p, bx, bz) > SPRING_MAX_SLOPE) {
                break;
            }
            double rim = springRimMin(p, bx, bz, r);
            if (Double.isNaN(rim)) {
                break;
            }
            int target = (int) Math.floor(l.altitude + rim) - 1;
            int poolLevel = i == 0 ? target : level - Math.max(SPRING_MIN_DROP, Math.min(SPRING_MAX_DROP, level - target));
            if (!IslandWater.couldHaveWaterAtY(poolLevel - SPRING_MAX_DEPTH - CellularIslandDensityFunction.WaterColumn.FLOOR_PATCH_DEPTH)
                    || !IslandWater.couldHaveWaterAtY(poolLevel + 1)) {
                break;
            }
            double wx = bx + IslandLayout.warpOffsetX(bx, bz);
            double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
            double bank = springBankRadius(r);
            double poolCover = warpedCover(bx, bz, wx, wz, bank);
            double reach = springPoolReach(r);
            // The bank against the shared rules (footprint, arch, shelf, earlier sites), then the block-space keep-clear.
            if (p.check(Type.SPRING, wx, wz, poolCover, i == 0 ? WATER_MIN_NORM : 0.0, i == 0 ? WATER_MAX_NORM : 1.0, null) != null
                    || gorgeTooClose(p, bx, bz, reach) || riverTooClose(p, bx, bz, reach) || sinkholeTooClose(p, bx, bz, reach)
                    || pondTooClose(p, bx, bz, reach)) {
                break;
            }
            if (others == null) {
                // Warped box around the first pool covering the longest chain and its reach at double stretch.
                double chain = wanted * (2.0 * SPRING_MAX_RADIUS * (1.0 + SPRING_WOBBLE) + SPRING_GAP)
                        + springPoolReach(SPRING_MAX_RADIUS) + 4.0;
                others = SpringNeighbours.around(l, wx, wz, 2.0 * chain);
            }
            if (others.touches(l, bx, bz, reach)) {
                break;
            }
            int o = i * SD_STRIDE;
            pools[o + SP_X] = bx;
            pools[o + SP_Z] = bz;
            pools[o + SP_R] = r;
            pools[o + SP_LEVEL] = poolLevel;
            pools[o + SP_GAP] = Double.NaN;
            core[2 * i] = wx;
            core[2 * i + 1] = wz;
            covers[i] = poolCover;
            level = poolLevel;
            laid = i + 1;
        }
        if (laid < SPRING_MIN_POOLS) {
            return false;
        }
        // Then the ground, pool by pool: each grid sees the pools before it, its own gap to the next one unknown yet.
        for (int i = 0; i < laid; i++) {
            if (i > 0) {
                pools[(i - 1) * SD_STRIDE + SP_GAP] = springCentreGap(pools, i - 1);
            }
            if (!springGroundFits(p, pools, i + 1)) {
                if (i > 0) {
                    pools[(i - 1) * SD_STRIDE + SP_GAP] = Double.NaN;
                }
                break;
            }
            count = i + 1;
        }
        if (count < SPRING_MIN_POOLS) {
            return false;
        }
        double radius = 0.0;
        for (int i = 0; i < count; i++) {
            radius = Math.max(radius, covers[i]);
        }
        double[] data = springDataFor(Arrays.copyOf(pools, count * SD_STRIDE));
        if (!p.tryPlace(Type.SPRING, core[0], core[1], radius, WATER_MIN_NORM, WATER_MAX_NORM, data[SD_HEADER + SP_LEVEL],
                data[SD_HEADER + SP_X], 0.0, 0.0, Arrays.copyOf(core, count * 2))) {
            return false;
        }
        p.attachData(data);
        return true;
    }

    /** The gap between pool i's outline and pool i + 1's along the line between their centres. */
    private static double springCentreGap(double[] pools, int i) {
        int a = i * SD_STRIDE;
        int b = a + SD_STRIDE;
        double dx = pools[b + SP_X] - pools[a + SP_X];
        double dz = pools[b + SP_Z] - pools[a + SP_Z];
        double dist = Math.hypot(dx, dz);
        double ra = springOutline(pools[a + SP_R], springPhase((int) pools[a + SP_X], (int) pools[a + SP_Z]), dx / dist, dz / dist);
        double rb = springOutline(pools[b + SP_R], springPhase((int) pools[b + SP_X], (int) pools[b + SP_Z]), -dx / dist, -dz / dist);
        return dist - ra - rb;
    }

    /** Islands, bridges and the island's own satellites and islets near a spring's first pool, looked up once per try. */
    private record SpringNeighbours(ArrayList<CellularIslandDensityFunction.IslandLayout> others,
            ArrayList<CellularIslandDensityFunction.IslandLayout[]> bridges, boolean any) {

        static SpringNeighbours around(CellularIslandDensityFunction.IslandLayout l, double wx, double wz, double grow) {
            ArrayList<CellularIslandDensityFunction.IslandLayout> others = new ArrayList<>();
            ArrayList<CellularIslandDensityFunction.IslandLayout[]> bridges = new ArrayList<>();
            neighbours(l, wx - grow, wz - grow, wx + grow, wz + grow, others, bridges);
            return new SpringNeighbours(others, bridges,
                    !others.isEmpty() || !bridges.isEmpty() || l.islets.length > 0 || IslandLayout.hasSatellites(l));
        }

        /**
         * True when any sampled column of the block disc of radius reach + 2 around (bx, bz) lies on other ground.
         * Rings and samples about 3 blocks apart, as ponds sample theirs.
         */
        boolean touches(CellularIslandDensityFunction.IslandLayout l, int bx, int bz, double reach) {
            if (!any) {
                return false;
            }
            for (double rr = 0.0; rr <= reach + 2.0; rr += 3.0) {
                int m = Math.max(1, (int) Math.ceil(rr * Math.PI * 2.0 / 3.0));
                for (int i = 0; i < m; i++) {
                    double b = i * (Math.PI * 2.0 / m);
                    if (blocked(l, others, bridges, bx + Math.cos(b) * rr, bz + Math.sin(b) * rr)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /**
     * The heading (radians, block space) of steepest descent of the natural ground at block column (bx, bz), from
     * baseTop {@link #SPRING_HEADING_PROBE} blocks either side on both axes; NaN off the island or on flat ground.
     */
    private static double springDownhill(Placer p, double bx, double bz) {
        GroundMemo g = SPRING_GROUND.get();
        int x = (int) bx;
        int z = (int) bz;
        double e = g.baseTop(p, x + (int) SPRING_HEADING_PROBE, z);
        double w = g.baseTop(p, x - (int) SPRING_HEADING_PROBE, z);
        double s = g.baseTop(p, x, z + (int) SPRING_HEADING_PROBE);
        double nn = g.baseTop(p, x, z - (int) SPRING_HEADING_PROBE);
        if (e == Double.NEGATIVE_INFINITY || w == Double.NEGATIVE_INFINITY || s == Double.NEGATIVE_INFINITY
                || nn == Double.NEGATIVE_INFINITY) {
            return Double.NaN;
        }
        double gx = e - w;
        double gz = s - nn;
        if (gx * gx + gz * gz < 1e-6) {
            return Double.NaN;
        }
        return Math.atan2(-gz, -gx);
    }

    /** Natural ground's slope (blocks per block) at column (bx, bz), from baseTop {@link #SPRING_HEADING_PROBE} blocks either side on both axes. */
    private static double springSlope(Placer p, int bx, int bz) {
        GroundMemo g = SPRING_GROUND.get();
        double e = g.baseTop(p, bx + (int) SPRING_HEADING_PROBE, bz);
        double w = g.baseTop(p, bx - (int) SPRING_HEADING_PROBE, bz);
        double s = g.baseTop(p, bx, bz + (int) SPRING_HEADING_PROBE);
        double n = g.baseTop(p, bx, bz - (int) SPRING_HEADING_PROBE);
        return Math.hypot(e - w, s - n) / (2.0 * SPRING_HEADING_PROBE);
    }

    /** Lowest natural ground (dy) on {@link #SPRING_RIM_POINTS} points at the rim's outer edge, or NaN off the island. */
    private static double springRimMin(Placer p, int bx, int bz, double r) {
        double phase = springPhase(bx, bz);
        double min = Double.MAX_VALUE;
        for (int i = 0; i < SPRING_RIM_POINTS; i++) {
            double a = i * (Math.PI * 2.0 / SPRING_RIM_POINTS);
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double d = springOutline(r, phase, cos, sin) + SPRING_RIM;
            double t = p.baseTopAt(bx + cos * d, bz + sin * d);
            if (t == Double.NEGATIVE_INFINITY) {
                return Double.NaN;
            }
            min = Math.min(min, t);
        }
        return min;
    }

    /**
     * True when the chain of the first count pools builds acceptable ground over the reach of its last pool (the
     * columns earlier pools reach alone were checked when they were added, and the last pool changes nothing past its
     * own reach): built ground (the shaped surface, a rim's floor patch, a pool's bed) at most
     * {@link #FEATURE_MAX_FILL} over the natural surface, and no built step over {@link #SPRING_MAX_STEP} between
     * 4-neighbours (over the drop between two rims) unless both are natural ground the chain left alone. One block
     * past the reach is included, so natural ground left outside the fan shows up as a step.
     */
    private static boolean springGroundFits(Placer p, double[] pools, int count) {
        int o = (count - 1) * SD_STRIDE;
        int cx = (int) pools[o + SP_X];
        int cz = (int) pools[o + SP_Z];
        int reach = (int) Math.ceil(springPoolReach(pools[o + SP_R])) + 1;
        int[] scratch = new int[2];
        double[] res = new double[2];
        int side = 2 * reach + 1;
        // Row by row, keeping the previous row: built height, whether the chain reshaped it, and the column's kind.
        double[] builtPrev = new double[side];
        double[] builtRow = new double[side];
        boolean[] shapedPrev = new boolean[side];
        boolean[] shapedRow = new boolean[side];
        int[] kindPrev = new int[side];
        int[] kindRow = new int[side];
        double reachSq = (reach + 0.5) * (reach + 0.5);
        for (int dz = -reach; dz <= reach; dz++) {
            for (int dx = -reach; dx <= reach; dx++) {
                int k = dx + reach;
                if (dx * dx + dz * dz > reachSq) {
                    kindRow[k] = SPRING_COL_SKIP;
                    continue;
                }
                int kind = springEvalColumn(p, pools, count, cx + dx, cz + dz, scratch, res);
                if (kind == SPRING_COL_FAIL) {
                    return false;
                }
                double built = res[0];
                boolean shaped = res[1] != 0.0;
                builtRow[k] = built;
                shapedRow[k] = shaped;
                kindRow[k] = kind;
                if (kind == SPRING_COL_WET) {
                    continue;
                }
                if (dx > -reach && kindRow[k - 1] != SPRING_COL_SKIP && kindRow[k - 1] != SPRING_COL_WET
                        && !springStepFits(built, shaped, kind, builtRow[k - 1], shapedRow[k - 1], kindRow[k - 1])) {
                    return false;
                }
                if (dz > -reach && kindPrev[k] != SPRING_COL_SKIP && kindPrev[k] != SPRING_COL_WET
                        && !springStepFits(built, shaped, kind, builtPrev[k], shapedPrev[k], kindPrev[k])) {
                    return false;
                }
            }
            double[] bt = builtPrev;
            builtPrev = builtRow;
            builtRow = bt;
            boolean[] st = shapedPrev;
            shapedPrev = shapedRow;
            shapedRow = st;
            int[] kt = kindPrev;
            kindPrev = kindRow;
            kindRow = kt;
        }
        return true;
    }

    /**
     * One column of the chain for {@link #springGroundFits}: its kind, with res = {built height (dy), 1 if the chain
     * reshaped it}, or {@link #SPRING_COL_FAIL} when it is off the island, over the fill cap, or a pool's bed whose patch
     * would not reach natural ground.
     */
    private static int springEvalColumn(Placer p, double[] pools, int count, int x, int z, int[] scratch, double[] res) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        double t = SPRING_GROUND.get().baseTop(p, x, z);
        if (t == Double.NEGATIVE_INFINITY) {
            return SPRING_COL_FAIL;
        }
        int kind = springColumnKind(pools, 0, count, x, z, scratch);
        if (kind == SPRING_COL_WET) {
            // The bed's floor patch reaches 4 under the bed: natural ground must lie within it (the carve takes any
            // high ground in the pool down; the fill cap is about mounds).
            if (scratch[0] - l.altitude - t > FEATURE_MAX_FILL) {
                return SPRING_COL_FAIL;
            }
            res[0] = 0.0;
            res[1] = 1.0;
            return kind;
        }
        double s = springShape(pools, 0, count, l.altitude, x, z, t);
        double built = Double.isNaN(s) ? t : s;
        if (kind == SPRING_COL_RIM) {
            built = Math.max(built, scratch[1] - l.altitude);
        }
        if (built - t > FEATURE_MAX_FILL) {
            return SPRING_COL_FAIL;
        }
        res[0] = built;
        res[1] = Math.abs(built - t) >= 0.5 ? 1.0 : 0.0;
        return kind;
    }

    private static boolean springStepFits(double a, boolean shapedA, int kindA, double b, boolean shapedB, int kindB) {
        double step = Math.abs(a - b);
        if (!shapedA && !shapedB) {
            return true;
        }
        if (kindA == SPRING_COL_RIM && kindB == SPRING_COL_RIM) {
            return step <= SPRING_MAX_DROP + 1e-9;
        }
        return step <= SPRING_MAX_STEP + 1e-9;
    }

    /**
     * Natural ground (baseTopAt) of the columns a spring try has read, so the grids of consecutive pools, which overlap
     * by more than half, read each column once. Open addressing keyed by column, emptied per try by a stamp; one per
     * thread.
     */
    private static final class GroundMemo {
        private static final int SIZE = 1 << 12;
        private final long[] keys = new long[SIZE];
        private final int[] stamps = new int[SIZE];
        private final double[] values = new double[SIZE];
        private int stamp;

        void clear() {
            if (++stamp == 0) {
                Arrays.fill(stamps, 0);
                stamp = 1;
            }
        }

        double baseTop(Placer p, int x, int z) {
            long key = ((long) x << 32) ^ (z & 0xFFFFFFFFL);
            int h = (int) (key ^ (key >>> 29)) * 0x9E3779B1;
            for (int n = 0; n < 16; n++) {
                int i = (h >>> 20) + n & (SIZE - 1);
                if (stamps[i] != stamp) {
                    double t = p.baseTopAt(x, z);
                    stamps[i] = stamp;
                    keys[i] = key;
                    values[i] = t;
                    return t;
                }
                if (keys[i] == key) {
                    return values[i];
                }
            }
            return p.baseTopAt(x, z);
        }
    }

    private static final ThreadLocal<GroundMemo> SPRING_GROUND = ThreadLocal.withInitial(GroundMemo::new);

    /** {@link #springColumnKind} results. */
    static final int SPRING_COL_NONE = 0;
    static final int SPRING_COL_WET = 1;
    static final int SPRING_COL_RIM = 2;
    private static final int SPRING_COL_SKIP = 3;
    private static final int SPRING_COL_FAIL = -1;
    /** {@link #springColumnKind} also reports, here: a wet column's bed y and level, or a rim's patch top and lowest level. */
    private static final ThreadLocal<int[]> SPRING_SCRATCH = ThreadLocal.withInitial(() -> new int[2]);

    /**
     * What column (x, z) is to count pools stored from index base of pools (x, z, r, level per SD_STRIDE): wet (inside
     * an outline; out gets {bed y, level}), rim (within {@link #SPRING_RIM} past one or more outlines; out gets {lowest
     * of their levels, patch top}, the top a block over the highest level), or none.
     */
    private static int springColumnKind(double[] pools, int base, int count, int x, int z, int[] out) {
        int kind = SPRING_COL_NONE;
        int top = Integer.MIN_VALUE;
        int low = Integer.MAX_VALUE;
        double far = SPRING_MAX_RADIUS * (1.0 + SPRING_WOBBLE) + springMaxGap() + SPRING_RIM;
        double prevOut = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            int o = base + i * SD_STRIDE;
            double dx = x - pools[o + SP_X];
            double dz = z - pools[o + SP_Z];
            double dSq = dx * dx + dz * dz;
            double edge = Double.POSITIVE_INFINITY;
            int level = (int) pools[o + SP_LEVEL];
            if (dSq < far * far) {
                double d = Math.sqrt(dSq);
                int bx = (int) pools[o + SP_X];
                int bz = (int) pools[o + SP_Z];
                double rw = springOutline(pools[o + SP_R], springPhase(bx, bz), d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
                if (d < rw) {
                    // Outlines are SPRING_GAP apart, so no other pool's water or rim competes here.
                    out[0] = level - (d < rw - 1.0 ? springDepth(bx, bz) : SPRING_MIN_DEPTH);
                    out[1] = level;
                    return SPRING_COL_WET;
                }
                edge = d - rw;
            }
            boolean saddle = i > 0 && prevOut + edge < pools[o - SD_STRIDE + SP_GAP] + SPRING_RIM;
            if (edge < SPRING_RIM) {
                kind = SPRING_COL_RIM;
                top = Math.max(top, level + 1);
                low = Math.min(low, level);
            }
            if (saddle) {
                // The nearer pool's rim, so the saddle meets each pool's own bank; within SPRING_RIM of the other
                // outline its rim rule above still takes the higher top.
                int prevLevel = (int) pools[o - SD_STRIDE + SP_LEVEL];
                kind = SPRING_COL_RIM;
                top = Math.max(top, (prevOut < edge ? prevLevel : level) + 1);
                low = Math.min(low, Math.min(prevLevel, level));
            }
            prevOut = edge;
        }
        if (kind == SPRING_COL_RIM) {
            out[0] = low;
            out[1] = top;
        }
        return kind;
    }

    /**
     * The spring chain's surface (dy) at column (x, z) over top, or NaN past every pool's reach. Inside an outline and
     * across its rim the bed is carved under the level (never raised); past the rim the ground is held between the fan's
     * floor (a block over the level for {@link #SPRING_BANK}, then falling) and cut (rising from a block over the level),
     * where a cut of any pool wins over a raise of another, so no higher pool's bank stands over a lower pool.
     */
    static double springShape(double[] pools, int base, int count, int altitude, int x, int z, double top) {
        boolean near = false;
        boolean carved = false;
        double carve = Double.POSITIVE_INFINITY;
        double hiMin = Double.POSITIVE_INFINITY;
        double loMax = Double.NEGATIVE_INFINITY;
        double prevEdge = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            int o = base + i * SD_STRIDE;
            double r = pools[o + SP_R];
            double dx = x - pools[o + SP_X];
            double dz = z - pools[o + SP_Z];
            double dSq = dx * dx + dz * dz;
            double reach = springPoolReach(r);
            double ld = pools[o + SP_LEVEL] - altitude;
            if (dSq >= reach * reach) {
                prevEdge = Double.POSITIVE_INFINITY;
                continue;
            }
            near = true;
            double d = Math.sqrt(dSq);
            int bx = (int) pools[o + SP_X];
            int bz = (int) pools[o + SP_Z];
            double rw = springOutline(r, springPhase(bx, bz), d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
            double edge = d - rw;
            double out = edge - SPRING_RIM;
            boolean saddle = i > 0 && edge >= 0.0 && prevEdge >= 0.0 && prevEdge + edge < pools[o - SD_STRIDE + SP_GAP] + SPRING_RIM;
            prevEdge = edge;
            if (saddle && out >= 0.0) {
                // The saddle between this pool and the last: rim ground, carved under the lower level like a rim's outer edge.
                carved = true;
                carve = Math.min(carve, Math.min(ld, pools[o - SD_STRIDE + SP_LEVEL] - altitude) - SPRING_RIM_CARVE);
                continue;
            }
            if (out < 0.0) {
                carved = true;
                double depth = d < rw ? Math.max(SPRING_EDGE_CARVE, springDepth(bx, bz) + 1.0)
                        : SPRING_RIM_CARVE + (SPRING_EDGE_CARVE - SPRING_RIM_CARVE) * (-out / SPRING_RIM);
                carve = Math.min(carve, ld - depth);
                continue;
            }
            if (out >= SPRING_REACH) {
                continue;
            }
            double lo = ld + 1.0 - SPRING_FAN_STEP * Math.max(0.0, out - SPRING_BANK);
            double hi = ld + 1.0 + POND_CUT_SLOPE * Math.min(out, POND_GENTLE_CUT)
                    + SPRING_FAN_STEP * Math.max(0.0, out - POND_GENTLE_CUT);
            loMax = Math.max(loMax, lo);
            hiMin = Math.min(hiMin, hi);
        }
        if (!near) {
            return Double.NaN;
        }
        if (carved) {
            return Math.min(Math.min(top, carve), hiMin);
        }
        if (loMax == Double.NEGATIVE_INFINITY) {
            return top;
        }
        return Math.min(hiMin, Math.max(loMax, top));
    }

    /** The spring water column at (x, z), or null: a pool column's sources over its bed, or a rim's dry floor patch. */
    private static CellularIslandDensityFunction.WaterColumn springWater(CellularIslandDensityFunction.IslandLayout l,
            double[] d, int x, int z, double wx, double wz) {
        if (!inSpringBounds(d, x, z, 0.0)) {
            return null;
        }
        int[] out = SPRING_SCRATCH.get();
        int kind = springColumnKind(d, SD_HEADER, (int) d[SD_POOLS], x, z, out);
        if (kind == SPRING_COL_WET) {
            return new CellularIslandDensityFunction.WaterColumn(out[0], out[1], false);
        }
        if (kind == SPRING_COL_RIM) {
            // Down to the deepest bed's own patch, so the rim stands on whatever the interpolated carve left.
            return new CellularIslandDensityFunction.WaterColumn(out[1], out[1] - 1, false,
                    out[0] - SPRING_MAX_DEPTH - CellularIslandDensityFunction.WaterColumn.FLOOR_PATCH_DEPTH,
                    CellularIslandDensityFunction.WaterColumn.NO_SPILL);
        }
        int low = springBankLevel(d, SD_HEADER, (int) d[SD_POOLS], x, z);
        if (low == Integer.MIN_VALUE) {
            return null;
        }
        double top = shapedTop(l, x, z, wx, wz);
        if (Double.isNaN(top)) {
            return null;
        }
        int patch = (int) Math.floor(l.altitude + top);
        return new CellularIslandDensityFunction.WaterColumn(patch, patch - 1, false,
                Math.min(patch, low) - SPRING_MAX_DEPTH - CellularIslandDensityFunction.WaterColumn.FLOOR_PATCH_DEPTH,
                CellularIslandDensityFunction.WaterColumn.NO_SPILL);
    }

    /**
     * For a dry column past every rim: the lowest level of the pools whose rim it lies within {@link #SPRING_PATCH_OUT}
     * of (its bank patch reaches under that pool's bed), or MIN_VALUE when it lies further from all of them.
     */
    private static int springBankLevel(double[] pools, int base, int count, int x, int z) {
        int low = Integer.MAX_VALUE;
        double far = SPRING_MAX_RADIUS * (1.0 + SPRING_WOBBLE) + SPRING_RIM + SPRING_PATCH_OUT;
        for (int i = 0; i < count; i++) {
            int o = base + i * SD_STRIDE;
            double dx = x - pools[o + SP_X];
            double dz = z - pools[o + SP_Z];
            double dSq = dx * dx + dz * dz;
            if (dSq >= far * far) {
                continue;
            }
            double d = Math.sqrt(dSq);
            double rw = springOutline(pools[o + SP_R], springPhase((int) pools[o + SP_X], (int) pools[o + SP_Z]),
                    d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
            if (d - rw - SPRING_RIM < SPRING_PATCH_OUT) {
                low = Math.min(low, (int) pools[o + SP_LEVEL]);
            }
        }
        return low == Integer.MAX_VALUE ? Integer.MIN_VALUE : low;
    }

    /** Builds a spring's data array from its pools (x, z, r, level per SD_STRIDE): bounds of its whole reach, then the pools. */
    static double[] springDataFor(double[] pools) {
        int count = pools.length / SD_STRIDE;
        double[] d = new double[SD_HEADER + pools.length];
        d[SD_MIN_X] = Double.MAX_VALUE;
        d[SD_MIN_Z] = Double.MAX_VALUE;
        d[SD_MAX_X] = -Double.MAX_VALUE;
        d[SD_MAX_Z] = -Double.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            int o = i * SD_STRIDE;
            double reach = springPoolReach(pools[o + SP_R]);
            d[SD_MIN_X] = Math.min(d[SD_MIN_X], pools[o + SP_X] - reach);
            d[SD_MIN_Z] = Math.min(d[SD_MIN_Z], pools[o + SP_Z] - reach);
            d[SD_MAX_X] = Math.max(d[SD_MAX_X], pools[o + SP_X] + reach);
            d[SD_MAX_Z] = Math.max(d[SD_MAX_Z], pools[o + SP_Z] + reach);
        }
        d[SD_POOLS] = count;
        System.arraycopy(pools, 0, d, SD_HEADER, pools.length);
        return d;
    }

    static double[] springData(double[] s, int o, double[][] paths) {
        return paths[(int) s[o + EXTRA_B]];
    }

    /** True when (x, z) lies in the spring's bounds (its whole reach) grown by margin. */
    private static boolean inSpringBounds(double[] d, int x, int z, double margin) {
        return x >= d[SD_MIN_X] - margin && x <= d[SD_MAX_X] + margin && z >= d[SD_MIN_Z] - margin && z <= d[SD_MAX_Z] + margin;
    }

    /** Block distance from a pool's centre to the end of its bank (rim plus the fan's held floor): what containment uses. */
    static double springBankRadius(double r) {
        return r * (1.0 + SPRING_WOBBLE) + SPRING_RIM + SPRING_BANK;
    }

    /** Block distance from a pool's centre at which all its shaping has ended. */
    static double springPoolReach(double r) {
        return r * (1.0 + SPRING_WOBBLE) + SPRING_RIM + SPRING_REACH;
    }

    private static double springPhase(int bx, int bz) {
        return columnHash(bx, bz, 0x3C6EF372FE94F82BL) * 256.0;
    }

    /** A pool's deepest bed under its level: 1 or 2, hashed from its centre column. */
    static int springDepth(int bx, int bz) {
        return columnHash(bx, bz, 0xA54FF53A5F1D36F1L) < 0.5 ? SPRING_MIN_DEPTH : SPRING_MAX_DEPTH;
    }

    /** A pool's outline radius toward the unit direction (cos, sin), in blocks: base radius r wobbled by up to {@link #SPRING_WOBBLE}. */
    static double springOutline(double r, double phase, double cos, double sin) {
        double n = CellularIslandDensityFunction.FastNoise.noise2D(cos * POND_WOBBLE_FREQ + phase,
                sin * POND_WOBBLE_FREQ + phase, SPRING_NOISE_SEED) / POND_NOISE_SPAN;
        return r * (1.0 + SPRING_WOBBLE * Math.max(-1.0, Math.min(1.0, n)));
    }

    /** Pool i's outline toward the unit direction, from a data array. */
    static double springOutline(double[] d, int i, double cos, double sin) {
        int o = SD_HEADER + i * SD_STRIDE;
        return springOutline(d[o + SP_R], springPhase((int) d[o + SP_X], (int) d[o + SP_Z]), cos, sin);
    }

    /** Block distance from column (x, z) to the nearest pool's bank edge ({@link #springBankRadius}); negative inside one. */
    static double springFootprintDistance(double[] d, int x, int z) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i < (int) d[SD_POOLS]; i++) {
            int o = SD_HEADER + i * SD_STRIDE;
            best = Math.min(best, Math.hypot(x - d[o + SP_X], z - d[o + SP_Z]) - springBankRadius(d[o + SP_R]));
        }
        return best;
    }

    /** True when a feature of the given reach at block column (bx, bz) would meet an earlier spring's reach, in blocks. */
    private static boolean springTooClose(Placer p, int bx, int bz, double reach) {
        double[] s = p.sites;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.SPRING.ordinal()) {
                continue;
            }
            double[] d = p.paths.get((int) s[o + EXTRA_B]);
            if (!inSpringBounds(d, bx, bz, reach)) {
                continue;
            }
            for (int i = 0; i < (int) d[SD_POOLS]; i++) {
                int q = SD_HEADER + i * SD_STRIDE;
                if (Math.hypot(bx - d[q + SP_X], bz - d[q + SP_Z]) < reach + springPoolReach(d[q + SP_R])) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 0 to 3 ponds per land island, each roll trying up to {@link #POND_TRIES} positions. A candidate is drawn
     * in warped space, moved onto its nearest column, and must then pass the shared rules with a radius covering
     * its whole shaping, and the terrain check in {@link #pondLevel}, which sets its water level.
     */
    private static void placePonds(Placer p, SplittableRandom rng) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        int rolls = rng.nextInt(POND_MAX_ROLL + 1);
        for (int i = 0; i < rolls; i++) {
            for (int t = 0; t < POND_TRIES; t++) {
                double r = POND_MIN_RADIUS + rng.nextDouble() * (POND_MAX_RADIUS - POND_MIN_RADIUS);
                double reach = pondReach(r);
                double a = rng.nextDouble() * (Math.PI * 2.0);
                double eff = p.effectiveRadius(Math.cos(a), Math.sin(a));
                // Draw only where the footprint can fit; the placer still checks it exactly.
                // The disc's far side meets the island edge where the outline is narrowest nearby, not at this angle.
                double cover = POND_TYPICAL_STRETCH * pondBankRadius(r) + 2.0;
                double nearMin = eff;
                for (int k = -4; k <= 4; k++) {
                    double b = a + k * 0.15;
                    nearMin = Math.min(nearMin, p.effectiveRadius(Math.cos(b), Math.sin(b)));
                }
                double maxNorm = Math.min(WATER_MAX_NORM, (FOOTPRINT_MAX_NORM * nearMin - cover) / eff);
                if (maxNorm <= WATER_MIN_NORM) {
                    continue;
                }
                double n = WATER_MIN_NORM + rng.nextDouble() * (maxNorm - WATER_MIN_NORM);
                double x = l.centerX + Math.cos(a) * n * eff;
                double z = l.centerZ + Math.sin(a) * n * eff;
                // Cheap rules first, before the unwarp.
                if (p.check(Type.POND, x, z, reach * 0.5, WATER_MIN_NORM, WATER_MAX_NORM, null) != null) {
                    continue;
                }
                long[] c = IslandLayout.unwarp(x, z);
                int bx = (int) c[0];
                int bz = (int) c[1];
                double wx = bx + IslandLayout.warpOffsetX(bx, bz);
                double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
                double radius = warpedCover(bx, bz, wx, wz, pondBankRadius(r));
                if (p.check(Type.POND, wx, wz, radius, WATER_MIN_NORM, WATER_MAX_NORM, null) != null) {
                    continue;
                }
                // springTooClose finds nothing while springs are placed after ponds; it guards the order.
                if (pondTooClose(p, bx, bz, reach) || gorgeTooClose(p, bx, bz, reach) || riverTooClose(p, bx, bz, reach)
                        || sinkholeTooClose(p, bx, bz, reach) || springTooClose(p, bx, bz, reach)
                        || touchesOtherIsland(l, bx, bz, wx, wz, warpedCover(bx, bz, wx, wz, reach), reach)) {
                    continue;
                }
                double level = pondLevel(p, bx, bz, r);
                if (Double.isNaN(level)) {
                    continue;
                }
                if (p.tryPlace(Type.POND, wx, wz, radius, WATER_MIN_NORM, WATER_MAX_NORM, level, bx, r, bz, null)) {
                    break;
                }
            }
        }
    }

    /** True when this pond's shaping would meet an earlier pond's: both reaches, in blocks, must stay apart. */
    private static boolean pondTooClose(Placer p, int bx, int bz, double reach) {
        double[] s = p.sites;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.POND.ordinal()) {
                continue;
            }
            double need = reach + pondReach(s[o + EXTRA_A]);
            double dx = bx - s[o + HEADING];
            double dz = bz - s[o + EXTRA_B];
            if (dx * dx + dz * dz < need * need) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when another island's body, satellites or islets cover any sampled column of the block disc of radius
     * reach around (bx, bz). Islands can overlap at different heights and a column holds one water column, so
     * ponds keep clear. Looks up layouts by cell only, never by column, so it is safe during a build.
     */
    private static boolean touchesOtherIsland(CellularIslandDensityFunction.IslandLayout l, int bx, int bz,
            double wx, double wz, double warpedRadius, double reach) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        int cellX = Math.floorDiv((int) wx, cellSize);
        int cellZ = Math.floorDiv((int) wz, cellSize);
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                CellularIslandDensityFunction.IslandLayout other = IslandLayout.layoutForCell(cellX + ox, cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (covers(other, l, bx, bz, wx, wz, warpedRadius, reach)) {
                    return true;
                }
            }
        }
        for (CellularIslandDensityFunction.IslandLayout other : IslandLayout.farLayoutsForCell(cellX, cellZ,
                cellSize, minAlt, maxAlt, minRad, maxRad)) {
            if (covers(other, l, bx, bz, wx, wz, warpedRadius, reach)) {
                return true;
            }
        }
        return false;
    }

    private static boolean covers(CellularIslandDensityFunction.IslandLayout other, CellularIslandDensityFunction.IslandLayout self,
            int bx, int bz, double wx, double wz, double warpedRadius, double reach) {
        if (other == null || other == self || (other.cellX == self.cellX && other.cellZ == self.cellZ)) {
            return false;
        }
        double far = IslandLayout.layoutSkipRadius(other) + warpedRadius;
        double dx = wx - other.centerX;
        double dz = wz - other.centerZ;
        if (dx * dx + dz * dz >= far * far) {
            return false;
        }
        // Rings every few blocks out to the reach, about 3 blocks apart along each ring.
        for (double rr = 0.0; rr <= reach + 2.0; rr += 3.0) {
            int n = Math.max(1, (int) Math.ceil(rr * Math.PI * 2.0 / 3.0));
            for (int i = 0; i < n; i++) {
                double a = i * (Math.PI * 2.0 / n);
                int px = (int) Math.round(bx + Math.cos(a) * rr);
                int pz = (int) Math.round(bz + Math.sin(a) * rr);
                if (IslandLayout.columnOnIslandOrExtra(other, px + IslandLayout.warpOffsetX(px, pz), pz + IslandLayout.warpOffsetZ(px, pz))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Block distance from a pond's centre to the end of its bank floor, whatever the outline does. */
    static double pondBankRadius(double r) {
        return r * (1.0 + POND_WOBBLE) + POND_SHORE_RING + POND_BANK;
    }

    /** Block distance from a pond's centre at which all its shaping has ended, whatever the outline does. */
    static double pondReach(double r) {
        return r * (1.0 + POND_WOBBLE) + POND_SHORE_RING + POND_REACH;
    }

    /** The largest warped distance from (wx, wz) to the block circle of radius reach around (bx, bz), plus slack. */
    private static double warpedCover(int bx, int bz, double wx, double wz, double reach) {
        double max = 0.0;
        for (int i = 0; i < CIRCLE_SAMPLES; i++) {
            double a = i * (Math.PI * 2.0 / CIRCLE_SAMPLES);
            int px = (int) Math.round(bx + Math.cos(a) * reach);
            int pz = (int) Math.round(bz + Math.sin(a) * reach);
            max = Math.max(max, Math.hypot(px + IslandLayout.warpOffsetX(px, pz) - wx, pz + IslandLayout.warpOffsetZ(px, pz) - wz));
        }
        // Rounding to whole columns and the gaps between samples.
        return max + 2.0;
    }

    /**
     * The pond's water level, or NaN when the ground there would need a tall dam or cut. The level is one block
     * under the lowest of {@link #POND_RIM_POINTS} rim points at {@link #POND_RIM} times the outline. Points are
     * offsets in blocks from the centre column, so one unwarp (the caller's) serves them all.
     */
    private static double pondLevel(Placer p, int bx, int bz, double r) {
        double phase = pondPhase(bx, bz);
        double level = rimLevel(p, bx, bz, r, phase);
        if (Double.isNaN(level) || !pondBankFits(p, bx, bz, r, phase, level, POND_REACH, POND_MAX_BANK_STEP)
                || !bedFits(p, bx, bz, r, phase, pondDepth(bx, bz), level)) {
            return Double.NaN;
        }
        return level;
    }

    /**
     * True when the pond's banks stay gentle: along {@link #POND_BANK_RAYS} rays from the shore ring out to the end
     * of the shaping (reach past the carve), the shaped ground ({@link #shapeFan}) never steps more than
     * {@link #POND_MAX_BANK_STEP} between samples a block apart, except where both samples are natural ground the
     * fan left alone. Natural ground still outside the fan at the reach shows up as a step at the last sample. The
     * ring's patch and the fan never stand more than {@link #FEATURE_MAX_FILL} over natural ground. Also for a
     * river's pool.
     */
    private static boolean pondBankFits(Placer p, int bx, int bz, double r, double phase, double level, double reach,
            double maxStep) {
        double ld = level - p.layout.altitude;
        for (int i = 0; i < POND_BANK_RAYS; i++) {
            double a = i * (Math.PI * 2.0 / POND_BANK_RAYS);
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double from = pondOutline(r, phase, cos, sin) + POND_SHORE_RING;
            double prev = ld + 1.0;
            double prevNatural = ld + 1.0;
            for (int out = -(int) POND_SHORE_RING; out <= (int) reach; out++) {
                double d = from + out;
                double t = p.baseTopAt(bx + cos * d, bz + sin * d);
                if (t == Double.NEGATIVE_INFINITY) {
                    return false;
                }
                if (out < 0) {
                    // The shore ring: its floor patch builds the bank at level + 1.
                    if (ld + 1.0 - t > FEATURE_MAX_FILL) {
                        return false;
                    }
                    continue;
                }
                double shaped = shapeFan(ld, out, t, reach, maxStep);
                if (shaped - t > FEATURE_MAX_FILL) {
                    return false;
                }
                double step = Math.abs(shaped - prev);
                // Natural ground left alone on both sides (a TerrainSteps ledge) is not ours to judge.
                if (step > maxStep + 1e-9 && !(shaped == t && prev == prevNatural)) {
                    return false;
                }
                prev = shaped;
                prevNatural = t;
            }
            // Between two rays: the fill only, over the ring and where the fan's floor holds the bank high.
            double b = a + Math.PI / POND_BANK_RAYS;
            double bc = Math.cos(b);
            double bs = Math.sin(b);
            double bfrom = pondOutline(r, phase, bc, bs) + POND_SHORE_RING;
            for (int out = -(int) POND_SHORE_RING; out <= (int) POND_BANK + 2; out++) {
                double d = bfrom + out;
                double t = p.baseTopAt(bx + bc * d, bz + bs * d);
                double built = out < 0 ? ld + 1.0 : shapeFan(ld, out, t, reach, maxStep);
                if (t == Double.NEGATIVE_INFINITY || built - t > FEATURE_MAX_FILL) {
                    return false;
                }
            }
        }
        return true;
    }

    /** One block under the lowest of {@link #POND_RIM_POINTS} rim points at {@link #POND_RIM} times the outline, or NaN off the island. */
    private static double rimLevel(Placer p, int bx, int bz, double r, double phase) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        double rimMin = Double.MAX_VALUE;
        for (int i = 0; i < POND_RIM_POINTS; i++) {
            double a = i * (Math.PI * 2.0 / POND_RIM_POINTS);
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double d = POND_RIM * pondOutline(r, phase, cos, sin);
            rimMin = Math.min(rimMin, l.altitude + p.baseTopAt(bx + cos * d, bz + sin * d));
        }
        if (rimMin == Double.NEGATIVE_INFINITY) {
            return Double.NaN;
        }
        return Math.floor(rimMin) - 1.0;
    }

    /** Inside, natural ground may dip a little under the bed but no further: deep holes would undercut the bank. */
    private static boolean bedFits(Placer p, int bx, int bz, double r, double phase, double depth, double level) {
        double ld = level - p.layout.altitude;
        for (int i = 0; i <= 12; i++) {
            double a = i * (Math.PI * 2.0 / 12);
            double f = i == 12 ? 0.0 : 0.5;
            double d = f * pondOutline(r, phase, Math.cos(a), Math.sin(a));
            if (p.baseTopAt(bx + Math.cos(a) * d, bz + Math.sin(a) * d) < ld - depth * (1.0 - f * f) - 2.0) {
                return false;
            }
        }
        return true;
    }

    // ---- pond shape ---------------------------------------------------------------------------------------

    /** Centre depth of a pond in [2, 5], hashed from its centre column. */
    static double pondDepth(double[] s, int o) {
        return pondDepth((int) s[o + HEADING], (int) s[o + EXTRA_B]);
    }

    private static double pondDepth(int bx, int bz) {
        return POND_MIN_DEPTH + columnHash(bx, bz, 0x9E3779B97F4A7C15L) * (POND_MAX_DEPTH - POND_MIN_DEPTH);
    }

    private static double pondPhase(int bx, int bz) {
        return columnHash(bx, bz, 0xC2B2AE3D27D4EB4FL) * 256.0;
    }

    /** A uniform value in [0, 1) from a column and a salt. */
    private static double columnHash(int x, int z, long salt) {
        long h = (x * 0x632BE59BD9B4E019L) ^ (z * 0x8CB92BA72F3D8DD7L) ^ salt;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }

    /**
     * Outline radius of a pond toward the unit direction (cos, sin), in blocks: the base radius wobbled by up to
     * {@link #POND_WOBBLE} with 2D noise read around a circle, so the outline closes on itself.
     */
    static double pondOutline(double[] s, int o, double cos, double sin) {
        return pondOutline(s[o + EXTRA_A], pondPhase((int) s[o + HEADING], (int) s[o + EXTRA_B]), cos, sin);
    }

    private static double pondOutline(double r, double phase, double cos, double sin) {
        double n = CellularIslandDensityFunction.FastNoise.noise2D(cos * POND_WOBBLE_FREQ + phase,
                sin * POND_WOBBLE_FREQ + phase, POND_NOISE_SEED) / POND_NOISE_SPAN;
        return r * (1.0 + POND_WOBBLE * Math.max(-1.0, Math.min(1.0, n)));
    }

    /**
     * The surface thickness at column (x, z) with ponds and rivers cut in, for {@link IslandSurface#top}. Out to
     * the end of a pond's shore ring the bed sits under the level by depth * (1 - (d/carve)^2), and at least
     * {@link #POND_EDGE_DEPTH} inside the outline, never above the natural ground. Past the carve the ground is
     * held in the fan of {@link #shapePondFan} out to {@link #POND_REACH}. Ponds work in block space (see the pond
     * constants) and read x and z; the warped point is there for features that live in warped space.
     */
    public static double surfaceAdjust(CellularIslandDensityFunction.IslandLayout l, int x, int z, double wx, double wz,
            double top) {
        return surfaceAdjust(l, x, z, wx, wz, top, Double.NaN, Double.NaN);
    }

    /**
     * {@link #surfaceAdjust} with the column's macro and top surface noises, which {@link IslandSurface#top} has
     * already computed for the natural surface (a gorge's floor and walls move with them). NaN: computed if needed.
     */
    static double surfaceAdjust(CellularIslandDensityFunction.IslandLayout l, int x, int z, double wx, double wz,
            double top, double macroNoise, double topNoise) {
        double[] s = sites(l);
        if (s.length == 0) {
            return top;
        }
        for (int o = 0; o < s.length; o += STRIDE) {
            int type = (int) s[o + TYPE];
            if (type == Type.GORGE.ordinal()) {
                // Every later feature keeps its reach clear of the gorge's (gorgeTooClose), so one feature shapes a column.
                double[] d = gorgeData(s, o, l.featurePaths);
                if (inGorgeBounds(d, x, z)) {
                    double shaped = gorgeTop(d, x, z, top, macroNoise, topNoise);
                    if (!Double.isNaN(shaped)) {
                        return shaped;
                    }
                }
                continue;
            }
            if (type == Type.RIVER.ordinal()) {
                double[] d = riverData(s, o, l.featurePaths);
                if (inRiverBounds(d, x, z)) {
                    double shaped = shapeRiverIfNear(d, l.altitude, x, z, top);
                    if (!Double.isNaN(shaped)) {
                        return shaped;
                    }
                }
                continue;
            }
            if (type == Type.SPRING.ordinal()) {
                // Ponds, tors and the earlier features keep their reaches clear of a spring's (springTooClose and the
                // spring's own keep-clear checks).
                double[] d = springData(s, o, l.featurePaths);
                if (inSpringBounds(d, x, z, 0.0)) {
                    double shaped = springShape(d, SD_HEADER, (int) d[SD_POOLS], l.altitude, x, z, top);
                    if (!Double.isNaN(shaped)) {
                        return shaped;
                    }
                }
                continue;
            }
            if (type == Type.SINKHOLE.ordinal()) {
                // Ponds and rivers keep their reaches clear of the lip (sinkholeTooClose, riverTooClose).
                double shaped = sinkholeTop(s, o, x, z, top);
                if (!Double.isNaN(shaped)) {
                    return shaped;
                }
                continue;
            }
            if (type != Type.POND.ordinal()) {
                continue;
            }
            double dx = x - s[o + HEADING];
            double dz = z - s[o + EXTRA_B];
            double dSq = dx * dx + dz * dz;
            double reach = pondReach(s[o + EXTRA_A]);
            if (dSq >= reach * reach) {
                continue;
            }
            // pondTooClose keeps whole reaches of different ponds apart, so no two ponds shape one column.
            return shapePond(s, o, l.altitude, dx, dz, Math.sqrt(dSq), top);
        }
        return top;
    }

    private static double shapePond(double[] s, int o, int altitude, double dx, double dz, double d, double top) {
        double cos = d > 1e-9 ? dx / d : 1.0;
        double sin = d > 1e-9 ? dz / d : 0.0;
        // The bed runs under the level to the ring's outer edge; the ring's floor patch makes the bank there. Water
        // keeps POND_EDGE_DEPTH right up to the outline, so interpolation toward the bank cannot lift the bed through it.
        double rw = pondOutline(s, o, cos, sin);
        double carve = rw + POND_SHORE_RING;
        double ld = s[o + LEVEL] - altitude;
        double out = d - carve;
        if (out < 0.0) {
            double f = d / carve;
            double edge = d < rw ? POND_EDGE_DEPTH : POND_EDGE_DEPTH * (carve - d) / POND_SHORE_RING;
            return Math.min(top, ld - Math.max(pondDepth(s, o) * (1.0 - f * f), edge));
        }
        return shapePondFan(ld, out, top);
    }

    /**
     * Pond ground out blocks past the carve: natural ground held between a floor and a cut that fan out from a
     * block over the level until they meet it. The floor stays put for {@link #POND_BANK}, then falls
     * {@link #POND_MAX_BANK_STEP} per block; the cut climbs {@link #POND_CUT_SLOPE} per block for
     * {@link #POND_GENTLE_CUT} blocks, then {@link #POND_MAX_BANK_STEP}. There is no fade: {@link #pondBankFits}
     * rejects a site whose natural ground at {@link #POND_REACH} still lies outside the fan.
     */
    static double shapePondFan(double ld, double out, double top) {
        return shapeFan(ld, out, top, POND_REACH, POND_MAX_BANK_STEP);
    }

    /**
     * The fan of {@link #shapePondFan}, ending reach blocks past the carve (river valleys and pools end sooner), its
     * floor falling and its cut climbing step blocks per block past their first blocks.
     */
    static double shapeFan(double ld, double out, double top, double reach, double step) {
        if (out >= reach) {
            return top;
        }
        double lo = ld + 1.0 - step * Math.max(0.0, out - POND_BANK);
        double hi = ld + 1.0 + POND_CUT_SLOPE * Math.min(out, POND_GENTLE_CUT)
                + step * Math.max(0.0, out - POND_GENTLE_CUT);
        return Math.max(lo, Math.min(hi, top));
    }

    /**
     * The pond or river water column here, or null. Columns inside a pond's outline (or a river's channel or pool)
     * hold water from their bed up to the level. Dry columns up to {@link #POND_SHORE_RING} past the shore get a
     * column whose bed is one block over the level: the carve lies under the level there, and noise fill lays its
     * floor patch under every water column, so the patch builds the bank column by column (rivers: out to
     * {@link #RIVER_BANK_RING}). A river's sill holds the upper water over stone a block under it, and its lip the
     * spill (see the river notes). Consulted before bowl and swamp water.
     */
    public static CellularIslandDensityFunction.WaterColumn waterColumn(CellularIslandDensityFunction.IslandLayout l,
            int x, int z, double wx, double wz) {
        double[] s = sites(l);
        if (s.length == 0) {
            return null;
        }
        for (int o = 0; o < s.length; o += STRIDE) {
            int type = (int) s[o + TYPE];
            if (type == Type.RIVER.ordinal()) {
                double[] d = riverData(s, o, l.featurePaths);
                if (inRiverBounds(d, x, z)) {
                    CellularIslandDensityFunction.WaterColumn w = riverWater(l, d, x, z, wx, wz);
                    if (w != null) {
                        return w;
                    }
                }
                continue;
            }
            if (type == Type.SPRING.ordinal()) {
                CellularIslandDensityFunction.WaterColumn w = springWater(l, springData(s, o, l.featurePaths), x, z, wx, wz);
                if (w != null) {
                    return w;
                }
                continue;
            }
            if (type == Type.SINKHOLE.ordinal()) {
                CellularIslandDensityFunction.WaterColumn w = sinkholeWater(s, o, x, z);
                if (w != null) {
                    return w;
                }
                continue;
            }
            if (type != Type.POND.ordinal()) {
                continue;
            }
            double dx = x - s[o + HEADING];
            double dz = z - s[o + EXTRA_B];
            double dSq = dx * dx + dz * dz;
            double reach = s[o + EXTRA_A] * (1.0 + POND_WOBBLE) + POND_SHORE_RING;
            if (dSq >= reach * reach) {
                continue;
            }
            double d = Math.sqrt(dSq);
            double rw = pondOutline(s, o, d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
            if (d - rw >= POND_SHORE_RING) {
                continue;
            }
            int level = (int) s[o + LEVEL];
            if (d >= rw) {
                // Shore ring: the carve lies under the level here, and the floor patch builds the bank at level + 1.
                return new CellularIslandDensityFunction.WaterColumn(level + 1, level, false);
            }
            double top = shapedTop(l, x, z, wx, wz);
            if (Double.isNaN(top)) {
                return null;
            }
            return new CellularIslandDensityFunction.WaterColumn(Math.min((int) Math.floor(l.altitude + top), level), level, false);
        }
        return null;
    }

    /** {@link IslandSurface#top} at the column, or NaN off the island body. */
    private static double shapedTop(CellularIslandDensityFunction.IslandLayout l, int x, int z, double wx, double wz) {
        double ldx = wx - l.centerX;
        double ldz = wz - l.centerZ;
        double dist = Math.sqrt(ldx * ldx + ldz * ldz);
        double angle = Math.atan2(ldz, ldx);
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, angle,
                ((l.cellHash >> 16) & 0xFF) * 0.025, ((l.cellHash >> 24) & 0xFF) * 0.025);
        if (dist >= eff) {
            return Double.NaN;
        }
        double normDist = dist / eff;
        return IslandSurface.top(l, x, z, wx, wz, normDist, angle, Math.cos(normDist * (Math.PI / 2.0)));
    }

    /**
     * Scale for the 3D detail noise at column (x, z), 1 being full noise: {@link #POND_DAMP} within
     * {@link #POND_DAMP_INNER} pond radii of a pond centre, ramping back to 1 at {@link #POND_DAMP_OUTER} radii.
     * Rivers: {@link #RIVER_DAMP} within half + {@link #RIVER_DAMP_REACH} of the path, back to 1 at the valley's
     * edge, and the pond rule around the terminal pool.
     */
    public static double noiseDamping(CellularIslandDensityFunction.IslandLayout l, int x, int z, double wx, double wz) {
        double[] s = sites(l);
        if (s.length == 0) {
            return 1.0;
        }
        double scale = 1.0;
        for (int o = 0; o < s.length; o += STRIDE) {
            int type = (int) s[o + TYPE];
            if (type == Type.RIVER.ordinal()) {
                double[] d = riverData(s, o, l.featurePaths);
                if (inRiverBounds(d, x, z)) {
                    scale = Math.min(scale, riverDamping(d, x, z));
                }
                continue;
            }
            if (type == Type.SPRING.ordinal()) {
                scale = Math.min(scale, springDamping(springData(s, o, l.featurePaths), x, z));
                continue;
            }
            if (type != Type.POND.ordinal()) {
                continue;
            }
            scale = Math.min(scale, basinDamping(s[o + EXTRA_A], x - s[o + HEADING], z - s[o + EXTRA_B]));
        }
        return scale;
    }

    /**
     * {@link IslandVolume}'s deep ramp at column (x, z): 1 over a pond's or a river's whole shaping (valley and pool)
     * and the corner columns around it, easing to 0 over {@link #POND_RAMP_FALLOFF} more blocks. Banks climb up to
     * {@link #POND_MAX_BANK_STEP} per block, so corner columns 4 apart differ by 6; without the ramp through the
     * middle of the column, density more than 8 blocks under the surface is not a distance, and interpolation turns
     * those slopes into 3- and 4-block steps.
     */
    public static double deepRamp(CellularIslandDensityFunction.IslandLayout l, int x, int z) {
        double[] s = sites(l);
        if (s.length == 0) {
            return 0.0;
        }
        double ramp = 0.0;
        for (int o = 0; o < s.length; o += STRIDE) {
            int type = (int) s[o + TYPE];
            if (type == Type.RIVER.ordinal() || type == Type.GORGE.ordinal()) {
                ramp = Math.max(ramp, type == Type.RIVER.ordinal() ? riverDeepRamp(riverData(s, o, l.featurePaths), x, z)
                        : gorgeDeepRamp(gorgeData(s, o, l.featurePaths), x, z));
                if (ramp >= 1.0) {
                    return 1.0;
                }
                continue;
            }
            if (type == Type.SPRING.ordinal()) {
                ramp = Math.max(ramp, springDeepRamp(springData(s, o, l.featurePaths), x, z));
                if (ramp >= 1.0) {
                    return 1.0;
                }
                continue;
            }
            if (type != Type.POND.ordinal() && type != Type.SINKHOLE.ordinal()) {
                continue;
            }
            double full = (type == Type.POND.ordinal() ? pondReach(s[o + EXTRA_A]) : sinkholeReach(s[o + EXTRA_A])) + POND_RAMP_CORNERS;
            double outer = full + POND_RAMP_FALLOFF;
            double dx = x - s[o + HEADING];
            double dz = z - s[o + EXTRA_B];
            double dSq = dx * dx + dz * dz;
            if (dSq >= outer * outer) {
                continue;
            }
            double d = Math.sqrt(dSq);
            if (d <= full) {
                return 1.0;
            }
            double t = (outer - d) / POND_RAMP_FALLOFF;
            ramp = Math.max(ramp, t * t * (3.0 - 2.0 * t));
        }
        return ramp;
    }

    /** {@link #deepRamp} for one river: its valley and pool reach plus the corners, easing off past them. */
    private static double riverDeepRamp(double[] d, int x, int z) {
        double margin = POND_RAMP_CORNERS + POND_RAMP_FALLOFF;
        if (x < d[RD_MIN_X] - margin || x > d[RD_MAX_X] + margin || z < d[RD_MIN_Z] - margin || z > d[RD_MAX_Z] + margin) {
            return 0.0;
        }
        double over = Math.min(riverNearest(d, x, z)[0] - riverReach(d),
                Math.hypot(x - d[RD_POOL_X], z - d[RD_POOL_Z]) - riverPoolReach(d)) - POND_RAMP_CORNERS;
        if (over <= 0.0) {
            return 1.0;
        }
        if (over >= POND_RAMP_FALLOFF) {
            return 0.0;
        }
        double t = (POND_RAMP_FALLOFF - over) / POND_RAMP_FALLOFF;
        return t * t * (3.0 - 2.0 * t);
    }

    /** {@link #deepRamp} for a spring chain: each pool's reach plus the corners, easing off past them. */
    private static double springDeepRamp(double[] d, int x, int z) {
        if (!inSpringBounds(d, x, z, POND_RAMP_CORNERS + POND_RAMP_FALLOFF)) {
            return 0.0;
        }
        double over = Double.MAX_VALUE;
        for (int i = 0; i < (int) d[SD_POOLS]; i++) {
            int o = SD_HEADER + i * SD_STRIDE;
            over = Math.min(over, Math.hypot(x - d[o + SP_X], z - d[o + SP_Z]) - springPoolReach(d[o + SP_R]));
        }
        over -= POND_RAMP_CORNERS;
        if (over <= 0.0) {
            return 1.0;
        }
        if (over >= POND_RAMP_FALLOFF) {
            return 0.0;
        }
        double t = (POND_RAMP_FALLOFF - over) / POND_RAMP_FALLOFF;
        return t * t * (3.0 - 2.0 * t);
    }

    /** {@link #noiseDamping} for a spring chain: {@link #SPRING_DAMP} within r + {@link #SPRING_DAMP_REACH} of a pool centre, back to 1 over {@link #SPRING_DAMP_FALLOFF}. */
    private static double springDamping(double[] d, int x, int z) {
        if (!inSpringBounds(d, x, z, 0.0)) {
            return 1.0;
        }
        double scale = 1.0;
        for (int i = 0; i < (int) d[SD_POOLS]; i++) {
            int o = SD_HEADER + i * SD_STRIDE;
            double out = Math.hypot(x - d[o + SP_X], z - d[o + SP_Z]) - d[o + SP_R] - SPRING_DAMP_REACH;
            double here = out <= 0.0 ? SPRING_DAMP : out >= SPRING_DAMP_FALLOFF ? 1.0
                    : SPRING_DAMP + (1.0 - SPRING_DAMP) * out / SPRING_DAMP_FALLOFF;
            scale = Math.min(scale, here);
        }
        return scale;
    }

    private static double basinDamping(double r, double dx, double dz) {
        double outer = POND_DAMP_OUTER * r;
        double dSq = dx * dx + dz * dz;
        if (dSq >= outer * outer) {
            return 1.0;
        }
        double inner = POND_DAMP_INNER * r;
        double d = Math.sqrt(dSq);
        return d <= inner ? POND_DAMP : POND_DAMP + (1.0 - POND_DAMP) * (d - inner) / (outer - inner);
    }

    // ---- rivers -------------------------------------------------------------------------------------------

    /**
     * Up to {@link #FEATURE_TRIES} paths on every eligible island (controller ruling: no 1-in-2 roll). A path is drawn in warped
     * space from a source near normDist 0.3 to a pool near 0.8, each vertex is unwarped once, and the levels come
     * from the ground along the block path (see {@link #riverLevels}).
     */
    private static void placeRivers(Placer p, SplittableRandom rng) {
        if (!eligible(Type.RIVER, p.layout)) {
            return;
        }
        for (int t = 0; t < FEATURE_TRIES; t++) {
            if (tryRiver(p, rng)) {
                return;
            }
        }
    }

    private static boolean tryRiver(Placer p, SplittableRandom rng) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        // Every draw up front, so a try always takes the same numbers whatever rejects it.
        double half = RIVER_MIN_HALF + rng.nextDouble() * (RIVER_MAX_HALF - RIVER_MIN_HALF);
        int segs = RIVER_MIN_SEGMENTS + rng.nextInt(RIVER_MAX_SEGMENTS - RIVER_MIN_SEGMENTS + 1);
        double a = rng.nextDouble() * (Math.PI * 2.0);
        double n0 = RIVER_SOURCE_MIN_NORM + rng.nextDouble() * (RIVER_SOURCE_MAX_NORM - RIVER_SOURCE_MIN_NORM);
        double nEnd = RIVER_END_MIN_NORM + rng.nextDouble() * (RIVER_END_MAX_NORM - RIVER_END_MIN_NORM);
        double poolR = RIVER_POOL_MIN_RADIUS + rng.nextDouble() * (RIVER_POOL_MAX_RADIUS - RIVER_POOL_MIN_RADIUS);
        double slant = (rng.nextDouble() * 2.0 - 1.0) * RIVER_START_SLANT;
        // One turn per segment after the first (the first leaves at the slant).
        double[] jitter = new double[RIVER_MAX_SEGMENTS - 1];
        for (int i = 0; i < jitter.length; i++) {
            jitter[i] = (rng.nextDouble() * 2.0 - 1.0) * RIVER_JITTER;
        }
        double depth = RIVER_MIN_DEPTH + (half - RIVER_MIN_HALF) / (RIVER_MAX_HALF - RIVER_MIN_HALF) * (RIVER_MAX_DEPTH - RIVER_MIN_DEPTH);

        // Path in warped space, where normDist is natural.
        double eff = p.effectiveRadius(Math.cos(a), Math.sin(a));
        double px = l.centerX + Math.cos(a) * n0 * eff;
        double pz = l.centerZ + Math.sin(a) * n0 * eff;
        // The pool's bank stays inside RIVER_POOL_MAX_NORM: pull the end in on narrow islands.
        double endEff = p.effectiveRadius(Math.cos(a + slant * 0.5), Math.sin(a + slant * 0.5));
        nEnd = Math.min(nEnd, RIVER_POOL_MAX_NORM - (riverPoolBank(poolR) * POND_TYPICAL_STRETCH + 1.0) / endEff);
        if (nEnd < RIVER_END_MIN_NORM - 0.04) {
            return false;
        }
        // Segments of at least about 9 blocks: fewer of them on small islands.
        segs = Math.max(RIVER_MIN_SEGMENTS, Math.min(segs, (int) ((nEnd - n0) * endEff / 9.0)));
        double[] warped = new double[(segs + 1) * 2];
        warped[0] = px;
        warped[1] = pz;
        double heading = a + slant;
        for (int i = 1; i <= segs; i++) {
            if (i > 1) {
                heading += jitter[i - 2];
            }
            double radial = Math.atan2(pz - l.centerZ, px - l.centerX);
            if (Math.abs(Math.IEEEremainder(heading - radial, Math.PI * 2.0)) > RIVER_MAX_OFF_RADIAL) {
                return false;
            }
            double target = n0 + (nEnd - n0) * i / segs;
            double hx = Math.cos(heading);
            double hz = Math.sin(heading);
            double len = 0.0;
            while (p.normDist(px + hx * len, pz + hz * len) < target) {
                len += 0.5;
                if (len > 400.0) {
                    return false;
                }
            }
            px += hx * len;
            pz += hz * len;
            warped[2 * i] = px;
            warped[2 * i + 1] = pz;
        }
        // Cheap rules first, before any unwarp.
        if (p.check(Type.RIVER, warped[0], warped[1], half, WATER_MIN_NORM, WATER_MAX_NORM, warped) != null) {
            return false;
        }
        // Vertices in blocks: each unwarped once.
        int n = segs + 1;
        double[] verts = new double[n * 3];
        double length = 0.0;
        for (int i = 0; i < n; i++) {
            long[] c = IslandLayout.unwarp(warped[2 * i], warped[2 * i + 1]);
            verts[3 * i] = c[0];
            verts[3 * i + 1] = c[1];
            if (i > 0) {
                double seg = Math.hypot(verts[3 * i] - verts[3 * i - 3], verts[3 * i + 1] - verts[3 * i - 2]);
                if (seg < 4.0) {
                    return false;
                }
                length += seg;
            }
            verts[3 * i + 2] = length;
        }
        // The pool's bank stays inside RIVER_POOL_MAX_NORM: slide the pool back along the last segment until it does.
        double poolBank = riverPoolBank(poolR);
        int poolX = (int) verts[3 * (n - 1)];
        int poolZ = (int) verts[3 * (n - 1) + 1];
        for (int slide = 0; !poolOnBody(p, poolX, poolZ, poolBank); slide++) {
            double ex = warped[2 * n - 2];
            double ez = warped[2 * n - 1];
            double bx = warped[2 * n - 4];
            double bz = warped[2 * n - 3];
            double len = Math.hypot(ex - bx, ez - bz);
            if (slide >= 8 || len < 8.0) {
                return false;
            }
            warped[2 * n - 2] = ex + (bx - ex) * 2.0 / len;
            warped[2 * n - 1] = ez + (bz - ez) * 2.0 / len;
            if (p.normDist(warped[2 * n - 2], warped[2 * n - 1]) < RIVER_END_MIN_NORM - 0.06) {
                return false;
            }
            long[] c = IslandLayout.unwarp(warped[2 * n - 2], warped[2 * n - 1]);
            poolX = (int) c[0];
            poolZ = (int) c[1];
            double seg = Math.hypot(poolX - verts[3 * n - 6], poolZ - verts[3 * n - 5]);
            if (seg < 4.0) {
                return false;
            }
            verts[3 * n - 3] = poolX;
            verts[3 * n - 2] = poolZ;
            verts[3 * n - 1] = verts[3 * n - 4] + seg;
            length = verts[3 * n - 1];
        }
        if (riverMeetsGorge(p, verts, half + RIVER_VALLEY, poolX, poolZ, riverPoolReach(poolR))) {
            return false;
        }
        double poolPhase = pondPhase(poolX, poolZ);
        double poolDepth = RIVER_MIN_DEPTH + columnHash(poolX, poolZ, 0x165667B19E3779F9L) * (RIVER_MAX_DEPTH - RIVER_MIN_DEPTH);
        if (length < RIVER_MIN_LENGTH) {
            return false;
        }
        double poolLevel = rimLevel(p, poolX, poolZ, poolR, poolPhase);
        if (Double.isNaN(poolLevel)) {
            return false;
        }
        double[] data = riverLevels(p, verts, half, depth, poolR, poolLevel);
        if (data == null && verts[5] >= RIVER_HEAD_TRIM + 6.0 && length - RIVER_HEAD_TRIM >= RIVER_MIN_LENGTH) {
            // Most misfits are at the head, where the valley would cut deepest: start the channel a little further down.
            double f = RIVER_HEAD_TRIM / verts[5];
            verts[0] = Math.round(verts[0] + (verts[3] - verts[0]) * f);
            verts[1] = Math.round(verts[1] + (verts[4] - verts[1]) * f);
            double first = Math.hypot(verts[3] - verts[0], verts[4] - verts[1]);
            double shift = verts[5] - first;
            for (int i = 1; i < n; i++) {
                verts[3 * i + 2] -= shift;
            }
            length = verts[3 * n - 1];
            data = riverLevels(p, verts, half, depth, poolR, poolLevel);
        }
        if (data == null) {
            return false;
        }
        data[RD_POOL_DEPTH] = poolDepth;
        if (!pondBankFits(p, poolX, poolZ, poolR, poolPhase, data[RD_POOL_LEVEL], RIVER_POOL_REACH, RIVER_MAX_BANK_STEP)
                || !bedFits(p, poolX, poolZ, poolR, poolPhase, poolDepth, data[RD_POOL_LEVEL])) {
            return false;
        }
        // The placer's warped view: dense forward-warped samples of the block path, and a radius covering the
        // channel plus bank around every sample and the pool's bank.
        int samples = Math.max(2, (int) Math.ceil(length / RIVER_GROUND_STEP) + 1);
        double[] core = new double[samples * 2];
        double radius = 0.0;
        for (int k = 0; k < samples; k++) {
            double[] at = pointAt(verts, length * k / (samples - 1));
            int bx = (int) Math.round(at[0]);
            int bz = (int) Math.round(at[1]);
            double wx = bx + IslandLayout.warpOffsetX(bx, bz);
            double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
            core[2 * k] = wx;
            core[2 * k + 1] = wz;
            radius = Math.max(radius, warpedCover(bx, bz, wx, wz, half + RIVER_BANK));
        }
        double pwx = poolX + IslandLayout.warpOffsetX(poolX, poolZ);
        double pwz = poolZ + IslandLayout.warpOffsetZ(poolX, poolZ);
        radius = Math.max(radius, warpedCover(poolX, poolZ, pwx, pwz, poolBank));
        int sx = (int) verts[0];
        int sz = (int) verts[1];
        double swx = sx + IslandLayout.warpOffsetX(sx, sz);
        double swz = sz + IslandLayout.warpOffsetZ(sx, sz);
        core[0] = swx;
        core[1] = swz;
        if (p.check(Type.RIVER, swx, swz, radius, WATER_MIN_NORM, WATER_MAX_NORM, core) != null) {
            return false;
        }
        if (riverTouchesOtherIsland(l, data, core, radius)) {
            return false;
        }
        if (!p.tryPlace(Type.RIVER, swx, swz, radius, WATER_MIN_NORM, WATER_MAX_NORM, data[RD_LEVEL0], half, 0, 0, core)) {
            return false;
        }
        p.attachData(data);
        return true;
    }

    /** True when every point of the pool's bank circle (blocks) lies inside {@link #RIVER_POOL_MAX_NORM}. */
    private static boolean poolOnBody(Placer p, int poolX, int poolZ, double poolBank) {
        for (int i = 0; i < 32; i++) {
            double b = i * (Math.PI * 2.0 / 32);
            int qx = (int) Math.round(poolX + Math.cos(b) * poolBank);
            int qz = (int) Math.round(poolZ + Math.sin(b) * poolBank);
            if (p.normDist(qx + IslandLayout.warpOffsetX(qx, qz), qz + IslandLayout.warpOffsetZ(qx, qz)) > RIVER_POOL_MAX_NORM) {
                return false;
            }
        }
        return true;
    }

    /** The point at arclength s along a block path packed as x, z, arclength triples. */
    private static double[] pointAt(double[] verts, double s) {
        int n = verts.length / 3;
        for (int i = 0; i + 1 < n; i++) {
            double s0 = verts[3 * i + 2];
            double s1 = verts[3 * i + 5];
            if (s <= s1 || i + 2 == n) {
                double f = s1 > s0 ? Math.max(0.0, Math.min(1.0, (s - s0) / (s1 - s0))) : 0.0;
                return new double[] {verts[3 * i] + (verts[3 * i + 3] - verts[3 * i]) * f,
                        verts[3 * i + 1] + (verts[3 * i + 4] - verts[3 * i + 1]) * f,
                        (verts[3 * i + 3] - verts[3 * i]) / Math.max(1e-9, s1 - s0),
                        (verts[3 * i + 4] - verts[3 * i + 1]) / Math.max(1e-9, s1 - s0)};
            }
        }
        return new double[] {verts[0], verts[1], 1.0, 0.0};
    }

    /**
     * Levels for a block path, packed into the river data array, or null when the ground does not suit. Ground
     * is sampled every {@link #RIVER_GROUND_STEP} blocks on the centre line and both banks. Reaches sit on a
     * {@link #RIVER_STEP_GRID} grid, each at most a block under its lowest ground and never rising downstream; the
     * last is the pool. {@link #stepLevels} then picks the levels: steps at least {@link #RIVER_SAMPLE} apart, none
     * near a bend (the nearest-point arclength jumps on its inner side) or the pool, each at most
     * {@link #RIVER_MAX_DROP}.
     */
    private static double[] riverLevels(Placer p, double[] verts, double half, double depth, double poolR, double poolRim) {
        int alt = p.layout.altitude;
        int n = verts.length / 3;
        double length = verts[3 * n - 1];
        // Reaches on a RIVER_STEP_GRID grid. A step may sit at a boundary clear of the source, of the pool (its sill
        // stays wholly outside the pool, so pool water only meets channel water at the pool's level) and of every
        // bend: on a bend's inner side the nearest-point arclength jumps from s_v - delta to s_v + delta for columns
        // delta / tan(turn / 2) from the path, which could step over a sill.
        double poolMax = poolR * (1.0 + POND_WOBBLE);
        double w = RIVER_SILL_WIDTH * 0.5;
        int reaches = Math.max(1, (int) Math.ceil(length / RIVER_STEP_GRID - 1e-9));
        double[] edges = new double[reaches + 1];
        boolean[] open = new boolean[reaches + 1];
        for (int e = 0; e <= reaches; e++) {
            double b = Math.min(length, e * RIVER_STEP_GRID);
            edges[e] = b;
            // Downstream, the lip reaches a block past the sill (it must not meet the pool), and the bank columns
            // beside the sill another block (they must read the upper level: no arclength jump at a bend).
            double past = w + 1.0;
            boolean clear = e > 0 && e < reaches && b - w > 0.5 && b + past < length - poolMax - 0.5;
            for (int i = 1; i + 1 < n && clear; i++) {
                double h1 = Math.atan2(verts[3 * i + 1] - verts[3 * i - 2], verts[3 * i] - verts[3 * i - 3]);
                double h2 = Math.atan2(verts[3 * i + 4] - verts[3 * i + 1], verts[3 * i + 3] - verts[3 * i]);
                double turn = Math.abs(Math.IEEEremainder(h2 - h1, Math.PI * 2.0));
                double delta = (half + RIVER_SHORE_RING + 1.0) * Math.tan(Math.min(turn, Math.toRadians(80)) * 0.5);
                double v = verts[3 * i + 2];
                clear = b < v ? v - b >= delta + past + 0.5 : b - v >= delta + w + 0.5;
            }
            open[e] = clear;
        }
        // Lowest ground per reach (a sill sits on the upper reach's ground too): centre line and both banks.
        double[] lowest = new double[reaches];
        Arrays.fill(lowest, Double.MAX_VALUE);
        int samples = (int) Math.ceil(length / RIVER_GROUND_STEP) + 1;
        double[] centre = new double[samples];
        double[] at = new double[samples];
        for (int k = 0; k < samples; k++) {
            double s = Math.min(length, k * RIVER_GROUND_STEP);
            at[k] = s;
            double[] pt = pointAt(verts, s);
            double nx = -pt[3];
            double nz = pt[2];
            double g = p.baseTopAt(pt[0], pt[1]);
            centre[k] = g;
            double off = half + 1.0;
            double low = Math.min(g, Math.min(p.baseTopAt(pt[0] + nx * off, pt[1] + nz * off), p.baseTopAt(pt[0] - nx * off, pt[1] - nz * off)));
            if (low == Double.NEGATIVE_INFINITY) {
                return null;
            }
            for (int r = 0; r < reaches; r++) {
                if (s >= edges[r] - 1.0 && s <= edges[r + 1] + w + 1.0) {
                    lowest[r] = Math.min(lowest[r], low);
                }
            }
        }
        // Each reach at most a block under its lowest ground, never rising downstream.
        int[] upper = new int[reaches];
        for (int r = 0; r < reaches; r++) {
            upper[r] = (int) Math.floor(alt + lowest[r]) - 1;
            if (r > 0) {
                upper[r] = Math.min(upper[r], upper[r - 1]);
            }
        }
        int pool = (int) Math.min(upper[reaches - 1], poolRim);
        int[] level = stepLevels(upper, open, pool);
        if (level == null) {
            return null;
        }
        int steps = 0;
        for (int r = 0; r + 1 < reaches; r++) {
            if (level[r] != level[r + 1]) {
                steps++;
            }
        }
        double[] data = new double[RD_HEADER + 3 * n + RD_STEP_STRIDE * steps];
        System.arraycopy(verts, 0, data, RD_HEADER, verts.length);
        int so = RD_HEADER + 3 * n;
        for (int r = 0; r + 1 < reaches; r++) {
            if (level[r] != level[r + 1]) {
                data[so++] = edges[r + 1];
                data[so++] = level[r + 1];
                data[so++] = w;
            }
        }
        double reach = Math.max(half + RIVER_VALLEY, riverPoolReach(poolR)) + 1.0;
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            minX = Math.min(minX, verts[3 * i]);
            minZ = Math.min(minZ, verts[3 * i + 1]);
            maxX = Math.max(maxX, verts[3 * i]);
            maxZ = Math.max(maxZ, verts[3 * i + 1]);
        }
        data[RD_MIN_X] = Math.floor(minX - reach);
        data[RD_MIN_Z] = Math.floor(minZ - reach);
        data[RD_MAX_X] = Math.ceil(maxX + reach);
        data[RD_MAX_Z] = Math.ceil(maxZ + reach);
        data[RD_HALF] = half;
        data[RD_DEPTH] = depth;
        data[RD_POOL_X] = verts[3 * (n - 1)];
        data[RD_POOL_Z] = verts[3 * (n - 1) + 1];
        data[RD_POOL_R] = poolR;
        data[RD_POOL_LEVEL] = pool;
        data[RD_VERTS] = n;
        data[RD_STEPS] = steps;
        data[RD_LEVEL0] = level[0];
        data[RD_LENGTH] = length;

        // The valley must suit the ground: the cut on the centre line stays moderate, and the banks stay gentle.
        for (int k = 0; k < samples; k++) {
            if (alt + centre[k] - riverLevelAt(data, at[k]) > RIVER_MAX_CUT) {
                return null;
            }
        }
        return riverBanksFit(p, verts, data, half, at) ? data : null;
    }

    /**
     * True when the valley's banks stay gentle (the pond rule of 5b): at every ground sample along the path, on rays
     * out either side from the carve (and backwards from the source), the fan ({@link #shapeFan}) never steps more
     * than {@link #RIVER_MAX_BANK_STEP} between samples a block apart, except between natural ground it left alone.
     * Natural ground the fan hasn't met by the valley's end shows up as a step at the last sample. The bank's
     * patch and the fan never stand more than {@link #FEATURE_MAX_FILL} over natural ground.
     */
    private static boolean riverBanksFit(Placer p, double[] verts, double[] data, double half, double[] at) {
        int alt = p.layout.altitude;
        double carve = half + RIVER_SHORE_RING;
        double reach = RIVER_VALLEY - RIVER_SHORE_RING;
        double patchOut = RIVER_BANK_RING - RIVER_SHORE_RING;
        // Ground samples every RIVER_GROUND_STEP, plus a block-spaced run through every step's lag, where the bank's
        // patch stands at the upper level.
        int steps = (int) data[RD_STEPS];
        int so = riverStepOffset(data);
        double length = data[RD_LENGTH];
        double[] all = Arrays.copyOf(at, at.length + steps * 4);
        int n = at.length;
        for (int j = 0; j < steps; j++) {
            for (int i = 0; i < 4; i++) {
                all[n++] = Math.min(length, data[so + RD_STEP_STRIDE * j] + i * (RIVER_BANK_LAG / 3.0));
            }
        }
        for (int k = 0; k < all.length; k++) {
            double ld = riverLevelAt(data, all[k]) - alt;
            double patch = Math.max(ld + 1.0, riverBankLevelAt(data, all[k]) - alt);
            double[] pt = pointAt(verts, all[k]);
            for (int ray = 0; ray < (k == 0 ? 3 : 2); ray++) {
                // Left, right, and (at the source) back along the path.
                double rx = ray == 0 ? -pt[3] : ray == 1 ? pt[3] : -pt[2];
                double rz = ray == 0 ? pt[2] : ray == 1 ? -pt[2] : -pt[3];
                double prev = ld + 1.0;
                double prevNatural = ld + 1.0;
                // A lag sample checks only the patch.
                int last = k < at.length ? (int) reach : (int) Math.ceil(patchOut) - 1;
                for (int out = -(int) RIVER_SHORE_RING; out <= last; out++) {
                    double g = p.baseTopAt(pt[0] + rx * (carve + out), pt[1] + rz * (carve + out));
                    if (g == Double.NEGATIVE_INFINITY) {
                        return false;
                    }
                    // The bank's floor patch, then the fan: neither more than FEATURE_MAX_FILL over natural ground.
                    if (out < patchOut && patch - g > FEATURE_MAX_FILL) {
                        return false;
                    }
                    if (out < 0 || k >= at.length) {
                        continue;
                    }
                    double shaped = shapeFan(ld, out, g, reach, RIVER_MAX_BANK_STEP);
                    if (shaped - g > FEATURE_MAX_FILL) {
                        return false;
                    }
                    if (Math.abs(shaped - prev) > RIVER_MAX_BANK_STEP + 1e-9 && !(shaped == g && prev == prevNatural)) {
                        return false;
                    }
                    prev = shaped;
                    prevNatural = g;
                }
            }
        }
        return true;
    }

    /**
     * Integer levels per reach: each at most upper[r], never rising, ending at pool, dropping only at open
     * boundaries and always by {@link #RIVER_MAX_DROP}. Among those, a small dynamic programme picks the one
     * that keeps every reach closest under its ground (squared cut) with the fewest steps. Two steps are at least
     * two reaches ({@link #RIVER_SAMPLE} blocks) apart. Null when no such levels exist.
     */
    private static int[] stepLevels(int[] upper, boolean[] open, int pool) {
        int m = upper.length;
        int top = upper[0];
        if (pool > upper[m - 1]) {
            return null;
        }
        int span = top - pool + 1;
        double inf = Double.MAX_VALUE / 4;
        // cost[r][l][c]: best cost of reaches r..m-1 with reach r at level pool + l; c = 1 when a step ends reach r.
        // c: the drop of the step ending reach r (0 when none); a step may not end reach r - 1 as well.
        double[][][] cost = new double[m][span][3];
        int[][][] next = new int[m][span][3];
        for (double[][] a : cost) {
            for (double[] b : a) {
                Arrays.fill(b, inf);
            }
        }
        cost[m - 1][0][0] = 0.0;
        for (int r = m - 2; r >= 0; r--) {
            for (int l = 0; l < span; l++) {
                if (pool + l > upper[r]) {
                    continue;
                }
                double cut = upper[r] - (pool + l);
                double here = cut * cut;
                for (int drop = 0; drop <= RIVER_MAX_DROP; drop += RIVER_MAX_DROP) {
                    int nl = l - drop;
                    if (nl < 0 || (drop > 0 && !open[r + 1])) {
                        continue;
                    }
                    for (int c = 0; c < 3; c++) {
                        double after = cost[r + 1][nl][c];
                        if (after >= inf) {
                            continue;
                        }
                        // Steps at least two grid cells (RIVER_SAMPLE blocks) apart: never a staircase of sills.
                        if (drop > 0 && c > 0) {
                            continue;
                        }
                        double total = here + after + (drop > 0 ? RIVER_STEP_COST : 0.0);
                        int cc = drop;
                        if (total < cost[r][l][cc]) {
                            cost[r][l][cc] = total;
                            next[r][l][cc] = nl * 3 + c;
                        }
                    }
                }
            }
        }
        double best = inf;
        int bl = -1;
        int bc = 0;
        for (int l = 0; l < span; l++) {
            for (int c = 0; c < 3; c++) {
                if (cost[0][l][c] < best) {
                    best = cost[0][l][c];
                    bl = l;
                    bc = c;
                }
            }
        }
        if (bl < 0) {
            return null;
        }
        int[] level = new int[m];
        int l = bl;
        int c = bc;
        for (int r = 0; r < m; r++) {
            level[r] = pool + l;
            if (r + 1 < m) {
                int nx = next[r][l][c];
                l = nx / 3;
                c = nx % 3;
            }
        }
        return level;
    }

    /** The river data array of the RIVER site at offset o. */
    static double[] riverData(double[] s, int o, double[][] paths) {
        return paths[(int) s[o + EXTRA_B]];
    }

    /** Doubles per step in a river data array: arclength, level after, sill half-width. */
    static final int RD_STEP_STRIDE = 3;

    /** Offset of the first step (arclength, level after, sill half-width) in a river data array. */
    static int riverStepOffset(double[] d) {
        return RD_HEADER + 3 * (int) d[RD_VERTS];
    }

    /**
     * Block distances from a river's pool centre, whatever the outline does: to the end of its bank floor, and to
     * where all its shaping has ended. The pool's carve runs {@link #RIVER_SHORE_RING} past its outline and its bank
     * starts there, as a pond's does; its shaping ends {@link #RIVER_POOL_REACH} past the carve.
     */
    static double riverPoolBank(double poolR) {
        // The pool is carved to its outline plus the ring like a pond, so it shares the pond's bank radius.
        return pondBankRadius(poolR);
    }

    /** Block distance from a pool's centre at which its shaping has ended (the pond rule with the pool's reach). */
    static double riverPoolReach(double poolR) {
        return poolR * (1.0 + POND_WOBBLE) + RIVER_SHORE_RING + RIVER_POOL_REACH;
    }

    static double riverPoolReach(double[] d) {
        return riverPoolReach(d[RD_POOL_R]);
    }

    /** Block distance from a river's path at which all its valley shaping has ended. */
    static double riverReach(double[] d) {
        return d[RD_HALF] + RIVER_VALLEY;
    }

    private static boolean inRiverBounds(double[] d, int x, int z) {
        return x >= d[RD_MIN_X] && x <= d[RD_MAX_X] && z >= d[RD_MIN_Z] && z <= d[RD_MAX_Z];
    }

    /** {block distance to the path, arclength of the nearest point}. Before the source the arclength is 0. */
    static double[] riverNearest(double[] d, int x, int z) {
        int n = (int) d[RD_VERTS];
        double best = Double.MAX_VALUE;
        double bestS = 0.0;
        for (int i = 0; i + 1 < n; i++) {
            int v = RD_HEADER + 3 * i;
            double ax = d[v];
            double az = d[v + 1];
            double vx = d[v + 3] - ax;
            double vz = d[v + 4] - az;
            double lenSq = vx * vx + vz * vz;
            double t = lenSq > 0 ? ((x - ax) * vx + (z - az) * vz) / lenSq : 0.0;
            t = Math.max(0.0, Math.min(1.0, t));
            double ex = x - (ax + vx * t);
            double ez = z - (az + vz * t);
            double dSq = ex * ex + ez * ez;
            if (dSq < best) {
                best = dSq;
                bestS = d[v + 2] + t * (d[v + 5] - d[v + 2]);
            }
        }
        return new double[] {Math.sqrt(best), bestS};
    }

    /** The water level at arclength s, outside sills: the source level less every step passed. */
    static int riverLevelAt(double[] d, double s) {
        int level = (int) d[RD_LEVEL0];
        int so = riverStepOffset(d);
        int steps = (int) d[RD_STEPS];
        for (int j = 0; j < steps && s >= d[so + RD_STEP_STRIDE * j]; j++) {
            level = (int) d[so + RD_STEP_STRIDE * j + 1];
        }
        return level;
    }

    /** The bank's level at arclength s: the upper level until {@link #RIVER_BANK_LAG} past each step. */
    static int riverBankLevelAt(double[] d, double s) {
        return riverLevelAt(d, s - RIVER_BANK_LAG);
    }

    /** The step whose sill covers arclength s, or -1. */
    private static int sillAt(double[] d, double s) {
        int so = riverStepOffset(d);
        int steps = (int) d[RD_STEPS];
        for (int j = 0; j < steps; j++) {
            if (Math.abs(s - d[so + RD_STEP_STRIDE * j]) < d[so + RD_STEP_STRIDE * j + 2]) {
                return j;
            }
        }
        return -1;
    }

    /**
     * The step whose lip channel column (x, z) at arclength s is: just past the step's sill and touching one of its
     * sill columns (4-neighbour), or -1. A 4-step moves the arclength by at most a block, so only columns less than
     * a block past the sill can touch it.
     */
    private static int lipStep(double[] d, int x, int z, double s) {
        int so = riverStepOffset(d);
        int steps = (int) d[RD_STEPS];
        for (int j = 0; j < steps; j++) {
            double sigma = d[so + RD_STEP_STRIDE * j];
            double w = d[so + RD_STEP_STRIDE * j + 2];
            if (s < sigma + w || s >= sigma + w + 1.0) {
                continue;
            }
            for (int k = 0; k < 4; k++) {
                int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0);
                int nz = z + (k == 2 ? 1 : k == 3 ? -1 : 0);
                double[] nn = riverNearest(d, nx, nz);
                double pdx = nx - d[RD_POOL_X];
                double pdz = nz - d[RD_POOL_Z];
                double dp = Math.sqrt(pdx * pdx + pdz * pdz);
                if (nn[0] < d[RD_HALF] && Math.abs(nn[1] - sigma) < w && dp >= poolOutline(d, pdx, pdz, dp)) {
                    return j;
                }
            }
        }
        return -1;
    }

    /** The level upstream of step j. */
    private static int levelAbove(double[] d, int j) {
        return j == 0 ? (int) d[RD_LEVEL0] : (int) d[riverStepOffset(d) + RD_STEP_STRIDE * (j - 1) + 1];
    }

    private static double poolOutline(double[] d, double dx, double dz, double dist) {
        return pondOutline(d[RD_POOL_R], pondPhase((int) d[RD_POOL_X], (int) d[RD_POOL_Z]),
                dist > 1e-9 ? dx / dist : 1.0, dist > 1e-9 ? dz / dist : 0.0);
    }

    /** Which part of the river column (x, z) belongs to: {@link #RIVER_NONE}, channel, sill, lip, pool or shore ring. */
    static int riverPart(double[] d, int x, int z) {
        if (!inRiverBounds(d, x, z)) {
            return RIVER_NONE;
        }
        double[] near = riverNearest(d, x, z);
        double pdx = x - d[RD_POOL_X];
        double pdz = z - d[RD_POOL_Z];
        double dp = Math.sqrt(pdx * pdx + pdz * pdz);
        double rw = poolOutline(d, pdx, pdz, dp);
        return riverPart(d, x, z, near[0], near[1], dp, rw);
    }

    private static int riverPart(double[] d, int x, int z, double dist, double s, double dp, double rw) {
        double half = d[RD_HALF];
        if (dp < rw) {
            return RIVER_POOL;
        }
        if (dist < half) {
            if (sillAt(d, s) >= 0) {
                return RIVER_SILL;
            }
            return lipStep(d, x, z, s) >= 0 ? RIVER_LIP : RIVER_CHANNEL;
        }
        if (dist - half < RIVER_BANK_RING || dp - rw < RIVER_BANK_RING) {
            return RIVER_SHORE;
        }
        return RIVER_NONE;
    }

    /**
     * Surface thickness with the river cut in. Terrain is interpolated from density corners 4 blocks apart, so
     * the carve is wider than the water: the bed parabola (depth * (1 - (d / carve)^2) under the level) runs out to
     * the shore ring's outer edge, about 1.5 under the level where the water ends. The shore ring's floor patch
     * then builds the bank at level + 1 column by column, so the water's edge follows the water columns, not the
     * corners. There is no sill in the carve (the sill is a floor patch); around a step the bed stays within the
     * sill's floor patch. Past the carve the ground is held in the pond fan ({@link #shapeFan}) out to half +
     * {@link #RIVER_VALLEY}. The pool is carved the same way around its outline, its bank the fan out to
     * {@link #RIVER_POOL_REACH}.
     */
    /**
     * The river's shaping at a column inside its bounding box, or NaN outside its reach: the box's corners lie well
     * off a bent path, where ponds may sit. riverTooClose keeps a pond's whole reach out of this reach, so one feature
     * shapes a column. Kept out of {@link #surfaceAdjust} so that hot method stays small enough to inline.
     */
    private static double shapeRiverIfNear(double[] d, int alt, int x, int z, double top) {
        double[] near = riverNearest(d, x, z);
        double pdx = x - d[RD_POOL_X];
        double pdz = z - d[RD_POOL_Z];
        double dp = Math.sqrt(pdx * pdx + pdz * pdz);
        if (near[0] >= riverReach(d) && dp >= riverPoolReach(d)) {
            return Double.NaN;
        }
        return shapeRiver(d, alt, near[0], near[1], pdx, pdz, dp, top);
    }

    private static double shapeRiver(double[] d, int alt, double dist, double s, double pdx, double pdz, double dp,
            double top) {
        double half = d[RD_HALF];
        double carve = half + RIVER_SHORE_RING;
        double poolCarve = poolOutline(d, pdx, pdz, dp) + RIVER_SHORE_RING;
        double ldPool = d[RD_POOL_LEVEL] - alt;
        boolean inPool = dp < poolCarve;
        boolean inChannel = dist < carve;
        if (inPool || inChannel) {
            double bed = Double.MAX_VALUE;
            if (inChannel) {
                double f = dist / carve;
                bed = riverLevelAt(d, s) - alt - d[RD_DEPTH] * (1.0 - f * f);
                bed = Math.max(bed, belowSillFloor(d, s) - alt);
            }
            if (inPool) {
                double f = dp / poolCarve;
                bed = Math.min(bed, ldPool - d[RD_POOL_DEPTH] * (1.0 - f * f));
            }
            return Math.min(top, bed);
        }
        // Pool bank first, so the channel's bank (never under the pool's) has the last word beside the channel. Both
        // are the pond fan: at most RIVER_MAX_BANK_STEP per block, with no fade (riverBanksFit and pondBankFits
        // reject ground the fan doesn't meet).
        double t = shapeFan(ldPool, dp - poolCarve, top, RIVER_POOL_REACH, RIVER_MAX_BANK_STEP);
        // The local level, not the bank's lagged one: interpolation would spread a higher valley floor over the lower
        // channel's edge just past a step. The ring's floor patch holds the lag column by column.
        return shapeFan(riverLevelAt(d, s) - alt, dist - carve, t, RIVER_VALLEY - RIVER_SHORE_RING, RIVER_MAX_BANK_STEP);
    }

    /**
     * The lowest bed allowed at arclength s: from a sill to {@link #RIVER_BELOW_SILL} past its step, three blocks
     * under the sill top (U - 1), so the sill's 4-block floor patch reaches the ground under it. Upstream the bed
     * is never deeper than that. Negative infinity elsewhere.
     */
    private static double belowSillFloor(double[] d, double s) {
        int so = riverStepOffset(d);
        int steps = (int) d[RD_STEPS];
        for (int j = 0; j < steps; j++) {
            double sigma = d[so + RD_STEP_STRIDE * j];
            if (s >= sigma - d[so + RD_STEP_STRIDE * j + 2] && s < sigma + RIVER_BELOW_SILL) {
                return levelAbove(d, j) - 1.0 - 3.0;
            }
        }
        return Double.NEGATIVE_INFINITY;
    }

    private static CellularIslandDensityFunction.WaterColumn riverWater(CellularIslandDensityFunction.IslandLayout l,
            double[] d, int x, int z, double wx, double wz) {
        double[] near = riverNearest(d, x, z);
        double pdx = x - d[RD_POOL_X];
        double pdz = z - d[RD_POOL_Z];
        double dp = Math.sqrt(pdx * pdx + pdz * pdz);
        double rw = poolOutline(d, pdx, pdz, dp);
        int part = riverPart(d, x, z, near[0], near[1], dp, rw);
        if (part == RIVER_NONE) {
            return null;
        }
        if (part == RIVER_SILL) {
            // Stone to a block under the upper level, the upper water over it.
            int upper = levelAbove(d, sillAt(d, near[1]));
            return new CellularIslandDensityFunction.WaterColumn(upper - 1, upper, false);
        }
        double top = shapedTop(l, x, z, wx, wz);
        if (Double.isNaN(top)) {
            return null;
        }
        int ground = (int) Math.floor(l.altitude + top);
        if (part == RIVER_POOL) {
            return new CellularIslandDensityFunction.WaterColumn(ground, (int) d[RD_POOL_LEVEL], false);
        }
        if (part == RIVER_CHANNEL) {
            return new CellularIslandDensityFunction.WaterColumn(ground, riverLevelAt(d, near[1]), false);
        }
        if (part == RIVER_LIP) {
            // The lower water, with the spill over it: falling water from the lower level up to the upper one.
            int upper = levelAbove(d, lipStep(d, x, z, near[1]));
            return new CellularIslandDensityFunction.WaterColumn(ground, riverLevelAt(d, near[1]), false,
                    ground - CellularIslandDensityFunction.WaterColumn.FLOOR_PATCH_DEPTH, upper);
        }
        // Shore ring: the carve lies under the level here, and the floor patch builds the bank at level + 1, down to
        // the deepest bed beside it (a ring column can take its ground from the channel's corners). Just past a step
        // the bank stands at the upper level instead (beside the sill's water and the spill at U): a block over the
        // upper bank before it and the lower one after it, so the bank steps down beside the cascade.
        int bank = Integer.MIN_VALUE;
        int level = Integer.MIN_VALUE;
        if (near[0] - d[RD_HALF] < RIVER_BANK_RING) {
            level = riverLevelAt(d, near[1]);
            bank = Math.max(level + 1, riverBankLevelAt(d, near[1]));
        }
        int low = level == Integer.MIN_VALUE ? Integer.MAX_VALUE : level;
        if (dp - rw < RIVER_BANK_RING) {
            int pool = (int) d[RD_POOL_LEVEL];
            bank = Math.max(bank, pool + 1);
            level = Math.max(level, pool);
            low = Math.min(low, pool);
        }
        return new CellularIslandDensityFunction.WaterColumn(bank, level, false,
                low - (int) Math.ceil(RIVER_MAX_DEPTH) - 1,
                CellularIslandDensityFunction.WaterColumn.NO_SPILL);
    }

    private static double riverDamping(double[] d, int x, int z) {
        double dist = riverNearest(d, x, z)[0];
        double half = d[RD_HALF];
        double inner = half + RIVER_DAMP_REACH;
        double outer = half + RIVER_VALLEY;
        double here = dist <= inner ? RIVER_DAMP : dist >= outer ? 1.0 : RIVER_DAMP + (1.0 - RIVER_DAMP) * (dist - inner) / (outer - inner);
        return Math.min(here, basinDamping(d[RD_POOL_R], x - d[RD_POOL_X], z - d[RD_POOL_Z]));
    }

    /** True when the river's channel plus bank, or its pool's bank, comes within reach blocks of the column. */
    private static boolean riverBankNear(double[] d, int x, int z, double reach) {
        if (Math.hypot(x - d[RD_POOL_X], z - d[RD_POOL_Z]) < riverPoolBank(d[RD_POOL_R]) + reach) {
            return true;
        }
        return riverNearest(d, x, z)[0] < d[RD_HALF] + RIVER_BANK + reach;
    }

    /** True when this pond's shaping would meet an earlier river's valley or pool, in blocks. */
    private static boolean riverTooClose(Placer p, int bx, int bz, double reach) {
        double[] s = p.sites;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.RIVER.ordinal()) {
                continue;
            }
            double[] d = p.paths.get((int) s[o + EXTRA_B]);
            if (Math.hypot(bx - d[RD_POOL_X], bz - d[RD_POOL_Z]) < reach + riverPoolReach(d)
                    || riverNearest(d, bx, bz)[0] < reach + riverReach(d)) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when any sampled column of the river's whole reach lies on another island's body, satellites or islets,
     * on this island's own satellites or islets, or on a land bridge: there the density merge could put another contribution's
     * ground over the water, and a column holds one water column. Cell lookups only, safe during a build.
     */
    private static boolean riverTouchesOtherIsland(CellularIslandDensityFunction.IslandLayout l, double[] d,
            double[] core, double radius) {
        // Warped box of the whole reach: the core grown by the radius and the valley at double stretch.
        double grow = radius + 2.0 * (RIVER_VALLEY + RIVER_POOL_REACH);
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (int i = 0; i + 1 < core.length; i += 2) {
            minX = Math.min(minX, core[i]);
            maxX = Math.max(maxX, core[i]);
            minZ = Math.min(minZ, core[i + 1]);
            maxZ = Math.max(maxZ, core[i + 1]);
        }
        minX -= grow;
        minZ -= grow;
        maxX += grow;
        maxZ += grow;
        ArrayList<CellularIslandDensityFunction.IslandLayout> others = new ArrayList<>();
        ArrayList<CellularIslandDensityFunction.IslandLayout[]> bridges = new ArrayList<>();
        neighbours(l, minX, minZ, maxX, maxZ, others, bridges);
        boolean ownIslets = l.islets.length > 0;
        if (others.isEmpty() && bridges.isEmpty() && !ownIslets) {
            return false;
        }
        // Columns every few blocks over the valley around the path and over the pool's reach.
        double half = d[RD_HALF];
        double valley = half + RIVER_VALLEY;
        double length = d[RD_LENGTH];
        double[] verts = Arrays.copyOfRange(d, RD_HEADER, RD_HEADER + 3 * (int) d[RD_VERTS]);
        for (double s = -valley; s <= length + valley; s += 3.0) {
            double[] pt = pointAt(verts, Math.max(0.0, Math.min(length, s)));
            double ex = s < 0 ? s : s > length ? s - length : 0.0;
            double bx0 = pt[0] + pt[2] * ex;
            double bz0 = pt[1] + pt[3] * ex;
            for (double off = -valley; off <= valley; off += 3.0) {
                if (blocked(l, others, bridges, bx0 - pt[3] * off, bz0 + pt[2] * off)) {
                    return true;
                }
            }
        }
        double poolReach = riverPoolReach(d);
        for (double rr = 0.0; rr <= poolReach + 2.0; rr += 3.0) {
            int m = Math.max(1, (int) Math.ceil(rr * Math.PI * 2.0 / 3.0));
            for (int i = 0; i < m; i++) {
                double b = i * (Math.PI * 2.0 / m);
                if (blocked(l, others, bridges, d[RD_POOL_X] + Math.cos(b) * rr, d[RD_POOL_Z] + Math.sin(b) * rr)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Fills others with the islands (by cell, never l itself) whose skip radius reaches the warped box, and bridges
     * with every land bridge among l and its neighbours. Cell lookups only, safe during a build.
     */
    private static void neighbours(CellularIslandDensityFunction.IslandLayout l, double minX, double minZ, double maxX,
            double maxZ, ArrayList<CellularIslandDensityFunction.IslandLayout> others,
            ArrayList<CellularIslandDensityFunction.IslandLayout[]> bridges) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        ArrayList<CellularIslandDensityFunction.IslandLayout> all = new ArrayList<>();
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                CellularIslandDensityFunction.IslandLayout other = IslandLayout.layoutForCell(l.cellX + ox, l.cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                addByCell(all, other);
            }
        }
        for (CellularIslandDensityFunction.IslandLayout other : IslandLayout.farLayoutsForCell(l.cellX, l.cellZ,
                cellSize, minAlt, maxAlt, minRad, maxRad)) {
            addByCell(all, other);
        }
        for (CellularIslandDensityFunction.IslandLayout other : all) {
            if (other == l || (other.cellX == l.cellX && other.cellZ == l.cellZ)) {
                continue;
            }
            double far = IslandLayout.layoutSkipRadius(other);
            double cx = Math.max(minX, Math.min(maxX, other.centerX));
            double cz = Math.max(minZ, Math.min(maxZ, other.centerZ));
            if (Math.hypot(cx - other.centerX, cz - other.centerZ) < far) {
                others.add(other);
            }
        }
        // The island itself by cell: a cached lookup may hand back another instance of the same layout.
        all.removeIf(o -> o.cellX == l.cellX && o.cellZ == l.cellZ);
        all.add(l);
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                if (IslandLayout.isLandBridge(all.get(i), all.get(j))) {
                    bridges.add(new CellularIslandDensityFunction.IslandLayout[] {all.get(i), all.get(j)});
                }
            }
        }
    }

    /** Adds a layout unless one for the same cell is already there (lookups may return different instances). */
    private static void addByCell(ArrayList<CellularIslandDensityFunction.IslandLayout> all,
            CellularIslandDensityFunction.IslandLayout layout) {
        if (layout == null) {
            return;
        }
        for (CellularIslandDensityFunction.IslandLayout o : all) {
            if (o.cellX == layout.cellX && o.cellZ == layout.cellZ) {
                return;
            }
        }
        all.add(layout);
    }

    private static boolean blocked(CellularIslandDensityFunction.IslandLayout l,
            ArrayList<CellularIslandDensityFunction.IslandLayout> others,
            ArrayList<CellularIslandDensityFunction.IslandLayout[]> bridges, double bx, double bz) {
        int px = (int) Math.round(bx);
        int pz = (int) Math.round(bz);
        double wx = px + IslandLayout.warpOffsetX(px, pz);
        double wz = pz + IslandLayout.warpOffsetZ(px, pz);
        if (IslandLayout.onIslet(l, wx, wz)) {
            return true;
        }
        // The island's own satellites are filled on any column past 1.1 base radii, and lobes reach further.
        if (IslandLayout.hasSatellites(l)) {
            double[] sats = l.satellites;
            for (int o = 0; o < sats.length; o += IslandLayout.SATELLITE_STRIDE) {
                double sdx = wx - sats[o];
                double sdz = wz - sats[o + 1];
                double rad = sats[o + 2] + 2.0;
                if (sdx * sdx + sdz * sdz < rad * rad) {
                    return true;
                }
            }
        }
        for (CellularIslandDensityFunction.IslandLayout o : others) {
            if (IslandLayout.columnOnIslandOrExtra(o, wx, wz)) {
                return true;
            }
        }
        for (CellularIslandDensityFunction.IslandLayout[] b : bridges) {
            if (IslandLayout.distanceToSegment(wx, wz, b[0].centerX, b[0].centerZ, b[1].centerX, b[1].centerZ)
                    <= IslandLayout.LAND_BRIDGE_HALF_WIDTH + 2.0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 0 to {@link #TOR_MAX_ROLL} tors per land island, each roll trying up to {@link #FEATURE_TRIES} positions. A tor
     * is a rock pile of block-precision ellipsoids ({@code IslandDecorFeature}); its site holds only the centre column
     * and a seed, in block space like a pond's: HEADING and EXTRA_B hold the column's x and z, EXTRA_A the shape seed
     * (an int), RADIUS the warped cover of {@link #TOR_REACH}. Tors only place blocks in decoration, so they take no
     * part in terrain shaping, water or the crash-site footprint ({@link #featureNear} ignores them). They keep
     * {@link #TOR_CLEAR} blocks clear of ponds, rivers, sinkholes and gorges, which measure their own reach.
     */
    private static void placeTors(Placer p, SplittableRandom rng) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        int rolls = rng.nextInt(TOR_MAX_ROLL + 1);
        for (int i = 0; i < rolls; i++) {
            for (int t = 0; t < FEATURE_TRIES; t++) {
                // Every draw up front, so a try always takes the same numbers whatever rejects it.
                double a = rng.nextDouble() * (Math.PI * 2.0);
                double u = rng.nextDouble();
                int seed = rng.nextInt();
                double eff = p.effectiveRadius(Math.cos(a), Math.sin(a));
                double cover = POND_TYPICAL_STRETCH * TOR_CLEAR + 2.0;
                double nearMin = eff;
                for (int k = -4; k <= 4; k++) {
                    double b = a + k * 0.15;
                    nearMin = Math.min(nearMin, p.effectiveRadius(Math.cos(b), Math.sin(b)));
                }
                double maxNorm = (FOOTPRINT_MAX_NORM * nearMin - cover) / eff;
                if (maxNorm <= 0.05) {
                    continue;
                }
                // Uniform over the ring's area, not bunched at the centre. A hanging shelf's zone is no place for one.
                double minNorm = IslandVolume.hasHangingShelf(l)
                        ? SHELF_NORM + (POND_TYPICAL_STRETCH * TOR_REACH + 2.0) / nearMin : 0.0;
                if (minNorm >= maxNorm) {
                    continue;
                }
                double n = Math.sqrt(minNorm * minNorm + u * (maxNorm * maxNorm - minNorm * minNorm));
                double x = l.centerX + Math.cos(a) * n * eff;
                double z = l.centerZ + Math.sin(a) * n * eff;
                if (p.check(Type.TOR, x, z, TOR_REACH * 0.5, 0.0, FOOTPRINT_MAX_NORM, null) != null) {
                    continue;
                }
                long[] c = IslandLayout.unwarp(x, z);
                int bx = (int) c[0];
                int bz = (int) c[1];
                double wx = bx + IslandLayout.warpOffsetX(bx, bz);
                double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
                double radius = warpedCover(bx, bz, wx, wz, TOR_REACH);
                if (p.check(Type.TOR, wx, wz, radius, 0.0, FOOTPRINT_MAX_NORM, null) != null) {
                    continue;
                }
                if (torTooClose(p, bx, bz) || gorgeTooClose(p, bx, bz, TOR_CLEAR) || pondTooClose(p, bx, bz, TOR_CLEAR)
                        || riverTooClose(p, bx, bz, TOR_CLEAR) || sinkholeTooClose(p, bx, bz, TOR_CLEAR)
                        || springTooClose(p, bx, bz, TOR_CLEAR)
                        || sinkholeTouchesOtherIsland(l, bx, bz, wx, wz, radius, TOR_CLEAR)) {
                    continue;
                }
                if (p.tryPlace(Type.TOR, wx, wz, radius, 0.0, FOOTPRINT_MAX_NORM, 0.0, bx, seed, bz, null)) {
                    break;
                }
            }
        }
    }

    /** True when an earlier tor's footprint, or the ring this one samples its ground from, would meet this one's. */
    private static boolean torTooClose(Placer p, int bx, int bz) {
        double[] s = p.sites;
        double need = 2.0 * TOR_CLEAR;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] == Type.TOR.ordinal() && Math.hypot(bx - s[o + HEADING], bz - s[o + EXTRA_B]) < need) {
                return true;
            }
        }
        return false;
    }

    // ---- decoration sites ---------------------------------------------------------------------------------

    /**
     * The decoration sites ({@link #isDecorType}) whose block footprint touches the chunk, as a flat array of site
     * records ({@link #STRIDE} each, a copy), or a shared empty array. A footprint is the centre column's block
     * position grown by {@link #TOR_REACH} and {@link #DECOR_PAD}. Cheap for the many chunks with none: a few cached
     * cell lookups and one distance test per island, and sites are built only for islands near the chunk. The layout
     * salt must already be bound for the level.
     */
    public static double[] sitesTouchingChunk(int chunkX, int chunkZ) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        IslandLayout.WarpedPoint w = IslandLayout.warpedPoint(minX + 8, minZ + 8, cellSize);
        double[] out = NO_SITES;
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                out = collectDecor(out, IslandLayout.layoutForCell(w.cellX + ox, w.cellZ + oz, cellSize, minAlt, maxAlt, minRad, maxRad),
                        minX, minZ);
            }
        }
        for (CellularIslandDensityFunction.IslandLayout far : IslandLayout.farLayoutsForCell(w.cellX, w.cellZ, cellSize,
                minAlt, maxAlt, minRad, maxRad)) {
            out = collectDecor(out, far, minX, minZ);
        }
        return out;
    }

    /** Appends the layout's decoration sites touching the chunk whose min corner is (minX, minZ) to out. */
    private static double[] collectDecor(double[] out, CellularIslandDensityFunction.IslandLayout l, int minX, int minZ) {
        if (l == null) {
            return out;
        }
        // The island's sites lie inside its warped footprint; the block position differs from it by at most the warp.
        double reach = IslandLayout.layoutSkipRadius(l) + IslandLayout.WARP_SLACK + DECOR_PAD + TOR_REACH + 16.0;
        double dx = minX + 8 - l.centerX;
        double dz = minZ + 8 - l.centerZ;
        if (dx * dx + dz * dz > reach * reach) {
            return out;
        }
        double[] s = sites(l);
        double grow = TOR_REACH + DECOR_PAD;
        for (int o = 0; o < s.length; o += STRIDE) {
            if (!isDecorType(Type.of(s[o + TYPE]))) {
                continue;
            }
            if ((int) s[o + TYPE] == Type.SPRING.ordinal()) {
                out = collectSpringPools(out, s, o, l.featurePaths, minX, minZ, grow);
                continue;
            }
            double bx = s[o + HEADING];
            double bz = s[o + EXTRA_B];
            if (bx < minX - grow || bx > minX + 15 + grow || bz < minZ - grow || bz > minZ + 15 + grow) {
                continue;
            }
            int at = out.length;
            out = Arrays.copyOf(out, at + STRIDE);
            System.arraycopy(s, o, out, at, STRIDE);
        }
        return out;
    }

    /**
     * A spring chain's pools as decoration records, one per pool whose centre column grown by grow touches the chunk:
     * TYPE SPRING, X, Z and RADIUS copied from the site, LEVEL the pool's level, HEADING and EXTRA_B its centre column,
     * EXTRA_A its base radius (unlike the site, whose EXTRA_A and EXTRA_B index its core and data).
     */
    private static double[] collectSpringPools(double[] out, double[] s, int o, double[][] paths, int minX, int minZ, double grow) {
        double[] d = springData(s, o, paths);
        for (int i = 0; i < (int) d[SD_POOLS]; i++) {
            int q = SD_HEADER + i * SD_STRIDE;
            double bx = d[q + SP_X];
            double bz = d[q + SP_Z];
            if (bx < minX - grow || bx > minX + 15 + grow || bz < minZ - grow || bz > minZ + 15 + grow) {
                continue;
            }
            int at = out.length;
            out = Arrays.copyOf(out, at + STRIDE);
            System.arraycopy(s, o, out, at, STRIDE);
            out[at + LEVEL] = d[q + SP_LEVEL];
            out[at + HEADING] = bx;
            out[at + EXTRA_A] = d[q + SP_R];
            out[at + EXTRA_B] = bz;
        }
        return out;
    }

    /**
     * True when column (x, z) is a spring rim (a dry rim or saddle column, whose floor patch stands a block over the
     * level it holds): the column whose top block the decoration turns to rim stone. The same classification as the
     * column's water ({@link #waterColumn}). A column lookup, so for decoration, never during a site build; the layout
     * salt must be bound.
     */
    public static boolean springRimAt(int x, int z) {
        CellularIslandDensityFunction.IslandLayout l = IslandLayout.layoutContaining(x, z);
        if (l == null) {
            return false;
        }
        double[] s = sites(l);
        int[] out = SPRING_SCRATCH.get();
        for (int o = 0; o < s.length; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.SPRING.ordinal()) {
                continue;
            }
            double[] d = springData(s, o, l.featurePaths);
            if (inSpringBounds(d, x, z, 0.0) && springColumnKind(d, SD_HEADER, (int) d[SD_POOLS], x, z, out) == SPRING_COL_RIM) {
                return true;
            }
        }
        return false;
    }

    /**
     * Site types the decoration feature places, all stored in block space (HEADING = x, EXTRA_B = z of the centre
     * column). Tasks 10 and 11 add their types here.
     */
    public static boolean isDecorType(Type t) {
        return t == Type.TOR || t == Type.SPRING;
    }

    /** Task 11: derived from the RIVER sites that reach the rim. */
    private static void placeWaterfalls(Placer p, SplittableRandom rng) {
    }

    // ---- column queries -----------------------------------------------------------------------------------

    /** True on any SINKHOLE, GORGE, SPRING, POND or RIVER footprint, padded by {@link #FEATURE_COLUMN_PAD}. */
    public static boolean isFeatureColumn(int x, int z) {
        return featureNear(x, z, FEATURE_COLUMN_PAD);
    }

    /**
     * True when a SINKHOLE, GORGE, SPRING, POND or RIVER footprint comes within reach blocks of the column: for a
     * thing of radius R centred here, pass R plus any margin. Bounding boxes reject far sites before any path math.
     * Ponds, sinkholes, rivers and gorges are measured in blocks, out to their banks (a river's pool too), lip, or a
     * gorge's whole reach along the stretch it cuts.
     */
    public static boolean featureNear(int x, int z, double reach) {
        CellularIslandDensityFunction.IslandLayout l = IslandLayout.layoutContaining(x, z);
        if (l == null) {
            return false;
        }
        double[] s = sites(l);
        if (s.length == 0) {
            return false;
        }
        // Read after the volatile features, so the footprints and paths written before it are visible.
        double[] fp = l.featureFootprints;
        if (fp == null || fp.length == 0) {
            return false;
        }
        IslandLayout.WarpedPoint w = IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double wx = w.wx;
        double wz = w.wz;
        double[][] paths = l.featurePaths;
        for (int f = 0; f < fp.length; f += FOOTPRINT_STRIDE) {
            int o = (int) fp[f + 5];
            if (Type.of(s[o + TYPE]) == Type.POND || Type.of(s[o + TYPE]) == Type.SINKHOLE) {
                if (x > fp[f] - reach && z > fp[f + 1] - reach && x < fp[f + 2] + reach && z < fp[f + 3] + reach
                        && Math.hypot(x - s[o + HEADING], z - s[o + EXTRA_B]) < fp[f + 4] + reach) {
                    return true;
                }
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.RIVER) {
                if (x > fp[f] - reach && z > fp[f + 1] - reach && x < fp[f + 2] + reach && z < fp[f + 3] + reach
                        && riverBankNear(riverData(s, o, paths), x, z, reach)) {
                    return true;
                }
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.GORGE) {
                if (x > fp[f] - reach && z > fp[f + 1] - reach && x < fp[f + 2] + reach && z < fp[f + 3] + reach
                        && gorgeActiveDistance(gorgeData(s, o, paths), x, z) < fp[f + 4] + reach) {
                    return true;
                }
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.SPRING) {
                if (x > fp[f] - reach && z > fp[f + 1] - reach && x < fp[f + 2] + reach && z < fp[f + 3] + reach
                        && springFootprintDistance(springData(s, o, paths), x, z) < reach) {
                    return true;
                }
                continue;
            }
            if (wx <= fp[f] - reach || wz <= fp[f + 1] - reach || wx >= fp[f + 2] + reach || wz >= fp[f + 3] + reach) {
                continue;
            }
            if (coreDistance(s, (int) fp[f + 5], paths, wx, wz) < fp[f + 4] + reach) {
                return true;
            }
        }
        return false;
    }

    /**
     * The nearest site of this type within cellRadius cells, as {block x, surface y, block z}, or null. The
     * surface is {@link IslandVolume#solidTopY} at the site's column. Distances are compared in warped space; only the winner is unwarped.
     * The layout salt must already be bound for the level being searched.
     */
    public static int[] nearest(Type t, int x, int z, int cellRadius) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        IslandLayout.WarpedPoint from = IslandLayout.warpedPoint(x, z, cellSize);
        double bestSq = Double.MAX_VALUE;
        double bestX = 0;
        double bestZ = 0;
        CellularIslandDensityFunction.IslandLayout bestLayout = null;
        for (int ox = -cellRadius; ox <= cellRadius; ox++) {
            for (int oz = -cellRadius; oz <= cellRadius; oz++) {
                CellularIslandDensityFunction.IslandLayout l = IslandLayout.layoutForCell(from.cellX + ox, from.cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (l == null) {
                    continue;
                }
                double[] s = sites(l);
                for (int o = 0; o < s.length; o += STRIDE) {
                    if ((int) s[o + TYPE] != t.ordinal()) {
                        continue;
                    }
                    double dx = s[o + X] - from.wx;
                    double dz = s[o + Z] - from.wz;
                    double dSq = dx * dx + dz * dz;
                    if (dSq < bestSq) {
                        bestSq = dSq;
                        bestX = s[o + X];
                        bestZ = s[o + Z];
                        bestLayout = l;
                    }
                }
            }
        }
        if (bestLayout == null) {
            return null;
        }
        long[] col = IslandLayout.unwarp(bestX, bestZ);
        int bx = (int) col[0];
        int bz = (int) col[1];
        int top = IslandVolume.solidTopY(bx, bz);
        int surface = top == Integer.MIN_VALUE ? bestLayout.altitude + 40 : top;
        return new int[] {bx, surface, bz};
    }

    /** Distance from (wx, wz) to the site's centre, or to its polyline for a path site. */
    private static double coreDistance(double[] s, int o, double[][] paths, double wx, double wz) {
        double[] path = pathOf(s, o, paths);
        if (path == null) {
            return Math.hypot(wx - s[o + X], wz - s[o + Z]);
        }
        return polylineDistance(path, wx, wz);
    }

    private static double[] pathOf(double[] s, int o, double[][] paths) {
        if (paths == null || !Type.of(s[o + TYPE]).hasPath()) {
            return null;
        }
        int i = (int) s[o + EXTRA_A];
        return i >= 0 && i < paths.length ? paths[i] : null;
    }

    static double polylineDistance(double[] path, double wx, double wz) {
        if (path.length == 2) {
            return Math.hypot(wx - path[0], wz - path[1]);
        }
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 3 < path.length; i += 2) {
            best = Math.min(best, IslandLayout.distanceToSegment(wx, wz, path[i], path[i + 1], path[i + 2], path[i + 3]));
        }
        return best;
    }

    /** Smallest distance between two polylines (a single point is a one-point polyline). */
    static double polylineGap(double[] a, double[] b) {
        if (a.length == 2) {
            return polylineDistance(b, a[0], a[1]);
        }
        if (b.length == 2) {
            return polylineDistance(a, b[0], b[1]);
        }
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 3 < a.length; i += 2) {
            for (int j = 0; j + 3 < b.length; j += 2) {
                best = Math.min(best, segmentGap(a[i], a[i + 1], a[i + 2], a[i + 3], b[j], b[j + 1], b[j + 2], b[j + 3]));
            }
        }
        return best;
    }

    private static double segmentGap(double ax, double az, double bx, double bz,
            double cx, double cz, double dx, double dz) {
        if (segmentsCross(ax, az, bx, bz, cx, cz, dx, dz)) {
            return 0.0;
        }
        return Math.min(
                Math.min(IslandLayout.distanceToSegment(ax, az, cx, cz, dx, dz), IslandLayout.distanceToSegment(bx, bz, cx, cz, dx, dz)),
                Math.min(IslandLayout.distanceToSegment(cx, cz, ax, az, bx, bz), IslandLayout.distanceToSegment(dx, dz, ax, az, bx, bz)));
    }

    private static boolean segmentsCross(double ax, double az, double bx, double bz,
            double cx, double cz, double dx, double dz) {
        double d1 = cross(cx, cz, dx, dz, ax, az);
        double d2 = cross(cx, cz, dx, dz, bx, bz);
        double d3 = cross(ax, az, bx, bz, cx, cz);
        double d4 = cross(ax, az, bx, bz, dx, dz);
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
    }

    private static double cross(double ax, double az, double bx, double bz, double px, double pz) {
        return (bx - ax) * (pz - az) - (bz - az) * (px - ax);
    }

    // ---- placement ----------------------------------------------------------------------------------------

    static Placer newPlacer(CellularIslandDensityFunction.IslandLayout l) {
        return new Placer(l);
    }

    /**
     * Collects accepted sites for one layout, applying every shared rule. Generators and the rule tests both
     * place through this, so the tests exercise the same code the terrain uses.
     */
    static final class Placer {
        final CellularIslandDensityFunction.IslandLayout layout;
        private final boolean bowl;
        private final boolean arch;
        private final boolean shelf;
        private final double phase1;
        private final double phase2;
        private final double headingX;
        private final double headingZ;
        /** Arch band along the heading, padded and widened to the smallest and largest effective radius. */
        private final double archAlongMin;
        private final double archAlongMax;
        /** Largest effective radius over all angles, for a cheap first pass on the shelf rule. */
        private final double maxEffective;
        private double[] sites = new double[STRIDE * 4];
        private int count;
        /** Each accepted site's core: its centre as a one-point polyline, or its path. */
        private final ArrayList<double[]> cores = new ArrayList<>();
        private final ArrayList<double[]> paths = new ArrayList<>(0);
        private Reject lastReject;

        Placer(CellularIslandDensityFunction.IslandLayout l) {
            this.layout = l;
            this.bowl = l.archetype < 0 || IslandLayout.isBowlArchetype(l.archetype);
            this.arch = !bowl && IslandVolume.hasThroughArch(l);
            this.shelf = !bowl && IslandVolume.hasHangingShelf(l);
            this.phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
            this.phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
            double heading = ((l.cellHash >> 20) & 255) * (Math.PI * 2.0 / 256.0);
            this.headingX = Math.cos(heading);
            this.headingZ = Math.sin(heading);
            double minMod = Double.MAX_VALUE;
            double maxMod = 0.0;
            if (!bowl) {
                for (int i = 0; i < 128; i++) {
                    double mod = IslandVolume.getShapeMod(l.archetype, i * (Math.PI * 2.0 / 128.0), phase1, phase2);
                    minMod = Math.min(minMod, mod);
                    maxMod = Math.max(maxMod, mod);
                }
            }
            // 1% either way covers the gaps between the 128 sampled angles.
            this.archAlongMin = ARCH_ALONG_MIN * l.baseRadius * minMod * 0.99 - ARCH_BAND_HALF_WIDTH;
            this.archAlongMax = ARCH_ALONG_MAX * l.baseRadius * maxMod * 1.01 + ARCH_BAND_HALF_WIDTH;
            this.maxEffective = l.baseRadius * maxMod * 1.01;
        }

        /**
         * Adds the site if every rule passes. The centre's normDist must lie in [minNorm, maxNorm]. A path site
         * passes its polyline (flat x, z pairs, x and z normally being one of its points) and gets the path's
         * index in extraA; radius is then the half-width along the whole path.
         */
        boolean tryPlace(Type type, double x, double z, double radius, double minNorm, double maxNorm,
                double level, double heading, double extraA, double extraB, double[] path) {
            lastReject = check(type, x, z, radius, minNorm, maxNorm, path);
            if (lastReject != null) {
                return false;
            }
            double[] core = path != null ? path.clone() : new double[] {x, z};
            if (path != null) {
                extraA = paths.size();
                paths.add(core);
            }
            if ((count + 1) * STRIDE > sites.length) {
                sites = Arrays.copyOf(sites, sites.length * 2);
            }
            int o = count * STRIDE;
            sites[o + TYPE] = type.ordinal();
            sites[o + X] = x;
            sites[o + Z] = z;
            sites[o + RADIUS] = radius;
            sites[o + LEVEL] = level;
            sites[o + HEADING] = heading;
            sites[o + EXTRA_A] = extraA;
            sites[o + EXTRA_B] = extraB;
            cores.add(core);
            count++;
            return true;
        }

        /**
         * Stores a data array (not a polyline) for the site just placed and puts its index in that site's extraB.
         * Rivers keep their block-space path and levels this way.
         */
        void attachData(double[] data) {
            sites[(count - 1) * STRIDE + EXTRA_B] = paths.size();
            paths.add(data);
        }

        /** Why the last {@link #tryPlace} failed, or null if it succeeded. */
        Reject lastReject() {
            return lastReject;
        }

        int count() {
            return count;
        }

        double[] sites() {
            return Arrays.copyOf(sites, count * STRIDE);
        }

        double[][] paths() {
            return paths.toArray(new double[0][]);
        }

        Reject check(Type type, double x, double z, double radius, double minNorm, double maxNorm, double[] path) {
            if (bowl) {
                return Reject.BOWL_ARCHETYPE;
            }
            if (arch && touchesArchBand(x, z, radius, path)) {
                return Reject.ARCH_BAND;
            }
            if (shelf && touchesShelf(x, z, radius, path)) {
                return Reject.SHELF_ZONE;
            }
            double n = normDist(x, z);
            if (n < minNorm || n > maxNorm) {
                return Reject.NORM_RANGE;
            }
            if (type != Type.WATERFALL && maxCircleNorm(x, z, radius) > FOOTPRINT_MAX_NORM) {
                return Reject.OUTSIDE_FOOTPRINT;
            }
            double[] core = path != null ? path : new double[] {x, z};
            for (int i = 0; i < count; i++) {
                Type other = Type.of(sites[i * STRIDE + TYPE]);
                if (riverAndItsFall(type, other) || (type == Type.TOR && other == Type.TOR)) {
                    // A tor's block footprint is exact and small; tors keep apart in blocks (torTooClose), not by the
                    // warped cover plus the gap, which would leave a small island room for one.
                    continue;
                }
                double need = radius + sites[i * STRIDE + RADIUS] + SITE_GAP;
                if (polylineGap(core, cores.get(i)) < need) {
                    return Reject.OVERLAP;
                }
            }
            return null;
        }

        /** A waterfall ledge sits on its river's mouth by design. */
        private static boolean riverAndItsFall(Type a, Type b) {
            return (a == Type.WATERFALL && b == Type.RIVER) || (a == Type.RIVER && b == Type.WATERFALL);
        }

        private double effectiveRadius(double dx, double dz) {
            return layout.baseRadius * IslandVolume.getShapeMod(layout.archetype, Math.atan2(dz, dx), phase1, phase2);
        }

        /**
         * {@link IslandSurface#baseTop} at the column nearest block point (x, z), or negative infinity off the
         * island body. Reads only noise, never column caches, so it is safe during a build.
         */
        double baseTopAt(double x, double z) {
            int bx = (int) Math.floor(x + 0.5);
            int bz = (int) Math.floor(z + 0.5);
            double wx = bx + IslandLayout.warpOffsetX(bx, bz);
            double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
            double dx = wx - layout.centerX;
            double dz = wz - layout.centerZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            double angle = Math.atan2(dz, dx);
            double eff = layout.baseRadius * IslandVolume.getShapeMod(layout.archetype, angle, phase1, phase2);
            if (dist >= eff) {
                return Double.NEGATIVE_INFINITY;
            }
            double n = dist / eff;
            return IslandSurface.baseTop(layout, bx, bz, wx, wz, n, angle, Math.cos(n * (Math.PI / 2.0)));
        }

        /**
         * The underside's depth under the altitude at the column nearest block point (x, z): {@link IslandVolume#bottomBase}
         * without spires, less the most the detail noise can lift it. Negative infinity off the island body. Noise
         * only, safe during a build.
         */
        double undersideAt(double x, double z) {
            int bx = (int) Math.floor(x + 0.5);
            int bz = (int) Math.floor(z + 0.5);
            double wx = bx + IslandLayout.warpOffsetX(bx, bz);
            double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
            double dx = wx - layout.centerX;
            double dz = wz - layout.centerZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            double eff = layout.baseRadius * IslandVolume.getShapeMod(layout.archetype, Math.atan2(dz, dx), phase1, phase2);
            if (dist >= eff) {
                return Double.NEGATIVE_INFINITY;
            }
            double smooth = Math.cos(dist / eff * (Math.PI / 2.0));
            return IslandVolume.bottomBase(layout, smooth, IslandVolume.surfaceNoise2D(bx, bz)) - IslandVolume.DETAIL_NOISE * smooth;
        }

        double normDist(double x, double z) {
            double dx = x - layout.centerX;
            double dz = z - layout.centerZ;
            return Math.sqrt(dx * dx + dz * dz) / effectiveRadius(dx, dz);
        }

        /** Along any ray from the centre, the disc's farthest point is on its edge, so the edge bounds normDist. */
        private double maxCircleNorm(double x, double z, double radius) {
            double r = radius + CIRCLE_SLACK;
            double max = 0.0;
            // At least one sample per 2 blocks of edge, so wide sites cannot slip past a lobe between samples.
            int samples = Math.max(CIRCLE_SAMPLES, (int) Math.ceil(r * Math.PI));
            for (int i = 0; i < samples; i++) {
                double a = i * (Math.PI * 2.0 / samples);
                max = Math.max(max, normDist(x + Math.cos(a) * r, z + Math.sin(a) * r));
            }
            return max;
        }

        /** The disc's nearest point to the centre is on its edge, unless the disc covers the centre. */
        private boolean discInShelf(double x, double z, double radius) {
            double r = radius + CIRCLE_SLACK;
            double d = Math.hypot(x - layout.centerX, z - layout.centerZ);
            if (d <= r) {
                return true;
            }
            if (d - r >= SHELF_NORM * maxEffective) {
                return false;
            }
            for (int i = 0; i < CIRCLE_SAMPLES; i++) {
                double a = i * (Math.PI * 2.0 / CIRCLE_SAMPLES);
                if (normDist(x + Math.cos(a) * r, z + Math.sin(a) * r) < SHELF_NORM) {
                    return true;
                }
            }
            return false;
        }

        private boolean touchesShelf(double x, double z, double radius, double[] path) {
            if (path == null) {
                return discInShelf(x, z, radius);
            }
            return anyPathSample(path, radius, this::discInShelf);
        }

        /**
         * The arch band as a rectangle in heading coordinates: within {@link #ARCH_BAND_HALF_WIDTH} of the heading
         * line, over the arch's along span on either side of the centre, widened to cover every effective radius.
         */
        private boolean discInArchBand(double x, double z, double radius) {
            double dx = x - layout.centerX;
            double dz = z - layout.centerZ;
            double along = Math.abs(dx * headingX + dz * headingZ);
            double perp = Math.abs(-dx * headingZ + dz * headingX);
            double ga = Math.max(0.0, Math.max(archAlongMin - along, along - archAlongMax));
            double gp = Math.max(0.0, perp - ARCH_BAND_HALF_WIDTH);
            return ga * ga + gp * gp < radius * radius || (ga == 0.0 && gp == 0.0);
        }

        private boolean touchesArchBand(double x, double z, double radius, double[] path) {
            if (path == null) {
                return discInArchBand(x, z, radius);
            }
            // Samples are PATH_STEP apart, so pad by half a step to cover the gaps.
            return anyPathSample(path, radius + PATH_STEP * 0.5, this::discInArchBand);
        }

        private interface DiscTest {
            boolean test(double x, double z, double radius);
        }

        private static boolean anyPathSample(double[] path, double radius, DiscTest test) {
            if (path.length == 2) {
                return test.test(path[0], path[1], radius);
            }
            for (int i = 0; i + 3 < path.length; i += 2) {
                double len = Math.hypot(path[i + 2] - path[i], path[i + 3] - path[i + 1]);
                int steps = Math.max(1, (int) Math.ceil(len / PATH_STEP));
                for (int s = 0; s <= steps; s++) {
                    double f = s / (double) steps;
                    if (test.test(path[i] + (path[i + 2] - path[i]) * f, path[i + 1] + (path[i + 3] - path[i + 1]) * f, radius)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
