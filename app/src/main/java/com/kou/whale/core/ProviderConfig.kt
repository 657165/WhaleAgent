package com.kou.whale.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 一档模型配置。主配置沿用 Settings 里的 baseUrl/apiKey/model，
 * 备用档用这个类，各自独立的地址、Key、模型名——可以是完全不同的厂商。
 */
data class ProviderConfig(
    val id: String = System.currentTimeMillis().toString(),
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = ""
) {

    /** 地址和模型名齐全才算能用；Key 允许空（本地桥 / 免鉴权服务） */
    fun usable(): Boolean = baseUrl.isNotBlank() && model.isNotBlank()

    fun label(): String = name.ifBlank { model }.ifBlank { "未命名" }

    companion object {

        fun parse(raw: String?): List<ProviderConfig> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    ProviderConfig(
                        id = o.optString("id").ifBlank { i.toString() },
                        name = o.optString("name"),
                        baseUrl = o.optString("baseUrl"),
                        apiKey = o.optString("apiKey"),
                        model = o.optString("model")
                    )
                }
            }.getOrDefault(emptyList())
        }

        fun toJson(list: List<ProviderConfig>): String {
            val arr = JSONArray()
            list.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("baseUrl", p.baseUrl)
                        .put("apiKey", p.apiKey)
                        .put("model", p.model)
                )
            }
            return arr.toString()
        }
    }
}
