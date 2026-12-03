package com.example.network

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path

@JsonClass(generateAdapter = true)
data class TailscaleDevicesResponseDto(
    val devices: List<TailscaleDeviceDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TailscaleDeviceDto(
    val id: String = "",
    val nodeId: String = "",
    val name: String = "",
    val hostname: String = "",
    val os: String = "",
    val addresses: List<String> = emptyList(),
    val lastSeen: String? = null,
    val authorized: Boolean = true,
    val user: String = "",
)

data class TailnetPeer(
    val id: String,
    val hostname: String,
    val magicDnsName: String,
    val os: String,
    val tailscaleIpv4: String,
    val lastSeen: String,
    val isRecentlyActive: Boolean,
    val authorized: Boolean,
)

interface TailscaleRetrofitService {
    @GET("api/v2/tailnet/{tailnet}/devices")
    suspend fun listDevices(
        @Path("tailnet") tailnet: String,
        @Header("Authorization") authBearer: String,
    ): TailscaleDevicesResponseDto
}

class TailscaleApiClient {

    private val moshi: Moshi by lazy {
        Moshi.Builder().build()
    }

    private val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val service: TailscaleRetrofitService by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.tailscale.com/")
            .client(okHttp)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(TailscaleRetrofitService::class.java)
    }

    suspend fun fetchDevices(apiToken: String, tailnet: String = "-"): Result<List<TailnetPeer>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(apiToken.isNotBlank()) { "Enter a Tailscale API token (tskey-api-...)." }
                val cleanTailnet = tailnet.trim().ifBlank { "-" }
                val response = service.listDevices(
                    tailnet = cleanTailnet,
                    authBearer = "Bearer ${apiToken.trim()}",
                )
                response.devices.mapNotNull { dto ->
                    val ipv4 = dto.addresses.firstOrNull { TailscaleInterfaceScanner.isTailscaleCgnatIp(it) }
                        ?: dto.addresses.firstOrNull { !it.contains(":") }
                        ?: return@mapNotNull null
                    TailnetPeer(
                        id = dto.id.ifBlank { ipv4 },
                        hostname = dto.hostname.ifBlank { dto.name.substringBefore(".") },
                        magicDnsName = dto.name,
                        os = dto.os.ifBlank { "unknown" },
                        tailscaleIpv4 = ipv4,
                        lastSeen = dto.lastSeen.orEmpty(),
                        isRecentlyActive = isWithinActiveWindow(dto.lastSeen),
                        authorized = dto.authorized,
                    )
                }.sortedByDescending { it.isRecentlyActive }
            }
        }

    private fun isWithinActiveWindow(isoTimestamp: String?): Boolean {
        if (isoTimestamp.isNullOrBlank()) return false
        return runCatching {
            val instant = Instant.parse(isoTimestamp)
            val ageSeconds = Instant.now().epochSecond - instant.epochSecond
            ageSeconds <= 300L
        }.getOrDefault(false)
    }
}
