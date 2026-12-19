package com.studyai.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

class AudioLectureRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var startedAtMs: Long = 0L
    var outputFile: File? = null
        private set

    @Synchronized
    fun start(lecturePrefix: String = "lecture"): File {
        stopInternal(deleteIfInvalid = false)
        val dir = File(context.filesDir, "recordings").apply { mkdirs() }
        val file = File(dir, "${lecturePrefix}_${System.currentTimeMillis()}.m4a")
        outputFile = file

        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION") MediaRecorder()
        }

        mr.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(16000)
            setAudioChannels(1)
            setAudioEncodingBitRate(96000)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }
        recorder = mr
        startedAtMs = System.currentTimeMillis()
        return file
    }

    @Synchronized
    fun getNormalizedAmplitude(): Float {
        return try {
            val maxAmp = recorder?.maxAmplitude ?: 0
            (maxAmp / 32767f).coerceIn(0.06f, 1.0f)
        } catch (_: Exception) {
            0.06f
        }
    }

    @Synchronized
    fun stop(): File? {
        return stopInternal(deleteIfInvalid = true)
    }

    private fun stopInternal(deleteIfInvalid: Boolean): File? {
        val activeRecorder = recorder ?: return null
        val target = outputFile
        recorder = null
        return try {
            val elapsed = System.currentTimeMillis() - startedAtMs
            if (elapsed in 1..349) {
                try {
                    Thread.sleep(350 - elapsed)
                } catch (_: InterruptedException) {
                }
            }
            activeRecorder.apply {
                stop()
                reset()
                release()
            }
            if (target != null && target.exists() && target.length() >= 512L) {
                target
            } else {
                if (deleteIfInvalid) target?.delete()
                null
            }
        } catch (_: Exception) {
            try {
                activeRecorder.release()
            } catch (_: Exception) {
            }
            if (deleteIfInvalid) target?.delete()
            null
        }
    }
}
