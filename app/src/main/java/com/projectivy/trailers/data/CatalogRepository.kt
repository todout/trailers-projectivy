package com.projectivy.trailers.data

import android.content.Context
import com.projectivy.trailers.model.CatalogParser
import com.projectivy.trailers.model.CatalogRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class CatalogRepository(private val context: Context) {

    private val cacheFile: File
        get() = File(context.filesDir, "trailers_catalog_cache.json")

    suspend fun loadLocalCatalog(): List<CatalogRow> = withContext(Dispatchers.IO) {
        // 1. Intentar caché persistente sincronizada previamente
        if (cacheFile.exists()) {
            runCatching {
                val rows = CatalogParser.parse(cacheFile.readText(Charsets.UTF_8))
                if (rows.isNotEmpty()) return@withContext rows
            }
        }
        // 2. Fallback al trailers.json empaquetado en el APK
        runCatching {
            val raw = context.assets.open("trailers.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            CatalogParser.parse(raw)
        }.getOrDefault(emptyList())
    }

    suspend fun fetchRemoteCatalog(): List<CatalogRow>? = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("https://raw.githubusercontent.com/todout/trailers-projectivy/main/app/src/main/assets/trailers.json?t=${System.currentTimeMillis()}")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val rows = CatalogParser.parse(raw)
                if (rows.isNotEmpty()) {
                    cacheFile.writeText(raw, Charsets.UTF_8)
                    return@withContext rows
                }
            }
            null
        }.getOrNull()
    }
}
