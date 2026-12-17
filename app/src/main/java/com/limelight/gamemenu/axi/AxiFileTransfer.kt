package com.limelight.gamemenu.axi

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import com.limelight.LimeLog
import com.limelight.nvstream.http.FileTransferException
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.input.ClipboardSyncManager
import com.limelight.nvstream.input.FileTransferDelegate
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.random.Random

// ---------------------------------------------------------------------------
// Sunshine 剪贴板文件传输（foundation-sunshine src/file_transfer 协议）控制器。
//
// 主机→手机：主机复制文件 → agent 注册 offer → 主机发 kind 4 帧（清单 JSON）→
//            手机校验后入「接收」列表 → mTLS GET /api/v1/file-transfer/<id>/<index>
//            （支持 Range 续传）落盘。
// 手机→主机：页面选文件 → 手机发 kind 4 帧 → 主机 agent 挂虚拟文件到剪贴板 →
//            用户粘贴（或手机发 Ctrl+V）→ 主机发 kind 5 帧要块 →
//            手机 30s 内 mTLS POST /api/v1/file-transfer/chunk/<ticket> 应答。
//
// 协议常量：offer ≤10000 条目、路径 ≤259 UTF-16 单位、TTL 1 小时、
// 块 ≤4MiB、ticket 30s（含 64KB/s 余量）、全主机并发块 ≤32。
// ---------------------------------------------------------------------------

/** One entry of an offer: [path] is relative, '/'-separated. */
data class FileOfferEntry(val path: String, val size: Long, val dir: Boolean, val mtime: Long)

/** A parsed kind-4 offer (incoming or outgoing). */
data class FileOffer(
    val id: String,
    val type: String,
    val source: String,
    val totalSize: Long,
    val expiresInSecs: Long,
    val entries: List<FileOfferEntry>,
) {
    val isSingleFileLegacy: Boolean get() = type == "file"
}

/** UI snapshot of one incoming offer. */
data class IncomingOfferView(
    val id: String,
    val type: String,
    val totalSize: Long,
    val fileCount: Int,
    val dirCount: Int,
    val expiresAtMs: Long,
    val firstFile: String,
)

/** UI snapshot of one transfer job (download or send). */
data class TransferJobView(
    val jobId: String,
    val direction: Int, // 0 = incoming download, 1 = outgoing send
    val title: String,
    val state: Int,     // see JobState.*
    val transferred: Long,
    val total: Long,
    val error: String?,
)

object JobState {
    const val PENDING = 0
    const val ACTIVE = 1
    const val COMPLETED = 2
    const val FAILED = 3
    const val CANCELLED = 4
    const val OFFERED = 5 // outgoing: offer delivered, waiting for the host paste
}

class AxiFileTransferController(
    private val context: Context,
    private val nvHttpProvider: () -> NvHTTP?,
    private val sendFrame: (kind: Byte, payload: ByteArray) -> Boolean,
    private val sendPasteShortcut: () -> Boolean,
) : FileTransferDelegate {

    /** Called on the main thread whenever the UI snapshot changes. */
    var onUpdate: (() -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val downloadExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { r -> Thread(r, "AxiFileDownload").apply { isDaemon = true } }
    private val pullExecutor: ExecutorService =
        Executors.newFixedThreadPool(2) { r -> Thread(r, "AxiFilePull").apply { isDaemon = true } }

    // ---- incoming offers (host → phone) ----
    private val lock = Any()
    private val incomingOffers = LinkedHashMap<String, IncomingOfferInternal>()

    // ---- outgoing offers (phone → host): offer id → local payload ----
    private val outgoingOffers = HashMap<String, OutgoingOffer>()

    // ---- transfer history for the UI ----
    private val jobs = ArrayList<TransferJob>()

    private class IncomingOfferInternal(val offer: FileOffer, val receivedAtMs: Long)

    private class OutgoingItem(val uri: Uri, val name: String, val size: Long)

    private class OutgoingOffer(val items: List<OutgoingItem>)

    private class TransferJob(
        val jobId: String,
        val direction: Int,
        var title: String,
        @Volatile var state: Int,
        @Volatile var transferred: Long,
        val total: Long,
        @Volatile var error: String? = null,
        // download-specific
        val offerId: String? = null,
        @Volatile var cancelled: Boolean = false,
    )

    // ------------------------------------------------------------------
    // Clipboard frame entry points
    // ------------------------------------------------------------------

    override fun onClipboardFrame(kind: Byte, data: ByteArray) {
        try {
            when (kind) {
                ClipboardSyncManager.KIND_FILE_OFFER -> handleOfferFrame(data)
                ClipboardSyncManager.KIND_FILE_PULL -> handlePullFrame(data)
            }
        } catch (t: Throwable) {
            LimeLog.warning("File transfer frame handling failed: ${t.message}")
        }
    }

    private fun handleOfferFrame(data: ByteArray) {
        val offer = parseOffer(String(data, Charsets.UTF_8)) ?: run {
            LimeLog.warning("Ignoring malformed file offer frame")
            return
        }
        val now = System.currentTimeMillis()
        synchronized(lock) {
            pruneExpiredLocked(now)
            incomingOffers[offer.id] = IncomingOfferInternal(offer, now)
        }
        notifyUpdate()
    }

    private fun handlePullFrame(data: ByteArray) {
        val pull = parsePull(String(data, Charsets.UTF_8)) ?: run {
            LimeLog.warning("Ignoring malformed file pull frame")
            return
        }
        try {
            pullExecutor.execute { answerPull(pull) }
        } catch (_: RejectedExecutionException) {
            LimeLog.warning("File pull rejected: controller is shutting down")
        }
    }

    private class PullRequest(
        val ticket: String,
        val offerId: String,
        val index: Int,
        val offset: Long,
        val length: Long,
    )

    private fun answerPull(pull: PullRequest) {
        val outgoing = synchronized(lock) { outgoingOffers[pull.offerId] }
        if (outgoing == null || pull.index !in outgoing.items.indices) {
            answerPullError(pull, "not_found")
            return
        }
        val item = outgoing.items[pull.index]
        try {
            val nvHttp = nvHttpProvider() ?: run {
                answerPullError(pull, "no_user")
                return
            }
            val bytes = readChunk(context, item.uri, pull.offset, pull.length)
            if (bytes.isEmpty() && pull.offset > 0) {
                // Reading past EOF without a prior full chunk — treat as gone.
                answerPullError(pull, "gone")
                return
            }
            nvHttp.postFileTransferChunk(pull.ticket, bytes)
            onJobProgress(pull.offerId, bytes.size.toLong())
        } catch (e: FileTransferException) {
            LimeLog.warning("Chunk answer rejected: HTTP ${e.statusCode} ${e.errorWord}")
        } catch (e: IOException) {
            LimeLog.warning("Chunk answer failed: ${e.message}")
            answerPullError(pull, "gone")
        }
    }

    private fun answerPullError(pull: PullRequest, word: String) {
        try {
            nvHttpProvider()?.postFileTransferChunk(pull.ticket, ByteArray(0), word)
        } catch (t: Throwable) {
            LimeLog.warning("Chunk error answer failed: ${t.message}")
        }
    }

    /** Reads up to [length] bytes at [offset] from a content URI. */
    private fun readChunk(context: Context, uri: Uri, offset: Long, length: Long): ByteArray {
        val capped = length.coerceIn(1, MAX_CHUNK_BYTES)
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot open ${itemPath(uri)}")
        input.use { stream ->
            var remaining = offset
            while (remaining > 0) {
                val skipped = stream.skip(remaining)
                if (skipped <= 0) break // EOF before offset
                remaining -= skipped
            }
            if (remaining > 0) return ByteArray(0)
            val out = java.io.ByteArrayOutputStream(capped.toInt())
            val buffer = ByteArray(64 * 1024)
            var left = capped
            while (left > 0) {
                val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read < 0) break
                out.write(buffer, 0, read)
                left -= read
            }
            return out.toByteArray()
        }
        @Suppress("UNREACHABLE_CODE")
        return ByteArray(0)
    }

    private fun itemPath(uri: Uri): String = uri.lastPathSegment ?: uri.toString()

    // ------------------------------------------------------------------
    // Outgoing: page picks files → offer → (optional) paste command
    // ------------------------------------------------------------------

    /**
     * Sends the picked files as one kind-4 offer. Returns the job id, or null
     * when the offer could not be built/sent (empty pick, payload too large).
     */
    fun sendFiles(uris: List<Uri>): String? {
        if (uris.isEmpty()) return null
        val items = uris.mapNotNull { uri ->
            val name = queryDisplayName(uri) ?: return null
            val size = querySize(uri)
            OutgoingItem(uri, name, size)
        }
        if (items.isEmpty()) return null
        if (items.size > MAX_OFFER_ENTRIES) {
            notifyError("axi_file_too_many")
            return null
        }
        val offerId = randomOfferId()
        val json = buildOutgoingOfferJson(offerId, items)
        if (json.size > MAX_FRAME_PAYLOAD_BYTES) {
            notifyError("axi_file_offer_too_large")
            return null
        }
        if (!sendFrame(ClipboardSyncManager.KIND_FILE_OFFER, json)) {
            notifyError("axi_file_send_failed")
            return null
        }
        synchronized(lock) { outgoingOffers[offerId] = OutgoingOffer(items) }
        val total = items.sumOf { it.size }
        synchronized(lock) {
            jobs.add(
                TransferJob(
                    jobId = offerId,
                    direction = DIRECTION_OUTGOING,
                    title = items.joinToString { it.name },
                    state = JobState.OFFERED,
                    transferred = 0,
                    total = total,
                )
            )
            trimJobsLocked()
        }
        notifyUpdate()
        return offerId
    }

    /** Sends Ctrl+V on the host so the just-offered files get pasted. */
    fun sendPasteCommand(): Boolean = sendPasteShortcut()

    private fun buildOutgoingOfferJson(offerId: String, items: List<OutgoingItem>): ByteArray {
        val files = JSONArray()
        var total = 0L
        for (item in items) {
            val entry = JSONObject()
            entry.put("path", item.name)
            entry.put("size", item.size)
            entry.put("dir", false)
            entry.put("mtime", 0)
            files.put(entry)
            total += item.size
        }
        val obj = JSONObject()
        obj.put("version", 2)
        obj.put("id", offerId)
        obj.put("type", "files")
        obj.put("source", "clipboard")
        obj.put("total_size", total)
        obj.put("expires_in", OFFER_TTL_SECS)
        obj.put("files", files)
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIdx >= 0) cursor.getString(nameIdx) else null
        }
    } catch (t: Throwable) {
        LimeLog.warning("File query failed: ${t.message}")
        null
    }

    private fun querySize(uri: Uri): Long = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst() && sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
        } ?: 0L
    } catch (t: Throwable) {
        0L
    }

    private fun randomOfferId(): String {
        val bytes = ByteArray(32)
        Random.Default.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // ------------------------------------------------------------------
    // Incoming: download an offer
    // ------------------------------------------------------------------

    /** Starts downloading an incoming offer into the app's FileTransfer dir. */
    fun downloadOffer(offerId: String): Boolean {
        val internal = synchronized(lock) { incomingOffers[offerId] } ?: return false
        val job = synchronized(lock) {
            TransferJob(
                jobId = offerId,
                direction = DIRECTION_INCOMING,
                title = internal.offer.entries.firstOrNull()?.path ?: offerId,
                state = JobState.PENDING,
                transferred = 0,
                total = internal.offer.totalSize,
                offerId = offerId,
            ).also {
                jobs.removeAll { it.jobId == offerId && it.direction == DIRECTION_INCOMING }
                jobs.add(it)
                trimJobsLocked()
            }
        }
        notifyUpdate()
        try {
            downloadExecutor.execute { runDownload(job, internal.offer) }
        } catch (_: RejectedExecutionException) {
            // shutting down
        }
        return true
    }

    /** Dismisses an incoming offer without downloading. */
    fun dismissOffer(offerId: String) {
        synchronized(lock) { incomingOffers.remove(offerId) }
        notifyUpdate()
    }

    private fun runDownload(job: TransferJob, offer: FileOffer) {
        val baseDir = File(context.getExternalFilesDir(null), "FileTransfer")
        val root = File(baseDir, sanitizeFileName(offer.id.take(8)))
        try {
            job.state = JobState.ACTIVE
            notifyUpdate()
            var done = 0L
            // Directories first (offer lists parents before children).
            for ((index, entry) in offer.entries.withIndex()) {
                if (job.cancelled) throw IOException("cancelled")
                if (entry.dir) {
                    File(root, sanitizePath(entry.path)).mkdirs()
                    continue
                }
                val target = File(root, sanitizePath(entry.path))
                target.parentFile?.mkdirs()
                var fileOffset = target.length().takeIf { target.exists() && target.length() < entry.size } ?: 0L
                while (fileOffset < entry.size) {
                    if (job.cancelled) throw IOException("cancelled")
                    val nvHttp = nvHttpProvider() ?: throw IOException("NvHTTP unavailable")
                    val written = nvHttp.downloadFileTransferEntry(
                        id = offer.id,
                        index = index,
                        offset = fileOffset,
                        destination = FileOutputStream(target, fileOffset > 0),
                    ) { bytes ->
                        job.transferred = done + fileOffset + bytes
                        notifyUpdate()
                    }
                    fileOffset += written
                    if (written == 0L && fileOffset < entry.size) {
                        throw IOException("Host stopped sending at $fileOffset/${entry.size}")
                    }
                }
                done += entry.size
                job.transferred = done
                notifyUpdate()
            }
            job.state = if (job.cancelled) JobState.CANCELLED else JobState.COMPLETED
            job.transferred = offer.totalSize
            synchronized(lock) { incomingOffers.remove(offer.id) }
        } catch (e: FileTransferException) {
            job.error = e.message
            job.state = JobState.FAILED
        } catch (e: IOException) {
            job.error = e.message
            job.state = if (job.cancelled) JobState.CANCELLED else JobState.FAILED
        } catch (t: Throwable) {
            job.error = t.message
            job.state = JobState.FAILED
        }
        notifyUpdate()
    }

    fun retryJob(jobId: String): Boolean {
        val job = synchronized(lock) { jobs.firstOrNull { it.jobId == jobId } } ?: return false
        when (job.direction) {
            DIRECTION_INCOMING -> {
                val internal = synchronized(lock) { incomingOffers[jobId] }
                if (internal != null) return downloadOffer(jobId)
                // Offer may still be alive on the host even though we dropped it
                // locally; reconstruct a minimal offer for the retry.
                if (job.total > 0 && job.offerId != null) {
                    val offer = FileOffer(job.offerId, "files", "retry", job.total, 0, listOf(
                        FileOfferEntry(job.title, job.total, false, 0)
                    ))
                    synchronized(lock) { incomingOffers[jobId] = IncomingOfferInternal(offer, System.currentTimeMillis()) }
                    return downloadOffer(jobId)
                }
                return false
            }
            else -> return false
        }
    }

    fun cancelJob(jobId: String) {
        synchronized(lock) {
            jobs.firstOrNull { it.jobId == jobId && it.direction == DIRECTION_INCOMING }?.cancelled = true
        }
    }

    fun clearHistory() {
        synchronized(lock) { jobs.clear() }
        notifyUpdate()
    }

    fun openDownloadedFile(jobId: String): Boolean {
        val job = synchronized(lock) { jobs.firstOrNull { it.jobId == jobId } } ?: return false
        if (job.direction != DIRECTION_INCOMING || job.state != JobState.COMPLETED) return false
        val file = File(
            File(File(context.getExternalFilesDir(null), "FileTransfer"), job.offerId?.take(8) ?: ""),
            sanitizePath(job.title)
        )
        if (!file.exists()) return false
        return try {
            val uri = android.net.Uri.parse("content://${context.packageName}.clipboard_fileprovider")
                .buildUpon()
                .appendPath("file_transfer")
                .appendPath(file.parentFile?.name ?: "")
                .appendPath(file.name)
                .build()
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(uri, guessMime(file.name))
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            LimeLog.warning("Open downloaded file failed: ${t.message}")
            false
        }
    }

    private fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "txt", "log" -> "text/plain"
            "apk" -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }

    // ------------------------------------------------------------------
    // UI snapshot
    // ------------------------------------------------------------------

    fun incomingOffers(): List<IncomingOfferView> = synchronized(lock) {
        pruneExpiredLocked(System.currentTimeMillis())
        incomingOffers.values.map { internal ->
            val offer = internal.offer
            IncomingOfferView(
                id = offer.id,
                type = offer.type,
                totalSize = offer.totalSize,
                fileCount = offer.entries.count { !it.dir },
                dirCount = offer.entries.count { it.dir },
                expiresAtMs = internal.receivedAtMs + offer.expiresInSecs * 1000,
                firstFile = offer.entries.firstOrNull()?.path ?: offer.id,
            )
        }
    }

    fun transferJobs(): List<TransferJobView> = synchronized(lock) {
        jobs.map { TransferJobView(it.jobId, it.direction, it.title, it.state, it.transferred, it.total, it.error) }
    }

    /** Downloaded file directory, for display. */
    fun downloadDir(): File = File(context.getExternalFilesDir(null), "FileTransfer")

    // ------------------------------------------------------------------

    fun shutdown() {
        synchronized(lock) {
            jobs.forEach { it.cancelled = true }
            incomingOffers.clear()
            outgoingOffers.clear()
        }
        downloadExecutor.shutdownNow()
        pullExecutor.shutdownNow()
        onUpdate = null
    }

    private fun onJobProgress(offerId: String, bytes: Long) {
        synchronized(lock) {
            val job = jobs.firstOrNull { it.jobId == offerId && it.direction == DIRECTION_OUTGOING } ?: return
            job.transferred += bytes
            job.state = JobState.ACTIVE
            if (job.total in 1..job.transferred) {
                job.state = JobState.COMPLETED
            }
        }
        notifyUpdate()
    }

    private fun pruneExpiredLocked(now: Long) {
        val it = incomingOffers.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val expiry = entry.value.receivedAtMs + entry.value.offer.expiresInSecs * 1000
            if (entry.value.offer.expiresInSecs > 0 && now > expiry) it.remove()
        }
    }

    private fun trimJobsLocked() {
        while (jobs.size > MAX_HISTORY) jobs.removeAt(0)
    }

    private fun notifyUpdate() {
        mainHandler.post { try { onUpdate?.invoke() } catch (_: Throwable) {} }
    }

    private fun notifyError(resIdName: String) {
        // Minimal surface for send-side validation failures; the page maps the
        // name to localized text via its own resources.
        mainHandler.post { try { onError?.invoke(resIdName) } catch (_: Throwable) {} }
    }

    var onError: ((String) -> Unit)? = null

    // ------------------------------------------------------------------
    // Offer parsing (mirrors moonlight-v FileOffer::parse bounds)
    // ------------------------------------------------------------------

    private fun parseOffer(json: String): FileOffer? {
        return try {
            val obj = JSONObject(json)
            val version = obj.optInt("version", 1)
            val id = obj.optString("id").trim()
            if (!isValidOfferId(id)) return null
            val type = obj.optString("type", "file")
            val source = obj.optString("source", "clipboard")
            val expiresIn = obj.optLong("expires_in", OFFER_TTL_SECS)
            val entries = ArrayList<FileOfferEntry>()
            var total = obj.optLong("total_size", 0L)
            if (version >= 2) {
                val files = obj.optJSONArray("files") ?: return null
                if (files.length() > MAX_OFFER_ENTRIES) return null
                val seenDirs = HashSet<String>()
                val seenPaths = HashSet<String>()
                for (i in 0 until files.length()) {
                    val entry = files.optJSONObject(i) ?: return null
                    val path = entry.optString("path")
                    if (!isSafeRelativePath(path, seenDirs)) return null
                    if (!seenPaths.add(path)) return null
                    val dir = entry.optBoolean("dir", false)
                    if (dir) seenDirs.add(path.trimEnd('/'))
                    entries.add(
                        FileOfferEntry(
                            path = path,
                            size = entry.optLong("size", 0),
                            dir = dir,
                            mtime = entry.optLong("mtime", 0),
                        )
                    )
                }
            } else {
                // Legacy single-file offer: {"id","type":"file","name","size","mime","download_url"}
                val name = obj.optString("name")
                if (name.isEmpty()) return null
                entries.add(FileOfferEntry(name, obj.optLong("size", 0), false, 0))
            }
            if (total <= 0) total = entries.sumOf { it.size }
            FileOffer(id, type, source, total, expiresIn, entries)
        } catch (t: Throwable) {
            LimeLog.warning("Offer parse failed: ${t.message}")
            null
        }
    }

    private fun parsePull(json: String): PullRequest? = try {
        val obj = JSONObject(json)
        val ticket = obj.optString("ticket").trim()
        val id = obj.optString("id").trim()
        val index = obj.optInt("index", -1)
        val offset = obj.optLong("offset", -1)
        val length = obj.optLong("length", -1)
        if (ticket.length != 32 || !isValidOfferId(id) ||
            index < 0 || offset < 0 || length <= 0 || length > MAX_CHUNK_BYTES
        ) {
            null
        } else {
            PullRequest(ticket, id, index, offset, length)
        }
    } catch (t: Throwable) {
        null
    }

    private fun isValidOfferId(id: String): Boolean =
        id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }

    private fun isSafeRelativePath(path: String, seenDirs: Set<String>): Boolean {
        if (path.isEmpty() || path.length > MAX_PATH_UNITS) return false
        if (path.startsWith('/') || path.endsWith('/')) return false
        val parts = path.split('/')
        for (part in parts) {
            if (part.isEmpty() || part == "." || part == "..") return false
        }
        // Every parent folder must have been listed before the entry.
        if (parts.size > 1) {
            val parent = parts.subList(0, parts.size - 1).joinToString("/")
            if (parent !in seenDirs) return false
        }
        return true
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }

    private fun sanitizePath(path: String): String =
        path.split('/').joinToString("/") { sanitizeFileName(it) }

    companion object {
        const val DIRECTION_INCOMING = 0
        const val DIRECTION_OUTGOING = 1

        /** Sunshine protocol bounds (src/file_transfer.h). */
        const val MAX_OFFER_ENTRIES = 10000
        const val MAX_PATH_UNITS = 259
        const val OFFER_TTL_SECS = 60L * 60L
        const val MAX_CHUNK_BYTES = 4L * 1024L * 1024L
        private const val MAX_HISTORY = 50

        /** Clipboard wire cap (payload must fit one 0x5508 frame). */
        private val MAX_FRAME_PAYLOAD_BYTES = 65500 - com.limelight.nvstream.jni.MoonBridge.CLIPBOARD_WIRE_HEADER
    }
}
