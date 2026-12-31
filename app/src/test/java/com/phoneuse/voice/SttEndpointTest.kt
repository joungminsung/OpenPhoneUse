package com.phoneuse.voice

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class SttEndpointTest {
    private val url = "https://voice.example.org/v1/audio/transcriptions"

    @Test fun requiresHttpsAndRejectsEmbeddedCredentials() {
        for (bad in listOf("http://voice.test/stt", "https://user:pw@voice.test/stt", "$url?key=x", "$url#foo", "https://host")) {
            assertFalse(SttEndpoint.valid(bad, "whisper-1", ""))
        }
        assertFalse(SttEndpoint.valid(url, " ", ""))
        assertFalse(SttEndpoint.valid(url, "model", "a\nb"))
        assertTrue(SttEndpoint.valid(url, "model", ""))
    }

    @Test fun wavHasNoUnusedAudio() {
        val bytes = wav(shortArrayOf(0x1234, -1, 66), 2)
        assertEquals(48, bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals("WAVE", String(bytes, 8, 4))
        assertEquals(4, bytes[40].toInt())
        assertArrayEquals(byteArrayOf(0x34, 0x12, -1, -1), bytes.copyOfRange(44, 48))
    }

    @Test fun distinguishesInitialWaitAndPause() {
        val quiet = SpeechWindow(3, 6)
        assertTrue(quiet.finished(3 * SAMPLE_RATE, false))
        assertFalse(quiet.heard)
        val draft = SpeechWindow(3, 6)
        assertFalse(draft.finished(2 * SAMPLE_RATE, false))
        assertFalse(draft.finished(800, true))
        assertFalse(draft.finished(5 * SAMPLE_RATE, false))
        assertTrue(draft.finished(SAMPLE_RATE, false))
        val auto = SpeechWindow(6, 0)
        assertFalse(auto.finished(800, true))
        assertTrue(auto.finished(SAMPLE_RATE * 3 / 2, false))
    }

    private fun client(server: MockWebServer) = sttClient.newBuilder().addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
    }.build()

    @Test fun sendsOneMultipartRequestAndReadsText() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"text":" 안녕 ","extra":1}"""))
            val endpoint = SttEndpoint(url, "whisper-1", "test-key")
            assertEquals("안녕", endpoint.transcribe(wav(shortArrayOf(1), 1), "ko-KR", client(server)))
            val request = server.takeRequest()
            assertEquals("/v1/audio/transcriptions", request.path)
            assertEquals("Bearer test-key", request.getHeader("Authorization"))
            val body = request.body.readUtf8()
            for (part in listOf("name=\"language\"", "ko", "whisper-1", "audio/wav", "speech.wav", "RIFF")) {
                assertTrue(body.contains(part))
            }
        }
    }

    @Test fun anonymousRequestsDoNotFollowRedirectsOrAcceptBadResponses() = runBlocking {
        MockWebServer().use { server ->
            val client = client(server)
            server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", server.url("/elsewhere")))
            server.enqueue(MockResponse().setBody("""{"error":"oops"}"""))
            server.enqueue(MockResponse().setResponseCode(401))
            repeat(3) {
                val endpoint = SttEndpoint(url, "m", "")
                assertTrue(runCatching { endpoint.transcribe(byteArrayOf(1), "und", client) }.exceptionOrNull() is IOException)
                val request = server.takeRequest()
                assertNull(request.getHeader("Authorization"))
                assertFalse(request.body.readUtf8().contains("name=\"language\""))
            }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun cancellingWhileWaitingDropsTheTranscript() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val client = client(server)
            val job = launch(Dispatchers.IO) {
                SttEndpoint(url, "m", "").transcribe(byteArrayOf(1), "en", client)
                fail("Cancelled recording returned a transcript")
            }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        }
    }
}
