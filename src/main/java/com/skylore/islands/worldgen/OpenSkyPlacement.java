package com.skylore.islands.worldgen;

/**
 * Set on a random-spread placement (see RandomSpreadStructurePlacementMixin) when every structure
 * in its set floats, so its candidates are sent to open sky instead of onto an island.
 */
public interface OpenSkyPlacement {
    void skylore$setOpenSky(boolean openSky);
}
