package com.hikejournal.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import com.hikejournal.app.R
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WrappedSharePreview(story: WrappedStory, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var includePhoto by remember { mutableStateOf(story.cover != null) }
    var preparing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var preview by remember(story, includePhoto) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(story, includePhoto) {
        error = false
        try {
            preview = withContext(Dispatchers.IO) {
                val image = story.cover?.takeIf { includePhoto }?.let {
                    val request = ImageRequest.Builder(context).data(it.url).size(1350).allowHardware(false).build()
                    checkNotNull(context.imageLoader.execute(request).drawable?.toBitmap())
                }
                renderWrappedPoster(context, story, image)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = true
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Share recap") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val image = preview
                if (image != null) {
                    Image(image.asImageBitmap(), "Recap preview", Modifier.fillMaxWidth().aspectRatio(.8f))
                } else if (!error) CircularProgressIndicator()
                if (story.cover != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Include cover photo", Modifier.weight(1f))
                        Switch(includePhoto, { includePhoto = it }, enabled = !preparing)
                    }
                }
                Text(when {
                    error && includePhoto && preview == null -> "Cover unavailable. Turn off the photo to share your stats."
                    error -> "Couldn’t prepare the recap. Try again."
                    else -> "No GPS data, place names or private notes."
                },
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(enabled = preview != null && !preparing, onClick = {
                val bitmap = preview ?: return@Button
                preparing = true
                scope.launch {
                    try {
                        val uri = wrappedFile(context, "jpg") { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                        launchPreparedImageShare(context, PreparedImageShare(arrayListOf(uri),
                            "HikeJournal · ${story.title}", 0), "Share recap", "HikeJournal Hike Recap")
                        dismiss()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        error = true
                    } finally { preparing = false }
                }
            }) { Text("Share") }
        },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}

// Draw onto a new bitmap so the exported file cannot carry source EXIF or track geometry.
internal fun renderWrappedPoster(context: Context, story: WrappedStory, image: Bitmap?): Bitmap {
    val bitmap = createBitmap(1080, 1350)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (image == null) {
        drawKeepsakeBackground(context, canvas, paint, bitmap.width, bitmap.height)
    } else {
        val scale = maxOf(1080f / image.width, 1350f / image.height)
        val w = image.width * scale / 2
        val h = image.height * scale / 2
        canvas.drawBitmap(image, null, RectF(540 - w, 675 - h, 540 + w, 675 + h), paint)
    }
    paint.shader = LinearGradient(0f, 0f, 0f, 1350f,
        intArrayOf(0x55051910, 0x28051910, 0xCC051910.toInt(), 0xFA051910.toInt()),
        floatArrayOf(0f, .24f, .62f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, 1080f, 1350f, paint)
    paint.shader = null
    val brand = ResourcesCompat.getFont(context, R.font.quicksand_700)
    val display = ResourcesCompat.getFont(context, R.font.cormorant_garamond_700)
    val mark = BitmapFactory.decodeResource(context.resources, R.drawable.hj_logo_color_icon)
    canvas.drawBitmap(mark, null, RectF(70f, 62f, 165f, 175f), paint)
    mark.recycle()
    paint.typeface = brand
    paint.color = Color.WHITE
    paint.textSize = 117f
    canvas.drawText("HikeJournal", 66f, 645f, paint)
    paint.textSize = 136f
    paint.textSkewX = -.15f
    paint.typeface = display
    paint.color = WrappedLime.toArgb()
    if (paint.measureText(story.title) > 940f) paint.textSize *= 940f / paint.measureText(story.title)
    canvas.drawText(story.title, 62f, 766f, paint)
    paint.textSkewX = 0f
    paint.typeface = brand
    story.totals.forEachIndexed { index, (value, label) ->
        val x = 70f + index % 2 * 490f
        val y = 925f + index / 2 * 156f
        paint.color = Color.WHITE
        paint.textSize = 78f
        if (paint.measureText(value) > 445) paint.textSize *= 445 / paint.measureText(value)
        canvas.drawText(value, x, y, paint)
        paint.color = WrappedLime.toArgb()
        paint.textSize = 35f
        canvas.drawText(label, x, y + 44f, paint)
    }
    return bitmap
}

internal fun newRecapFile(context: Context, extension: String): File {
    val directory = File(context.cacheDir, "shared_hikes").apply { mkdirs() }
    directory.listFiles().orEmpty().filter {
        (it.name.startsWith("Wrapped-") || it.name.startsWith("FieldNotes-") || it.name.startsWith("HikeRecap-")) &&
            System.currentTimeMillis() - it.lastModified() > 86_400_000L
    }.forEach(File::delete)
    return File.createTempFile("HikeRecap-", ".$extension", directory)
}

internal suspend fun wrappedFile(context: Context, extension: String, render: (OutputStream) -> Unit): Uri =
    withContext(Dispatchers.IO) {
        val file = newRecapFile(context, extension)
        file.outputStream().use(render)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

internal suspend fun shareWrappedPdf(context: Context, story: WrappedStory) {
    try {
        val uri = wrappedFile(context, "pdf") { writeWrappedPdf(context, story, it) }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "Hike Recap PDF", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Print or share recap"))
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Toast.makeText(context, "Couldn’t share the recap PDF.", Toast.LENGTH_SHORT).show()
    }
}

internal fun writeWrappedPdf(context: Context, story: WrappedStory, output: OutputStream) {
    val edition = story.edition
    val document = PdfDocument()
    try {
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WrappedPine.toArgb()
            typeface = ResourcesCompat.getFont(context, R.font.quicksand_600)
        }
        var y = 64f
        fun line(text: String, size: Float) {
            paint.textSize = size
            canvas.drawText(textLines(text, paint, 504f, 1).first(), 44f, y, paint)
            y += size + 7f
        }
        line("HikeJournal", 26f)
        line(story.title, 17f)
        y += 10f
        story.totals.chunked(3).forEach { row -> line(row.joinToString("   ·   ") { "${it.first} ${it.second}" }, 13f) }
        if (edition.firstRecords.isNotEmpty()) {
            y += 18f
            line("New to your guide", 16f)
            edition.firstRecords.take(14).forEach { line("${it.date.take(10)}    ${it.commonName}", 11f) }
        }
        if (edition.outings.isNotEmpty()) {
            y += 18f
            line("Hikes", 16f)
            edition.outings.take(14).forEach {
                line("${it.date.take(10)}    ${milesText(it.distanceMiles)} mi" +
                    if (it.durationSeconds > 0) "    ${trailTime(it.durationSeconds)}" else "", 11f)
            }
        }
        document.finishPage(page)
        document.writeTo(output)
    } finally {
        document.close()
    }
}
