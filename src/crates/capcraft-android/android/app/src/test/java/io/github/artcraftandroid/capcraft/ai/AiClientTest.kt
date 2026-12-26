package io.github.artcraftandroid.capcraft.ai

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The client against a server of our own that answers as each service does. */
class AiClientTest {
    private class Call(val path: String, val headers: Map<String, String>, val body: String)

    private val calls = mutableListOf<Call>()
    private var answer: (String) -> Pair<Int, String> = { 200 to "{}" }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            calls += Call(
                x.requestURI.toString(),
                x.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() },
                x.requestBody.readBytes().toString(Charsets.UTF_8),
            )
            val (code, text) = answer(x.requestURI.path)
            val bytes = text.toByteArray()
            x.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val turns = listOf(AiTurn(true, "un"), AiTurn(false, "deux"), AiTurn(true, "coupe à 3 s"))

    private fun client(p: AiProvider, model: String = "m") = AiClient(AiConfig(p, " key-1 ", "http://127.0.0.1:${server.address.port}/v1", model))

    @After fun close() = server.stop(0)

    @Test fun gemini() = runBlocking {
        answer = { path ->
            200 to if (path.endsWith("/models")) {
                """{"models":[{"name":"models/gemini-9.5-flash","supportedGenerationMethods":["generateContent"]},""" +
                    """{"name":"models/gemini-10.0-flash","supportedGenerationMethods":["embedContent"]},""" +
                    """{"name":"models/gemini-9.4-flash","supportedGenerationMethods":["generateContent"]}]}"""
            } else {
                """{"candidates":[{"content":{"parts":[{"text":"hmm","thought":true},{"text":"{\"reply\":"},{"text":"\"été\"}"}]}}]}"""
            }
        }
        assertEquals("""{"reply":"été"}""", client(AiProvider.GEMINI, "").ask("sys", turns))
        val c = calls.last()
        assertEquals("/v1/models/gemini-9.5-flash:generateContent", c.path)
        assertEquals("key-1", c.headers["x-goog-api-key"])
        val contents = JSONObject(c.body).getJSONArray("contents")
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        assertEquals("coupe à 3 s", contents.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun claude() = runBlocking {
        answer = { path ->
            200 to if (path.endsWith("/models")) {
                """{"data":[{"id":"claude-opus-9"},{"id":"claude-sonnet-9"},{"id":"claude-sonnet-8"}]}"""
            } else {
                """{"content":[{"type":"thinking","thinking":"x"},{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""
            }
        }
        assertEquals("ok", client(AiProvider.CLAUDE, "").ask("sys", turns))
        val c = calls.last()
        assertEquals("/v1/messages", c.path)
        assertEquals("key-1", c.headers["x-api-key"])
        assertEquals("2023-06-01", c.headers["anthropic-version"])
        assertNull(c.headers["authorization"])
        val body = JSONObject(c.body)
        assertEquals("claude-sonnet-9", body.getString("model"))
        assertEquals("sys", body.getString("system"))
        assertEquals(3, body.getJSONArray("messages").length())
    }

    @Test fun openAiAndTheGateways() = runBlocking {
        answer = { 200 to """{"choices":[{"message":{"content":"ok"}}]}""" }
        for ((p, model) in listOf(AiProvider.OPENROUTER to "openrouter/auto", AiProvider.OMNIROUTE to "auto")) {
            assertEquals("ok", client(p, "").ask("sys", turns))
            val c = calls.last()
            assertEquals("/v1/chat/completions", c.path)
            assertEquals("Bearer key-1", c.headers["authorization"])
            val body = JSONObject(c.body)
            assertEquals(model, body.getString("model"))
            assertEquals("system", body.getJSONArray("messages").getJSONObject(0).getString("role"))
            assertFalse(body.has("response_format"))
        }
        client(AiProvider.OPENAI).ask("sys", turns)
        assertTrue(JSONObject(calls.last().body).has("response_format"))
    }

    @Test fun failuresSayWhy() = runBlocking {
        for ((code, text, reason) in listOf(
            Triple(401, """{"error":{"message":"bad"}}""", AiException.Reason.KEY),
            Triple(400, """{"error":{"message":"API key not valid. Please pass a valid API key."}}""", AiException.Reason.KEY),
            Triple(429, "", AiException.Reason.LIMIT),
            Triple(429, """{"error":{"message":"no","code":"insufficient_quota"}}""", AiException.Reason.CREDIT),
            Triple(404, "nope", AiException.Reason.MODEL),
            Triple(503, "<html>", AiException.Reason.SERVICE),
            Triple(302, "", AiException.Reason.SERVICE),
            Triple(200, """{"error":{"code":402,"message":"Insufficient credits"}}""", AiException.Reason.CREDIT),
            Triple(200, """{"choices":[{"message":{"content":null},"finish_reason":"length"}]}""", AiException.Reason.ANSWER),
        )) {
            answer = { code to text }
            val got = runCatching { client(AiProvider.OPENAI).ask("sys", turns) }.exceptionOrNull() as? AiException
            if (got == null) fail("$code $text")
            assertEquals("$code $text", reason, got!!.reason)
        }
    }

    @Test fun addresses() {
        assertEquals("http://192.168.1.20:20128/v1", baseAddress(" 192.168.1.20:20128 "))
        assertEquals("http://localhost:20128/v1", baseAddress("http://localhost:20128/v1/"))
        assertEquals("https://ia.example.com/v1", baseAddress("ia.example.com"))
        // a key never crosses the internet in the clear, nor goes to a host dressed up as a private one
        assertNull(baseAddress("http://ia.example.com/v1"))
        assertNull(baseAddress("http://192.168.1.20.example.com/v1"))
        assertNull(baseAddress("http://192.168.1.20@example.com/v1"))
        assertNull(baseAddress("ftp://192.168.1.20"))
        assertNull(baseAddress(""))
    }

    @Test fun models() {
        fun of(vararg ids: String) = ids.map { AiModel(it) }
        assertEquals("gpt-10-mini", pickModel(AiProvider.OPENAI, of("gpt-9.5", "gpt-9-mini", "gpt-10-mini", "gpt-10-mini-2030-01-01", "gpt-image-1")))
        assertEquals("gpt-9.5", pickModel(AiProvider.OPENAI, of("gpt-9.5", "gpt-9", "o1")))
        assertNull(pickModel(AiProvider.OPENAI, of("whisper-1")))
        assertEquals(AiProvider.CLAUDE, AiProvider.ofKey("sk-ant-x"))
        assertEquals(AiProvider.OPENROUTER, AiProvider.ofKey("sk-or-v1-x"))
        assertNull(AiProvider.ofKey("sk-x"))
    }
}
