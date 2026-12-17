package com.pawar.skyboundhorizon.game

import android.content.Context

/** Persistent progression and settings. Small, flat and forward compatible. */
class SaveData(context: Context) {

    private val prefs = context.getSharedPreferences("skybound_save", Context.MODE_PRIVATE)

    var bestScore: Int
        get() = prefs.getInt("bestScore", 0)
        set(value) = prefs.edit().putInt("bestScore", value).apply()

    var totalShards: Int
        get() = prefs.getInt("totalShards", 0)
        set(value) = prefs.edit().putInt("totalShards", value).apply()

    var xp: Int
        get() = prefs.getInt("xp", 0)
        set(value) = prefs.edit().putInt("xp", value).apply()

    var flights: Int
        get() = prefs.getInt("flights", 0)
        set(value) = prefs.edit().putInt("flights", value).apply()

    var distanceTotal: Int
        get() = prefs.getInt("distanceTotal", 0)
        set(value) = prefs.edit().putInt("distanceTotal", value).apply()

    /** 0 = performance, 1 = balanced, 2 = cinematic. */
    var quality: Int
        get() = prefs.getInt("quality", 1)
        set(value) = prefs.edit().putInt("quality", value).apply()

    var invertPitch: Boolean
        get() = prefs.getBoolean("invertPitch", false)
        set(value) = prefs.edit().putBoolean("invertPitch", value).apply()

    var sensitivity: Float
        get() = prefs.getFloat("sensitivity", 1.0f)
        set(value) = prefs.edit().putFloat("sensitivity", value).apply()

    var audio: Boolean
        get() = prefs.getBoolean("audio", true)
        set(value) = prefs.edit().putBoolean("audio", value).apply()

    /** Impact camera shake; off for motion-sensitive players. The HUD warning stays visible. */
    var shake: Boolean
        get() = prefs.getBoolean("shake", true)
        set(value) = prefs.edit().putBoolean("shake", value).apply()

    var plumage: Int
        get() = prefs.getInt("plumage", 0)
        set(value) = prefs.edit().putInt("plumage", value).apply()

    /** Most sky gates ever cleared in one flight. */
    var bestGates: Int
        get() = prefs.getInt("bestGates", 0)
        set(value) = prefs.edit().putInt("bestGates", value).apply()

    /** Shards already spent in the Workshop; the wallet is [totalShards] minus this. */
    private var spent: Int
        get() = prefs.getInt("spent", 0)
        set(value) = prefs.edit().putInt("spent", value).apply()

    /** Shards available to spend in the Workshop. */
    val wallet: Int get() = (totalShards - spent).coerceAtLeast(0)

    fun upgrade(id: Int): Int = prefs.getInt("upgrade$id", 0)

    fun setUpgrade(id: Int, level: Int) {
        prefs.edit().putInt("upgrade$id", level).apply()
    }

    /** Takes [cost] shards from the wallet. Returns false and changes nothing if it is short. */
    fun spend(cost: Int): Boolean {
        if (cost <= 0 || cost > wallet) return false
        spent += cost
        return true
    }

    val level: Int get() = 1 + xp / XP_PER_LEVEL
    val xpIntoLevel: Int get() = xp % XP_PER_LEVEL
    val xpToNext: Int get() = XP_PER_LEVEL - xpIntoLevel

    fun addXp(amount: Int) {
        xp += amount
    }

    companion object {
        const val XP_PER_LEVEL = 1500
    }
}