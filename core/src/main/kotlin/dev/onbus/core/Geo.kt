package dev.onbus.core

import kotlin.math.*

// Mean Earth radius, adequate for proximity hints; not a map-matching engine.
private const val EARTH_RADIUS_METERS = 6_371_008.8

fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
    val aLat = Math.toRadians(a.lat)
    val bLat = Math.toRadians(b.lat)
    val halfLat = (bLat - aLat) / 2
    val halfLon = Math.toRadians(b.lon - a.lon) / 2
    val h = sin(halfLat).pow(2) + cos(aLat) * cos(bLat) * sin(halfLon).pow(2)
    return 2 * EARTH_RADIUS_METERS * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

fun initialBearingDegrees(a: GeoPoint, b: GeoPoint): Double? {
    if (distanceMeters(a, b) < 0.001) return null
    val aLat = Math.toRadians(a.lat)
    val bLat = Math.toRadians(b.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val y = sin(dLon) * cos(bLat)
    val x = cos(aLat) * sin(bLat) - sin(aLat) * cos(bLat) * cos(dLon)
    return (Math.toDegrees(atan2(y, x)) + 360) % 360
}
