package com.hikejournal.app.ui

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.platform.app.InstrumentationRegistry
import com.hikejournal.app.AppViewModel
import com.hikejournal.app.data.AuthAccount
import com.hikejournal.app.data.AuthPreferences
import com.hikejournal.app.data.ConnectionPreferences
import com.hikejournal.app.data.FieldSyncEngine
import com.hikejournal.app.data.FieldOperationQueue
import com.hikejournal.app.data.MobileSession
import com.hikejournal.app.data.OperationKind
import com.hikejournal.app.data.parseReviewItem
import com.hikejournal.app.data.local.OfflineDatabase
import com.hikejournal.app.ui.theme.HikeJournalTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** End-to-end confirmation from the actual review button through the ViewModel and Room.
 * All traffic stays on a disposable local fixture; no production accounts or photos. */
class SpeciesReviewConfirmationFlowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun confirmContinuesWhileFieldGuideRequestIsStalled() = exercise(stallGuide = true)

    @Test
    fun twoConfirmedDiscoveriesAdvanceQueueAndShowIndividualCelebrations() = exercise(stallGuide = false)

    @Test
    fun directPhotoConfirmPersistsEvenWithoutSpeciesReviewList() = exercise(stallGuide = false, direct = true)

    private fun exercise(stallGuide: Boolean, direct: Boolean = false) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        // This test resets only the disposable fixture installation.
        assertTrue("Run on a disposable emulator", android.os.Build.FINGERPRINT.contains("generic") ||
            android.os.Build.FINGERPRINT.contains("sdk_gphone"))
        assertTrue("Never replace a real login", AuthPreferences(app).session()?.account?.subject.let {
            it == null || it == "fixture-user"
        })
        val cache = File(app.filesDir, "journal-cache")
        val store = ViewModelStore()
        val owner = object : ViewModelStoreOwner { override val viewModelStore = store }
        val server = Fixture(stallGuide)
        val connection = ConnectionPreferences(app)
        try {
            OfflineDatabase.closeForTesting()
            app.deleteDatabase("hikejournal-field.db")
            cache.deleteRecursively()
            cache.mkdirs()
            if (!stallGuide) File(cache, "species.json").writeText("[]")
            connection.setServerUrl(server.url)
            AuthPreferences(app).save(MobileSession("fixture-access", "fixture-refresh",
                AuthAccount("fixture-user", "fixture@example.test", "Fixture")))
            lateinit var vm: AppViewModel
            compose.runOnIdle {
                vm = ViewModelProvider(owner, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppViewModel::class.java]
                if (!direct) vm.loadReviewQueue()
            }
            val directItem = parseReviewItem(server.item("one", 9001, "Fixture fern"))
            val directOpen = mutableStateOf(direct)
            compose.setContent {
                val state by vm.state.collectAsState()
                HikeJournalTheme {
                    if (direct) {
                        if (directOpen.value) DirectPhotoReviewDialog(
                            directItem, state.decidingReviewId == directItem.id,
                            onDismiss = { directOpen.value = false },
                            onDecision = { action, candidate -> vm.decideDirectReview(directItem, action, candidate) { directOpen.value = false } },
                        )
                    } else SpeciesReviewScreen(
                        queue = state.reviewQueue, loading = state.isReviewLoading,
                        decidingId = state.decidingReviewId, identifyingId = null,
                        batchIdentifying = false, batchProgress = null, inatConnected = true, offline = false,
                        onRefresh = { vm.loadReviewQueue(true) }, onDecision = vm::decideReview,
                        onRemoveFromReview = {}, onRequestRecommendation = {}, onConnectInat = {},
                        onSubmitBatch = {}, onBatchFinished = {}, onNavigateBack = {},
                    )
                    state.celebration?.let { FieldCelebrationDialog(it, vm::dismissCelebration) }
                }
            }
            if (direct) {
                compose.onNodeWithText("Confirm ID").assertIsEnabled().performClick()
                compose.waitUntil(5_000) { !directOpen.value }
                assertTrue(vm.state.value.reviewQueue.isEmpty())
                runBlocking {
                    assertNotNull(OfflineDatabase.get(app).operations().find(OperationKind.ReviewDecision, "fixture-one"))
                }
                return
            }
            compose.waitUntil(15_000) { vm.state.value.reviewQueue.size == 2 }
            if (stallGuide) assertTrue("Expected stalled /v1/species", server.guideRequested.await(10, TimeUnit.SECONDS))
            clickConfirm()
            // No remote species response or review POST is needed to save and advance.
            compose.waitUntil(5_000) { vm.state.value.reviewQueue.map { it.id } == listOf("fixture-two") }
            assertNull(vm.state.value.decidingReviewId)
            val dao = OfflineDatabase.get(app).operations()
            runBlocking {
                val op = dao.find(OperationKind.ReviewDecision, "fixture-one")
                assertNotNull("The first confirmation must be durably saved", op)
                assertTrue(op!!.payloadJson.contains("9001"))
            }
            if (!stallGuide) {
                compose.waitUntil(5_000) { vm.state.value.celebration?.title == "Fixture fern" }
                compose.onNodeWithText("Fixture fern").assertIsDisplayed()
                compose.onNodeWithText("Continue").performClick()
                compose.waitUntil(5_000) { vm.state.value.celebration == null }
            }
            clickConfirm()
            compose.waitUntil(5_000) { vm.state.value.reviewQueue.isEmpty() }
            runBlocking {
                assertNotNull(dao.find(OperationKind.ReviewDecision, "fixture-two"))
            }
            if (stallGuide) {
                // Once the previously stalled baseline becomes available, each
                // confirmed discovery should still be revealed in order.
                server.unstallGuide()
                compose.waitUntil(5_000) { vm.state.value.celebration?.title == "Fixture fern" }
                compose.onNodeWithText("Fixture fern").assertIsDisplayed()
                compose.onNodeWithText("Continue").performClick()
            }
            compose.waitUntil(5_000) { vm.state.value.celebration?.title == "Fixture orchid" }
            compose.onNodeWithText("Fixture orchid").assertIsDisplayed()
            assertEquals("2", vm.state.value.celebration?.highlights?.first()?.value)

            // Reconnect the fake companion, drain the real sync engine, and verify
            // the exact taxon payloads were received and the durable queue cleared.
            // Recreate the ViewModel (as on a cold navigation) while both decisions
            // are still pending. The stale server queue must not resurrect them.
            compose.runOnIdle {
                store.clear()
                vm = ViewModelProvider(owner, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppViewModel::class.java]
                vm.loadReviewQueue(true)
            }
            compose.waitUntil(5_000) { !vm.state.value.isReviewLoading }
            assertTrue(vm.state.value.reviewQueue.isEmpty())
            runBlocking {
                assertNotNull(dao.find(OperationKind.ReviewDecision, "fixture-one"))
                assertNotNull(dao.find(OperationKind.ReviewDecision, "fixture-two"))
            }
            server.allowReviewWrites = true
            runBlocking {
                FieldOperationQueue(app).retryAttention(scheduleSync = false)
                assertFalse("Successful drain needs no retry", FieldSyncEngine(app).drain())
                assertNull(dao.find(OperationKind.ReviewDecision, "fixture-one"))
                assertNull(dao.find(OperationKind.ReviewDecision, "fixture-two"))
            }
            assertTrue(server.savedDecisions["fixture-one"]?.contains("9001") == true)
            assertTrue(server.savedDecisions["fixture-two"]?.contains("9002") == true)
            compose.runOnIdle { vm.loadReviewQueue(true) }
            compose.waitUntil(5_000) { !vm.state.value.isReviewLoading }
            assertTrue(vm.state.value.reviewQueue.isEmpty())
        } finally {
            server.close()
            compose.runOnIdle { store.clear() }
            androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get(10, TimeUnit.SECONDS)
            AuthPreferences(app).clear()
            // Preserve the loopback address until the disposable emulator process exits.
        }
    }

    private fun clickConfirm() {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Confirm ID"))
        compose.onNodeWithText("Confirm ID").assertIsEnabled().performClick()
    }

    private class Fixture(private val stallGuide: Boolean) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val workers = Executors.newCachedThreadPool()
        val url = "http://127.0.0.1:${socket.localPort}"
        val guideRequested = CountDownLatch(1)
        @Volatile var allowReviewWrites = false
        val savedDecisions = ConcurrentHashMap<String, String>()
        private val releaseGuide = CountDownLatch(1)
        init {
            workers.submit {
                while (!socket.isClosed) {
                    val client = try { socket.accept() } catch (_: Exception) { break }
                    workers.submit {
                        client.use { connection ->
                            runCatching {
                                val reader = connection.getInputStream().bufferedReader()
                                val request = reader.readLine() ?: return@runCatching
                                var length = 0
                                while (true) {
                                    val header = reader.readLine() ?: break
                                    if (header.isEmpty()) break
                                    if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                        length = header.substringAfter(':').trim().toInt()
                                    }
                                }
                                val requestBody = CharArray(length)
                                var offset = 0
                                while (offset < length) {
                                    val count = reader.read(requestBody, offset, length - offset)
                                    if (count < 0) break
                                    offset += count
                                }
                                val path = request.split(" ").getOrNull(1).orEmpty().substringBefore('?')
                                val (status, body) = when {
                                    path == "/v1/auth/refresh" -> 200 to """{"access_token":"fixture-access","refresh_token":"fixture-refresh","account":{"subject":"fixture-user","email":"fixture@example.test","display_name":"Fixture"}}"""
                                    path == "/v1/species/review" && request.startsWith("GET ") -> {
                                        val items = listOf(
                                            "fixture-one" to item("one", 9001, "Fixture fern"),
                                            "fixture-two" to item("two", 9002, "Fixture orchid"),
                                        )
                                        200 to items.filterNot { savedDecisions.containsKey(it.first) }.joinToString(",", "[", "]") { it.second }
                                    }
                                    path.startsWith("/v1/species/review/") && path.endsWith("/decision") &&
                                        request.startsWith("POST ") && allowReviewWrites -> {
                                        savedDecisions[path.substringBeforeLast('/').substringAfterLast('/')] = String(requestBody)
                                        200 to "{}"
                                    }
                                    path == "/v1/species" -> {
                                        guideRequested.countDown()
                                        if (stallGuide) releaseGuide.await(45, TimeUnit.SECONDS)
                                        200 to "[]"
                                    }
                                    request.startsWith("POST ") -> 503 to """{"detail":"fixture offline"}"""
                                    else -> 200 to "[]"
                                }
                                val bytes = body.toByteArray()
                                connection.getOutputStream().apply {
                                    write("HTTP/1.1 $status Fixture\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                    write(bytes)
                                    flush()
                                }
                            }
                        }
                    }
                }
            }
        }
        fun unstallGuide() { releaseGuide.countDown() }
        override fun close() {
            releaseGuide.countDown()
            socket.close()
            workers.shutdownNow()
        }
        fun item(id: String, taxon: Int, name: String) =
            """{"id":"fixture-$id","photo":{"id":"fixture-$id","url":"","processing_status":"in_review","sync_state":"synced","taken_at":"2026-12-28"},"hike_title":"Fixture hike","hike_date":"2026-12-28","state":"pending","observation_id":"obs-$id","candidates":[{"taxon_id":$taxon,"common_name":"$name","scientific_name":"Fixture $taxon","confidence":0.95,"iconic_taxon_name":"Plantae"}]}"""
    }
}
