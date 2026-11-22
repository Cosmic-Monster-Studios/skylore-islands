package com.skylore.islands.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.api.IslandsApi;
import com.skylore.islands.worldgen.IslandFeatures;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * {@code /skylore_islands debug feature <type>}: teleports the caller 20 blocks above the nearest island feature
 * of that type, so screenshot runs can find the same features every time.
 */
public final class TerrainDebugCommand {

    /** Blocks above the feature's surface the caller lands. */
    private static final int LIFT = 20;

    private TerrainDebugCommand() {}

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(SkyloreIslands.MOD_ID)
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("debug")
                        .then(Commands.literal("feature")
                                .then(Commands.argument("type", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                Arrays.stream(IslandFeatures.Type.values()).map(t -> t.name().toLowerCase(Locale.ROOT)), builder))
                                        .executes(context -> feature(context.getSource(), StringArgumentType.getString(context, "type")))))));
    }

    private static int feature(CommandSourceStack source, String name) throws CommandSyntaxException {
        IslandFeatures.Type type;
        try {
            type = IslandFeatures.Type.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("Unknown feature type " + name + ". Valid types: " + typeNames() + "."));
            return 0;
        }
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.serverLevel();
        if (!IslandsApi.hasIslands(level)) {
            source.sendFailure(Component.literal("This dimension has no Skylore islands."));
            return 0;
        }
        int cells = IslandFeatures.NEAREST_CELLS;
        // The layout salt is thread-local worldgen state: bind it so the Nether searches its own islands, then
        // restore it so nothing else on this thread is affected.
        long previous = CellularIslandDensityFunction.layoutSalt();
        int[] hit;
        try {
            CellularIslandDensityFunction.bindFromLevel(level);
            hit = IslandFeatures.nearest(type, player.getBlockX(), player.getBlockZ(), cells);
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(previous);
        }
        if (hit == null) {
            source.sendFailure(Component.literal("No " + name + " within " + cells + " cells."));
            return 0;
        }
        int y = hit[1] + LIFT;
        player.teleportTo(level, hit[0] + 0.5, y, hit[2] + 0.5, player.getYRot(), 60.0F);
        source.sendSuccess(() -> Component.literal("Teleported above the nearest " + name + " at "
                + hit[0] + " " + y + " " + hit[2] + "."), false);
        return 1;
    }

    private static String typeNames() {
        return Arrays.stream(IslandFeatures.Type.values()).map(t -> t.name().toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(", "));
    }
}
