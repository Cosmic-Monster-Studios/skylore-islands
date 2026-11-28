package com.skylore.islands.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.api.IslandsApi;
import com.skylore.islands.cutscene.ArrivalCutscene;
import com.skylore.islands.cutscene.TitleCutscene;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.ArchwayIsland;
import com.skylore.islands.worldgen.AtollIsland;
import com.skylore.islands.worldgen.CenoteIsland;
import com.skylore.islands.worldgen.ChainedIsland;
import com.skylore.islands.worldgen.IslandFeatures;
import com.skylore.islands.worldgen.IslandLayout;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.IslandType;
import com.skylore.islands.worldgen.IslandVolume;
import com.skylore.islands.worldgen.IslandWater;
import com.skylore.islands.worldgen.RootedIsland;
import com.skylore.islands.worldgen.StormcapIsland;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * {@code /skylore_islands debug feature <type>}: teleports the caller 20 blocks above the nearest island feature
 * of that type, so screenshot runs can find the same features every time.
 */
public final class TerrainDebugCommand {

    /** Blocks above the feature's surface the caller lands. */
    private static final int LIFT = 20;

    /** Cells searched around the caller for a typed island, which are rarer than a feature site. */
    static final int TYPE_SEARCH_CELLS = 40;

    /** Not a site type: volcanoes are whole islands, found by {@link Volcano#isVolcano}. */
    static final String VOLCANO = "volcano";

    private TerrainDebugCommand() {}

    /** The island type a name stands for ("shattered", "spire", ... "cascade"), or {@link IslandType#NONE}. */
    static int islandTypeOf(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            if (IslandType.name(type).equals(lower)) {
                return type;
            }
        }
        return IslandType.NONE;
    }

    static boolean isVolcanoName(String name) {
        return VOLCANO.equals(name.toLowerCase(Locale.ROOT));
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(SkyloreIslands.MOD_ID)
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("debug")
                        .then(Commands.literal("feature")
                                .then(Commands.argument("type", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                Stream.concat(Stream.of(VOLCANO), Stream.concat(islandTypeNames(), Arrays.stream(IslandFeatures.Type.values()).map(t -> t.name().toLowerCase(Locale.ROOT)))), builder))
                                        .executes(context -> feature(context.getSource(), StringArgumentType.getString(context, "type")))))));
    }

    private static int feature(CommandSourceStack source, String name) throws CommandSyntaxException {
        boolean volcano = isVolcanoName(name);
        int islandType = islandTypeOf(name);
        boolean wholeIsland = volcano || islandType != IslandType.NONE;
        IslandFeatures.Type type = null;
        if (!wholeIsland) {
            try {
                type = IslandFeatures.Type.valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                source.sendFailure(Component.literal("Unknown feature type " + name + ". Valid types: " + typeNames() + "."));
                return 0;
            }
        }
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.serverLevel();
        String refused = refusal(level.dimension(), IslandsApi.hasIslands(level)
                        && IslandScope.isIslandGenerator(level.getChunkSource().getGenerator()),
                ArrivalCutscene.busy(player) || TitleCutscene.active(player));
        if (refused != null) {
            source.sendFailure(Component.literal(refused));
            return 0;
        }
        int cells = IslandFeatures.NEAREST_CELLS;
        // The layout salt is thread-local worldgen state: bind it so the Nether searches its own islands, then
        // restore it so nothing else on this thread is affected.
        long previous = CellularIslandDensityFunction.layoutSalt();
        int[] hit;
        try {
            CellularIslandDensityFunction.bindFromLevel(level);
            hit = volcano ? findVolcano(player.getBlockX(), player.getBlockZ(), cells)
                    : islandType != IslandType.NONE ? findIslandOfType(islandType, player.getBlockX(), player.getBlockZ(), TYPE_SEARCH_CELLS)
                    : IslandFeatures.nearest(type, player.getBlockX(), player.getBlockZ(), cells);
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(previous);
        }
        if (hit == null) {
            source.sendFailure(Component.literal("No " + name + " within " + (islandType != IslandType.NONE ? TYPE_SEARCH_CELLS : cells) + " cells."));
            return 0;
        }
        int y = hit[1] + LIFT;
        player.teleportTo(level, hit[0] + 0.5, y, hit[2] + 0.5, player.getYRot(), 60.0F);
        source.sendSuccess(() -> Component.literal("Teleported above the nearest " + name + " at "
                + hit[0] + " " + y + " " + hit[2] + "."), false);
        return 1;
    }

    /**
     * The centre column of the island of this type nearest (in warped space) to the column, searching
     * {@code cellRadius} cells around it: {x, the highest block there, z}, or null when there is none. On a rooted
     * island the y is over the tree's canopy, on a stormcap over the spire; on an archway, whose centre column is in its
     * gap, the answer is the crown's top block, on a cenote, whose centre column is over its pit, the lip's top block
     * at the head of the ledge, on an atoll, whose centre column is over its hole, a bank's top block on the ring, and
     * on a chained island, whose centre column may be over a slot, the first chain's ring bolt's plate beside the ring.
     * The layout salt must already be bound.
     */
    static int[] findIslandOfType(int islandType, int x, int z, int cellRadius) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        IslandLayout.WarpedPoint from = IslandLayout.warpedPoint(x, z, cellSize);
        double bestSq = Double.MAX_VALUE;
        CellularIslandDensityFunction.IslandLayout best = null;
        for (int ox = -cellRadius; ox <= cellRadius; ox++) {
            for (int oz = -cellRadius; oz <= cellRadius; oz++) {
                CellularIslandDensityFunction.IslandLayout l = IslandLayout.layoutForCell(from.cellX + ox, from.cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (l == null || IslandType.of(l) != islandType) {
                    continue;
                }
                double dx = l.centerX - from.wx;
                double dz = l.centerZ - from.wz;
                double dSq = dx * dx + dz * dz;
                if (dSq < bestSq) {
                    bestSq = dSq;
                    best = l;
                }
            }
        }
        if (best == null) {
            return null;
        }
        if (islandType == IslandType.ARCHWAY) {
            return ArchwayIsland.crownTop(best);
        }
        if (islandType == IslandType.CENOTE) {
            return CenoteIsland.mouthTop(best);
        }
        if (islandType == IslandType.ATOLL) {
            return AtollIsland.ringTop(best);
        }
        if (islandType == IslandType.CHAINED) {
            int[] bolt = ChainedIsland.boltTop(best);
            if (bolt != null) {
                return bolt;
            }
        }
        long[] col = IslandLayout.unwarp(best.centerX, best.centerZ);
        int cx = (int) col[0];
        int cz = (int) col[1];
        int top = IslandVolume.solidTopY(cx, cz);
        int y = top == Integer.MIN_VALUE ? best.altitude : top;
        if (islandType == IslandType.ROOTED) {
            y = Math.max(y, RootedIsland.treeBox(best)[4] + 1);
        } else if (islandType == IslandType.STORMCAP) {
            y = Math.max(y, StormcapIsland.spireBox(best)[4] + 1);
        }
        return new int[] {cx, y, cz};
    }

    /**
     * The crater centre of the volcano nearest (in warped space) to the column, searching {@code cellRadius} cells
     * around it: {x, top of the ground there, z}, or null when there is none. The layout salt must already be bound.
     */
    static int[] findVolcano(int x, int z, int cellRadius) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        IslandLayout.WarpedPoint from = IslandLayout.warpedPoint(x, z, cellSize);
        double bestSq = Double.MAX_VALUE;
        CellularIslandDensityFunction.IslandLayout best = null;
        for (int ox = -cellRadius; ox <= cellRadius; ox++) {
            for (int oz = -cellRadius; oz <= cellRadius; oz++) {
                CellularIslandDensityFunction.IslandLayout l = IslandLayout.layoutForCell(from.cellX + ox, from.cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (l == null || !Volcano.isVolcano(l)) {
                    continue;
                }
                double dx = l.centerX - from.wx;
                double dz = l.centerZ - from.wz;
                double dSq = dx * dx + dz * dz;
                if (dSq < bestSq) {
                    bestSq = dSq;
                    best = l;
                }
            }
        }
        if (best == null) {
            return null;
        }
        long[] col = IslandLayout.unwarp(best.centerX, best.centerZ);
        int cx = (int) col[0];
        int cz = (int) col[1];
        // The column the warp maps onto the centre can sit on dry crater floor, so look outward from it, ring by ring,
        // for the nearest column that holds the crater's lava, and hover over that.
        int reach = best.baseRadius / 3;
        for (int r = 0; r <= reach; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    CellularIslandDensityFunction.WaterColumn w = IslandWater.waterColumnAt(cx + dx, cz + dz);
                    if (w != null && w.lava && w.seabedY < w.waterLevel) {
                        return new int[] {cx + dx, w.waterLevel, cz + dz};
                    }
                }
            }
        }
        int top = IslandVolume.solidTopY(cx, cz);
        // No lava found: the crater floor is the highest ground nearer than the lava, a safe surface to hover over.
        int surface = Math.max(top == Integer.MIN_VALUE ? best.altitude : top, Volcano.lavaLevel(best));
        return new int[] {cx, surface, cz};
    }

    /**
     * Why the feature search can't run for a player in this dimension, or null when it can. Only the Overworld and the
     * Nether, generated by an island generator, have islands; anywhere else (the transit dimension, the End, a modded
     * dimension) the nearest-site search would read layouts that don't exist there and teleport to a bogus spot. During
     * the arrival or title cutscene the player sees the transit dimension while the server parks them over their
     * island, and the scene moves them again, so the search is refused then too.
     */
    static String refusal(ResourceKey<Level> dimension, boolean islandGenerator, boolean inCutscene) {
        if (!islandGenerator) {
            return "There are no Skylore islands in " + dimension.location()
                    + "; feature search only works in the Overworld and the Nether.";
        }
        if (inCutscene) {
            return "Feature search is not available during the arrival or title cutscene.";
        }
        return null;
    }

    private static Stream<String> islandTypeNames() {
        return IntStream.rangeClosed(IslandType.SHATTERED, IslandType.LAST).mapToObj(IslandType::name);
    }

    static String typeNames() {
        return Stream.concat(Arrays.stream(IslandFeatures.Type.values()).map(t -> t.name().toLowerCase(Locale.ROOT)),
                        Stream.concat(Stream.of(VOLCANO), islandTypeNames()))
                .collect(Collectors.joining(", "));
    }
}
