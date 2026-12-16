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

## What is in this build (v0.1 — renderer, flight, world)

**Rendering — Filament 1.56, GLES 3.1+**
- Procedural **HDR sky evaluated per cubemap texel** on the CPU (gradient + sun disc with limb
  glow + two cloud decks), uploaded as an `RGBA16F` cubemap. One copy is the skybox, and
  `IndirectLight.reflections()` prefilters the same cubemap into the scene's **IBL**, so every
  surface is lit by the sky it flies under. The directional sun is derived from the same vector as
  the visible disc, so shadows always agree with the sun.
- **PBR materials** compiled from `app/src/main/materials/*.mat` by Filament's `matc` in CI
  (`terrain`, `foliage`, `bird`, `crystal`, `water`, `mote`, `village`). Albedo/normal/roughness,
  vertex biome tint, distance fog, alpha-masked foliage, double-sided plumage, an additive glow for
  the flight motes and a vertex-coloured stone/timber material for the village pieces.
- Baked **procedural PBR texture sets at 256²/128²** while the game loads: grass, rock, sand,
  snow, bark, leaf canopy, plumage, water normals — albedo + derived normal + roughness, with
  GPU mip generation. The sets bake **in parallel across the phone's cores**, and the bird's
  plumage set is baked first, so the title screen appears immediately and the world's sets
  stream in behind it.
- **Real 2K PBR sets in the APK**: CI converts `Assets/Ground048_2K-PNG` (1024² ground),
  `Assets/Grass005_2K-PNG` (512² grass), `Assets/Rocks007_2K-PNG` (512² rock) and
  `Assets/Bark001_2K-PNG` (512² bark) into `app/src/main/assets/hd/`, decodes them on bake
  workers (so PNG decoding never blocks the render thread), and dresses each biome with its
  set and a palette-derived tint — grass for Forest, Isles and Amber Valley, rock for
  Highlands, Canyon and Volcanic Reach, ground for the Sky Kingdom. The three real sets are
  held until all have arrived, so no biome is built twice; the procedural bake stays as the
  fallback when a set is missing. The EveningSky HDRI (EXR → `hd/sky.hdr`) is decoded and
  sampled on the phone, with the procedural sky as fallback.
- View pipeline: a directional **shadow map** (2048², PCF), **SSAO**, **bloom**, ACES tone
  mapping, temporal dithering, FXAA. The view gets its viewport from the surface size: Filament
  draws nothing at all while that viewport is empty.

**World**
- 7 biomes blended continuously over a warped 2D biome field: Emerald Forest, Frozen Highlands,
  Ochre Canyon, Tropical Isles, Amber Valley, Volcanic Reach, Sky Kingdom. Each drives terrain
  profile, palette, texture set, canopy tint, fog and tree density.
- Chunk streaming (192 m chunks, radius 4, three LOD rings), merged foliage geometry with
  props/trunks, one ocean plane that follows the camera, one chunk built per frame.
- **Floating sky-island spires**: the Sky Kingdom's chunks get four tall crossed-card spires
  floating above the cloud deck, merged into the chunk's own mesh (no extra draw call).
- **Real art in the near chunks**: the KayKit Forest Nature Pack (CC0) is now shipped in
  `app/src/main/assets/forest/` as OBJ + its shared atlas. A small OBJ reader
  ([ObjLoader.kt](app/src/main/java/com/pawar/skyboundhorizon/render/ObjLoader.kt)) parses trees,
  bushes, rocks and grass once at start, and the streamer merges them into one mesh per chunk —
  a whole forest is one draw call, lit by the same sky IBL and shadows as the terrain.
- **A glTF 2.0 reader and real bird models**: [GltfLoader.kt](app/src/main/java/com/pawar/skyboundhorizon/render/GltfLoader.kt)
  reads `.glb` containers and `.gltf` + `.bin` pairs (accessors, buffer views, node transforms,
  missing normals filled from the triangles) as flat-shaded geometry, so the storm drakes now draw
  the real owl and vulture GLBs from the Poly by Google sets, with the sculpted two-segment bird
  kept as the fallback when a file is missing.
- **The Sky Kingdom community**: the rest of the bird GLBs (eagle, crow, parrot, gull,
  heron, eagle owl and bird) fly as a seven-bird ambient flock circling above the cloud deck
  around the player — one real model per member, awake only above 190 m so a canyon glide stays
  quiet. Pure orbit simulation in `game/Flock.kt` with JVM tests; the renderer poses one
  `GltfBird` per member.
- **Storm drakes take real forms**: the four lanes now draw two Poly by Google birds (owl,
  vulture) and the two Bestiary dungeon monsters (Imp, Puglin) from the GLB files in
  `assets/birds/`, each with the sculpted bird as the fallback. The Bestiary lanes rouse
  later (41 s and 57 s into a flight) and fly a little larger.
- **Medieval Village camps**: small pieces of the Medieval Village MegaKit (`.gltf` + `.bin`,
  copied by CI into `app/src/main/assets/village/`) are merged into near chunks as a clearing
  camp — crates, a wagon, stone piles, a fence run, a vine and a chimney — sized from each
  piece's own height and drawn in stone, timber and clay colours. One camp in twelve also gets a
  small cottage of plaster walls (one with a window, one with a door), a wood floor, a roof and
  a real door leaf.

**Flight and creatures**
- 360° heading/pitch flight with banked turns, spring-damped speed, dive acceleration,
  boosted sprint that spends stamina, barrel roll with i-frames, terrain contact damage,
  spring chase camera with bank coupling, speed FOV kick and impact shake.
- **Storm drake predators** with telegraphed strikes: they orbit, rear up for 1.5 s while the HUD
  flashes a warning and the screen edges pulse red, then commit to a dash that leads your flight
  path. Roll during the telegraph to slip it; take 26 % damage otherwise. Four lanes (owl,
  vulture, imp and puglin) spawn at 9 s, 25 s, 41 s and 57 s into a flight.
- **Touch, keyboard and gamepad**: drag the left side of the screen to steer and hold the
  right-hand buttons to boost, dive or roll. On a keyboard or controller, use WASD or the stick
  to steer, Shift / R1 to boost, Ctrl / L1 to dive, Space / A to roll and Esc or P to pause.
  Analogue triggers, a D-pad hat and a ±18 % stick deadzone are handled, and every held
  control is released when a flight is paused, the window loses focus or a system dialog opens.
- **Impact feedback**: a short 75 ms freeze on a predator strike and a 35 ms freeze with a
  small camera kick on a shard pickup; the camera and the HUD keep moving through the freeze.
  A damaged or shard pickup also gives a light haptic tick through the system haptic setting.
- **Flight motes**: a fixed pool of 24 additive billboards shed in flight — gold trail motes off
  the tail and pale dust off the wing tips, faster when boosting or diving. One shared quad, one
  transform per mote billboarded to the camera, and each mote fades on its own; dead motes leave
  the scene, so a calm sky costs nothing.
- Sky shards spawn deterministically per world cell, bob and spin, and are picked up by proximity.

**UI**
- Custom Canvas HUD: health/stamina, compass ribbon with cardinal marks, score, shard count,
  level/XP, biome pill, altitude/speed readout, virtual stick, boost/dive/roll buttons with
  cooldown arcs, pause.
- **Safe areas and scaling**: the HUD and every menu are laid out inside the display cutout and
  the system gesture areas, the 3D view keeps drawing edge to edge behind them, and the pause
  button and every menu button are at least a 48 dp touch target. The HUD is positioned from
  the safe area, so the compass, threat banner, biome pill and controls never overlap on a
  short or wide screen.
- Programmatic screens with a shared design system: title over the live 3D world, loading,
  pause, results, settings (quality preset, pitch mode, sound, camera shake, sensitivity), the Sanctuary hub
  with **Workshop** (four shard upgrades, five levels each: Wing Strength, Tailwind, Ember Skin,
  Keen Eye), **Customise** (six plumage variants, one more unlocked every second level),
  **Encyclopedia** (the seven skies and their hazards) and the **Sky map**.
- **Sky mood per biome**: the directional sun is tinted and its intensity nudged as the
  dominant region changes — warm leaf light in the Emerald Forest, cold white over the Frozen
  Highlands, ochre in the Canyon, amber in Amber Valley, smoky red over Volcanic Reach and
  pale blue in the Sky Kingdom.
- **Audio**: the whole JDSherbert UI pack is wired — select, back, open, popup open/close,
  cancel (a declined upgrade or a locked plumage), five cursor ticks as focus moves between the
  buttons, two swipe takes as a Sanctuary panel takes the screen over, a rising chime on a shard
  pickup, a pitched down hit and a ducked ambience on a drake strike, and the looping forest
  ambience (`ambient/forest.ogg`, converted by CI) that pauses with the app.
- Persistent save: best score, shards and the shard wallet, XP/level, flights, distance,
  upgrades, plumage, settings.
- If the renderer ever fails to start, a small monospace panel appears in the top-left with the
  failing step; a healthy start shows the game only.

## Not in this build yet

Honest list:
1. **Everything in `Assets/` is now used in the APK**: the KayKit forest kit (trees, bushes,
   rocks, grass + atlas), the four real 2K PBR sets (ground, grass, rock, bark), the EveningSky
   HDRI, the whole JDSherbert UI sound pack, the forest ambience, all nine bird GLBs (two drakes
   plus the seven-bird Sky Kingdom flock), both Bestiary monsters (imp, puglin — the last two
   drake lanes) and twelve Medieval Village pieces (camp props plus walls, a door, a roof and a
   floor for the cottages). The village and Bestiary geometry comes from `.gltf` + `.bin` pairs
   without their texture sets: they are drawn in per-piece stone, timber and clay colours.
2. Abilities beyond boost/dive/roll as flight abilities (the Workshop upgrades are in).
3. **Verification**: the recent batches (HD grass/rock sets, sky moods and popup sounds, sky
   spires, real bird GLBs, the rest of the UI pack, flight motes, village camps, the Sky Kingdom
   flock, the Bestiary drake lanes, the village cottages, the mote-field compile fixes and the
   camera-shake setting) are verified by the CI run on the latest push: it compiles, runs the
   unit tests and launches the APK on the emulator.

## Credits

- KayKit Forest Nature Pack (Kay Lousberg) — CC0, shipped as OBJ + atlas.
- Poly Haven Ground048, Grass005, Rocks007 and Bark001 (CC0) — real 2K PBR sets, downscaled
  by CI.
- EveningSky HDRI (Poly Haven, CC0) — decoded into the sky cubemap.
- JDSherbert Ultimate UI SFX Pack — menu, cursor, swipe, cancel, pickup and strike sounds.
- Clement Panchout, Forest Of A Thousand Masks — forest ambience (converted to OGG by CI).
- Poly by Google birds (Owl, Griffon Vulture, Eagle, Crow, Parrot, Flying gull, Heron,
  Eurasian eagle owl, Bird) — real glTF models for the drakes and the Sky Kingdom flock,
  copied into `assets/birds/` by CI.
- Bestiary Dungeon Monsters Kit (Imp, Puglin) — real glTF models for the two heavier drake
  lanes, copied into `assets/birds/` by CI.
- Medieval Village MegaKit (Kay Lousberg) — CC0 crates, wagon, stone piles, fencing, vines,
  chimney, plaster walls, door, roof and floor, copied into `assets/village/` by CI.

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
app/src/main/java/.../render/   sky IBL, texture baker, meshes, chunks, bird, collectibles
app/src/main/java/.../world/    noise, biome field, terrain functions
app/src/main/java/.../game/     flight model, camera, save data, snapshots
app/src/main/java/.../ui/       HUD canvas + screens
```
