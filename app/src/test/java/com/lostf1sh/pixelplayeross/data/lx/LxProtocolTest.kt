package com.lostf1sh.pixelplayeross.data.lx

import okhttp3.OkHttpClient
import okio.Buffer
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.IOException

class LxProtocolTest {
    @Test fun readsHeaderAndAppliesLxLimits() {
        val info = LxSource.parse("id", "\uFEFF/**\r\n * @name ${"a".repeat(26)}\r\n * @author 測試\r\n * @version 1.2\r\n */\nlx.send()")
        assertEquals("a".repeat(24) + "...", info.name)
        assertEquals("測試", info.author)
        assertEquals("1.2", info.version)
        listOf("", "<!doctype html>", "/* no code */", "/* unterminated").forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { LxSource.parse("id", invalid) }
        }
    }

    @Test fun offersOnlyCatalogsThatCanPlay() {
        val init = JSONObject("""{"status":true,"info":{"sources":{
            "wy":{"actions":["musicUrl"],"qualitys":["128k","flac"]},
            "kw":{"actions":["pic"],"qualitys":["320k"]},
            "mg":{"actions":["musicUrl"],"qualitys":[]},"unknown":{}}}}""")
        assertEquals(mapOf("wy" to listOf("128k", "flac")), LxProtocol.platforms(init))
        assertThrows(IllegalArgumentException::class.java) { LxProtocol.platforms(init.put("status", false)) }
    }

    @Test fun queueRoundTripPreservesSourceFieldsAndRejectsPlatformMismatch() {
        val info = JSONObject("""{"songmid":42,"hash":"a+b","source":"kg","interval":"03:05","name":"四季","singer":"Vivaldi","_types":{"320k":{},"128k":{}}}""")
        val song = LxProtocol.song("kg", info)
        assertEquals(185000L, song.duration)
        assertEquals("四季", song.title)
        val payload = song.contentUriString.substringAfterLast('/')
        val request = LxProtocol.musicRequest(LxProtocol.decode("kg", payload), listOf("128k", "320k", "flac"), "320k")
        assertEquals("320k", request.getString("type"))
        assertEquals(info.toString(), request.getJSONObject("musicInfo").toString())
        assertEquals("128k", LxProtocol.musicRequest(LxProtocol.decode("kg", payload), listOf("128k", "flac"), "flac").getString("type"))
        assertThrows(IllegalArgumentException::class.java) { LxProtocol.decode("wy", payload) }
    }

    @Test fun usesOkHttpForFormsAndRejectsNonHttpUris() {
        val http = LxHttp(OkHttpClient())
        val options = JSONObject("""{"method":"post","form":{"key":"a&b"},"headers":{"X-Test":"yes"}}""")
        val request = http.request("https://example.org/", options)
        assertEquals("yes", request.header("X-Test"))
        val data = Buffer()
        request.body!!.writeTo(data)
        assertEquals("key=a%26b", data.readUtf8())
        assertThrows(IllegalArgumentException::class.java) { http.request("file:///tmp/a", options) }
    }

    @Test fun limitsUnknownLengthStreams() {
        assertEquals(MAX_BYTES.toInt(), Buffer().write(ByteArray(MAX_BYTES.toInt())).readBounded().size)
        assertThrows(IOException::class.java) { Buffer().write(ByteArray(MAX_BYTES.toInt() + 1)).readBounded() }
    }
}
