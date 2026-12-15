package com.cosmod.launcherglass.ui

internal object EdgeSettings {
    const val SURFACE_ICONS = 0
    const val SURFACE_FOLDERS = 1
    const val SURFACE_WIDGETS = 2
    const val SURFACE_DOCK = 3

    internal data class SurfaceDefaults(
        val strength: Int,
        val width: Int,
        val softness: Int,
        val spread: Int,
        val direction: Int,
    )

    private val surfaces = listOf("icons", "folders", "photo", "dock")
    private val surfaceDefaults = listOf(
        // SURFACE_ICONS
        SurfaceDefaults(strength = 34, width = 100, softness = 46, spread = 179, direction = 270),
        // SURFACE_FOLDERS
        SurfaceDefaults(strength = 52, width = 25, softness = 65, spread = 55, direction = 315),
        // SURFACE_WIDGETS ("photo")
        SurfaceDefaults(strength = 77, width = 9, softness = 75, spread = 200, direction = 280),
        // SURFACE_DOCK
        SurfaceDefaults(strength = 52, width = 25, softness = 65, spread = 55, direction = 315),
    )

    val count get() = surfaces.size
    fun key(surface: Int, field: String) = "edge_${surfaces[surface]}_$field"
    fun defaults(surface: Int): SurfaceDefaults = surfaceDefaults[surface]

    const val DARK_OVERLAP = "dark_overlap"
    const val DEFAULT_DARK_OPACITY = 65
    const val DEFAULT_DARK_QUARTERS = 8
    const val MAX_DARK_QUARTERS = 32
    const val MAX_SPREAD = 200

    val spreadKeys = surfaces.indices.map { key(it, "spread") }.toSet()
    val directionKeys = surfaces.indices.map { key(it, "direction") }.toSet()
    val darkWidthKeys = surfaces.indices.map { key(it, "dark_width_qdp") }.toSet()

    val booleans = surfaces.indices.associate { key(it, "enabled") to true } +
        surfaces.indices.associate { key(it, "dark_enabled") to false } +
        surfaces.indices.associate { key(it, DARK_OVERLAP) to true }

    val integers = buildMap {
        for (surface in surfaces.indices) {
            val d = surfaceDefaults[surface]
            put(key(surface, "strength"), d.strength)
            put(key(surface, "width"), d.width)
            put(key(surface, "softness"), d.softness)
            put(key(surface, "spread"), d.spread)
            put(key(surface, "direction"), d.direction)
            put(key(surface, "dark_opacity"), DEFAULT_DARK_OPACITY)
            put(key(surface, "dark_width_qdp"), DEFAULT_DARK_QUARTERS)
            put(key(surface, "dark_softness"), 0)
        }
    }

    val allKeys: Set<String> = booleans.keys + integers.keys

    fun range(key: String): IntRange? = when (key) {
        in spreadKeys -> 0..MAX_SPREAD
        in directionKeys -> 0..360
        in darkWidthKeys -> 1..MAX_DARK_QUARTERS
        in integers -> 0..100
        else -> null
    }
}
