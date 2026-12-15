package com.projectivy.trailers.model

import org.json.JSONArray
import org.json.JSONObject

data class TrailerItem(
    val tmdbId: String,
    val title: String,
    val subtitle: String,
    val mediaType: String,
    val year: String,
    val extraInfo: String,
    val posterUrl: String,
    val backdropUrl: String,
    val overview: String,
    val youtubeId: String,
    val provider: String
) {
    /** URL optimizada (w185) para tarjetas 95x140px: ~8x más liviana que w500 */
    val cardPosterUrl: String
        get() = resizeTmdbUrl(posterUrl.ifBlank { backdropUrl }, "w185")

    /** URL optimizada (w780) para el fondo Hero en TV HD */
    val heroBackdropUrl: String
        get() = resizeTmdbUrl(backdropUrl.ifBlank { posterUrl }, "w780")

    companion object {
        private val TMDB_SIZE_REGEX = Regex("/t/p/w\\d+/")

        fun resizeTmdbUrl(url: String, size: String): String {
            if (url.isBlank()) return ""
            return if (url.contains("image.tmdb.org/t/p/")) {
                url.replace(TMDB_SIZE_REGEX, "/t/p/$size/")
            } else {
                url
            }
        }
    }
}

data class CatalogRow(
    val category: String,
    val items: List<TrailerItem>
)

object CatalogParser {
    fun parse(jsonString: String): List<CatalogRow> {
        val trimmed = jsonString.trim()
        if (trimmed.isEmpty()) return emptyList()

        return if (trimmed.startsWith("[")) {
            val items = parseItems(JSONArray(trimmed))
            if (items.isNotEmpty()) listOf(CatalogRow("Recomendaciones para vos", items)) else emptyList()
        } else {
            val root = JSONObject(trimmed)
            val rowsArr = root.optJSONArray("rows") ?: return emptyList()
            val result = ArrayList<CatalogRow>(rowsArr.length())
            for (i in 0 until rowsArr.length()) {
                val rowObj = rowsArr.optJSONObject(i) ?: continue
                val cat = rowObj.optString("category", "").trim()
                val items = parseItems(rowObj.optJSONArray("items") ?: JSONArray())
                if (cat.isNotEmpty() && items.isNotEmpty()) {
                    result.add(CatalogRow(cat, items))
                }
            }
            result
        }
    }

    private fun parseItems(arr: JSONArray): List<TrailerItem> {
        val out = ArrayList<TrailerItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title", "").trim()
            val ytId = obj.optString("youtube_id", "").trim()
            if (title.isEmpty() || ytId.isEmpty()) continue
            out.add(
                TrailerItem(
                    tmdbId = obj.optString("tmdb_id", ""),
                    title = title,
                    subtitle = obj.optString("subtitle", ""),
                    mediaType = obj.optString("media_type", "PELÍCULA"),
                    year = obj.optString("year", ""),
                    extraInfo = obj.optString("extra_info", ""),
                    posterUrl = obj.optString("poster_url", ""),
                    backdropUrl = obj.optString("backdrop_url", ""),
                    overview = obj.optString("overview", ""),
                    youtubeId = ytId,
                    provider = obj.optString("provider", "")
                )
            )
        }
        return out
    }

    fun signature(rows: List<CatalogRow>): String {
        return rows.joinToString(";;") { row ->
            "${row.category}:${row.items.take(8).joinToString("|") { it.title }}"
        }
    }
}
