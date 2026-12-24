# Changelog

## 1.0.12

- With VS Genesis' planet below drawn as the ground (Space Events 0.1.11 on), the clouds past the planet's edge bend down
  round the planet instead of fading out over it. The bend is wide near the build height and tightens with the climb, to
  a rim about 300 blocks across from Genesis' entry height on. Each side folds along its own straight edge, and two sides
  meet in a sharp corner over the planet's own. The clouds thin over the last of the bend, and none is
  drawn behind the planet. Done in the cloud shaders (`planet_wrap` in the vertex shader, `planet_rim` in the fragment
  shader), so the cloud meshes are as they were. Distant Horizons' land past the edge, which fades with the same height,
  hides less and less of the clouds that bend down there.

## 1.0.11

- With VS Genesis and Space Events 0.1.11, the world's clouds are the planet's clouds at every height. Space Events now
  draws the planet below the camera as the ground itself, at the world's own size, so the separate cloud layer this mod
  drew on Genesis' small planet, and the handover to it on the way up, are gone in that mode: flying up, the same clouds
  stay where they are and get smaller with everything else. By the planet's weight (nothing up to the build height, all
  of it from Genesis' entry height) they end at the planet's square edge, as the edge is seen through them, and stop
  thinning with their distance from the camera, so from high up the whole planet's clouds are seen
  (`PlanetBelow.ground`, called by Space Events; the cloud shaders' `PlanetGround`). `PlanetBelow.current()` has a sixth
  value, the weight, for other mods' copies of the cloud shaders (Camafy 0.1.166).
- The clouds on a planet seen from space are the size of the world's clouds. A face of an Earth-like planet gets 256
  square cells laid flat on it (64 stretched round the whole planet before), one for each texel of the cloud texture:
  what is seen on arriving in space is what was under the ship. On the face a world lies on they are lined up with the
  world's clouds where the camera last was, and drift on as those do. From afar the cells blend into a haze (the
  texture has mipmaps). A bake reads a table cell by cell, under a millisecond.
- "Cloud texels across a VS Genesis planet face" and "Clouds on the VS Genesis planet" only matter with Space Events'
  `planetBelowIsTheGround` off.

## 1.0.10

- Clouds behind Distant Horizons' LODs cost less. To hide the clouds behind nearer LOD terrain the game's depth was copied out, the LODs' depth written into it for the clouds and the copy put back after them: two full-screen copies and eight framebuffer binds every frame, 1.1% of the render thread in a profile of 2026-11-30. The clouds are now drawn into a target of their own that holds the game's colour picture and a copy of its depth, with the LODs' depth written over the copy, so the game's own depth is never changed and nothing is put back: one copy and four binds. `-Dbackportedclouds.cloudDepthTarget=false` goes back to the copy out and back; a target the graphics driver refuses falls back to it by itself. Also no longer done every frame: the harness's line about which target was bound (now made only when it is read) and the look-up of Distant Horizons' depth convention (once a second).

## 1.0.9

- With VS Genesis, the clouds on a planet seen from another world's sky are no longer black where the planet's night side faces you by day. Genesis lays the sky's colour over a planet's unlit side when it is seen from a world's sky (a planet near the sun shows its night side, as a new moon does), so that side looks sky-blue in a day sky; the clouds wrapped round it were lit by the planet's sun alone and came out nearly black over it. They now take the same share of the sky's colour as the ground under them: a night side by day shows the clouds as faint as the ground, the day side keeps its white clouds, and at night the sky's colour is dark and so are they. In space and on the planet below Genesis lays no sky colour, and nothing changes there.

## 1.0.8

- With VS Genesis, planets of the overworld's kind have clouds from afar (`PlanetCloudWrap`, "Clouds on VS Genesis planets from afar", on). Earth and worlds made like it (Multiworld's overworlds, `/planet create earthlike`) show the whole cloud texture wrapped round them from space and from other worlds' skies: once round the equator, its full height up to about 85 degrees either side by Mercator's projection, thinning out before the poles, where a tile can't reach without a pinch. The projection is baked into 64 square cells a face, so the pixels stay lined up with the cube. The clouds are lit by the planet's own sun, drift as the world's do, sit under Genesis' glow, and cast shadows on the day side ("Cloud shadows on VS Genesis planets", on). Each world has its own part of the texture. Storms from Space Events are baked into the same cells (`PlanetCloudWrap.storms`), white as storms are from space: a cell's alpha is how thick its cloud is, thickest at a storm's heart, which also throws the darkest shadow, and ordinary clouds are a little thinner, so a storm is the brightest thing on the planet. An eclipse's shadow falls on the clouds as well as the ground: they are drawn before Genesis' shadows.
- Clouds are drawn only on planets of the overworld's kind: the layer on the planet below no longer appears over the moon or Mars. A body is of that kind when its atmosphere has Earth's colours (`genesis:overworld`).
- The clouds on a planet's night side keep a third of the light they had: at the planet's ambient tenth they were the brightest thing there.

## 1.0.6 and 1.0.7

- With VS Genesis the clouds carry on onto the planet below. From a third of the world's height up, Genesis draws the planet you stand on as a cube below you whose texture has no clouds, and the world's cloud layer shrank against it as you rose. The planet now carries a cloud layer of its own (`PlanetCloudShell`), fixed to the planet, lit by Genesis' sun and drifting as the world's clouds do, and the world's clouds hand over to it in a short band (`PlanetBelow.handover`). New options "Clouds on the VS Genesis planet", "Clouds fade into the VS Genesis planet" and "Cloud texels across a VS Genesis planet face". For other mods' copies of the cloud shaders: `PlanetBelow.current()` and the GLSL `planet_below_fade` in `clouds.fsh`.
- With Distant Horizons its own clouds over the LODs take the cloud texture. Distant Horizons builds them from a map it ships in its jar, which neither this mod's texture nor a resource pack reached; the map is now made from the texture the resource manager has. New option "Distant Horizons clouds use the cloud texture".
- The texture is also carried at `backportedclouds:textures/environment/clouds.png`. Where the resource pack order puts vanilla's old texture on top (a pack whose `options.txt` lists `vanilla` without `mod_resources`), every cloud renderer takes this mod's copy instead; any other pack on top keeps its clouds. New option "Use this mod's cloud texture over vanilla's".

## 1.0.5

- Clouds fade toward the horizon the way 1.21.6 and later draw them (2026-10-26). In current vanilla each cloud's opacity falls in a straight line with its distance from the camera, from full overhead to nothing at the cloud fog distance (the cloud range: 2048 blocks at 128 chunks), with no tint toward the fog colour (`rendertype_clouds.fsh`: `color.a *= 1 - linear_fog_value(distance, 0, FogCloudsEnd)`), and the far plane reaches the cloud range (`max(renderDistance * 4, cloudRange * 16)`). Until now this mod's clouds kept their renderer's own fog: vanilla's fogged them toward the fog colour at the render distance (times the distance multiplier), Embeddium's held them at full opacity out to its cloud distance (2.5 times the range, with the setting at 128), then faded them out over 64 blocks, with 30% of the fog colour mixed into every cloud; the far clouds ended at a line rather than thinning out. Now the mod draws both paths with cloud shaders of its own that fade vanilla's way (`backportedclouds:clouds` for the vanilla mesh, `backportedclouds:clouds_sodium` for Embeddium's renderer, swapped in for its own round its `render`), sets the cloud pass's fog to start 0 and end the cloud range, and extends the far plane to the range as vanilla does. In water, lava or powder snow, blinded or in darkness, in a foggy biome or a boss's world fog, the renderer's own short fog stands and the clouds fade out within it, as vanilla's do. Embeddium's mesh is now sized to the range (the square of cells that covers it) instead of the configured value as is. New config option "Fade toward the horizon" (on); off, everything is as in 1.0.4. Not under an Oculus shader pack, whose own cloud program draws the clouds. For other mods: `CloudFade.style()` says which fade the cloud pass is drawn with, so a mod that swaps the cloud shader for a copy of its own (Camafy 0.1.54's storm clouds) fades the same way. Distant Horizons: the LOD depth pass round the clouds is unchanged and runs with the new shaders; the far plane change only moves the depth it maps LODs into. Harness `clouds_fade`.
- With Distant Horizons the clouds show again (2026-10-26). DH's passes earlier in the frame leave the window's framebuffer (0) bound, and with Fabulous graphics' render targets still alive after DH switches that setting off at world load, vanilla binds nothing of its own before the clouds; so the clouds were drawn into the window and overwritten when the game's target was blitted to it, whichever renderer drew them, and there were no clouds at all with DH in (the harness showed this since 2026-10-13, with 1.0.4 as well). Before the clouds the mod now binds the game's own target where vanilla expects it (the clouds target under Fabulous graphics, else the main one; `DhCloudDepth`, with DH loaded, one log line the first time). Harness `clouds_fade` records the binding (`dhBinding`).

## 1.0.4

- Distant Horizons no longer switches the Clouds video setting off (it kept doing so in the settings). Every time DH's renderer starts (each world or dimension you enter) it sets the game's Clouds option to OFF, logging "Disabling vanilla clouds... This is done to prevent vanilla clouds from rendering on top of Distant Horizons LODs" (its `overrideVanillaGraphicsSettings` option, on by default). This mod already draws the clouds behind the LODs (above), so that override is cancelled (`DhVanillaCloudsMixin`, a by-name mixin into DH's `MinecraftClientWrapper_forge.disableVanillaClouds`; DH's other overrides are left alone). New config option "Keep the Clouds setting with Distant Horizons" (on). Set Clouds back to Fancy or Fast once; it stays.
- Clouds are now hidden behind Distant Horizons' LOD terrain when it is nearer than them, and stay in front of LODs that are farther (the clouds rendered on top of LODs instead of behind them). Distant Horizons draws its LODs into a framebuffer of its own and only copies their colour onto the game's picture, so the game's depth buffer was empty there and the clouds, drawn later, covered distant LOD mountains. Just before the clouds, the LODs' depth is written into the depth buffer (taken from DH's projection into the clouds'), and the game's own depth is put back right after, so nothing else sees it. It works whichever renderer draws the clouds (this mod's, Embeddium's, Camafy's storm-cloud shading). Distant Horizons stays optional; nothing changes without it, or with an Oculus shader pack. New config option "Hide clouds behind Distant Horizons LODs" (on).

## 1.0.3

- Clouds no longer vanish when you fly above y 500 with VS Genesis. Genesis hides the clouds of its planet dimensions (the overworld included) once the camera is above y 500, all at once, as part of its sky turning to space. The clouds below now stay in view from any height. Genesis still leaves clouds out where a planet's air is too thin for them. The new "Keep clouds above the VS Genesis ceiling" config option (on) turns this off.
- With More Weathers on Camafy 0.1.36, the clouds over a storm are darkened where the storm is (Camafy draws that into the cloud shader, this mod's clouds and Embeddium's alike), so a storm shows from as far as the clouds reach.

## 1.0.2

- Clouds in the Aether now render out to the configured cloud distance. The Aether replaces cloud rendering with its own copy of the vanilla renderer (capped at the vanilla distance); the mod now hands those clouds back to the extended renderer. The Aether's "disable clouds" config option is still respected.
- The cloud distance setting now also works while an Oculus shader pack is active. Oculus draws shader-pack clouds with its own renderer, which ignored the setting. With shaders the distance is capped to the view range Oculus uses (about 29 chunks at a 16-chunk render distance), and packs that fade out, hide or replace vanilla clouds still decide what you see. The new "Extend clouds with shader packs" config option turns this off.

## 1.0.1

This update fixes the major lag issues, especially when flying above the clouds or playing in dimensions like the Aether.

- Huge performance improvements across the board. Clouds were being rendered way farther than your setting actually said, doing far more work than needed. They now render exactly as far as you configure.
- Fixed heavy lag when flying up or down (elytra, Aether gliding, etc.)
- Fixed clouds flashing invisible or looking broken while flying through the cloud layer
- Fixed stuttering during sunrise, sunset, and weather changes
- Clouds now drift in sync for everyone on a server, like in newer Minecraft versions
- Fixed clouds slowly going out of alignment far from spawn or during long sessions
- The mod no longer shows a red X next to servers that don't have it installed
- Reduced memory usage
- Fixed a rare crash related to cloud building
- The cloud distance setting now works the same in both Fancy and Fast cloud modes

## 1.0.0

- Initial release
