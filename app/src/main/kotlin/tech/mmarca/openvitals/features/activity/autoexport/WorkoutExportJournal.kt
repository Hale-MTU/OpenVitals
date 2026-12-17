package tech.mmarca.openvitals.features.activity.autoexport

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class WorkoutExportState(
    val enabled: Boolean = false,
    val folder: String? = null,
    val format: WorkoutAutoExportFormat = WorkoutAutoExportFormat.FIT,
    val pending: List<PendingWorkoutExport> = emptyList(),
    val lastResult: WorkoutExportStatus? = null,
    val hideEndpoints: Boolean = false,
) {
    fun usesFolder(tree: String): Boolean = folder == tree || pending.any { it.folder == tree }

    fun withJob(job: PendingWorkoutExport): WorkoutExportState = copy(
        pending = pending.map { if (it.id == job.id) job else it },
    )
}

internal fun Context.workoutExportJournal() = WorkoutExportJournal(File(noBackupFilesDir, "workout_auto_export"))

internal class WorkoutExportJournal(private val directory: File) {
    private val stateFile = AtomicFile(File(directory, "journal.json"))

    fun read(): WorkoutExportState = synchronized(StateFileLock) {
        val json = try {
            JSONObject(stateFile.readFully().toString(Charsets.UTF_8))
        } catch (missing: FileNotFoundException) {
            if (stateFile.baseFile.exists()) throw missing
            return@synchronized WorkoutExportState()
        }
        val pending = json.getJSONArray("pending")
        WorkoutExportState(
            enabled = json.getBoolean("enabled"),
            folder = json.optionalString("folder"),
            format = WorkoutAutoExportFormat.valueOf(json.getString("format")),
            pending = List(pending.length()) { index ->
                val job = pending.getJSONObject(index)
                PendingWorkoutExport(
                    id = job.getString("id").also { require(JobIdPattern.matches(it)) },
                    folder = job.getString("folder"),
                    format = WorkoutAutoExportFormat.valueOf(job.getString("format")),
                    recordedAtMillis = job.getLong("recordedAtMillis"),
                    status = WorkoutExportStatus.valueOf(job.getString("status")),
                    publishing = job.getBoolean("publishing"),
                )
            },
            hideEndpoints = json.optBoolean("hideEndpoints"),
            lastResult = json.optionalString("lastResult")?.let(WorkoutExportStatus::valueOf),
        )
    }

    fun write(state: WorkoutExportState) = synchronized(StateFileLock) {
        val json = JSONObject()
            .put("enabled", state.enabled)
            .put("folder", state.folder)
            .put("format", state.format.name)
            .put("hideEndpoints", state.hideEndpoints)
            .put("lastResult", state.lastResult?.name)
            .put("pending", JSONArray().apply {
                state.pending.forEach { job ->
                    put(JSONObject()
                        .put("id", job.id)
                        .put("folder", job.folder)
                        .put("format", job.format.name)
                        .put("recordedAtMillis", job.recordedAtMillis)
                        .put("status", job.status.name)
                        .put("publishing", job.publishing))
                }
            })
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val output = stateFile.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
        } catch (error: Exception) {
            stateFile.failWrite(output)
            throw error
        }
        stateFile.finishWrite(output)
        // AtomicFile reports rename failures to logcat rather than to its caller.
        if (!stateFile.readFully().contentEquals(bytes)) throw IOException()
    }

    fun payload(id: String): File = File(directory, "$id.payload")

    fun stage(id: String, maxBytes: Long, write: (OutputStream) -> Unit) {
        val draft = File(directory, "$id.tmp")
        try {
            draft.outputStream().use { output ->
                write(WorkoutExportOutput(output, maxBytes))
                output.fd.sync()
            }
            if (draft.length() <= 0 || !draft.renameTo(payload(id))) throw IOException()
        } finally {
            draft.delete()
        }
    }

    fun removeOrphanPayloads(state: WorkoutExportState) {
        val retained = state.pending.map { payload(it.id).name }.toSet()
        directory.listFiles()?.forEach { file ->
            if ((file.extension == "tmp" || file.extension == "payload") && file.name !in retained) file.delete()
        }
    }

    private fun JSONObject.optionalString(key: String): String? = if (isNull(key)) null else getString(key)

    private companion object {
        val StateFileLock = Any()
    }
}

private val JobIdPattern = Regex("[0-9a-f]{64}")

internal fun workoutExportId(recordId: String): String = MessageDigest.getInstance("SHA-256")
    .digest(recordId.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

private class WorkoutExportOutput(output: OutputStream, private var remaining: Long) : FilterOutputStream(output) {
    override fun write(value: Int) {
        reserve(1)
        out.write(value)
    }

    override fun write(data: ByteArray, offset: Int, length: Int) {
        reserve(length)
        out.write(data, offset, length)
    }

    private fun reserve(count: Int) {
        if (count > remaining) throw IOException()
        remaining -= count
    }
}
