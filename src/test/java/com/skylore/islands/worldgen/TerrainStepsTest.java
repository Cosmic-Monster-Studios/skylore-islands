package com.skylore.islands.worldgen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainStepsTest {

    private static final double[] HEIGHTS = {3.0, 4.0, 5.0, 6.0};

    @Test
    void identityAtZeroStrength() {
        for (double s : HEIGHTS) {
            for (double t = 0; t <= 80; t += 0.1) {
                assertEquals(t, TerrainSteps.apply(t, s, 0.0), 1e-12);
            }
        }
    }

    @Test
    void monotonic() {
        for (double s : HEIGHTS) {
            for (double strength : new double[] {0.3, 0.7, 1.0}) {
                double prev = TerrainSteps.apply(0.0, s, strength);
                for (double t = 0.1; t <= 80; t += 0.1) {
                    double v = TerrainSteps.apply(t, s, strength);
                    assertTrue(v >= prev - 1e-9, "decreased at t=" + t + " s=" + s + " strength=" + strength);
                    prev = v;
                }
            }
        }
    }

    @Test
    void boundedShift() {
        for (double s : HEIGHTS) {
            for (double t = 0; t <= 80; t += 0.1) {
                assertTrue(Math.abs(TerrainSteps.apply(t, s, 1.0) - t) <= s / 2 + 1e-9, "t=" + t + " s=" + s);
            }
        }
    }

    @Test
    void flatTreads() {
        int near = 0;
        int total = 0;
        for (double t = 0; t < 50; t += 0.1) {
            double v = TerrainSteps.apply(t, 5.0, 1.0);
            double off = Math.abs(v - 5.0 * Math.round(v / 5.0));
            total++;
            if (off <= 0.5) {
                near++;
            }
        }
        assertTrue(near >= total * 0.4, "only " + near + " of " + total + " samples sit on a tread");
    }

    @Test
    void stepHeightRange() {
        for (int x = -1000; x < 1000; x += 37) {
            for (int z = -1000; z < 1000; z += 37) {
                double h = TerrainSteps.stepHeightAt(x, z);
                assertTrue(h >= 3.0 && h <= 6.0, "step height " + h + " at " + x + "," + z);
            }
        }
    }

    @Test
    void strengthRange() {
        for (int x = -1000; x < 1000; x += 37) {
            for (int z = -1000; z < 1000; z += 37) {
                for (double slope : new double[] {0.0, 0.5, 1.0}) {
                    double a = TerrainSteps.strengthAt(x, z, slope, false);
                    double b = TerrainSteps.strengthAt(x, z, slope, true);
                    assertTrue(a >= 0 && a <= 1 && b >= 0.85 && b <= 1, "strength " + a + "/" + b);
                }
            }
        }
    }

    @Test
    void shiftBoundedByCurveDeviation() {
        for (double s : HEIGHTS) {
            for (double t = 0; t <= 80; t += 0.05) {
                assertTrue(Math.abs(TerrainSteps.apply(t, s, 1.0) - t) <= 0.2271 * s + 1e-6, "t=" + t + " s=" + s);
            }
        }
    }

    @Test
    void strengthRisesWithSlope() {
        int zeroes = 0;
        for (int x = -1000; x < 1000; x += 37) {
            for (int z = -1000; z < 1000; z += 37) {
                double flat = TerrainSteps.strengthAt(x, z, 0.0, false);
                assertTrue(TerrainSteps.strengthAt(x, z, 1.0, false) >= flat);
                if (flat == 0.0) {
                    zeroes++;
                }
            }
        }
        assertTrue(zeroes > 0, "no sampled column reaches strength 0 on flat ground");
    }
}
