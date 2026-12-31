package com.phoneuse.voice

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** One encrypted setting. Never borrow a chat provider's key or follow a redirect with recorded audio. */
@Serializable
internal class SttEndpoint(val url: String, val model: String, val key: String) {
    init {
        require(valid(url, model, key))
    }

    companion object {
        fun valid(url: String, model: String, key: String): Boolean {
            val parsed = url.toHttpUrlOrNull() ?: return false
            return parsed.isHttps && parsed.username.isEmpty() && parsed.password.isEmpty() &&
                parsed.fragment == null && parsed.query == null && parsed.encodedPath != "/" &&
                url.none { it.isWhitespace() || it == '\\' } && model.isNotBlank() &&
                key.all { it in '!'..'~' }
        }
    }
}

internal const val SAMPLE_RATE = 16_000

/** 16-bit mono PCM. Only the captured samples go on the wire. */
internal fun wav(samples: ShortArray, count: Int): ByteArray {
    val size = count * 2
    val out = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
    out.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
    out.putInt(16).putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2)
    out.putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
    out.asShortBuffer().put(samples, 0, count)
    return out.array()
}

internal val sttClient by lazy {
    OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(30, TimeUnit.SECONDS).build()
}

@Serializable
private class Transcript(val text: String)

private val decoder = Json { ignoreUnknownKeys = true }

internal suspend fun SttEndpoint.transcribe(
    audio: ByteArray,
    languageTag: String,
    client: OkHttpClient = sttClient,
): String {
    val form = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("model", model)
        .addFormDataPart("file", "speech.wav", audio.toRequestBody("audio/wav".toMediaType()))
    val language = Locale.forLanguageTag(languageTag).language
    if (language.length == 2) form.addFormDataPart("language", language)
    val request = Request.Builder().url(url).post(form.build())
    if (key.isNotEmpty()) request.header("Authorization", "Bearer $key")
    val call = client.newCall(request.build())
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                val text = try {
                    response.use {
                        if (!it.isSuccessful) throw IOException("Transcription HTTP ${it.code}")
                        val source = it.body.source()
                        if (source.request(256 * 1024L)) throw IOException("Transcript too large")
                        decoder.decodeFromString<Transcript>(source.readUtf8()).text.trim()
                    }
                } catch (_: Exception) {
                    continuation.resumeWithException(IOException("Transcription failed"))
                    return
                }
                continuation.resume(text)
            }
        })
    }
}
