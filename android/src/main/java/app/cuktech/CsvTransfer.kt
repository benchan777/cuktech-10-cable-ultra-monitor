package app.cuktech

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import app.cuktech.viewer.GraphModel
import app.cuktech.viewer.openRecording
import java.io.*
import kotlinx.coroutines.*

// Owned by GraphModel so rotating the activity doesn't restart a document operation.
class CsvTransfer(val exporting: Boolean) {
    var fraction by mutableStateOf<Float?>(null)
        private set
    var cancelled by mutableStateOf(false)
        private set
    var finished by mutableStateOf(false)
        private set
    @Synchronized fun cancel() {
        if (!finished) cancelled = true
    }

    fun check(done: Long, total: Long) {
        if (cancelled) throw CancellationException()
        if (total > 0) {
            val next = (done.toFloat() / total).coerceIn(0f, 1f)
            if (next - (fraction ?: -1f) >= 0.01f || next == 1f) fraction = next
        }
    }

    @Synchronized fun complete() {
        if (cancelled) throw CancellationException()
        finished = true
    }
}

internal suspend fun importDocument(resolver: ContentResolver, uri: Uri, task: CsvTransfer): GraphModel.Snapshot {
    val context = currentCoroutineContext()
    var name = "Recording.csv"
    var size = -1L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) {
            name = it.getString(0) ?: name
            if (it.columnCount > 1 && !it.isNull(1)) size = it.getLong(1)
        }
    }
    val input = object : FilterInputStream(requireNotNull(resolver.openInputStream(uri))) {
        var bytes = 0L
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            context.ensureActive()
            task.check(bytes, size)
            val count = super.read(buffer, offset, length)
            if (count > 0) bytes += count
            return count
        }
    }
    val views = input.bufferedReader().use { openRecording(it, name) }
    context.ensureActive()
    task.complete()
    return GraphModel.Snapshot(views, null)
}

// Only called for the new document returned by ACTION_CREATE_DOCUMENT.
internal suspend fun exportDocument(resolver: ContentResolver, uri: Uri, data: Recording, task: CsvTransfer) {
    val context = currentCoroutineContext()
    try {
        task.check(0, data.rows.size.toLong())
        requireNotNull(resolver.openOutputStream(uri)).bufferedWriter().use { writer ->
            data.writeCsv(writer) { row ->
                context.ensureActive()
                task.check(row.toLong(), data.rows.size.toLong())
            }
        }
        context.ensureActive()
        task.complete()
    } catch (failure: Exception) {
        val removed = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
        if (!removed) throw IOException("The export did not finish. The document provider may have kept a partial CSV.", failure)
        throw failure
    }
}
