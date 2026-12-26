package com.hikejournal.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.platform.app.InstrumentationRegistry
import com.hikejournal.app.data.parseYearbookSnapshot
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WrappedVideoTest {
    @Test fun exportsPlayablePortraitVideoFromJournalPhotos() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val photo = File(context.cacheDir, "wrapped-video-test.jpg")
        val image = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888)
        Canvas(image).drawColor(Color.rgb(40, 140, 85))
        photo.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        image.recycle()
        val snapshot = parseYearbookSnapshot("""
            {"period":{"type":"year","start":"2026-01-01","label":"2026"},
             "summary":{"outing_count":1,"miles":3.5,"species_count":1,"photo_count":1},
             "photos":[{"photo_id":"p","date":"2026-01-01","url":"${photo.toURI()}","common_name":"Fern"}],
             "cover":{"photo_id":"p"}}
        """)
        val story = buildWrappedStory(snapshot, emptyList())
        val file = exportWrappedVideo(context, story, WrappedVideoOptions(routesAndPlaces = false)) { }
        val retriever = MediaMetadataRetriever()
        try {
            assertTrue(file.length() > 1000)
            retriever.setDataSource(file.absolutePath)
            assertEquals("720", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
            assertEquals("1280", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
            assertTrue((retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) >= 8000)
            val frame = retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST)
            assertNotNull(frame)
            assertTrue("Frame pixel ${frame!!.getPixel(360, 420).toUInt().toString(16)}",
                Color.green(frame.getPixel(360, 420)) > 30)
            frame.recycle()
        } finally {
            retriever.release()
            file.delete()
            photo.delete()
        }
    }
}
