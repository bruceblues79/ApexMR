package com.apexmr.centripetal.practice

import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class RecordingState { IDLE, RECORDING, SAVING, SAVED, FAILED }

internal const val RECORDING_SECONDS = 40

internal class GripRecording(private val filesDir: File) {
    val state = MutableStateFlow(RecordingState.IDLE)
    private var lines: ArrayList<String>? = null
    private var startNs = 0L

    @Synchronized
    fun start(width: Float, pose: MotoPose) {
        if (lines != null || state.value == RecordingState.SAVING) return
        startNs = SystemClock.elapsedRealtimeNanos()
        lines = arrayListOf("schema=2 startNs=$startNs widthM=$width initialPose=$pose axes=bike_root angles=rad")
        state.value = RecordingState.RECORDING
    }

    @Synchronized
    fun append(line: String) {
        val active = lines ?: return
        active.add(line)
    }

    @Synchronized
    fun finishIfExpired() {
        if (lines != null && SystemClock.elapsedRealtimeNanos() - startNs >= RECORDING_SECONDS * 1_000_000_000L) stop()
    }

    @Synchronized
    fun stop() {
        val active = lines ?: return
        lines = null
        active.add("stopNs=${SystemClock.elapsedRealtimeNanos()} frames=${active.size - 1}")
        state.value = RecordingState.SAVING
        writes.execute {
            val latest = File(filesDir, "grip-recording.txt")
            val file = AtomicFile(latest)
            runCatching {
                if (latest.isFile) {
                    val previous = AtomicFile(File(filesDir, "grip-recording.previous.txt"))
                    file.openRead().use { input -> previous.replace { input.copyTo(it) } }
                }
                file.replace { output ->
                    for (line in active) {
                        output.write(line.toByteArray(Charsets.UTF_8))
                        output.write(10)
                    }
                }
            }.onSuccess {
                state.value = RecordingState.SAVED
                Log.i(BENCH_LOG, "recording saved frames=${active.size - 2}")
            }.onFailure {
                state.value = RecordingState.FAILED
                Log.e(BENCH_LOG, "recording save failed", it)
            }
        }
    }

    private fun AtomicFile.replace(write: (java.io.FileOutputStream) -> Unit) {
        val output = startWrite()
        try {
            write(output)
            finishWrite(output)
        } catch (error: Exception) {
            failWrite(output)
            throw error
        }
    }

    private companion object {
        val writes = Executors.newSingleThreadExecutor { Thread(it, "grip-recording") }
    }
}
