package com.example.data.network

import com.example.data.model.ProxyConfig
import com.example.data.model.ProxyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit

data class ProxyCheckResult(
    val reachable: Boolean,
    val latencyMs: Int?,
    val exitIp: String?,
    val errorMessage: String? = null,
)

class ProxyTester {
    suspend fun check(proxyConfig: ProxyConfig): ProxyCheckResult = withContext(Dispatchers.IO) {
        val startedAt = System.nanoTime()
        try {
            val javaProxyType = when (proxyConfig.type) {
                ProxyType.SOCKS5 -> Proxy.Type.SOCKS
                ProxyType.HTTP, ProxyType.HTTPS -> Proxy.Type.HTTP
            }
            val javaProxy = Proxy(
                javaProxyType,
                InetSocketAddress(proxyConfig.host, proxyConfig.port),
            )

            val clientBuilder = OkHttpClient.Builder()
                .proxy(javaProxy)
                .connectTimeout(7, TimeUnit.SECONDS)
                .readTimeout(7, TimeUnit.SECONDS)
                .writeTimeout(7, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)

            if (proxyConfig.hasAuth && proxyConfig.type != ProxyType.SOCKS5) {
                val credential = Credentials.basic(proxyConfig.username, proxyConfig.password)
                clientBuilder.proxyAuthenticator(Authenticator { _, response ->
                    if (response.header("Proxy-Authorization") != null) return@Authenticator null
                    response.request.newBuilder()
                        .header("Proxy-Authorization", credential)
                        .build()
                })
            }

            val client = clientBuilder.build()
            val request = Request.Builder()
                .url("https://api.ipify.org?format=json")
                .header("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                val elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).toInt().coerceAtLeast(1)
                if (response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    val ip = runCatching { JSONObject(body).optString("ip").takeIf { it.isNotBlank() } }.getOrNull()
                    return@withContext ProxyCheckResult(
                        reachable = true,
                        latencyMs = elapsedMs,
                        exitIp = ip,
                    )
                }
                if (response.code == 407) {
                    return@withContext ProxyCheckResult(
                        reachable = false,
                        latencyMs = elapsedMs,
                        exitIp = null,
                        errorMessage = "Proxy authentication failed (HTTP 407)",
                    )
                }
                return@withContext ProxyCheckResult(
                    reachable = false,
                    latencyMs = elapsedMs,
                    exitIp = null,
                    errorMessage = "HTTP ${response.code} via proxy",
                )
            }
        } catch (httpErr: Exception) {
            // Fallback: verify raw TCP socket reachability so users can diagnose auth/TLS vs dead host
            return@withContext try {
                val tcpStart = System.nanoTime()
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(proxyConfig.host, proxyConfig.port), 5000)
                }
                val tcpMs = ((System.nanoTime() - tcpStart) / 1_000_000L).toInt().coerceAtLeast(1)
                ProxyCheckResult(
                    reachable = true,
                    latencyMs = tcpMs,
                    exitIp = null,
                    errorMessage = "TCP open (${httpErr.javaClass.simpleName})",
                )
            } catch (tcpErr: Exception) {
                ProxyCheckResult(
                    reachable = false,
                    latencyMs = null,
                    exitIp = null,
                    errorMessage = tcpErr.localizedMessage?.take(80) ?: "Connection failed",
                )
            }
        }
    }
}
