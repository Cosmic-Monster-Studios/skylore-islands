# Skylore Islands

Skylore Islands is a worldgen mod for **Minecraft 1.21.1** (NeoForge 21.1.x).
It turns the Overworld (and the Nether) into floating sky islands with empty void inbetween, mixed biomes, and most vanilla / modded structures still working.

Needs a **new world**. Existing terrain wont regenerate.

---

## Features

- Floating overworld with real void between islands. No ocean floor, no bedrock slab.
- Default spacing is 384 blocks (cell grid). Gaps are usually a few hundred blocks, sometimes more.
- Island height goes from around Y 20 up to about 260 so the underside can still hit deep ores.
- Size varies alot. Small islands, big plateaus, rare mega continents, the occasional ocean bowl or caldera lake.
- Small rock islets drift just off most shorelines, and big islands get larger satellites. About 1 in 40 of them hides a buried Sky Cache under a lantern post (loot table `skylore_islands:chests/sky_cache`).
- Nether uses it's own island map (not a copy of the overworld) with lava basins instead of water.
- Biomes still use vanilla climate. Modded overworld biomes should show up to. Island ground always reads as inland, so you dont get ocean or beach biomes on dry land.
- Rare mushroom islands (about 1 in 60). Caves inside thick island undersides can be lush caves or dripstone caves, and the deepest bellies can hold the deep dark.
- Structures try to sit on land or in bowls. Huge ones (mansions, Cataclysm stuff, etc) only on mega islands.
- When a structure's spawn spot lands in the void it moves to the nearest island in the same placement region, so structures show up about as often as vanilla. `/locate` and compasses point at the moved spot.
- Jigsaw structures in the `#skylore_islands:void_craft` tag float in open sky instead, at about Y 170. Their spawn spot moves the other way, to the emptiest sky in the region, and they only spawn where no island is in reach. Sky Villages' sky village is in the tag out of the box.
- Trial chambers are buried inside mega islands with a roof of rock over them, about one per mega island.
- Water stays in bowls / lakes / rivers. It shouldnt sheet off the rim into the sky.
- Island slopes are stepped into soft terraces instead of tall walls.
- Small ponds and tarns sit in hollows with a level water line and gently fanned banks.
- Rivers run through shallow valleys, and the water drops down in small cascades.
- Hot springs are stepped pools with calcite rims.
- Some rivers end at the rim in a waterfall that lands on a rock ledge with a catch pool.
- Sinkholes open in the ground: a funnel lip, ledged walls and a pond at the bottom.
- Rock tors are clusters of boulders of natural rock standing on the island.
- Large islands can have gorges cut through them, with stepped walls.
- About 1 in 30 big overworld islands is a volcano: the whole island is one cone with a lava lake in the crater, basalt and black sand up top, magma round the rim, basalt streaks down the sides and smoke rising from vents on the rim. With Biomes O' Plenty installed the cone gets its volcano biome. Rivers, ponds and the other features stay off volcanoes.
- About 1 in 48 big overworld islands is shattered: broken into pieces with gaps between them, and ore exposed in the crack walls.
- Spire islands are a tall rock column with a ledge winding up it and a better cache on top (loot table `skylore_islands:chests/spire_cache`). About 1 in 14 islands with room for one.
- Geode islands (about 1 in 42) are a basalt dome over an amethyst chamber with budding amethyst. You get in through cracks in the dome. Glow lichen lights the chamber, so monsters don't spawn in it.
- Frozen islands (about 1 in 52) are snow and ice with blue ice pockets, icicles hanging underneath and a cold biome.
- Capsized islands (about 1 in 16 islands with room for one) are tipped over 20 to 30 degrees: the top is one long slope up to a sheer cliff with tilted rock bands and an ore seam running across it.
- Honeycomb islands (about 1 in 21) are riddled with round tunnels lined with honeycomb that meet in a central chamber with a cache (loot table `skylore_islands:chests/honeycomb_cache`). Bee nests sit in the side openings. The tunnels are lit so monsters don't spawn in them.
- Fossil islands (about 1 in 22) have a giant skeleton buried in them. Huge bone ribs break out of the island, the tail breaks out of the ground, and you get into the skull through its eye sockets. The skull floor has suspicious gravel to brush (loot table `skylore_islands:archaeology/fossil_skull`).
- Rooted islands (about 1 in 22) are crowned by a giant tree. Its roots run over the ground to the rim and hang in long strands under the island, and a hollow at the foot of the trunk holds a cache (loot table `skylore_islands:chests/rooted_cache`).
- Cascade islands (about 1 in 28) have a lake that spills over a notch and down a tall cliff into a pool on a lower shelf. There's a lit cave in the cliff behind the falling water with a cache in the back (loot table `skylore_islands:chests/cascade_cache`).
- Mesa islands (about 1 in 43) are a flat-topped table of rock with sheer sides banded in terracotta colours. The top stands 30 to 52 blocks above the height the island floats at. A rock cap overhangs a ledge that runs all round the foot. The way up is one slot canyon that climbs from the ledge to the top in 1-block steps, and a bay halfway up holds a cache (loot table `skylore_islands:chests/mesa_cache`).
- Toadstool islands (about 1 in 22) are a giant mushroom: a wide thin cap on a narrow stalk 85 to 115 blocks deep, with a bulb at its foot. The cap's rim hangs down as a lip. The underside is mushroom block with pale gills, and 60 to 150 shroomlight along the gills light it at night. No sky light reaches under the cap, so invisible light blocks light the stalk.
- Stormcap islands (about 1 in 29) have a steep scorched horn in the middle with a copper spire on the peak (40 to 80 copper blocks) and a lightning rod on top. Charred trunks stand on the scorched ground round it. The outer half of the island is ordinary.
- Archway islands (about 1 in 38) have a gap 16 to 24 blocks wide cut straight through them, leaving two level halves. One stone arch 56 to 96 blocks long spans the gap and you can walk over it from one half to the other. Vines hang down its sides and there's a cache on the crown (loot table `skylore_islands:chests/archway_cache`).
- Cenote islands (about 1 in 42) have one wide pit near the middle, open to the sky, 28 to 40 blocks across and 35 to 55 deep. A pool with a rim sits in the middle of its floor with a garden round it: moss, azalea, dripleaf, glow berries, vines and 4 to 8 spore blossoms, with clay under the pool. A rock ledge winds down the wall as a stair. There's no cache.
- Paddy islands (about 1 in 28) have their top cut into flooded terraces like rice paddies on a hill: 3 to 13 rings of water one block deep, each inside a grass dyke and 2 or 3 blocks lower than the ring inside it, with a pond at the summit. Water falls from ring to ring through narrow notches. About half the beds are clay, sugar cane grows on the dykes and lily pads on the water. No trees grow on the terraces. In a cold biome the terraces freeze like any pond.
- Atoll islands (about 1 in 26) are a ring of land round a round hole 36 to 88 blocks across that goes straight through the island. A lagoon 10 to 15 wide runs all the way round the ring. It spills through a notch (two on big atolls) down the inside of the hole into a catch pool on a rock ledge, a drop of 14 to 24 blocks. The lagoon holds 6 to 12 sea pickles and some living coral, and a cache sits on a ledge beside a pool (loot table `skylore_islands:chests/atoll_cache`). The lagoon and falls stay unfrozen in cold biomes. On the odd atoll no fall fits, and that atoll has no fall and no cache.
- Chained islands (about 1 in 15) are small thin islands tethered to two or three boulders that hang 40 to 60 blocks under them. A huge chain of blackstone and deepslate runs from each boulder up through a slot in the island to a ring bolted on the surface, and you can walk down the top of each chain. Lanterns light the boulders, invisible light blocks light the walk under the island, and the lowest boulder holds a cache (loot table `skylore_islands:chests/chained_cache`). A few have room for no boulder at all and stay a plain thin island with no chains.
- Each "about 1 in N" above is the chance for an island that can take that type: one with room for it that no type before it in the list has taken. Of all islands each type is rarer than that. With the Skylore pack's island sizes the last eight (mesa to chained) each end up on about 1 in 70 to 1 in 100 of all regular islands; with the mod's own default sizes the cenote, paddy and atoll, which need big islands, are rarer still.
- Structures stay off shattered, spire, geode, capsized, honeycomb, fossil, rooted, cascade, mesa, toadstool, stormcap, archway, cenote, paddy, atoll and chained islands too.
- Other mods' springs, geodes, pools and lakes stay off shattered, geode, capsized, honeycomb, fossil, cascade, mesa, toadstool, stormcap, archway, cenote, paddy, atoll and chained islands, so they dont flood a terrace or pour off a rim. Their plants and trees still grow there.
- Trees stay out of the parts they'd block: a mesa's canyon and a few blocks round it, a stormcap's scorched ground, an arch and its feet, the floor under a cenote's ledge, a paddy's terraces, an atoll's lagoon and falls, and a chained island's slots.
- Structures, crash craters and cargo pods stay off all of these features. They only show up in new chunks, existing terrain is unchanged.
- Ops can run `/skylore_islands debug feature <type>` (permission level 2) to teleport 20 blocks above the nearest feature of that type. Types are `pond`, `river`, `spring`, `waterfall`, `sinkhole`, `tor`, `gorge`, `volcano`, `shattered`, `spire`, `geode`, `frozen`, `capsized`, `honeycomb`, `fossil`, `rooted`, `cascade`, `mesa`, `toadstool`, `stormcap`, `archway`, `cenote`, `paddy`, `atoll` and `chained`. Only works in the Overworld and the Nether.
- With crash islands on (off by default, packs turn it on), each player crash lands on there own forested island on first join: a scorched impact crater, a wrecked ship and a Black Box with a bare starter kit (loot table `skylore_islands:chests/black_box`). The island is picked at random, 3000 to 10000 blocks from the world spawn point, and everyone on the server is told when someone comes down (not where). With the arrival cutscene on, each player watches their own ship go down first, on servers too.
- With `voidFallProtection` on (off by default), falling into the void puts you back where you last stood on an island, with slow falling. If that was more than 512 blocks away, or the ground there is gone, you land on the closest island. What you ride comes along.
- A title cutscene packs can fire with `/skylore_islands title <player-or-uuid>`: the camera pulls back from the player, the title card comes up and it snaps back on the music's last hit. Offline players get it at their next login. Off by default, see [Title cutscene](#title-cutscene) below.

---

## Config

Server config is `config/skylore_islands-server.toml` (world `serverconfig` after first load):

```toml
[general]
    cellSize = 384
    islandDensity = 70
    minIslandAltitude = 20
    maxIslandAltitude = 260
    minIslandRadius = 45
    maxIslandRadius = 170

[crash_islands]
    enabled = false
    skipOriginCell = true
    craterRadius = 12
    minTreeLogs = 12
    minIslandRadius = 40
    minDistance = 3000
    maxDistance = 10000
    arrivalCutscene = true
    arrivalCutsceneSkippable = true
    titleCutscene = false
    titleCutsceneSkippable = true

    [crash_islands.hud_hint]
        enabled = false
        title = "AR LINK RESTORED"
        subtitle = ""
        actionBar = ""

[treasure]
    skyCacheChance = 40
    skyCacheInNether = false

[worldgen]
    relocateStructures = true
    mushroomIslandChance = 60
    volcanoChance = 30
    shatteredChance = 48
    spireChance = 14
    geodeChance = 42
    frozenChance = 52
    capsizedChance = 16
    honeycombChance = 21
    fossilChance = 22
    rootedChance = 22
    cascadeChance = 28
    mesaChance = 43
    toadstoolChance = 22
    stormcapChance = 29
    archwayChance = 38
    cenoteChance = 42
    paddyChance = 28
    atollChance = 26
    chainedChance = 15

[gameplay]
    voidFallProtection = false
    voidFallRescueY = -40
```

`islandDensity` 0 = only the island at the world spawn point. 50 is more isolated. 70 (default) is a bit denser and can clump. Changing cell size or density on an old save wont move islands you already explored.

`[crash_islands] enabled` turns the crash landing on. It's off by default, packs turn it on. `arrivalCutscene` plays the ship going down before a new player wakes at there crash site, and `arrivalCutsceneSkippable` lets them hold Space to skip it. Neither does anything while crash islands are off.

`[crash_islands.hud_hint]` is for packs that want to tell a new arrival which key opens there menu. With `enabled` on, once SIGNAL LOST has faded the player gets one more title (`title`, with `subtitle` under it and `actionBar` above the hotbar, either can be left empty) and a rising chime. Each player gets it once, and is given the tag `skylore_islands.hud_hint_shown` when it shows, so a pack script can check the tag to find players who never saw it. Off by default.

`minDistance` / `maxDistance` are how far from the world spawn point a crash island can be. An island another player is standing on, or respawns on, is never picked.

Crash sites only go on islands whose biome is in `#skylore_islands:crash_site_biomes` (forests, taiga, jungle, savanna, cherry grove, meadow) and that actually have trees near the crater.

`skyCacheChance` is 1 in N islets / satellites, 0 turns caches off. Only new chunks get them.

`relocateStructures = false` goes back to only spawning structures whose vanilla spot already lands on an island (much rarer). `mushroomIslandChance` is 1 in N regular overworld islands, 0 turns them off. `volcanoChance` is 1 in N big regular overworld islands (radius 70 and up), 0 turns volcanoes off. All three only affect new chunks.

`shatteredChance`, `spireChance`, `geodeChance`, `frozenChance`, `capsizedChance`, `honeycombChance`, `fossilChance`, `rootedChance`, `cascadeChance`, `mesaChance`, `toadstoolChance`, `stormcapChance`, `archwayChance`, `cenoteChance`, `paddyChance`, `atollChance` and `chainedChance` are 1 in N of the islands that can take that type, 0 turns it off. They only affect new chunks.

Each of the last thirteen, from `capsizedChance` on, only takes islands the types before it leave plain, so changing one never changes which islands get an earlier type. Setting the last eight (mesa to chained) to 0 gives you back the islands a world made before they were added would have, so new chunks still line up with the old ones. Setting all thirteen to 0 does the same for a world made before capsized, honeycomb, fossil, rooted and cascade islands were added.

`voidFallProtection` rescues a player who falls below `voidFallRescueY` in the Overworld. Off by default.

---

## Title cutscene

A short scene that plays on one player's own client. The camera eases back and up from where they stand while the title music builds, the title logo fades in at 32 s, and on the low hit in the music at 38.4 s the view cuts back to the player with the HUD and controls back. A resource pack can replace the logo (`assets/skylore_islands/textures/gui/title_logo.png`, 230 x 68).

While it plays the player is held still, takes no damage and is still visible to everyone else. Nothing else in the world changes and other players see nothing. Players can hold Space to skip it unless `titleCutsceneSkippable` is off.

The mod never starts it by itself. A quest reward, a pack script or an op runs:

```
/skylore_islands title <target>
```

Needs permission level 2. `<target>` is a player UUID written with dashes, or the name of a player who is online right now. Use the UUID from scripts, it works for offline players too.

- `titleCutscene` off: the command fails and nothing is queued.
- Target online: it plays as soon as they're free.
- Target is a UUID of someone offline (or who never joined): queued, plays at there next login.
- Target is a name nobody online has: the command fails.

The queue is kept in the world save so it survives restarts, and a player is in it at most once. An entry is only crossed off when the scene reaches the cut or is skipped, so a player who disconnects mid-scene gets it again from the start. The mod keeps no "has seen it" record: run the command again after it played and it plays again.

It waits (without being dropped) while the player has a screen open, while the arrival cutscene is queued or playing for them, and while `titleCutscene` is off. A player whose client doesnt have Skylore Islands cant play it, there entry is dropped with a warning in the server log.

From KubeJS, once per player who should see it:

```js
const server = Utils.server
if (server) {
  members.forEach(uuid => {
    server.runCommandSilent(`skylore_islands title ${uuid}`)
  })
}
```

---

## Notes

- Target is NeoForge 1.21.1, Java 21.
- Sea level is set to -64 and default fluid is air so aquifers dont flood the void.
- I recomend leaving aquifers off (the noise settings already do this).
- Distant Horizons is compatable, it just reads the same density as the server.

---

## Building

Java 21:

```bash
./gradlew jar
```

Jar lands in `libs/skylore_islands-<version>.jar`.
On Windows you can use `gradlew.bat` instead.
