package com.hikejournal.app.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.geometry.LatLng

internal data class HikeRecapAssets(
    val photos: Map<String, Bitmap>,
    val satellite: Bitmap?,
    val track: List<List<ShareRoutePoint>>,
)

/** Decode only the chosen photos. Reuse unchanged bitmaps when editing a recap. */
internal suspend fun loadRecapPhotos(
    context: Context,
    sightings: List<RecapSighting>,
    existing: Map<String, Bitmap> = emptyMap(),
): Map<String, Bitmap> = coroutineScope {
    sightings.map { stop ->
        async(Dispatchers.IO) {
            val photo = stop.photo
            existing[photo.id]?.let { return@async photo.id to it }
            val urls = listOf(photo.url, photo.thumbnailUrl).filter(String::isNotBlank).distinct()
            val bitmap = withTimeoutOrNull(12_000) {
                urls.firstNotNullOfOrNull { url ->
                    context.imageLoader.execute(ImageRequest.Builder(context).data(url)
                        .size(1280).scale(Scale.FIT).allowHardware(false).build()).drawable?.toBitmap()
                }
            }
            bitmap?.let { photo.id to it }
        }
    }.awaitAll().filterNotNull().toMap()
}

/** Freeze the same imagery for the player and MP4. No tile or photo requests during playback. */
internal suspend fun prepareHikeRecap(context: Context, recap: HikeRecap): HikeRecapAssets = coroutineScope {
    val photos = async { loadRecapPhotos(context, recap.sightings) }
    val segments = recap.path.routeSegments
    val bounds = shareRouteBounds(segments)
    val map = if (bounds != null && bounds.north < 85 && bounds.south > -85 && bounds.east - bounds.west < 180) {
        withTimeoutOrNull(7_000) {
            captureSatelliteSnapshot(context, bounds, VIDEO_WIDTH, VIDEO_HEIGHT, .26f)
        }
    } else null
    val track = withContext(Dispatchers.Default) {
        if (map != null) {
            segments.map { segment ->
                segment.map {
                    val p = map.pixelForLatLng(LatLng(it.latitude, it.longitude))
                    ShareRoutePoint(p.x * VIDEO_WIDTH / map.bitmap.width, p.y * VIDEO_HEIGHT / map.bitmap.height)
                }
            }
        } else {
            // Unwrap short trails crossing the date line before fitting the offline trace.
            val unwrapped = if (bounds != null && bounds.east - bounds.west >= 180) {
                segments.map { segment -> segment.map {
                    if (it.longitude < 0) it.copy(longitude = it.longitude + 360) else it
                } }
            } else segments
            projectShareRoute(unwrapped, VIDEO_WIDTH.toFloat(), 720f, 74f)
                .map { segment -> segment.map { it.copy(y = it.y + 280f) } }
        }
    }
    HikeRecapAssets(photos.await(), map?.bitmap, track)
}
