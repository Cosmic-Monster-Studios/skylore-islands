package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;

/** Prints island locations for the seed; never fails. Also writes them to build/test-output/locations.txt. */
class IslandFinderTest {

    @Test
    void printLocations() throws Exception {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        StringBuilder out = new StringBuilder("seed " + TerrainProbe.SEED + " (centerX, altitude+40, centerZ)\n");
        line(out, "archetype0", l -> l.archetype == 0 && !l.mega);
        line(out, "ridge", l -> l.archetype == 2 && IslandVolume.hasRidge(l));
        line(out, "terraced", l -> l.archetype == 3 && IslandVolume.hasStrongTerrace(l));
        line(out, "ocean_bowl", l -> l.archetype == 4);
        line(out, "caldera", l -> l.archetype == 1);
        line(out, "swamp", l -> l.archetype == 5);
        line(out, "mega", l -> l.mega);
        line(out, "river", l -> IslandVolume.islandHasRiver(l) && l.archetype != 2 && !l.mega);
        System.out.print(out);
        try {
            Path root = Path.of("").toAbsolutePath();
            while (root != null && !Files.exists(root.resolve("gradlew"))) {
                root = root.getParent();
            }
            if (root != null) {
                Path dir = root.resolve("build").resolve("test-output");
                Files.createDirectories(dir);
                Files.writeString(dir.resolve("locations.txt"), out.toString());
            }
        } catch (Exception e) {
            System.out.println("could not write locations.txt: " + e);
        }
    }

    private static void line(StringBuilder out, String kind, Predicate<IslandLayout> p) {
        IslandLayout l = TerrainProbe.findLayout(p, 60);
        if (l == null) {
            out.append(kind).append(": none found\n");
            return;
        }
        out.append(String.format("%s: %d %d %d (r=%d archetype=%d mega=%b)%n", kind, l.centerX, l.altitude + 40, l.centerZ,
                l.baseRadius, l.archetype, l.mega));
    }
}
