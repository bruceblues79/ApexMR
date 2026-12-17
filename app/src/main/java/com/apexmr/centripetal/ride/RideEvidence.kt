package com.apexmr.centripetal.ride

import android.util.Log
import java.io.BufferedWriter
import java.io.File

internal class RideEvidence(private val directory: File, private val prefix: String, private val header: String) {
    private var writer: BufferedWriter? = null
    private var file: File? = null
    private var failed = false
    private var samples = 0L

    fun append(row: String) {
        if (failed) return
        try {
            val output = writer ?: File.createTempFile(prefix, ".csv", directory).let {
                file = it
                it.bufferedWriter(bufferSize = 64 * 1024).also { opened ->
                    writer = opened
                    opened.appendLine(header)
                }
            }
            output.appendLine(row)
            samples++
        } catch (e: java.io.IOException) {
            failed = true
            Log.e("RideP2C", "Could not write $prefix evidence after $samples rows", e)
        }
    }

    fun finish(label: String) {
        val output = writer ?: return
        writer = null
        runCatching { output.close() }
            .onFailure { Log.e("RideP2C", "Could not close $label evidence", it) }
            .onSuccess {
                if (!failed) Log.i("RideP2C", "Saved $label samples=$samples path=${file?.name}")
            }
    }
}
