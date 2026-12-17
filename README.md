# Skybound Horizon

A native Android bird-flight game built on **Google Filament** (physically based rendering).
Kotlin, Gradle, no engine source to vendor: the APK is compiled and signed by GitHub Actions and
installed straight from the run's artifact.

> Full restart. Nothing from the earlier `WildHorizen` attempt is reused: this project has its
> own renderer, world generator, asset pipeline and UI.

## Get the APK

1. Open **Actions → Build APK → latest run**.
2. Download the **SkyboundHorizon-APK** artifact (a zip).
3. Unzip on the phone and install `app-release.apk` (allow "install unknown apps" for your file
   manager). It is signed with the debug key, so it installs alongside nothing and keeps your
   saves across updates.

Every push to `main` builds a fresh APK; the workflow also runs on demand
(**Run workflow**).

## The world — one valley, three places

There is one world. It is not a set of switched scenes: the terrain, its colour and its plants
blend continuously across three regions on a single height field, so you can always see where you
are going next.

| Region | Ground | What it asks of a wing |
|---|---|---|
| **Sunlit Meadow** | low grass with shallow lakes and soft folds (about −6 to 30 m) | open, wide turns on the first gates; no lift, so hold your height |
| **Greenwood** | rolling wooded hills under a closed canopy (about 20 to 80 m) | thread the gaps between the crowns |
| **Cloudpeak Range** | sharp bare ridges up to about 230 m, snow above the treeline | ride the thermals: the faces throw free rising air |

- **Terrain**: one continuous landscape. Grass, then forest litter under the canopy, then bare rock
  and snow are painted by altitude and slope, not by region borders: the treeline (118 m) is where the
  trees actually stop, the snow line (152 m) is where the snow starts, and steep faces are always
  stone.
- **Real 2K PBR sets**: `Assets/Ground048_2K-PNG`, `Grass005_2K-PNG`, `Rocks007_2K-PNG` and
  `Bark001_2K-PNG` are converted by CI into `app/src/main/assets/hd/` (1024² ground, 512² grass,
  rock and bark), decoded on bake workers, and each region wears its set (the grass set for meadow
  and wood, the rock set for the range) with no extra tint: the vertex colour carries the region's
  own green (darker and cooler under the canopy) and the bare rock or snow colour, so the ground
  is natural green rather than tinted amber. The procedural bake stays the fallback.
- **Daylight sky**: the sky is the procedural `SkyModel` — a high white sun (about 53°), a pale
  blue horizon, a deep blue zenith and two cloud decks — evaluated into one HDR cubemap that is
  both the skybox and the IBL. Below the horizon the sky is a muted green-grey haze of distant
  land, and the materials' fog is the same horizon colour with an exponential squared falloff, so
  the far terrain, the water and the sky meet in one continuous horizon instead of at a photo-like
  band. (The EveningSky HDRI is no longer the world's sky: it is a low sunset, so it turned the
  whole valley amber and painted its photographed ground under the terrain edge.)
- **Planting**: the whole KayKit Forest Nature Pack — 16 trees, 7 bushes, 6 boulders and 6 grass
  clumps — is merged into the near and mid chunk meshes as one draw call each. Every tree picks
  its own species, height, turn and green (from deep blue green to sunlit olive, with the odd
  golden tree), so the wood is a mixed forest; trees thin out with altitude to the treeline, the
  meadow keeps scattered groves, bushes and boulders, and the range has only boulders and scree.
- **Grass**: real KayKit grass clumps streamed in 12 m cells around the bird (a 5 by 5 block, about
  60 m of 3D grass), one merged mesh per cell, dense in the meadow, thinner under the trees and
  almost gone above the treeline. Each clump's position, species, height and green come from its
  cell's own hash.
- **Medieval Village camps**: small camps of the Medieval Village MegaKit (crates, a wagon, stone piles,
  a fence run, a vine, a chimney, and a rare cottage of walls, door, roof and floor) in meadow and
  forest clearings.
- **Chunk streaming**: 192 m chunks, radius 5 (960 m of real ground), three LOD rings (48, 24 and
  12 cells a chunk), one chunk built per frame, nearest first; every chunk edge carries a skirt so
  the seams between LOD rings never open; one distant water plane (6 km) follows the camera and
  fades into the haze; one chunk is a single merged mesh per material.

## Flight — just above head height

- **Low flight**: a walker's eyes are at about 1.7 m, and the wing rides **1.4 m** above the ground.
  You are not a plane in the flight levels: hedgerows, trunks, camps and gates come at you, and the
  range is something you look up at until you choose to climb. The ceiling is the sky.
- **Steer in every direction**: the stick turns (left/right) and pitches (up/down). Pitch is held
  where you leave it and only eases level slowly when you release the stick, so a shallow climb is a
  light touch and a dive is a decision. A gentle roll-out keeps you off a wingtip.
- **Skimming**: a shallow touch of the ground is a skim that keeps your speed and costs nothing; only
  a steep dive into a face (over 22 m/s down the flight path) is a hard landing that costs health.
- **Camera locked behind the bird**: the camera rides a smoothed flight axis, never the bird's banked
  frame, so a barrel roll or a hard turn never swings it off to one side: the bird is always centred,
  seen from directly behind with its whole back to you, and the horizon stays level.
- **Thermals**: warm air climbs the range's faces. Lift is free (no stamina, no pitch) and strongest
  on the steepest, highest faces; the HUD shows a thermal ring and a percentage.
- **Manoeuvres and drakes**: boost, dive and roll (spends stamina, brief invulnerability), and four
  storm-drake lanes (owl, vulture, imp, puglin) with a 1.55 s telegraph and a dash you roll out of.
- **Touch, keyboard and gamepad**: drag the left side to steer, hold the right-hand buttons to boost,
  dive or roll. WASD or the stick to steer, Shift / R1 boost, Ctrl / L1 dive, Space / A roll, Esc or P
  pause. Analogue triggers, a D-pad hat and a ±18 % stick deadzone are handled; held controls are
  released on pause, focus loss and system dialogs.

## The loop — fourteen sky gates

The route is hand-authored, not generated: a closed loop of **14 sky gates** in a valley, so the
controls are taught in order.

1. **Gates 1–3 · Open grass** — low, wide meadow air: learn to steer and hold a line.
2. **Gates 4–6 · Climbing out** — out of the grass toward the treeline: learn the pitch control.
3. **Gates 7–9 · The wood** — tight turns between the crowns.
4. **Gates 10–12 · The range** — high on the thermals, up the saddles.
5. **Gates 13–14 · Glide home** — a long rest beat back to the first gate.

The gates are glowing rings in the world (gold for the one being flown to, dim blue for the rest, and
only the next few drawn), with a compass mark, a bearing arrow around the reticle, the distance, and
a climb/descend mark when the gate sits above or below the bird. Clearing a gate scores, hands back
stamina and chimes once; a gate missed for a long time is skipped rather than blocking the loop.

## Rendering — Filament 1.56, GLES 3.1+

- **Daylight HDR sky** evaluated per cubemap texel on the CPU (gradient, sun disc with limb glow,
  two cloud decks) and a ground haze below the horizon; skybox and IBL share the same cubemap.
- **Photometric exposure**: the cubemap is stored relative (about 1, the sun disc about 90) and the
  `IndirectLight` intensity scales it to 16,000 lux, with the 96,000 lux sun; the camera uses the
  real daylight exposure f/16, 1/125 s, ISO 100 (2.6e-5, which is Filament's own default and
  therefore what a 96,000 lux sun and a relative environment are calibrated for), which is what
  makes the sky blue and the sunlit grass mid-bright instead of a white frame. (Never the
  single-argument `Camera.setExposure(factor)`: it computes an ISO the API clamps to 204,800, so it
  cannot go below an exposure factor of 2,048 — 7.9e7 times, about 26 stops, too bright for a
  photometric sky.)
- **Diffuse sky light**: the same sky is projected on the CPU into three bands of spherical
  harmonics, so the ambient comes from the sky rather than from one averaged colour: a face turned up
  to the sky gets the sky it can see, one turned down only the haze the ground returns, and the
  windward and leeward sides of a ridge no longer share one ambient.
- **PBR materials** compiled in CI from `app/src/main/materials/*.mat` by Filament's `matc`
  (`terrain`, `nature`, `foliage`, `bird`, `crystal`, `water`, `village`). `nature` is the same
  PBR surface as the terrain but double sided, so grass blades and cards are seen from every side;
  the forest kit carries only its atlas, so a flat normal and a matte roughness stand in for the
  maps it has no texture for (a sampler left unset is undefined under Vulkan and samples black in
  GLES — that turned the wood into a mirror with a backwards normal).
- **Baked texture sets** at 256²/128² procedural, or the real 2K sets above.
- **Exponential squared haze** in every world material, toward the sky's own horizon colour, so
  distance dissolves the far ground and the water into the sky instead of ending at an edge.
- View pipeline: a directional shadow map (2048², PCF), SSAO, tight low bloom, ACES tone mapping,
  temporal dithering, FXAA; the near plane is 0.25 m so nothing clips at the bird.
- No additive layers follow the bird: the flight trail was a pool of additive quads that the HDR
  sky and bloom blew out into gold flares around the bird and the camera.

## UI

- Custom Canvas HUD: health/stamina, compass ribbon with the next gate marked, gate counter, gate
  cursor around the reticle with climb/descend, thermal ring, score with streak, shard count,
  level/XP, region pill, altitude/speed, virtual stick, boost/dive/roll buttons with cooldown arcs,
  pause.
- **Safe areas and scaling**: HUD and menus are laid out inside the display cutout and the system
  gesture areas, the 3D view keeps drawing edge to edge behind them, and every button is at least a
  48 dp touch target. The HUD never overlaps itself on a short or wide screen.
- **Programmatic screens** with a shared design system: title over the live 3D world, loading, pause,
  results, settings (quality, pitch, sound, camera shake, sensitivity), the Sanctuary hub with
  **Workshop** (four shard upgrades, five levels each), **Customise** (six plumage variants),
  **Field guide** (the three regions) and **The loop** (all fourteen gates).
- **Audio**: the JDSherbert UI pack — select, back, open, popup open/close, cancel, five cursor ticks
  on focus, two swipe takes, a rising chime on a shard pickup, a rounder gate chime, a pitched strike
  with ducked ambience, and the looping forest ambience (`ambient/forest.ogg`).
- Persistent save: best score, shards, wallet, XP/level, flights, distance, best gates, upgrades,
  plumage, settings.
- If the renderer fails to start, a small monospace panel shows the failing step; a healthy start
  shows the game only.

## Not in this build yet

Honest list:
1. Everything in `Assets/` is wired into the APK: the whole KayKit forest kit (trees, bushes,
   rocks and grass + atlas, copied by CI), the four real 2K PBR sets, the whole JDSherbert UI
   sound pack, the forest ambience, all nine bird GLBs (drakes and the ambient flock) and both
   Bestiary monsters as the last two drake lanes, and 12 Medieval Village pieces. The village and
   Bestiary geometry is `.gltf` + `.bin` without their texture sets: drawn in per-piece stone,
   timber and clay colours. The EveningSky HDRI is converted by CI but no longer used as the sky.
2. Abilities beyond boost/dive/roll and the thermals (the Workshop upgrades are in).
3. Verification: the recent batches are verified by the CI run on the latest push — compile, unit
   tests and the emulator launch.

## Credits

- KayKit Forest Nature Pack (Kay Lousberg) — CC0, the whole kit shipped as OBJ + atlas.
- Poly Haven Ground048, Grass005, Rocks007 and Bark001 (CC0) — real 2K PBR sets, downscaled by CI.
- EveningSky HDRI (Poly Haven, CC0) — in `Assets/` and converted by CI (no longer the world sky).
- JDSherbert Ultimate UI SFX Pack — menu, cursor, swipe, cancel, pickup, gate and strike sounds.
- Clement Panchout, Forest Of A Thousand Masks — forest ambience (converted to OGG by CI).
- Poly by Google birds and Bestiary Dungeon Monsters Kit — real glTF models for the drakes and the
  ambient flock, copied into `assets/birds/` by CI.
- Medieval Village MegaKit (Kay Lousberg) — CC0 pieces copied into `assets/village/` by CI.

## Build locally (optional)

```bash
# materials must be compiled first (needs Filament's matc)
tools/filament/bin/matc -a opengl -a vulkan -p mobile -O \
  -o app/src/main/assets/materials/terrain.filamat app/src/main/materials/terrain.mat
gradle :app:assembleRelease
```

CI does exactly this: download the Filament Linux tools, compile every `.mat`, then
`gradle :app:assembleRelease`.

## Layout

```
app/src/main/materials/   Filament material definitions (compiled in CI)
app/src/main/java/.../core/     SkyboundRenderer (scene + simulation + frame loop)
app/src/main/java/.../render/   sky IBL, texture baker, meshes, chunks, birds, gates, motes
app/src/main/java/.../world/    noise, the region field, terrain functions
app/src/main/java/.../game/     flight model, route, camera, save data, snapshots
app/src/main/java/.../ui/       HUD canvas + screens
```
