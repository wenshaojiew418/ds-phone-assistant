package com.deepseek.android.harness

import com.deepseek.android.harness.data.FileGrant
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.files.FileAccessManager
import com.deepseek.android.harness.files.FileAccessPolicy
import com.deepseek.android.harness.files.FileEntry
import com.deepseek.android.harness.files.SafeFileBackend
import com.deepseek.android.harness.files.buildFileAccessTools
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.buildToolRegistry
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/** TASK 26: SAF/app-private controlled file access, approval gating, limits and variant boundaries. */
class FileAccessTest {
    private class FakeSafBackend : SafeFileBackend {
        private val authority = "com.test.docs"
        private val treeId = "primary:Documents"
        val treeUri = "content://$authority/tree/${enc(treeId)}"
        val notesDirUri = docUri("primary:Documents/notes")
        val helloUri = docUri("primary:Documents/hello.txt")
        val planUri = docUri("primary:Documents/notes/plan.md")
        val docs = mutableMapOf<String, ByteArray>()
        var writeCalls = 0
        var createCalls = 0

        fun docUri(docId: String): String =
            "content://$authority/tree/${enc(treeId)}/document/${enc(docId)}"

        private fun enc(s: String): String =
            URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20")

        init {
            docs[helloUri] = "你好，文件".toByteArray()
            docs[planUri] = "# 周末计划".toByteArray()
        }

        override suspend fun listChildren(treeUri: String, parentUri: String?): Result<List<FileEntry>> = Result.success(
            when (parentUri) {
                null -> listOf(
                    FileEntry("hello.txt", helloUri, false, docs[helloUri]?.size?.toLong()),
                    FileEntry("notes", notesDirUri, true, null),
                )
                notesDirUri -> listOf(
                    FileEntry("plan.md", planUri, false, docs[planUri]?.size?.toLong()),
                    FileEntry("draft.txt", docUri("primary:Documents/notes/draft.txt"), false, 0),
                )
                else -> emptyList()
            },
        )

        override suspend fun readBytes(uri: String, maxBytes: Int): Result<ByteArray> {
            val bytes = docs[uri] ?: return Result.failure(IllegalStateException("not found"))
            return Result.success(bytes.copyOf(minOf(bytes.size, maxBytes)))
        }

        override suspend fun writeBytes(uri: String, bytes: ByteArray): Result<Unit> {
            writeCalls++
            docs[uri] = bytes.copyOf()
            return Result.success(Unit)
        }

        override suspend fun createDocument(
            treeUri: String,
            parentUri: String?,
            name: String,
            mime: String,
            bytes: ByteArray,
        ): Result<String> {
            createCalls++
            val newUri = docUri("primary:Documents/$name")
            docs[newUri] = bytes.copyOf()
            return Result.success(newUri)
        }
    }

    private class Env(
        val rootDir: File,
        val settings: FakeSettingsRepository,
        val backend: FakeSafBackend,
        val appFilesDir: File,
        val externalDir: File,
    ) {
        var systemAllFilesGranted = false
        fun manager(available: Boolean = true) = FileAccessManager(
            settings = settings,
            backend = backend,
            appFilesRoot = appFilesDir,
            allFilesAccessAvailable = available,
            allFilesAccessGranted = { systemAllFilesGranted },
            externalRoot = externalDir,
        )
    }

    private fun env(): Env {
        val root = File(System.getProperty("java.io.tmpdir") ?: ".", "harness-file-test-${UUID.randomUUID()}").apply { mkdirs() }
        val app = File(root, "files").apply { mkdirs() }
        val ext = File(root, "external").apply { mkdirs() }
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        return Env(root, settings, FakeSafBackend(), app, ext)
    }

    private suspend fun grantTree(env: Env) {
        env.settings.addFileGrant(FileGrant(env.backend.treeUri, "Documents", isTree = true, addedAt = 1L))
    }

    @Test
    fun unauthorizedUriIsRejectedUntilExplicitlyGranted() = runTest {
        val e = env()
        val manager = e.manager()
        val deniedFile = manager.readFile(e.backend.helloUri)
        assertFalse(deniedFile.getBoolean("ok"))
        assertEquals("UNAUTHORIZED_URI", deniedFile.getString("code"))
        val deniedTree = manager.listFiles(e.backend.treeUri)
        assertEquals("UNAUTHORIZED_URI", deniedTree.getString("code"))
        val deniedSearch = manager.searchFiles(e.backend.treeUri, "hello")
        assertEquals("UNAUTHORIZED_URI", deniedSearch.getString("code"))

        // Exact single-file grant allows only that document, not its siblings or tree listing.
        e.settings.addFileGrant(FileGrant(e.backend.helloUri, "hello.txt", isTree = false, addedAt = 2L))
        val allowed = manager.readFile(e.backend.helloUri)
        assertTrue(allowed.getBoolean("ok"))
        assertEquals("你好，文件", allowed.getString("text"))
        assertEquals("UNAUTHORIZED_URI", manager.readFile(e.backend.planUri).getString("code"))
        assertEquals("UNAUTHORIZED_URI", manager.listFiles(e.backend.treeUri).getString("code"))

        // A tree grant allows documents strictly inside it, and revoking it denies access immediately.
        grantTree(e)
        assertTrue(manager.readFile(e.backend.planUri).getBoolean("ok"))
        assertEquals(2, manager.listFiles(e.backend.treeUri).getJSONArray("entries").length())
        e.settings.removeFileGrant(e.backend.treeUri)
        assertEquals("UNAUTHORIZED_URI", manager.readFile(e.backend.planUri).getString("code"))
    }

    @Test
    fun directoryTraversalIsRejectedEverywhere() = runTest {
        val e = env()
        File(e.rootDir, "secret.txt").writeText("TOP-SECRET")
        grantTree(e)
        val manager = e.manager()
        val attempts = listOf(
            "app://files/../secret.txt",
            "app://files/%2e%2e/secret.txt",
            "app://files/notes/../../secret.txt",
            "app://files/%2E%2E%2Fsecret.txt",
        )
        attempts.forEach { uri ->
            val res = manager.readFile(uri)
            assertFalse("must reject $uri", res.getBoolean("ok"))
            assertEquals("must reject $uri", "PATH_TRAVERSAL", res.getString("code"))
        }
        val writeAttempt = manager.writeFile("app://files/../evil.txt", "x")
        assertEquals("PATH_TRAVERSAL", writeAttempt.getString("code"))
        assertFalse(File(e.rootDir, "evil.txt").exists())

        val fileUri = File(e.rootDir, "secret.txt").toURI().toString()
        assertEquals("UNAUTHORIZED_URI", manager.readFile(fileUri).getString("code"))

        val escapeUri = "content://com.test.docs/tree/primary%3ADocuments/document/primary%3ADocuments%2F..%2Fsecret.txt"
        val escaped = manager.readFile(escapeUri)
        assertFalse(escaped.getBoolean("ok"))
        assertTrue(escaped.getString("code") in setOf("UNAUTHORIZED_URI", "INVALID_URI", "PATH_TRAVERSAL"))
        assertEquals("UNAUTHORIZED_URI", manager.writeFile(escapeUri, "x").getString("code"))
    }

    @Test
    fun approvalRejectionDoesNotExecuteFileWrite() = runTest {
        val e = env()
        grantTree(e)
        val manager = e.manager()
        val store = InMemoryHarnessStore()
        val pipeline = ToolPipeline(ToolRegistry(buildFileAccessTools(manager)), store) { 10L }
        val snap = store.createSession(RuntimeSettings(), 1L)
        val args = JSONObject().apply {
            put("uri", e.backend.treeUri)
            put("name", "new-note.txt")
            put("content", "should never be written")
        }.toString()
        val call = ToolCallSpec("file-reject-1", "write_file", args)

        val waiting = pipeline.run(call, snap.session.id, snap.turn.id)
        assertTrue(waiting is PipelineDecision.WaitingApproval)
        val trace = store.traces["file-reject-1"]!!
        assertEquals("LOCAL", trace.source)
        assertEquals(TraceState.AWAITING_APPROVAL, trace.state)
        assertEquals(0, e.backend.createCalls)
        assertEquals(0, e.backend.writeCalls)

        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, trace.copy(state = TraceState.REJECTED))
        assertTrue(rejected is PipelineDecision.Rejected)
        val body = JSONObject((rejected as PipelineDecision.Rejected).resultJson)
        assertEquals(2, body.length())
        assertFalse(body.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", body.getString("code"))
        assertEquals("no file may be created after rejection", 0, e.backend.createCalls)
        assertEquals(0, e.backend.writeCalls)
        assertFalse(e.backend.docs.keys.any { it.endsWith("new-note.txt") })
    }

    @Test
    fun writeThenReadRoundTripWorksForAppFilesAndSafTree() = runTest {
        val e = env()
        grantTree(e)
        val manager = e.manager()
        val store = InMemoryHarnessStore()
        // File tools are added alongside the built-in local/approval tools, sharing the same pipeline.
        val registry = ToolRegistry(buildToolRegistry(store).all + buildFileAccessTools(manager))
        val pipeline = ToolPipeline(registry, store) { 20L }
        val snap = store.createSession(RuntimeSettings(), 1L)

        suspend fun approvedCall(id: String, name: String, args: JSONObject): JSONObject {
            val call = ToolCallSpec(id, name, args.toString())
            val first = pipeline.run(call, snap.session.id, snap.turn.id)
            assertTrue("$name must require approval first", first is PipelineDecision.WaitingApproval)
            val trace = store.traces[id]!!
            assertEquals("LOCAL", trace.source)
            val approved = pipeline.run(call, snap.session.id, snap.turn.id, trace.copy(state = TraceState.APPROVED))
            assertTrue("$name should execute after approval", approved is PipelineDecision.Executed)
            return JSONObject((approved as PipelineDecision.Executed).resultJson)
        }

        val content = "第一行\n第二行 **加粗**\n"
        val appUri = "app://files/notes/demo.txt"
        val wroteApp = approvedCall("w-app", "write_file", JSONObject().apply {
            put("uri", appUri); put("content", content)
        })
        assertTrue(wroteApp.getBoolean("ok"))
        assertTrue(File(e.appFilesDir, "notes/demo.txt").exists())
        val readApp = approvedCall("r-app", "read_file", JSONObject().apply { put("uri", appUri) })
        assertTrue(readApp.getBoolean("ok"))
        assertEquals(content, readApp.getString("text"))
        assertFalse(readApp.getBoolean("truncated"))

        val wroteSaf = approvedCall("w-saf", "write_file", JSONObject().apply {
            put("uri", e.backend.treeUri); put("name", "created.txt"); put("content", "SAF 写入内容")
        })
        assertTrue(wroteSaf.getBoolean("ok"))
        val createdUri = wroteSaf.getString("uri")
        val readSaf = approvedCall("r-saf", "read_file", JSONObject().apply { put("uri", createdUri) })
        assertEquals("SAF 写入内容", readSaf.getString("text"))
        val overwrite = approvedCall("w-saf-2", "write_file", JSONObject().apply {
            put("uri", createdUri); put("content", "覆盖后")
        })
        assertTrue(overwrite.getBoolean("ok"))
        assertEquals("覆盖后", approvedCall("r-saf-2", "read_file", JSONObject().apply { put("uri", createdUri) }).getString("text"))

        val listed = approvedCall("l-app", "list_files", JSONObject().apply { put("uriTree", "app://files") })
        assertTrue(listed.getBoolean("ok"))
        assertTrue(listed.getJSONArray("entries").toString().contains("notes"))
        val searched = approvedCall("s-tree", "search_files", JSONObject().apply {
            put("uriTree", e.backend.treeUri); put("query", "plan")
        })
        assertTrue(searched.getBoolean("ok"))
        assertEquals("plan.md", searched.getJSONArray("matches").getJSONObject(0).getString("name"))
    }

    @Test
    fun binaryLargeFilesAndWriteLimitsAreEnforced() = runTest {
        val e = env()
        val manager = e.manager()
        File(e.appFilesDir, "bin.dat").writeBytes(byteArrayOf(0, 1, 2, 3, 4, 0))
        val binary = manager.readFile("app://files/bin.dat")
        assertFalse(binary.getBoolean("ok"))
        assertEquals("BINARY_FILE", binary.getString("code"))

        File(e.appFilesDir, "long.txt").writeText("字".repeat(FileAccessPolicy.MAX_READ_CHARS + 500))
        val long = manager.readFile("app://files/long.txt")
        assertTrue(long.getBoolean("ok"))
        assertTrue(long.getBoolean("truncated"))
        assertEquals(FileAccessPolicy.MAX_READ_CHARS, long.getString("text").length)

        val tooBig = manager.writeFile("app://files/big.txt", "x".repeat(FileAccessPolicy.MAX_WRITE_BYTES + 1))
        assertFalse(tooBig.getBoolean("ok"))
        assertEquals("FILE_TOO_LARGE", tooBig.getString("code"))
        assertFalse(File(e.appFilesDir, "big.txt").exists())
    }

    @Test
    fun allFilesAccessIsVariantGatedAndStillForbidsOtherAppsPrivateDirs() = runTest {
        val e = env()
        val externalFile = File(e.externalDir, "shared.txt").apply { writeText("shared") }
        val sharedUri = externalFile.toURI().toString()
        e.settings.saveAllFilesAccess(true)
        e.systemAllFilesGranted = true

        // play variant: feature unavailable even if setting/grant were somehow present.
        val playManager = e.manager(available = false)
        assertEquals("UNAUTHORIZED_URI", playManager.readFile(sharedUri).getString("code"))

        // sideload variant with system grant: shared root allowed, other app private dir denied.
        val sideloadManager = e.manager(available = true)
        val ok = sideloadManager.readFile(sharedUri)
        assertTrue(ok.getBoolean("ok"))
        assertEquals("shared", ok.getString("text"))
        val otherPrivate = File(e.externalDir, "Android/data/com.other.app/files/x.txt").apply {
            parentFile?.mkdirs(); writeText("private")
        }
        assertEquals("UNAUTHORIZED_URI", sideloadManager.readFile(otherPrivate.toURI().toString()).getString("code"))
        val otherObb = File(e.externalDir, "Android/obb/com.other.app/x.txt").apply {
            parentFile?.mkdirs(); writeText("private")
        }
        assertEquals("UNAUTHORIZED_URI", sideloadManager.readFile(otherObb.toURI().toString()).getString("code"))

        // Feature enabled in settings but system permission not granted => still denied.
        e.systemAllFilesGranted = false
        assertEquals("UNAUTHORIZED_URI", sideloadManager.readFile(sharedUri).getString("code"))
    }

    @Test
    fun playVariantHasNoAllFilesPermissionOrStorageBroadPermissions() {
        val main = File("src/main/AndroidManifest.xml").readText()
        val sideload = File("src/sideloadOnly/AndroidManifest.xml").readText()
        val playFile = File("src/play/AndroidManifest.xml")
        val playManifest = if (playFile.exists()) playFile.readText() else ""
        assertFalse(main.contains("MANAGE_EXTERNAL_STORAGE"))
        assertFalse(main.contains("READ_EXTERNAL_STORAGE"))
        assertFalse(main.contains("WRITE_EXTERNAL_STORAGE"))
        // play has no manifest overlay with storage permissions (its source set only contains a stub provider).
        assertFalse(playManifest.contains("MANAGE_EXTERNAL_STORAGE"))
        assertFalse(playManifest.contains("READ_EXTERNAL_STORAGE"))
        assertFalse(playManifest.contains("WRITE_EXTERNAL_STORAGE"))
        assertFalse(File("src/play/java/com/deepseek/android/harness/phone/PlayPhoneActionBackendProvider.kt")
            .readText().contains("MANAGE_EXTERNAL_STORAGE"))
        assertTrue(sideload.contains("MANAGE_EXTERNAL_STORAGE"))
        assertFalse(sideload.contains("READ_EXTERNAL_STORAGE"))
        assertFalse(sideload.contains("WRITE_EXTERNAL_STORAGE"))
    }
}
