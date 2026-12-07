package com.hikejournal.app.data

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.hikejournal.app.MainActivity
import com.hikejournal.app.data.local.OfflineDatabase
import com.hikejournal.app.data.local.PendingOperationEntity
import java.io.BufferedInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoTransferBackgroundTest {
    @Test
    fun batchStagedAfterLeavingTheActivityUploadsWithoutReopening() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val api = HikeJournalApi(context)
        val previous = api.serverUrl
        val ids = List(39) { UUID.randomUUID().toString() }
        val uploadReceived = CountDownLatch(ids.size)
        val dao = OfflineDatabase.get(context).operations()
        val staged = ids.associateWith { id ->
            File(context.cacheDir, "$id.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        }
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { server ->
            api.serverUrl = "http://127.0.0.1:${server.localPort}"
            val listener = thread(name = "photo-test-api", isDaemon = true) {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) {
                        socket.use {
                            it.soTimeout = 5_000
                            val input = BufferedInputStream(it.getInputStream())
                            fun readLine(): String = buildString {
                                while (true) {
                                    val byte = input.read()
                                    if (byte < 0 || byte == 10) break
                                    if (byte != 13) append(byte.toChar())
                                }
                            }
                            val request = readLine()
                            var len = 0
                            while (true) {
                                val header = readLine()
                                if (header.isEmpty()) break
                                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                    len = header.substringAfter(':').trim().toInt()
                                }
                            }
                            repeat(len) { input.read() }
                            val body = "{}"
                            it.getOutputStream().write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n" + body)
                                    .toByteArray(),
                            )
                            it.getOutputStream().flush()
                            if (request.startsWith("POST /v1/hikes/field-test/photos ")) uploadReceived.countDown()
                        }
                    }
                }
            }
            try {
                ActivityScenario.launch(MainActivity::class.java).use { app ->
                    app.onActivity { PhotoTransferService.beginImport(it.applicationContext) }
                    try {
                        withTimeout(10_000) { while (!PhotoTransferService.running) delay(50) }
                        // The service has started while visible; stage after HOME to catch
                        // the race where the worker's first queue read saw no photos.
                        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").use {
                            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
                        }
                        withTimeout(5_000) {
                            while (app.state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) delay(50)
                        }
                        // Make sure the cold-start recovery worker has finished before
                        // staging, so only the running service can handle the new row.
                        val manager = WorkManager.getInstance(context)
                        withTimeout(10_000) {
                            while (manager.getWorkInfosForUniqueWork(SyncScheduler.WorkName)
                                    .get(2, TimeUnit.SECONDS).any { !it.state.isFinished }
                            ) delay(50)
                        }
                        staged.forEach { (id, file) ->
                            dao.upsert(testPhoto(id, file))
                            PhotoTransferService.photoStaged()
                        }
                        assertTrue("Not all 39 uploads arrived in the background", uploadReceived.await(20, TimeUnit.SECONDS))
                        val batchIds = ids.toSet()
                        withTimeout(5_000) {
                            while (dao.listAll().any { it.id in batchIds }) delay(50)
                        }
                    } finally {
                        PhotoTransferService.endImport()
                        context.stopService(android.content.Intent(context, PhotoTransferService::class.java))
                        ids.forEach { dao.delete(it) }
                    }
                }
            } finally {
                server.close()
                listener.join(1_000)
                api.serverUrl = previous
                staged.values.forEach { it.delete() }
            }
        }
    }

    private fun testPhoto(id: String, file: File): PendingOperationEntity {
        val now = System.currentTimeMillis()
        return PendingOperationEntity(
            id = id, kind = OperationKind.UploadPhoto, entityId = id, parentId = "field-test",
            payloadJson = "{}", localFilePath = file.absolutePath, contentType = "image/jpeg",
            fileName = file.name, state = "queued", attemptCount = 0, createdAt = now,
            updatedAt = now, lastError = null,
        )
    }
}
