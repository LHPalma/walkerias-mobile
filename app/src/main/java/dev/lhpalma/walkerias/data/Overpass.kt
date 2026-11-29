package dev.lhpalma.walkerias.data

import dev.lhpalma.walkerias.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Falha de uma consulta ao Overpass, com um motivo curto para mostrar na tela. */
class OverpassException(val reason: String, val retryable: Boolean) : IOException(reason)

/**
 * Cliente do Overpass (OpenStreetMap). Tenta o servidor principal e, se ele estiver ocupado
 * (429: muitas consultas seguidas do mesmo IP; 504: servidor cheio), cai para espelhos.
 * Resposta com "runtime error" (consulta estourou o tempo) também é falha: não dá para gravar
 * dados pela metade.
 */
object Overpass {
    val SERVERS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    suspend fun query(q: String): String = withContext(Dispatchers.IO) {
        val reasons = ArrayList<String>()
        for (server in SERVERS) {
            try {
                return@withContext post(server, q)
            } catch (e: OverpassException) {
                reasons += e.reason
                if (!e.retryable) throw e
            } catch (e: IOException) {
                reasons += (e.message ?: e.javaClass.simpleName)
            }
        }
        throw OverpassException(reasons.distinct().joinToString(" / "), retryable = true)
    }

    private fun post(server: String, q: String): String {
        val host = URL(server).host
        val body = "data=" + URLEncoder.encode(q, "UTF-8")
        val conn = (URL(server).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 30_000; readTimeout = 200_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Walkerias/${BuildConfig.VERSION_NAME} (github.com/LHPalma/walkerias-mobile)")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            if (code != 200) {
                val busy = code == 429 || code == 502 || code == 503 || code == 504
                throw OverpassException(
                    when (code) { 429 -> "$host ocupado (muitas consultas)"; 504 -> "$host lotado"; else -> "$host respondeu $code" },
                    retryable = busy || code >= 500,
                )
            }
            val text = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            // o Overpass responde 200 com um "remark" quando a consulta estoura o tempo
            val remark = Regex("\"remark\"\\s*:\\s*\"([^\"]*)\"").find(text.takeLast(2000))?.groupValues?.get(1)
            if (remark != null && remark.contains("error", ignoreCase = true)) {
                throw OverpassException("$host: consulta demorou demais", retryable = true)
            }
            return text
        } finally {
            conn.disconnect()
        }
    }
}
