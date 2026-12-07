# Backported Clouds

Clouds from newer Minecraft on Forge 1.20.1: the cloud texture of 1.21.11, clouds out to 128 chunks, and the fade toward the horizon that 1.21.6 and later draw. Clouds drift in sync for everyone on a server and stay aligned far from spawn. Client only: servers don't need it, and it joins any server.

Needs Minecraft 1.20.1 and Forge 47.3.10 or newer; nothing else. Optional, each handled below: Embeddium, Oculus, Distant Horizons, The Aether, VS Genesis, Space Events.

## Install

Put `backported-clouds-<version>.jar` into `mods`. Config: `config/backportedclouds-client.toml`. If Distant Horizons had switched the Clouds video setting off before, set it back to Fancy or Fast once; it stays.

## Features

### The clouds

- **The 1.21.11 texture**, at vanilla's own path and at `backportedclouds:textures/environment/clouds.png`. Where a pack's `options.txt` lists `vanilla` without `mod_resources`, vanilla's old texture would win; the clouds still take this mod's copy ("Use this mod's cloud texture over vanilla's"), and a resource pack of your own on top keeps its clouds.
- **Far clouds**: out to the cloud render distance ("Cloud render distance", 128 chunks), with the far plane reaching that far ("Extend frustum").
- **The fade toward the horizon** ("Fade toward the horizon"): each cloud's opacity falls with its distance, from full overhead to nothing at the render distance, with no tint toward the fog colour, as 1.21.6+ draws it. In water, lava, powder snow, blindness, darkness or a boss's fog the short fog stands and the clouds fade within it. Off, clouds keep their renderer's own fog and "Cloud distance multiplier" sets how far the fog and far plane go.

### With other mods

- **Embeddium:** its cloud renderer draws the clouds; this mod sizes its mesh and gives it the fade.
- **Oculus:** under a shader pack the pack's own cloud program draws; the distance is capped to Oculus' view range ("Extend clouds with shader packs") and the fade stands down.
- **Distant Horizons:** clouds are hidden behind nearer LOD terrain and drawn in front of farther LODs ("Hide clouds behind Distant Horizons LODs"), drawn into a target of their own that holds the game's and the LODs' depth, so the frame copies nothing; Distant Horizons no longer switches the Clouds setting off ("Keep the Clouds setting with Distant Horizons"); and its own clouds over the LODs are made from this mod's texture ("Distant Horizons clouds use the cloud texture").
- **The Aether:** its clouds render out to the distance; its "disable clouds" option is respected.
- **VS Genesis:** clouds stay in view above y 500 ("Keep clouds above the VS Genesis ceiling"); from high up the planet below carries a cloud layer of its own and the world's clouds hand over to it as you rise ("Clouds on the VS Genesis planet", "Clouds fade into the VS Genesis planet", "Cloud texels across a VS Genesis planet face"); from space, Earth-like planets wear the whole texture, thinning before the poles and casting shadows on the day side ("Clouds on VS Genesis planets from afar", "Cloud shadows on VS Genesis planets"), never over the Moon or Mars; a planet's night side seen in a day sky takes the sky's colour under its clouds. With Space Events, storms show in them as white patches.

## Configuration

`config/backportedclouds-client.toml`; every option is on unless a value is shown.

| Option | Default |
|---|---|
| Cloud render distance | `128` chunks (2 to 128) |
| Fade toward the horizon | on |
| Extend frustum | on |
| Cloud distance multiplier | `4.0` (only with the fade off, 1 to 16) |
| Use this mod's cloud texture over vanilla's | on |
| Extend clouds with shader packs | on |
| Hide clouds behind Distant Horizons LODs | on |
| Keep the Clouds setting with Distant Horizons | on |
| Distant Horizons clouds use the cloud texture | on |
| Keep clouds above the VS Genesis ceiling | on |
| Clouds on the VS Genesis planet | on |
| Clouds fade into the VS Genesis planet | on |
| Cloud texels across a VS Genesis planet face | `0` (sized to match the world's clouds at the handover) |
| Clouds on VS Genesis planets from afar | on |
| Cloud shadows on VS Genesis planets | on |

`-Dbackportedclouds.cloudDepthTarget=false` draws the clouds the old way, into the game's target, for a comparison.

## API

- `net.camacraft.backportedclouds.CloudFade.style()` says which fade the cloud pass is drawn with (1: this mod's, 0: the renderer's own). A mod that swaps the cloud shader for a copy of its own fades the same way; the standard fog uniforms carry the distance (start 0, end the cloud fog distance).
- `net.camacraft.backportedclouds.PlanetBelow.current()` gives this frame's VS Genesis planet below (its centre from the camera, half extent, and the handover 0 to 1); the GLSL function `planet_below_fade` in `clouds.fsh` is the fade to copy.

## Building

Java 17, Forge 1.20.1: `./gradlew build` puts the jar in `build/libs`. No dependency on Camafy. The history of each version is in `CHANGELOG.md`.

## Licence

MIT.
