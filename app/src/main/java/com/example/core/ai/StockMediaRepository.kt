package com.example.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class StockMediaCandidate(
    val id: String,
    val title: String,
    val mediaUrl: String,
    val thumbnailUrl: String,
    val isVideo: Boolean,
    val provider: String,
    val licenseText: String,
    val attributionUrl: String
)

class StockMediaRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun searchStockMedia(
        query: String,
        pexelsKey: String,
        pixabayKey: String,
        unsplashKey: String
    ): Result<List<StockMediaCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = query.trim()
            require(trimmed.isNotEmpty()) { "Enter a descriptive search query for B-roll." }
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val results = mutableListOf<StockMediaCandidate>()
            val errors = mutableListOf<String>()

            if (pexelsKey.isNotBlank()) {
                runCatching { fetchPexelsVideos(encoded, pexelsKey) }
                    .onSuccess { results += it }
                    .onFailure { errors += "Pexels: ${it.message}" }
            }
            if (pixabayKey.isNotBlank()) {
                runCatching { fetchPixabayVideos(encoded, pixabayKey) }
                    .onSuccess { results += it }
                    .onFailure { errors += "Pixabay: ${it.message}" }
            }
            if (unsplashKey.isNotBlank()) {
                runCatching { fetchUnsplashPhotos(encoded, unsplashKey) }
                    .onSuccess { results += it }
                    .onFailure { errors += "Unsplash: ${it.message}" }
            }

            // Always supplement or serve cleanly via keyless open-licensed public media APIs
            // (Wikimedia Commons + NASA Media Library) so stock search works immediately out of the box.
            if (results.size < 6) {
                runCatching { fetchWikimediaCommons(encoded) }
                    .onSuccess { results += it }
                    .onFailure { errors += "Wikimedia: ${it.message}" }
            }
            if (results.size < 4) {
                runCatching { fetchNasaMedia(encoded) }
                    .onSuccess { results += it }
                    .onFailure { errors += "NASA: ${it.message}" }
            }

            if (results.isEmpty()) {
                val detail = errors.firstOrNull() ?: "No licensed stock assets found for \"$trimmed\"."
                error(detail)
            }
            results.distinctBy { it.mediaUrl }
        }
    }

    suspend fun downloadAssetToFile(mediaUrl: String, destFile: File): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(mediaUrl)
                .header("User-Agent", "AICreatorStudio/1.0 (Android Video Editor)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download HTTP ${resp.code}")
                val body = resp.body ?: error("Empty download response")
                destFile.parentFile?.mkdirs()
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
            }
            require(destFile.exists() && destFile.length() > 0L) { "Downloaded file was empty." }
            destFile
        }
    }

    private fun fetchPexelsVideos(encodedQuery: String, apiKey: String): List<StockMediaCandidate> {
        val req = Request.Builder()
            .url("https://api.pexels.com/videos/search?query=$encodedQuery&per_page=5")
            .addHeader("Authorization", apiKey.trim())
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return parsePexelsVideosJson(resp.body?.string().orEmpty())
        }
    }

    private fun fetchPixabayVideos(encodedQuery: String, apiKey: String): List<StockMediaCandidate> {
        val req = Request.Builder()
            .url("https://pixabay.com/api/videos/?key=${apiKey.trim()}&q=$encodedQuery&per_page=5")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return parsePixabayVideosJson(resp.body?.string().orEmpty())
        }
    }

    private fun fetchUnsplashPhotos(encodedQuery: String, accessKey: String): List<StockMediaCandidate> {
        val req = Request.Builder()
            .url("https://api.unsplash.com/search/photos?query=$encodedQuery&per_page=5")
            .addHeader("Authorization", "Client-ID ${accessKey.trim()}")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return parseUnsplashPhotosJson(resp.body?.string().orEmpty())
        }
    }

    private fun fetchWikimediaCommons(encodedQuery: String): List<StockMediaCandidate> {
        val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search" +
            "&gsrnamespace=6&gsrsearch=$encodedQuery&gsrlimit=8" +
            "&prop=imageinfo&iiprop=url|mime|size|extmetadata&iiurlwidth=720&format=json"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AICreatorStudio/1.0 (Android Video Editor)")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return parseWikimediaJson(resp.body?.string().orEmpty())
        }
    }

    private fun fetchNasaMedia(encodedQuery: String): List<StockMediaCandidate> {
        val req = Request.Builder()
            .url("https://images-api.nasa.gov/search?q=$encodedQuery&media_type=image&page_size=5")
            .header("User-Agent", "AICreatorStudio/1.0 (Android Video Editor)")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return parseNasaJson(resp.body?.string().orEmpty())
        }
    }

    companion object {
        fun parsePexelsVideosJson(body: String): List<StockMediaCandidate> {
            val root = JSONObject(body)
            val videos = root.optJSONArray("videos") ?: return emptyList()
            val list = mutableListOf<StockMediaCandidate>()
            for (i in 0 until videos.length()) {
                val v = videos.getJSONObject(i)
                val files = v.optJSONArray("video_files")
                var bestLink = ""
                if (files != null && files.length() > 0) {
                    // Prefer ~720p MP4 stream over massive 4K raw files for reliable mobile playback/export
                    for (j in 0 until files.length()) {
                        val f = files.getJSONObject(j)
                        val link = f.optString("link", "")
                        val w = f.optInt("width", 0)
                        if (link.isNotBlank() && (bestLink.isEmpty() || w in 640..1280)) {
                            bestLink = link
                            if (w in 720..1280) break
                        }
                    }
                }
                val thumb = v.optString("image", "")
                val user = v.optJSONObject("user")?.optString("name") ?: "Pexels Creator"
                val url = v.optString("url", "https://www.pexels.com")
                if (bestLink.isNotBlank()) {
                    list.add(
                        StockMediaCandidate(
                            id = "pexels_${v.optInt("id")}",
                            title = "Pexels by $user",
                            mediaUrl = bestLink,
                            thumbnailUrl = thumb,
                            isVideo = true,
                            provider = "Pexels",
                            licenseText = "Pexels Free License (Commercial OK)",
                            attributionUrl = url
                        )
                    )
                }
            }
            return list
        }

        fun parsePixabayVideosJson(body: String): List<StockMediaCandidate> {
            val root = JSONObject(body)
            val hits = root.optJSONArray("hits") ?: return emptyList()
            val list = mutableListOf<StockMediaCandidate>()
            for (i in 0 until hits.length()) {
                val h = hits.getJSONObject(i)
                val videos = h.optJSONObject("videos")
                val medium = videos?.optJSONObject("medium") ?: videos?.optJSONObject("small")
                val link = medium?.optString("url").orEmpty()
                val thumb = medium?.optString("thumbnail").orEmpty()
                val user = h.optString("user", "Pixabay Contributor")
                if (link.isNotBlank()) {
                    list.add(
                        StockMediaCandidate(
                            id = "pixabay_${h.optInt("id")}",
                            title = "Pixabay by $user",
                            mediaUrl = link,
                            thumbnailUrl = thumb,
                            isVideo = true,
                            provider = "Pixabay",
                            licenseText = "Pixabay Content License (Commercial OK)",
                            attributionUrl = h.optString("pageURL", "https://pixabay.com")
                        )
                    )
                }
            }
            return list
        }

        fun parseUnsplashPhotosJson(body: String): List<StockMediaCandidate> {
            val root = JSONObject(body)
            val arr = root.optJSONArray("results") ?: return emptyList()
            val list = mutableListOf<StockMediaCandidate>()
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val urls = item.optJSONObject("urls")
                val regular = urls?.optString("regular").orEmpty()
                val thumb = urls?.optString("small").orEmpty()
                val author = item.optJSONObject("user")?.optString("name") ?: "Unsplash Photographer"
                val link = item.optJSONObject("links")?.optString("html") ?: "https://unsplash.com"
                if (regular.isNotBlank()) {
                    list.add(
                        StockMediaCandidate(
                            id = "unsplash_${item.optString("id")}",
                            title = "Photo by $author",
                            mediaUrl = regular,
                            thumbnailUrl = thumb,
                            isVideo = false,
                            provider = "Unsplash",
                            licenseText = "Unsplash License (Photo by $author)",
                            attributionUrl = link
                        )
                    )
                }
            }
            return list
        }

        fun parseWikimediaJson(body: String): List<StockMediaCandidate> {
            val root = JSONObject(body)
            val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
            val list = mutableListOf<StockMediaCandidate>()
            val keys = pages.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val page = pages.optJSONObject(key) ?: continue
                val titleRaw = page.optString("title", "").removePrefix("File:")
                    .substringBeforeLast('.')
                val infoArr = page.optJSONArray("imageinfo") ?: continue
                if (infoArr.length() == 0) continue
                val info = infoArr.getJSONObject(0)
                val mime = info.optString("mime", "")
                val fullUrl = info.optString("url", "")
                val thumbUrl = info.optString("thumburl", fullUrl)
                val descUrl = info.optString("descriptionurl", "https://commons.wikimedia.org")

                val isRasterImage = mime in setOf("image/jpeg", "image/png", "image/webp")
                val isVideo = mime.startsWith("video/")
                if (!isRasterImage && !isVideo) continue
                if (fullUrl.isBlank()) continue

                val meta = info.optJSONObject("extmetadata")
                val licenseShort = meta?.optJSONObject("LicenseShortName")?.optString("value")
                    ?.replace(Regex("<[^>]*>"), "")?.trim().orEmpty().ifBlank { "CC / Public Domain" }
                val artist = meta?.optJSONObject("Artist")?.optString("value")
                    ?.replace(Regex("<[^>]*>"), "")?.trim()?.take(32).orEmpty()

                list.add(
                    StockMediaCandidate(
                        id = "wm_$key",
                        title = titleRaw.take(40).ifBlank { "Wikimedia Asset" },
                        mediaUrl = if (isVideo) fullUrl else thumbUrl.ifBlank { fullUrl },
                        thumbnailUrl = thumbUrl.ifBlank { fullUrl },
                        isVideo = isVideo,
                        provider = "Wikimedia Commons",
                        licenseText = if (artist.isNotBlank()) "$licenseShort • $artist" else licenseShort,
                        attributionUrl = descUrl
                    )
                )
            }
            return list
        }

        fun parseNasaJson(body: String): List<StockMediaCandidate> {
            val root = JSONObject(body)
            val items = root.optJSONObject("collection")?.optJSONArray("items") ?: return emptyList()
            val list = mutableListOf<StockMediaCandidate>()
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val dataArr = item.optJSONArray("data") ?: continue
                if (dataArr.length() == 0) continue
                val meta = dataArr.getJSONObject(0)
                val nasaId = meta.optString("nasa_id", "nasa_$i")
                val title = meta.optString("title", "NASA Imagery")
                val links = item.optJSONArray("links") ?: continue
                val imgUrl = (0 until links.length())
                    .map { links.getJSONObject(it) }
                    .firstOrNull { it.optString("rel") == "preview" }
                    ?.optString("href").orEmpty()
                if (imgUrl.isNotBlank()) {
                    list.add(
                        StockMediaCandidate(
                            id = "nasa_$nasaId",
                            title = title.take(42),
                            mediaUrl = imgUrl,
                            thumbnailUrl = imgUrl,
                            isVideo = false,
                            provider = "NASA Library",
                            licenseText = "Public Domain (No copyright)",
                            attributionUrl = "https://images.nasa.gov/details/$nasaId"
                        )
                    )
                }
            }
            return list
        }
    }
}
