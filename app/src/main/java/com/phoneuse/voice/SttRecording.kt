package com.phoneuse.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Count captured samples, independent of read buffer size and UI scheduling. */
internal class SpeechWindow(waitSeconds: Int, pauseSeconds: Int) {
    private val wait = waitSeconds * SAMPLE_RATE
    private val pause = if (pauseSeconds == 0) SAMPLE_RATE * 3 / 2 else pauseSeconds * SAMPLE_RATE
    private var quiet = 0
    var heard = false
        private set

    fun finished(size: Int, speaking: Boolean): Boolean {
        if (speaking) heard = true
        quiet = if (speaking) 0 else quiet + size
        return quiet >= if (heard) pause else wait
    }
}

/** One bounded, memory-only recording. Done submits, cancel discards and cancels any pending HTTP call. */
internal class SttRecording(
    private val endpoint: SttEndpoint,
    private val start: VoiceStart,
    private val event: (VoiceEvent) -> Unit,
    private val activity: () -> Unit,
    private val result: (String) -> Unit,
) {
    @Volatile private var done = false
    private val job = CoroutineScope(Dispatchers.Main).launch {
        var error = VoiceError.AUDIO
        try {
            val audio = withContext(Dispatchers.IO) { capture() }
            event(VoiceEvent.EndOfSpeech)
            error = VoiceError.TRANSCRIPTION
            if (audio == null) result("") else result(endpoint.transcribe(audio, start.languageTag))
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            event(VoiceEvent.Failed(VoiceError.PERMISSION))
        } catch (_: Exception) {
            event(VoiceEvent.Failed(error))
        }
    }

    fun stop() { done = true }
    fun cancel() = job.cancel()

    @SuppressLint("MissingPermission") // Checked by the mic UI and the assistant before starting.
    private suspend fun CoroutineScope.capture(): ByteArray? {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val frame = SAMPLE_RATE / 20
        val data = ShortArray((SAMPLE_RATE * DictationFlow.MAX_SESSION_MS / 1000).toInt())
        val window = SpeechWindow(start.waitSeconds, start.pauseSeconds)
        var used = 0
        var nextReport = 0
        val buffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, channel, format)
        check(buffer > 0)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, channel, format, maxOf(buffer, frame * 8))
        try {
            ensureActive()
            if (done) return null
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            withContext(Dispatchers.Main) { event(VoiceEvent.Ready) }
            while (!done && used < data.size) {
                ensureActive()
                val count = mic.read(data, used, minOf(frame, data.size - used))
                check(count > 0)
                var power = 0.0
                for (i in used until used + count) power += data[i] * data[i]
                used += count
                val rms = sqrt(power / count)
                val speaking = rms >= 250
                withContext(Dispatchers.Main) {
                    event(VoiceEvent.Rms((rms / 120 - 2).toFloat()))
                    if (speaking && used >= nextReport) {
                        nextReport = used + SAMPLE_RATE * 10
                        activity()
                    }
                }
                if (window.finished(count, speaking)) break
            }
        } finally {
            mic.release()
        }
        ensureActive()
        return if (window.heard) wav(data, used) else null
    }
}
