package com.pawar.skyboundhorizon.core

import android.content.Context
import android.view.Surface
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Renderer as FilamentRenderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.pawar.skyboundhorizon.Diag
import com.pawar.skyboundhorizon.audio.Sfx
import com.pawar.skyboundhorizon.game.CameraRig
import com.pawar.skyboundhorizon.game.InputState
import com.pawar.skyboundhorizon.game.Mode
import com.pawar.skyboundhorizon.game.Player
import com.pawar.skyboundhorizon.game.Plumage
import com.pawar.skyboundhorizon.game.Predator
import com.pawar.skyboundhorizon.game.Route
import com.pawar.skyboundhorizon.game.SaveData
import com.pawar.skyboundhorizon.game.Snapshot
import com.pawar.skyboundhorizon.game.UiCommand
import com.pawar.skyboundhorizon.game.Upgrades
import com.pawar.skyboundhorizon.render.BirdActor
import com.pawar.skyboundhorizon.render.BirdModel
import com.pawar.skyboundhorizon.render.CollectibleField
import com.pawar.skyboundhorizon.render.GateField
import com.pawar.skyboundhorizon.render.GltfBird
import com.pawar.skyboundhorizon.render.GltfLoader
import com.pawar.skyboundhorizon.render.MaterialLibrary
import com.pawar.skyboundhorizon.render.MoteField
import com.pawar.skyboundhorizon.render.FlockField
import com.pawar.skyboundhorizon.render.ObjModel
import com.pawar.skyboundhorizon.render.SkySystem
import com.pawar.skyboundhorizon.render.WorldStreamer
import com.pawar.skyboundhorizon.world.Biome
import com.pawar.skyboundhorizon.world.BiomeField
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Owns the Filament scene and the simulation. Everything here runs on the render thread;
 * the UI thread only writes [input] and pushes commands into [pendingCommands], and reads the
 * immutable [snapshot].
 */
class SkyboundRenderer(private val context: Context, private val save: SaveData) {

    @Volatile
    var snapshot: Snapshot = Snapshot()
        private set

    @Volatile
    var input: InputState = InputState()

    @Volatile
    var fps: Int = 0

    private val pendingCommands = ConcurrentLinkedQueue<Int>()

    private lateinit var engine: Engine
    private lateinit var renderer: FilamentRenderer
    private lateinit var scene: Scene
    private lateinit var view: View
    private lateinit var camera: Camera
    private var cameraEntity = 0
    private var swapChain: SwapChain? = null

    private var width = 1920
    private var height = 1080

    private val field = BiomeField()
    private val player = Player()
    private val cameraRig = CameraRig()
    /** The authored sky-gate route: the loop a flight is flown around. */
    private val route = Route(field)

    private lateinit var mats: MaterialLibrary
    private lateinit var sky: SkySystem
    private var streamer: WorldStreamer? = null
    private var bird: BirdModel? = null
    private var collectibles: CollectibleField? = null
    private var motes: MoteField? = null
    private var gates: GateField? = null
    private var flockField: FlockField? = null
    private var trailTimer = 0f
    private var dustTimer = 0f
    private val predators = ArrayList<Predator>(PREDATOR_LANES)
    private val predatorModels = ArrayList<BirdActor>(PREDATOR_LANES)
    private var threat = 0f
    private var hitStop = 0f
    private var thermalNow = 0f

    private var started = false
    private var mode = Mode.LOADING
    private var runShards = 0
    private var elapsed = 0f
    private var simTime = 0f
    private var streamTimer = 0f
    private var fpsAccum = 0f
    private var fpsFrames = 0
    private var previousRoll = false
    private var lastRunScore = 0
    private var lastRunShards = 0
    private var newBest = false

    fun init(engine: Engine) {
        if (started) return
        this.engine = engine
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        view.setScene(scene)
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)
        view.setCamera(camera)
        // Filament's View does not inherit the swap chain's size: Renderer::renderJob() bails out
        // on an empty viewport, which is a permanently black surface with no error at all.
        view.setViewport(Viewport(0, 0, width, height))

        val clear = FilamentRenderer.ClearOptions()
        clear.clear = true
        clear.clearColor = floatArrayOf(0.02f, 0.03f, 0.06f, 1.0f)
        renderer.setClearOptions(clear)

        configureView(save.quality)
        Diag.log("init: view")

        try {
            sky = SkySystem(engine, scene, context.assets)
            Diag.log("init: sky cpu")
            sky.build()
            Diag.log("init: sky ibl")
        } catch (t: Throwable) {
            Diag.fail("sky", t)
        }

        mats = MaterialLibrary(engine, context.assets)
        mats.load()
        mats.startBaking()
        Diag.log("init: materials")

        streamer = WorldStreamer(
            engine, scene,
            engine.transformManager,
            engine.renderableManager,
            field, mats, context.assets
        )
        motes = MoteField(
            engine, scene,
            engine.transformManager,
            engine.renderableManager,
            mats
        )
        // The authored route: 14 sky gates looping out of the meadow, through the wood, up the
        // range on the thermals and back down. Built once, so the loop is learnable.
        gates = GateField(
            engine, scene,
            engine.transformManager,
            engine.renderableManager,
            mats, route
        )
        Diag.log("route: ${Route.COUNT} gates, ${route.loopLength().toInt()} m loop")
        // the Sky Kingdom's ambient flock: the remaining real bird GLBs circling above the clouds
        val flockNames = listOf("eagle", "crow", "parrot", "gull", "heron", "eagleowl", "bird")
        val flockModels = ArrayList<ObjModel>(flockNames.size)
        for (name in flockNames) {
            GltfLoader.open(context.assets, "birds/$name.glb")?.let { flockModels.add(it) }
        }
        if (flockModels.isNotEmpty()) {
            val feather = mats.createBirdVariant(0.90f, 0.93f, 1.0f) ?: mats.plumage
            if (feather != null) {
                flockField = FlockField(
                    engine, scene,
                    engine.transformManager,
                    engine.renderableManager,
                    feather, flockModels
                )
            }
        }
        Diag.log("flock birds: ${flockModels.size}/${flockNames.size}")

        player.reset(0f, field.height(0f, 0f) + 11f, 0f, 0f)
        cameraRig.snap(player)
        started = true
        Diag.log("init: ready")
    }

    fun configureView(quality: Int) {
        if (!::view.isInitialized) return
        view.setAntiAliasing(View.AntiAliasing.FXAA)
        view.setToneMapping(View.ToneMapping.ACES)
        view.setDithering(View.Dithering.TEMPORAL)
        view.setShadowType(View.ShadowType.PCF)

        val ao = View.AmbientOcclusionOptions()
        ao.enabled = quality >= 1
        ao.radius = 0.55f
        ao.power = 1.35f
        ao.bias = 0.011f
        ao.intensity = 1.15f
        ao.quality = if (quality >= 2) View.QualityLevel.HIGH else View.QualityLevel.LOW
        view.setAmbientOcclusionOptions(ao)

        val bloom = View.BloomOptions()
        bloom.enabled = true
        bloom.strength = if (quality >= 2) 0.14f else 0.10f
        view.setBloomOptions(bloom)

        if (::mats.isInitialized) {
            mats.setFogDensity(if (quality >= 2) 0.00135f else 0.00175f)
        }
    }

    // ------------------------------------------------------------- surface

    fun attachSurface(surface: Surface) {
        if (!started) return
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = engine.createSwapChain(surface)
        Diag.log("swapchain ok")
    }

    fun detachSurface() {
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = null
    }

    fun resize(w: Int, h: Int) {
        width = max(1, w)
        height = max(1, h)
        // the viewport has to follow the surface, or the frame is skipped entirely
        if (::view.isInitialized) view.setViewport(Viewport(0, 0, width, height))
    }

    fun command(command: Int) {
        pendingCommands.add(command)
    }

    // ------------------------------------------------------------- frame

    fun frame(frameTimeNanos: Long, dtSeconds: Float) {
        if (!started) return
        val dt = dtSeconds.coerceIn(0f, 0.05f)
        simTime += dt

        processCommands()

        // stream world in
        streamTimer += dt
        if (streamTimer > 0.15f) {
            streamTimer = 0f
            streamer?.ensure(player.pos[0], player.pos[2])
        }
        mats.pump()
        // The title needs the bird and nothing else, so it appears while the world's texture
        // sets are still baking; chunks stream in as their biome set lands.
        if (mats.birdReady && mode == Mode.LOADING) enterTitle()
        streamer?.buildNext()

        if (mode != Mode.PAUSED && mode != Mode.RESULTS) {
            stepSimulation(dt)
        } else {
            player.update(0f, InputState(), field.height(player.pos[0], player.pos[2]))
        }

        // camera
        val camGround = field.height(cameraRig.position[0], cameraRig.position[2])
        if (mode != Mode.PAUSED) cameraRig.update(dt, player, camGround, mode == Mode.TITLE)
        camera.lookAt(
            cameraRig.position[0].toDouble(), cameraRig.position[1].toDouble(), cameraRig.position[2].toDouble(),
            cameraRig.target[0].toDouble(), cameraRig.target[1].toDouble(), cameraRig.target[2].toDouble(),
            cameraRig.up[0].toDouble(), cameraRig.up[1].toDouble(), cameraRig.up[2].toDouble()
        )
        camera.setProjection(
            cameraRig.fov.toDouble(),
            width.toDouble() / height.toDouble(),
            0.4,
            3600.0,
            Camera.Fov.VERTICAL
        )

        // atmosphere follows the camera
        if (::mats.isInitialized) {
            if (::sky.isInitialized) {
                sky.setBiomeMood(field.dominant(player.pos[0], player.pos[2]))
            }
            val horizon = if (::sky.isInitialized) sky.horizonColor else floatArrayOf(0.60f, 0.72f, 0.88f)
            mats.updateEnvironment(
                cameraRig.position[0], cameraRig.position[1], cameraRig.position[2],
                horizon[0] * 0.85f,
                horizon[1] * 0.85f,
                horizon[2] * 0.88f,
                simTime
            )
        }

        // bird pose
        bird?.let {
            val flap = if (mode == Mode.PAUSED) player.flapPhase * 0.35f else player.flapPhase
            it.pose(
                player.pos[0], player.pos[1], player.pos[2],
                player.right[0], player.right[1], player.right[2],
                player.up[0], player.up[1], player.up[2],
                player.forward[0], player.forward[1], player.forward[2],
                flap,
                0f
            )
        }

        // the Sky Kingdom's flock circles above the cloud deck
        flockField?.update(dt, player.pos[0], player.pos[1], player.pos[2])

        // the gates turn, and the gold one steps around the loop as it is cleared
        gates?.let {
            it.update(dt)
            it.setVisibility()
        }

        // flight motes: shed by the bird and billboarded to the camera
        motes?.let { mf ->
            val fx = cameraRig.target[0] - cameraRig.position[0]
            val fy = cameraRig.target[1] - cameraRig.position[1]
            val fz = cameraRig.target[2] - cameraRig.position[2]
            val fl = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-4f)
            val nfx = fx / fl
            val nfy = fy / fl
            val nfz = fz / fl
            val cx = cameraRig.up[0]
            val cy = cameraRig.up[1]
            val cz = cameraRig.up[2]
            // right = forward x up, then the true up = right x forward
            var rx = nfy * cz - nfz * cy
            var ry = nfz * cx - nfx * cz
            var rz = nfx * cy - nfy * cx
            val rl = sqrt(rx * rx + ry * ry + rz * rz)
            if (rl > 1e-5f) {
                rx /= rl; ry /= rl; rz /= rl
            } else {
                rx = 1f; ry = 0f; rz = 0f
            }
            val ux = ry * nfz - rz * nfy
            val uy = rz * nfx - rx * nfz
            val uz = rx * nfy - ry * nfx
            mf.update(dt, rx, ry, rz, ux, uy, uz, nfx, nfy, nfz)
        }

        // fps
        fpsAccum += dt
        fpsFrames++
        if (fpsAccum >= 0.5f) {
            fps = (fpsFrames / fpsAccum).toInt()
            fpsAccum = 0f
            fpsFrames = 0
        }

        publishSnapshot()

        val sc = swapChain ?: return
        renderer.beginFrame(sc, frameTimeNanos)
        renderer.render(view)
        renderer.endFrame()

        renderedFrames++
        Diag.frames = renderedFrames
        if (renderedFrames == 1) Diag.log("first frame")
        if (renderedFrames == 120 && Diag.fatal == null) {
            Diag.healthy = true
            Diag.log("rendering stable")
        }
        if (renderedFrames % 180 == 0) {
            Diag.log("fps $fps  chunks ${streamer?.chunkCount ?: 0}  mats ${(mats.progress * 100).toInt()}%  mode $mode")
        }
        if (renderedFrames == 60) {
            Diag.log(
                "cam ${cameraRig.position[0].toInt()},${cameraRig.position[1].toInt()},${cameraRig.position[2].toInt()}" +
                    " -> ${cameraRig.target[0].toInt()},${cameraRig.target[1].toInt()},${cameraRig.target[2].toInt()}" +
                    " up ${cameraRig.up[1]} fov ${cameraRig.fov.toInt()} view ${width}x$height"
            )
        }
    }

    private var renderedFrames = 0

    private fun stepSimulation(dt: Float) {
        // impact shake honours the settings toggle, for motion-sensitive players
        cameraRig.shakeScale = if (save.shake) 1f else 0f
        // A short freeze on an impact gives it weight. The camera and the HUD keep moving,
        // only the flight and its timers hold still, and the longest freeze wins when a
        // pickup and a strike land together.
        var simDt = dt
        if (hitStop > 0f) {
            hitStop -= dt
            simDt = 0f
        }
        val ground = field.height(player.pos[0], player.pos[2])
        val effective = if (mode == Mode.TITLE || mode == Mode.LOADING) autopilot(ground) else tunedInput()
        player.update(simDt, effective, ground)

        // A thermal lifts the bird without spending stamina: the mountain faces throw rising
        // air, so the range is climbed by finding the crest rather than by holding the stick.
        if (simDt > 0f) {
            val lift = field.thermal(player.pos[0], player.pos[2])
            if (lift > 0.02f) {
                player.applyLift(lift * THERMAL_LIFT * simDt)
                thermalNow = lift
            } else {
                thermalNow = 0f
            }
        } else {
            thermalNow = 0f
        }

        if (mode == Mode.FLYING) {
            elapsed += simDt
            collectibles?.let {
                val got = it.update(simDt, player.pos[0], player.pos[1], player.pos[2])
                if (got > 0) {
                    runShards += got
                    cameraRig.addShake(0.12f)
                    hitStop = maxOf(hitStop, 0.035f)
                    Sfx.pickup()
                }
            }
            updatePredators(simDt)
            emitFlightMotes(simDt)
            // A cleared gate is the flight's spine: score, a stamina refund to reward the line,
            // and a chime on top of the shard sound so the two never read as the same event.
            if (route.update(player.pos[0], player.pos[1], player.pos[2])) {
                player.refundStamina(GATE_STAMINA)
                cameraRig.addShake(0.10f)
                Sfx.gate()
            }
            // a gate missed for a long time is skipped rather than blocking the loop forever
            if (route.distanceToNext(player.pos[0], player.pos[1], player.pos[2]) > 620f) {
                route.skipAhead()
            }
            if (player.crashed) finishFlight()
            if (player.lastDamage > 0f) cameraRig.addShake(0.25f)
        } else {
            collectibles?.update(simDt, player.pos[0], player.pos[1], player.pos[2])
            threat = 0f
        }
    }

    companion object {
        /** The storm drakes: two birds and two Bestiary monsters, each in its own lane. */
        private val PREDATOR_GLB = arrayOf("owl", "vulture", "imp", "puglin")
        private const val PREDATOR_LANES = 4

        /** Metres per second of climb a full-strength thermal gives at the crest. */
        private const val THERMAL_LIFT = 9.5f

        /** Stamina handed back for a cleared gate. */
        private const val GATE_STAMINA = 0.18f
    }

    private fun ensurePredators() {
        if (predators.isNotEmpty()) return
        val base = mats.plumage ?: return
        val variant = mats.createBirdVariant(0.44f, 0.42f, 0.55f) ?: base
        for (i in 0 until PREDATOR_LANES) {
            val glb = loadPredatorGlb(i)
            val model: BirdActor = if (glb != null) {
                // the real model, normalised to the drake's wingspan
                GltfBird(
                    engine, scene,
                    engine.transformManager,
                    engine.renderableManager,
                    variant, glb, if (i < 2) 0.80f else 0.95f
                )
            } else {
                BirdModel(
                    engine, scene,
                    engine.transformManager,
                    engine.renderableManager,
                    variant,
                    1.35f + i * 0.12f
                ).also { it.create() }
            }
            model.visible = false
            predators.add(Predator(i))
            predatorModels.add(model)
        }
    }

    /** The real model for a drake lane (owl, vulture, imp, puglin), or null when it is not in the APK. */
    private fun loadPredatorGlb(lane: Int): ObjModel? {
        val name = PREDATOR_GLB[lane % PREDATOR_GLB.size]
        val model = GltfLoader.open(context.assets, "birds/$name.glb")
        Diag.log("drake glb $name: ${if (model != null) "${model.positions.size / 3} verts" else "missing"}")
        return model
    }

    private fun updatePredators(dt: Float) {
        if (predators.isEmpty()) return
        var maxThreat = 0f
        for (i in predators.indices) {
            val p = predators[i]
            val model = predatorModels[i]
            if (!p.alive) {
                model.visible = false
                if (elapsed > 9f + i * 16f) {
                    p.spawn(player.pos[0], player.pos[1], player.pos[2], player.heading)
                    model.visible = true
                }
                continue
            }
            val ground = field.height(p.pos[0], p.pos[2])
            if (p.update(dt, player, ground)) {
                player.damage(0.26f)
                cameraRig.addShake(0.95f)
                hitStop = maxOf(hitStop, 0.075f)
                Sfx.strike()
                if (player.crashed) finishFlight()
            }
            val dx = p.pos[0] - player.pos[0]
            val dz = p.pos[2] - player.pos[2]
            if (dx * dx + dz * dz > 810000f) {
                p.despawn()
                model.visible = false
            } else {
                model.pose(
                    p.pos[0], p.pos[1], p.pos[2],
                    p.right[0], p.right[1], p.right[2],
                    p.up[0], p.up[1], p.up[2],
                    p.forward[0], p.forward[1], p.forward[2],
                    p.flap
                )
            }
            maxThreat = maxOf(maxThreat, p.threat(player))
        }
        threat = maxThreat
    }

    /** Sheds gold trail motes off the tail and pale wing dust off the primaries. */
    private fun emitFlightMotes(dt: Float) {
        val field = motes ?: return
        // boosting pours the trail, so a dive reads faster than a glide
        val rate = if (player.boosting || player.diving) 1.75f else 1f
        trailTimer += dt
        if (trailTimer >= 0.045f / rate) {
            trailTimer = 0f
            val wobble = sin(elapsed * 9f) * 0.16f
            val x = player.pos[0] - player.forward[0] * 0.62f + player.right[0] * wobble
            val y = player.pos[1] - player.forward[1] * 0.62f + 0.03f + wobble * 0.35f
            val z = player.pos[2] - player.forward[2] * 0.62f + player.right[2] * wobble
            val back = if (player.diving) 1.4f else 2.1f
            field.emitTrail(
                x, y, z,
                -player.forward[0] * back,
                -player.forward[1] * back + 0.35f,
                -player.forward[2] * back
            )
        }
        dustTimer += dt
        if (dustTimer >= 0.075f / rate) {
            dustTimer = 0f
            val side = if ((elapsed * 12f).toInt() and 1 == 0) -1f else 1f
            val span = 0.48f
            val x = player.pos[0] + player.right[0] * side * span + player.up[0] * 0.12f
            val y = player.pos[1] + player.right[1] * side * span + player.up[1] * 0.12f
            val z = player.pos[2] + player.right[2] * side * span + player.up[2] * 0.12f
            field.emitDust(
                x, y, z,
                player.right[0] * side * 0.75f - player.forward[0] * 1.1f,
                0.30f,
                player.right[2] * side * 0.75f - player.forward[2] * 1.1f
            )
        }
    }

    private fun autopilot(ground: Float): InputState {
        // The title screen's bird skims the meadow, climbing only over the ridges, so the
        // opening shot shows the world at the scale the player will fly it.
        var pitch = sin(simTime * 0.37f) * 0.10f
        val clearance = player.pos[1] - ground
        if (clearance < 6f) pitch = 0.55f
        if (clearance > 34f) pitch = -0.30f
        return InputState(
            stickX = sin(simTime * 0.19f) * 0.22f,
            stickY = pitch,
            boosting = false,
            diving = false,
            roll = false
        )
    }

    private fun tunedInput(): InputState {
        val raw = input
        val sens = save.sensitivity.coerceIn(0.4f, 1.8f)
        val pitchSign = if (save.invertPitch) -1f else 1f
        val rollPressed = raw.roll && !previousRoll
        previousRoll = raw.roll
        return InputState(
            stickX = (raw.stickX * sens).coerceIn(-1f, 1f),
            stickY = (raw.stickY * sens * pitchSign).coerceIn(-1f, 1f),
            boosting = raw.boosting,
            diving = raw.diving,
            roll = rollPressed
        )
    }

    // ------------------------------------------------------------- modes

    private fun enterTitle() {
        mode = Mode.TITLE
        bird = buildPlayerBird()
        collectibles = mats.crystal?.let {
            CollectibleField(
                engine, scene,
                engine.transformManager,
                engine.renderableManager,
                it, field
            )
        }
        applyLoadout()
        Diag.log(
            "title: bird y ${player.pos[1].toInt()} over ground " +
                "${field.height(player.pos[0], player.pos[2]).toInt()}, sun ${sky.sunIntensity.toInt()} lux"
        )
        publishSnapshot()
    }

    private fun startFlight() {
        val seed = save.flights
        val startX = ((seed % 5) - 2) * 380f
        val startZ = ((seed / 5 % 5) - 2) * 380f
        val ground = field.height(startX, startZ)
        player.reset(startX, ground + 110f, startZ, 0f)
        cameraRig.snap(player)
        runShards = 0
        elapsed = 0f
        collectibles?.reset()
        route.reset()
        streamTimer = 1f
        trailTimer = 0f
        dustTimer = 0f
        ensurePredators()
        for (p in predators) p.despawn()
        for (m in predatorModels) m.visible = false
        threat = 0f
        hitStop = 0f
        mode = Mode.FLYING
        applyLoadout()
        publishSnapshot()
    }

    /** The player's bird in the plumage picked in Customise; the base set when unavailable. */
    private fun buildPlayerBird(): BirdModel? {
        val base = mats.plumage ?: return null
        val variant = Plumage.of(save.plumage)
        val material = mats.createBirdVariant(variant.tintR, variant.tintG, variant.tintB) ?: base
        val model = BirdModel(
            engine, scene,
            engine.transformManager,
            engine.renderableManager,
            material
        )
        model.create()
        return model
    }

    /** Workshop upgrades apply from the next frame on: speed, stamina, damage and shard reach. */
    private fun applyLoadout() {
        player.configure(
            Upgrades.speedScale(save.upgrade(Upgrades.TAILWIND)),
            Upgrades.damageScale(save.upgrade(Upgrades.EMBER)),
            Upgrades.staminaScale(save.upgrade(Upgrades.WING)),
        )
        collectibles?.configure(Upgrades.reachScale(save.upgrade(Upgrades.KEEN)))
    }

    private fun finishFlight() {
        if (mode != Mode.FLYING && mode != Mode.PAUSED) return
        val score = currentScore()
        newBest = score > save.bestScore
        if (newBest) save.bestScore = score
        save.totalShards += runShards
        save.xp += score / 6
        save.flights += 1
        if (route.cleared > save.bestGates) save.bestGates = route.cleared
        save.distanceTotal += player.distance.toInt()
        lastRunScore = score
        lastRunShards = runShards
        mode = Mode.RESULTS
        publishSnapshot()
    }

    private fun processCommands() {
        while (true) {
            val cmd = pendingCommands.poll() ?: break
            when (cmd) {
                UiCommand.START_FLIGHT -> startFlight()
                UiCommand.PAUSE -> if (mode == Mode.FLYING) {
                    mode = Mode.PAUSED
                    publishSnapshot()
                }
                UiCommand.RESUME -> if (mode == Mode.PAUSED) {
                    mode = Mode.FLYING
                    publishSnapshot()
                }
                UiCommand.END_FLIGHT -> finishFlight()
                UiCommand.QUIT_TO_TITLE -> {
                    mode = Mode.TITLE
                    player.reset(0f, field.height(0f, 0f) + 95f, 0f, 0f)
                    cameraRig.snap(player)
                    elapsed = 0f
                    runShards = 0
                    threat = 0f
                    for (p in predators) p.despawn()
                    for (m in predatorModels) m.visible = false
                    collectibles?.reset()
                    hitStop = 0f
                    publishSnapshot()
                }
                UiCommand.APPLY_QUALITY -> configureView(save.quality)
                UiCommand.APPLY_LOADOUT -> {
                    applyLoadout()
                    // Rebuild the bird so a newly worn plumage shows at once.
                    if (mode == Mode.TITLE || mode == Mode.FLYING) {
                        bird?.destroy()
                        bird = buildPlayerBird()
                    }
                }
            }
        }
    }

    private fun currentScore(): Int =
        (player.distance * 0.35f + runShards * 120f + route.cleared * 250f + elapsed * 3f).toInt()

    private fun publishSnapshot() {
        val biome = Biome.all[field.dominant(player.pos[0], player.pos[2])]
        snapshot = Snapshot(
            mode = mode,
            health = player.health,
            stamina = player.stamina,
            speed = player.speed,
            altitude = player.pos[1],
            heading = player.headingDegrees(),
            score = currentScore(),
            shards = runShards,
            biome = biome.displayName,
            distance = player.distance,
            elapsed = elapsed,
            loading = if (::mats.isInitialized) mats.progress else 0f,
            level = save.level,
            xp = save.xpIntoLevel,
            best = save.bestScore,
            boosting = player.boosting,
            rollReady = player.rollTime <= 0f && player.rollCooldown <= 0f,
            fps = fps,
            threat = threat,
            lastRunShards = lastRunShards,
            lastRunScore = lastRunScore,
            newBest = newBest,
            // the route: which gate to fly to, where it is, and how the run is going
            gate = route.next + 1,
            gateTotal = Route.COUNT,
            gateBearing = route.bearingToNext(player.pos[0], player.pos[2]),
            gateDistance = route.distanceToNext(player.pos[0], player.pos[1], player.pos[2]),
            gateHeight = route.heightToNext(player.pos[1]),
            gatesCleared = route.cleared,
            gateStreak = route.streak,
            gateBeat = route.beatOf(route.next),
            thermal = thermalNow,
            skimming = player.skimming,
        )
    }

    fun destroy() {
        if (!started) return
        for (m in predatorModels) m.destroy()
        predatorModels.clear()
        predators.clear()
        bird?.destroy()
        bird = null
        collectibles?.destroy()
        collectibles = null
        flockField?.destroy()
        flockField = null
        motes?.destroy()
        motes = null
        gates?.destroy()
        gates = null
        streamer?.destroy()
        streamer = null
        mats.destroy()
        sky.destroy()
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = null
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroyScene(scene)
        started = false
    }
}