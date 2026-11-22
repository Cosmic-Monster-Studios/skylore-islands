# Title cutscene

A short scene that plays on one player's own client: the camera eases back and up from where they stand while the
title music builds, the title logo (`assets/skylore_islands/textures/gui/title_logo.png`, 230 x 68, which a resource pack can replace) fades in from
32.0 s, and on the low hit in the music at 38.4 s the view cuts straight back to the player's eyes with the HUD and
controls back. The tail of the music (to 40.8 s) plays on under normal play.

While it plays the player stays where they are, held still (no gravity, no movement, no use or attack), takes no
damage, and is still visible to everyone else. Nothing else in the world changes, and other players see nothing.
Players can hold Space to skip it unless that's turned off.

The mod never starts it by itself. Something else (a quest reward, a pack script, an op) runs the command below.

## Config

In `skylore_islands-server.toml`, section `[crash_islands]`:

| Key | Default | Meaning |
| --- | --- | --- |
| `titleCutscene` | `false` | Whether the command does anything. Packs that use the scene turn it on. |
| `titleCutsceneSkippable` | `true` | Whether players can hold Space to skip it. |

## Command

```
/skylore_islands title <target>
```

Needs permission level 2 (ops, command blocks, the server console, `runCommandSilent` from a server script).

`<target>` is either a player UUID written with dashes (`d4f0704a-3a4c-3f30-80e5-695c1cf28fe2`) or the name of a
player who is online right now. Use the UUID from scripts: it works for offline players too.

| Situation | Result | Returns |
| --- | --- | --- |
| `titleCutscene` is off | Fails: "The title cutscene is turned off". Nothing is queued. | 0 |
| The target is online | Plays for them as soon as they're free (see below). | 1 |
| The target is a UUID of a player who isn't online, including one who has never joined | Queued; plays at their next login. | 1 |
| The target is a name nobody online has, and isn't a UUID | Fails: "No player named ... is online". | 0 |

What "queued" means:

- The queue is kept in the world save (`data/skylore_crash_islands.dat`, `pendingTitle`), so it survives restarts.
- A player is in the queue at most once. Running the command again before they've seen it does nothing more.
- An entry is crossed off when the scene reaches the cut or is skipped, not when it starts. A player who logs out
  or disconnects mid-scene gets it again, from the start, at their next login.
- After it has played, running the command again plays it again. The mod keeps no "has seen it" record, so the
  caller decides how often it fires.
- It waits, without being dropped, while the player has any screen open (it starts once no screen has been open
  for 2 seconds, so a player claiming a reward in a GUI sees it after closing it), while the arrival cutscene is
  queued or playing for them, and while `titleCutscene` is turned off.
- A player whose client doesn't have Skylore Islands can't play it: their entry is dropped with a warning in the
  server log.

## Calling it from a pack script

Run it once per player who should see it, by UUID, on the server thread (where game events such as a reward
claim are handled). For example, in KubeJS, where `members` holds the UUIDs of everyone who should get it,
online or not. A startup script has no `server` variable, so it goes through `Utils.server`, which is null
until the server has started:

```js
const server = Utils.server
if (server) {
  members.forEach(uuid => {
    server.runCommandSilent(`skylore_islands title ${uuid}`)
  })
}
```

The command's messages go only to whoever ran it, never to the target or to other ops, so `runCommandSilent`
loses nothing a player would have seen.
