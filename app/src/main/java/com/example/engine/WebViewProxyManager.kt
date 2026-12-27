package com.example.engine

import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.data.model.ProxyConfig
import java.util.concurrent.Executor

object WebViewProxyManager {
    data class ApplyResult(
        val applied: Boolean,
        val message: String,
    )

    fun applyProxy(
        proxy: ProxyConfig?,
        executor: Executor = Executor { command -> command.run() },
        onComplete: (ApplyResult) -> Unit = {},
    ) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            onComplete(
                ApplyResult(
                    applied = false,
                    message = if (proxy == null) "Direct mode" else "Proxy override unsupported on this WebView",
                ),
            )
            return
        }

        val controller = ProxyController.getInstance()
        if (proxy == null) {
            runCatching {
                controller.clearProxyOverride(executor) {
                    onComplete(ApplyResult(applied = true, message = "Direct connection active"))
                }
            }.onFailure { err ->
                onComplete(ApplyResult(applied = false, message = err.localizedMessage ?: "Failed to clear proxy"))
            }
            return
        }

        runCatching {
            val strictConfig = WebKitProxyConfig.Builder()
                .addProxyRule(proxy.proxyRuleUri)
                .build()
            controller.setProxyOverride(strictConfig, executor) {
                onComplete(
                    ApplyResult(
                        applied = true,
                        message = "Routing via ${proxy.type.label} ${proxy.host}:${proxy.port}",
                    ),
                )
            }
        }.onFailure { err ->
            onComplete(
                ApplyResult(
                    applied = false,
                    message = err.localizedMessage ?: "Unable to apply proxy rule",
                ),
            )
        }
    }

    fun clearProxy(executor: Executor = Executor { command -> command.run() }) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching {
                ProxyController.getInstance().clearProxyOverride(executor) {}
            }
        }
    }
}
