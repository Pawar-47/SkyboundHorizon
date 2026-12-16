package com.pawar.skyboundhorizon.game

/**
 * Flight motes: a small fixed pool of soft billboards shed by the bird - gold trail motes off
 * the tail and pale wing dust off the primaries. Pure simulation, so the JVM tests pin the
 * pooling, the fade and the reuse of dead slots; the renderer only draws it.
 */
class Motes(val capacity: Int = DEFAULT_CAPACITY) {

    companion object {
        const val TRAIL = 0
        const val DUST = 1
        const val DEFAULT_CAPACITY = 24

        /** Drag on a mote, per second: air slows the shed speed before it fades away. */
        private const val DRAG = 1.6f
    }

    val x = FloatArray(capacity)
    val y = FloatArray(capacity)
    val z = FloatArray(capacity)
    val vx = FloatArray(capacity)
    val vy = FloatArray(capacity)
    val vz = FloatArray(capacity)
    val life = FloatArray(capacity)
    val maxLife = FloatArray(capacity)
    val size = FloatArray(capacity)
    val kind = IntArray(capacity)
    val r = FloatArray(capacity)
    val g = FloatArray(capacity)
    val b = FloatArray(capacity)

    /** How many motes are alive right now. */
    var aliveCount = 0
        private set

    private var next = 0

    /**
     * Puts a mote in the first dead slot, or recycles the oldest when the pool is full.
     * Returns the slot, or -1 when the capacity is zero.
     */
    fun spawn(
        kind: Int,
        x: Float, y: Float, z: Float,
        vx: Float, vy: Float, vz: Float,
        life: Float, size: Float,
        r: Float = 1f, g: Float = 1f, b: Float = 1f,
    ): Int {
        if (capacity <= 0) return -1
        var slot = -1
        for (i in 0 until capacity) {
            if (this.life[i] <= 0f) {
                slot = i
                break
            }
        }
        if (slot < 0) {
            slot = next % capacity
            next = (next + 1) % capacity
        }
        this.kind[slot] = kind
        this.x[slot] = x; this.y[slot] = y; this.z[slot] = z
        this.vx[slot] = vx; this.vy[slot] = vy; this.vz[slot] = vz
        this.maxLife[slot] = life.coerceAtLeast(1e-3f)
        this.life[slot] = this.maxLife[slot]
        this.size[slot] = size.coerceAtLeast(0f)
        this.r[slot] = r; this.g[slot] = g; this.b[slot] = b
        recomputeAlive()
        return slot
    }

    /** Advances every mote; a dead mote keeps its last slot until it is reused. */
    fun update(dt: Float) {
        // sub-step so a long frame advances the full delta instead of dropping the part
        // past the physics step; nothing larger than half a second is ever honoured
        var remaining = dt.coerceIn(0f, 0.5f)
        while (remaining > 0f) {
            val step = if (remaining > 0.1f) 0.1f else remaining
            remaining -= step
            for (i in 0 until capacity) {
                if (life[i] <= 0f) continue
                life[i] -= step
                if (life[i] <= 0f) {
                    life[i] = 0f
                    continue
                }
                x[i] += vx[i] * step
                y[i] += vy[i] * step
                z[i] += vz[i] * step
                val keep = (1f - DRAG * step).coerceIn(0f, 1f)
                vx[i] *= keep
                vy[i] *= keep
                vz[i] *= keep
            }
        }
        recomputeAlive()
    }

    fun isAlive(i: Int): Boolean = i in 0 until capacity && life[i] > 0f

    /** 0 when the mote has just been shed, 1 at the end of its life. */
    fun fade(i: Int): Float {
        if (i < 0 || i >= capacity) return 1f
        val m = maxLife[i]
        if (m <= 0f) return 1f
        return (1f - life[i] / m).coerceIn(0f, 1f)
    }

    fun clear() {
        for (i in 0 until capacity) life[i] = 0f
        aliveCount = 0
        next = 0
    }

    private fun recomputeAlive() {
        var n = 0
        for (i in 0 until capacity) if (life[i] > 0f) n++
        aliveCount = n
    }
}
