package com.hikejournal.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.hikejournal.app.data.parseYearbookSnapshot
import com.hikejournal.app.ui.theme.HikeJournalTheme
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WrappedVideoTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun loadsJournalPhotosBeforeCapturing() {
        val photo = File(rule.activity.cacheDir, "field-notes-source.jpg")
        val image = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        Canvas(image).drawColor(Color.rgb(45, 155, 90))
        photo.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        image.recycle()
        val snapshot = parseYearbookSnapshot("""
            {"period":{"type":"year","start":"2026-01-01","label":"2026"},
             "summary":{"species_count":1,"photo_count":1},
             "photos":[{"photo_id":"p","date":"2026-01-03","url":"${photo.toURI()}","location_name":"River Park"}],
             "cover":{"photo_id":"p"}}
        """)
        val story = buildWrappedStory(snapshot, emptyList())
        val result = AtomicReference<File?>()
        val error = AtomicReference<String?>()
        rule.setContent {
            HikeJournalTheme {
                FieldNotesVideoCapture(story, WrappedVideoOptions(routesAndPlaces = false),
                    { result.set(it) }, { error.set(it) }, {},
                    listOf(FieldNotesFrame(0, .5f), FieldNotesFrame(0, .9f)))
            }
        }
        rule.waitUntil(180_000) { result.get() != null || error.get() != null }
        assertNull(error.get())
        val file = checkNotNull(result.get())
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val frame = retriever.getFrameAtTime(50_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
            assertTrue(Color.green(frame.getPixel(360, 420)) > 40)
            frame.recycle()
        } finally {
            retriever.release()
            file.delete()
            photo.delete()
        }
    }

    @Test fun capturesTheSharedScenesWithPhotosRoutesChartAndCredits() {
        val context = rule.activity
        val photo = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
        Canvas(photo).drawColor(Color.rgb(40, 140, 85))
        val map = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
        Canvas(map).drawColor(Color.rgb(65, 85, 140))
        val snapshot = parseYearbookSnapshot("""
            {"period":{"type":"year","start":"2026-01-01","label":"2026"},
             "summary":{"outing_count":2,"miles":13.5,"active_seconds":7200,"timed_hike_count":2,"species_count":1,"photo_count":1},
             "outings":[{"id":"a","title":"River Loop","hike_date":"2026-01-03","distance_miles":8,"duration_seconds":3600,"location_name":"River Park"},
                        {"id":"b","title":"Pine Trail","hike_date":"2026-02-03","distance_miles":5.5,"duration_seconds":3600}],
             "routes":[{"hike_id":"a","route_segments":[[{"lat":27.1,"lng":-80.0},{"lat":27.2,"lng":-80.1},{"lat":27.3,"lng":-80.0}]]}],
             "photos":[{"photo_id":"p","date":"2026-01-03","url":"file:///unused.jpg","common_name":"Fern","caption":"River Park","location_name":"River Park"}],
             "cover":{"photo_id":"p"},
             "monthly_sequence":[{"year":2026,"month":1,"miles":8,"outing_count":1},{"year":2026,"month":2,"miles":5.5,"outing_count":1}]}
        """)
        val story = buildWrappedStory(snapshot, emptyList())
        val plan = story.pages.indices.flatMap { listOf(FieldNotesFrame(it, .01f), FieldNotesFrame(it, .95f)) }
        val result = AtomicReference<File?>()
        val error = AtomicReference<String?>()
        rule.setContent {
            HikeJournalTheme {
                FieldNotesVideoCapture(story, WrappedVideoOptions(), { result.set(it) }, { error.set(it) }, {},
                    plan, WrappedSceneAssets(mapOf("p" to photo), mapOf("a" to map)))
            }
        }
        rule.waitUntil(180_000) { result.get() != null || error.get() != null }
        assertNull(error.get())
        val file = checkNotNull(result.get())
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            assertEquals("720", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
            assertEquals("1280", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
            val cover = retriever.getFrameAtTime(50_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
            assertTrue("The journal photo must be present", Color.green(cover.getPixel(360, 420)) > 30)
            saveFrame(cover, "cover")
            cover.recycle()
            val trailIndex = story.pages.indexOfFirst { it.chapter is Chapter.Trail }
            val peakIndex = story.pages.indexOfFirst { it.chapter is Chapter.Peak }
            val distanceIndex = story.pages.indexOfFirst { it.chapter is Chapter.Distance }
            assertTrue(trailIndex >= 0 && peakIndex >= 0)
            for (index in listOf(trailIndex, peakIndex)) {
                val frame = retriever.getFrameAtTime((index * 2 + 1) * 50_000L, MediaMetadataRetriever.OPTION_CLOSEST)!!
                assertTrue("Scene $index must contain rendered detail", distinctSamples(frame) > 8)
                saveFrame(frame, if (index == trailIndex) "trail" else "peak")
                frame.recycle()
            }
            for (index in listOf(distanceIndex, peakIndex)) {
                val early = retriever.getFrameAtTime(index * 100_000L, MediaMetadataRetriever.OPTION_CLOSEST)!!
                val late = retriever.getFrameAtTime(index * 100_000L + 50_000L, MediaMetadataRetriever.OPTION_CLOSEST)!!
                assertTrue("Route and chart animations must advance in scene $index", limeSamples(late) > limeSamples(early) + 25)
                early.recycle()
                late.recycle()
            }
        } finally {
            retriever.release()
            file.delete()
            photo.recycle()
            map.recycle()
        }
    }

    private fun distinctSamples(bitmap: Bitmap): Int = buildSet {
        for (y in 50 until bitmap.height step 37) for (x in 30 until bitmap.width step 31) {
            add(bitmap.getPixel(x, y) and 0x00F0F0F0)
        }
    }.size

    private fun limeSamples(bitmap: Bitmap): Int {
        var count = 0
        for (y in 100 until bitmap.height step 3) for (x in 0 until bitmap.width step 3) {
            val color = bitmap.getPixel(x, y)
            val red = Color.red(color)
            val green = Color.green(color)
            val blue = Color.blue(color)
            if (red in 150..235 && green in 210..255 && green - red > 12 && blue in 60..190) count++
        }
        return count
    }

    private fun saveFrame(bitmap: Bitmap, name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureFieldNotes") != "true") return
        File(rule.activity.cacheDir, "field-notes-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
