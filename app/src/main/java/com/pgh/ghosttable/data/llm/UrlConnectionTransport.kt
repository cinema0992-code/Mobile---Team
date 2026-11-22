package com.pgh.ghosttable.data.llm

import java.net.HttpURLConnection
import java.net.URL

/** 기본 HTTP 통신 (안드로이드 · JVM 공용, 추가 라이브러리 없음). 백그라운드 스레드에서만 부른다 */
class UrlConnectionTransport : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Int, readTimeoutMs: Int): HttpTransport.Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return HttpTransport.Response(code, text)
        } finally {
            conn.disconnect()
        }
    }
}
