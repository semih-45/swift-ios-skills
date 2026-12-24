package fr.borne.launcher.sys

/** Compteur du trajet : distance, temps roulé, moyenne. Repart de zéro après une longue pause. */
object Trip {
    private const val PAUSE_MS = 3 * 3600_000L

    var meters = 0.0
        private set
    var movingSeconds = 0.0
        private set
    var topSpeed = 0.0
        private set
    private var previous: Fix? = null
    private var lastMoveWall = 0L
    private var savedMeters = 0.0

    val average: Double get() = if (movingSeconds < 20) 0.0 else meters / movingSeconds

    fun restore(wall: Long = System.currentTimeMillis()) {
        val parts = Prefs.trip?.split(';') ?: return
        if (parts.size != 4) return
        lastMoveWall = parts[3].toLongOrNull() ?: 0L
        if (wall - lastMoveWall > PAUSE_MS) return
        meters = parts[0].toDoubleOrNull() ?: 0.0
        movingSeconds = parts[1].toDoubleOrNull() ?: 0.0
        topSpeed = parts[2].toDoubleOrNull() ?: 0.0
        savedMeters = meters
    }

    fun update(fix: Fix, wall: Long = System.currentTimeMillis()) {
        val from = previous
        previous = fix
        if (from == null || fix.accuracy > 60) return
        val dt = (fix.elapsed - from.elapsed) / 1000.0
        if (dt <= 0 || dt > 15 || fix.speed < 1.0) return
        val step = Geo.distance(from.lat, from.lon, fix.lat, fix.lon)
        if (step / dt > 90) return // un saut du GPS, pas la voiture
        if (lastMoveWall != 0L && wall - lastMoveWall > PAUSE_MS) reset()
        lastMoveWall = wall
        meters += step
        movingSeconds += dt
        topSpeed = maxOf(topSpeed, fix.speed)
        if (meters - savedMeters > 300) save()
    }

    fun reset() {
        meters = 0.0; movingSeconds = 0.0; topSpeed = 0.0
        save()
    }

    private fun save() {
        savedMeters = meters
        Prefs.trip = "$meters;$movingSeconds;$topSpeed;$lastMoveWall"
    }
}
