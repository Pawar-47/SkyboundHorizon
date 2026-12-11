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
  glow + two cloud decks), uploaded as an `RGBA16F` cubemap. One copy is the skybox, a
  `generatePrefilterMipmap` copy becomes the **IndirectLight**, so every surface is lit by the sky
  it flies under. The directional sun is derived from the same vector as the visible disc, so
  shadows always agree with the sun.
- **PBR materials** compiled from `app/src/main/materials/*.mat` by Filament's `matc` in CI
  (`terrain`, `foliage`, `bird`, `crystal`, `water`). Albedo/normal/roughness, vertex biome tint,
  distance fog, alpha-masked foliage, double-sided plumage.
- Baked **procedural PBR texture sets at 512²/256²** on a worker thread while the game loads:
  grass, rock, sand, snow, bark, leaf canopy, plumage, water normals — albedo + derived normal +
  roughness, with GPU mip generation.
- View pipeline: cascaded-directional **shadow maps** (2048², PCF), **SSAO**, **bloom**,
  ACES tone mapping, temporal dithering, FXAA.

**World**
- 7 biomes blended continuously over a warped 2D biome field: Emerald Forest, Frozen Highlands,
  Ochre Canyon, Tropical Isles, Amber Valley, Volcanic Reach, Sky Kingdom. Each drives terrain
  profile, palette, texture set, canopy tint, fog and tree density.
- Chunk streaming (192 m chunks, radius 4, three LOD rings), merged foliage geometry with
  props/trunks, one ocean plane that follows the camera, one chunk built per frame.

**Flight and creatures**
- 360° heading/pitch flight with banked turns, spring-damped speed, dive acceleration,
  boosted sprint that spends stamina, barrel roll with i-frames, terrain contact damage,
  spring chase camera with bank coupling, speed FOV kick and impact shake.
- **Storm drake predators** with telegraphed strikes: they orbit, rear up for 1.5 s while the HUD
  flashes a warning and the screen edges pulse red, then commit to a dash that leads your flight
  path. Roll during the telegraph to slip it; take 26 % damage otherwise.
- Sky shards spawn deterministically per world cell, bob and spin, and are picked up by proximity.

**UI**
- Custom Canvas HUD: health/stamina, compass ribbon with cardinal marks, score, shard count,
  level/XP, biome pill, altitude/speed readout, virtual stick, boost/dive/roll buttons with
  cooldown arcs, pause.
- Programmatic screens with a shared design system: title over the live 3D world, loading,
  pause, results, settings (quality preset, pitch mode, sensitivity), sanctuary.
- Persistent save: best score, shards, XP/level, flights, distance, settings.

## Not in this build yet

Honest list, in the order it is coming:
1. **The `Assets/` packs are not wired in.** The project folder now holds real art (a stylized
   nature MegaKit with glTF/OBJ/FBX trees, rocks, grass and bushes, a 512² surface texture pack,
   a terrain OBJ and animation libraries). They are git-ignored and unused: this build still
   renders the baked procedural PBR sets. Next step is a Filament `gltfio` loader (or an
   OBJ→glTF conversion step in CI) so trees, rocks and grass become real HD geometry, with the
   texture pack replacing the generated albedo.
2. Abilities beyond boost/dive/roll, and the workshop upgrades that spend shards.
3. Customise (plumage variants), encyclopedia and the full sanctuary map screen.
4. Audio: no sound or music in this build.
5. Sky mood per biome, floating sky-islands in the Sky Kingdom, particle systems, extra polish.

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
