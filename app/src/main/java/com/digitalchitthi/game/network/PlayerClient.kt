package com.digitalchitthi.game.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object PlayerClient {
    suspend fun get(baseUrl: String, pathAndQuery: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("$baseUrl$pathAndQuery").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            stream.bufferedReader().use { it.readText() }
        }
    }

    fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
