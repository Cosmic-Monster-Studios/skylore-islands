package com.skylore.islands.gameplay;

import com.skylore.islands.api.IslandsApi;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * If a player falls below the configured Y in the Overworld, put them back where they last stood on an island, with
 * slow falling and a short resistance buff. Someone who was far from there (gliding or flying) lands on the closest
 * island instead. Whatever they were riding comes along.
 */
public class VoidFallProtectionHandler {
    /** Columns tried around the middle of the island, on both axes. */
    private static final int[] OFFSETS = {0, -16, 16, -32, 32};
    /** Room left for trees above ground that only the generator has answered for. */
    private static final int CLEARANCE = 16;
    /** How far, measured flat, a fall may start from the last footing and still end there: about one island and the gap. */
    private static final int FOOTING_RANGE = 512;
    private static final int FOOTING_INTERVAL_TICKS = 20;
    /** The block above the ground the player last stood on, in their saved data. */
    private static final String FOOTING = "skylore_islands:last_footing";
    /** Players set down on an island that hadn't loaded yet, until it has. */
    private static final Set<UUID> LANDING = new HashSet<>();

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!SkyloreConfig.voidFallProtection()) {
            return;
        }
        if (player.level().dimension() != Level.OVERWORLD) {
            return;
        }
        if (player.isSpectator()) {
            return;
        }
        if (player.getY() < SkyloreConfig.voidFallRescueY()) {
            rescue(player);
            return;
        }
        if (LANDING.contains(player.getUUID())) {
            checkLanding(player);
        }
        // Without one (just after a rescue), every tick counts: nobody jumps again before it is noted.
        if (player.tickCount % FOOTING_INTERVAL_TICKS == 0 || !player.getPersistentData().contains(FOOTING)) {
            rememberFooting(player);
        }
    }

    /**
     * Notes the ground under the player, or under what they ride. Only an island's own ground counts, so not a bridge
     * or a platform over the void, and only a block of the world, so not the deck of a ship in the air.
     */
    private static void rememberFooting(ServerPlayer player) {
        Entity standing = player.getRootVehicle();
        if (!standing.onGround()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos ground = standing.getOnPos();
        if (isSolid(level, ground) && IslandsApi.isIslandColumn(level, ground.getX(), ground.getZ())) {
            player.getPersistentData().putLong(FOOTING, ground.above().asLong());
        }
    }

    /**
     * The last footing, once. If the ground there is gone by now, the player falls again, and that rescue takes them to
     * the closest island instead of sending them round in circles.
     */
    @Nullable
    private static BlockPos takeFooting(ServerPlayer player) {
        CompoundTag data = player.getPersistentData();
        if (!data.contains(FOOTING)) {
            return null;
        }
        BlockPos footing = BlockPos.of(data.getLong(FOOTING));
        data.remove(FOOTING);
        ServerLevel level = player.serverLevel();
        boolean loaded = level.getChunkSource().getChunkNow(footing.getX() >> 4, footing.getZ() >> 4) != null;
        return loaded && !isSolid(level, footing.below()) ? null : footing;
    }

    private static boolean isSolid(ServerLevel level, BlockPos pos) {
        return !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** The last footing when the fall started near it, otherwise the closest island. */
    static BlockPos rescueTarget(@Nullable BlockPos footing, int x, int z, Supplier<BlockPos> nearest) {
        if (footing != null) {
            long dx = footing.getX() - x;
            long dz = footing.getZ() - z;
            if (dx * dx + dz * dz <= (long) FOOTING_RANGE * FOOTING_RANGE) {
                return footing;
            }
        }
        return nearest.get();
    }

    private static BlockPos nearestIsland(ServerLevel level, int px, int pz) {
        IslandLayoutBinder.bindFromLevel(level);
        CellularIslandDensityFunction.IslandLayout nearest = null;
        for (int cells = 2; nearest == null && cells <= 8; cells *= 2) {
            nearest = CellularIslandDensityFunction.findNearestIsland(px, pz, cells, 0);
        }

        BlockPos bestSurfacePos = null;
        if (nearest != null) {
            List<BlockPos> columns = new ArrayList<>();
            for (int sox : OFFSETS) {
                for (int soz : OFFSETS) {
                    columns.add(new BlockPos(nearest.centerX + sox, 0, nearest.centerZ + soz));
                }
            }
            BlockPos fell = new BlockPos(px, 0, pz);
            columns.sort(Comparator.comparingDouble(fell::distSqr));
            for (BlockPos column : columns) {
                int surfaceY = surfaceY(level, column.getX(), column.getZ());
                if (surfaceY > 20) {
                    bestSurfacePos = column.atY(surfaceY);
                    break;
                }
            }
            if (bestSurfacePos == null) {
                bestSurfacePos = new BlockPos(nearest.centerX, nearest.altitude + 8, nearest.centerZ);
            }
        }

        return bestSurfacePos == null ? new BlockPos(px, 140, pz) : bestSurfacePos;
    }

    private static void rescue(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        int px = player.getBlockX();
        int pz = player.getBlockZ();
        BlockPos target = rescueTarget(takeFooting(player), px, pz, () -> nearestIsland(level, px, pz));

        // Off the horse or the plane first. A rider who lands this far from what he rides stays its passenger, and since
        // it no longer ticks out there he can't walk or get off, not even after logging in again.
        Entity ride = player.isPassenger() ? player.getRootVehicle() : null;
        player.stopRiding();
        player.teleportTo(target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5);
        LANDING.add(player.getUUID());
        player.setDeltaMovement(new Vec3(0, 0.1, 0));
        player.resetFallDistance();

        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 300, 0, false, false, true));
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 4, false, false, true));
        if (ride != null) {
            bringAlong(ride, target);
        }

        level.sendParticles(ParticleTypes.CLOUD, target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 45, 1.5, 0.5, 1.5, 0.1);
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, target.getX() + 0.5, target.getY() + 1, target.getZ() + 0.5, 30, 0.8, 1.2, 0.8, 0.2);

        level.playSound(null, target, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 1.0F, 1.2F);
    }

    /**
     * Height of dry ground in a column, or the bottom of the world when it has none. A column that isn't loaded is
     * answered by the generator: asking for its chunk would stop the server until it is there, and the island's
     * altitude is no guide, since hills rise up to 80 blocks above it.
     */
    private static int surfaceY(ServerLevel level, int x, int z) {
        if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
            int ground = CellularIslandDensityFunction.hasIslandColumn(x, z) ? IgnisLanding.dryGround(level, x, z) : level.getMinBuildHeight();
            return ground > level.getMinBuildHeight() ? ground + CLEARANCE : ground;
        }
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        BlockPos below = new BlockPos(x, y - 1, z);
        return level.getBlockState(below).isAir() || !level.getFluidState(below).isEmpty() ? level.getMinBuildHeight() : y;
    }

    /** The island is there now. Whoever ended up inside a building goes up to its roof. */
    private static void checkLanding(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        BlockPos at = player.blockPosition();
        if (level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4) == null) {
            return;
        }
        LANDING.remove(player.getUUID());
        if (player.isInWall()) {
            player.teleportTo(player.getX(), level.getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ()) + 0.5, player.getZ());
        }
    }

    /** Sets the horse, boat or aircraft down where its rider landed. Anything hostile stays in the void. */
    private static void bringAlong(Entity ride, BlockPos to) {
        if (ride.isRemoved() || ride instanceof Enemy) {
            return;
        }
        ride.teleportTo(to.getX() + 0.5, to.getY() + 0.5, to.getZ() + 0.5);
        ride.setDeltaMovement(Vec3.ZERO);
        ride.resetFallDistance();
        if (ride instanceof LivingEntity mount) {
            mount.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 300, 0, false, false, true));
        }
    }
}
