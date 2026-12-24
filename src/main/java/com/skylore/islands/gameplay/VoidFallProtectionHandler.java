package com.skylore.islands.gameplay;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * If a player falls below the configured Y in the Overworld, search for the closest
 * island surface and teleport them onto it with slow falling and a short resistance buff.
 * Whatever they were riding comes along.
 */
public class VoidFallProtectionHandler {
    /** Columns tried around the middle of the island, on both axes. */
    private static final int[] OFFSETS = {0, -16, 16, -32, 32};
    /** Room left for trees above ground that only the generator has answered for. */
    private static final int CLEARANCE = 16;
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
            rescuePlayerToNearestIsland(player);
        } else if (LANDING.contains(player.getUUID())) {
            checkLanding(player);
        }
    }

    private static void rescuePlayerToNearestIsland(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        IslandLayoutBinder.bindFromLevel(level);
        int px = player.getBlockX();
        int pz = player.getBlockZ();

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

        if (bestSurfacePos == null) {
            bestSurfacePos = new BlockPos(px, 140, pz);
        }

        // Off the horse or the plane first. A rider who lands this far from what he rides stays its passenger, and since
        // it no longer ticks out there he can't walk or get off, not even after logging in again.
        Entity ride = player.isPassenger() ? player.getRootVehicle() : null;
        player.stopRiding();
        player.teleportTo(bestSurfacePos.getX() + 0.5, bestSurfacePos.getY() + 0.5, bestSurfacePos.getZ() + 0.5);
        LANDING.add(player.getUUID());
        player.setDeltaMovement(new Vec3(0, 0.1, 0));
        player.resetFallDistance();

        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 300, 0, false, false, true));
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 4, false, false, true));
        if (ride != null) {
            bringAlong(ride, bestSurfacePos);
        }

        level.sendParticles(ParticleTypes.CLOUD, bestSurfacePos.getX() + 0.5, bestSurfacePos.getY(), bestSurfacePos.getZ() + 0.5, 45, 1.5, 0.5, 1.5, 0.1);
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, bestSurfacePos.getX() + 0.5, bestSurfacePos.getY() + 1, bestSurfacePos.getZ() + 0.5, 30, 0.8, 1.2, 0.8, 0.2);

        level.playSound(null, bestSurfacePos, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 1.0F, 1.2F);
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
