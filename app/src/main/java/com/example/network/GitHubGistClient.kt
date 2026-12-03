package com.example.network

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class GistSyncResult(
    val gistId: String,
    val htmlUrl: String,
)

class GitHubGistClient {

    private val okHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val fileName = "meshdesk_peers.json"

    suspend fun exportPeersToGist(
        patToken: String,
        existingGistId: String,
        peersJson: String,
    ): Result<GistSyncResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(patToken.isNotBlank()) { "Enter a GitHub Personal Access Token with gist scope." }
            val bodyJson = JSONObject().apply {
                put("description", "MeshDesk Saved Peers Address Book Backup")
                put("public", false)
                put(
                    "files",
                    JSONObject().apply {
                        put(
                            fileName,
                            JSONObject().apply {
                                put("content", peersJson)
                            }
                        )
                    }
                )
            }.toString()

            val targetUrl = if (existingGistId.isNotBlank()) {
                "https://api.github.com/gists/${existingGistId.trim()}"
            } else {
                "https://api.github.com/gists"
            }

            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .header("Authorization", "Bearer ${patToken.trim()}")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")

            val request = if (existingGistId.isNotBlank()) {
                reqBuilder.patch(bodyJson.toRequestBody(jsonMediaType)).build()
            } else {
                reqBuilder.post(bodyJson.toRequestBody(jsonMediaType)).build()
            }

            okHttp.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub Gist sync failed (HTTP ${resp.code})")
                }
                val parsed = JSONObject(raw)
                GistSyncResult(
                    gistId = parsed.getString("id"),
                    htmlUrl = parsed.optString("html_url", ""),
                )
            }
        }
    }

    suspend fun importPeersFromGist(
        patToken: String,
        gistId: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(gistId.isNotBlank()) { "Enter a valid GitHub Gist ID to restore." }
            val reqBuilder = Request.Builder()
                .url("https://api.github.com/gists/${gistId.trim()}")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .get()
            if (patToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${patToken.trim()}")
            }

            okHttp.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Failed to fetch Gist (HTTP ${resp.code})")
                }
                val root = JSONObject(raw)
                val files = root.getJSONObject("files")
                val targetFile = if (files.has(fileName)) {
                    files.getJSONObject(fileName)
                } else {
                    val firstKey = files.keys().next()
                    files.getJSONObject(firstKey)
                }
                targetFile.getString("content")
            }
        }
    }
}
