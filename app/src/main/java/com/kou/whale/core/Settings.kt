package com.kou.whale.core

import android.content.Context
import android.content.SharedPreferences

class Settings private constructor(ctx: Context) {

    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("whale_settings", Context.MODE_PRIVATE)

    init {
        migrateDefaults()
    }

    /**
     * 出厂默认值和存储结构的一次性迁移。
     *   v1：max_steps 旧默认 20 → 12（只动「还停在 20」的机器，用户改过的不碰）
     *   v2：单一的 backupApiKey 升级成 extras 列表（多档不同厂商）
     */
    private fun migrateDefaults() {
        val cur = sp.getInt(KEY_SEED_VER, 0)
        if (cur >= SEED_VER) return
        val e = sp.edit()
        if (cur < 1) {
            if (sp.contains(KEY_MAX_STEPS) && sp.getInt(KEY_MAX_STEPS, 0) == 20) {
                e.putInt(KEY_MAX_STEPS, DEFAULT_MAX_STEPS)
            }
        }
        if (cur < 2) {
            val old = sp.getString(KEY_BACKUP_KEY, "")?.trim().orEmpty()
            if (old.isNotBlank() && old != apiKey && baseUrl.isNotBlank() && model.isNotBlank()) {
                val one = ProviderConfig(
                    name = "备用 Key",
                    baseUrl = baseUrl,
                    apiKey = old,
                    model = model
                )
                e.putString(KEY_EXTRAS, ProviderConfig.toJson(listOf(one)))
            }
            e.remove(KEY_BACKUP_KEY)
        }
        e.putInt(KEY_SEED_VER, SEED_VER)
        e.apply()
    }

    var baseUrl: String
        get() = sp.getString(KEY_BASE_URL, "") ?: ""
        set(v) = sp.edit().putString(KEY_BASE_URL, v.trim()).apply()

    var apiKey: String
        get() = sp.getString(KEY_API_KEY, "") ?: ""
        set(v) = sp.edit().putString(KEY_API_KEY, v.trim()).apply()

    /**
     * 备用配置：每档独立的地址 / Key / 模型，可以是完全不同的厂商。
     * 主配置被限流、Key 失效、上游 5xx 时按列表顺序往下切，一档只试一次。
     */
    var extras: List<ProviderConfig>
        get() = ProviderConfig.parse(sp.getString(KEY_EXTRAS, ""))
        set(v) = sp.edit().putString(KEY_EXTRAS, ProviderConfig.toJson(v)).apply()

    /** 主配置 + 可用备用档，按尝试顺序排列。主配置一定是第 0 项。 */
    fun chain(): List<ProviderConfig> {
        val out = ArrayList<ProviderConfig>()
        if (baseUrl.isNotBlank() && model.isNotBlank()) {
            out.add(
                ProviderConfig(
                    id = MAIN_ID,
                    name = "主配置",
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = model
                )
            )
        }
        extras.filter { it.usable() }.forEach { out.add(it) }
        return out
    }

    var model: String
        get() = sp.getString(KEY_MODEL, "") ?: ""
        set(v) = sp.edit().putString(KEY_MODEL, v.trim()).apply()

    var maxSteps: Int
        get() = sp.getInt(KEY_MAX_STEPS, DEFAULT_MAX_STEPS)
        set(v) = sp.edit().putInt(KEY_MAX_STEPS, v.coerceIn(MIN_STEPS, MAX_STEPS)).apply()

    var taskTimeoutSec: Int
        get() = sp.getInt(KEY_TASK_TIMEOUT, 480)
        set(v) = sp.edit().putInt(KEY_TASK_TIMEOUT, v.coerceIn(60, MAX_TIMEOUT_SEC)).apply()

    /**
     * 深度思考挡位。实测 agnes 网关对四个值只区分「发没发」——minimal 的思考量
     * 和 high 一样，所以这挡位只有在真分档的厂商（OpenAI/GLM 官方）才有意义。
     * 手机操控默认关：每步都要决策，思考让每步慢 2~5 倍，还额外烧 token。
     */
    var reasoningEffort: String
        get() = sp.getString(KEY_REASONING, REASONING_OFF) ?: REASONING_OFF
        set(v) = sp.edit().putString(KEY_REASONING, v).apply()

    var autoLook: Boolean
        get() = sp.getBoolean(KEY_AUTO_LOOK, true)
        set(v) = sp.edit().putBoolean(KEY_AUTO_LOOK, v).apply()

    var keepAliveNotification: Boolean
        get() = sp.getBoolean(KEY_KEEP_ALIVE, true)
        set(v) = sp.edit().putBoolean(KEY_KEEP_ALIVE, v).apply()

    var overlayAlpha: Float
        get() = sp.getFloat(KEY_OVERLAY_ALPHA, 1f)
        set(v) = sp.edit().putFloat(KEY_OVERLAY_ALPHA, v).apply()

    // ---------------------------------------------------------- 操作确认强度

    /** GUARD_STRICT / GUARD_NORMAL / GUARD_FULL，每次调用现读，切档立即生效 */
    var guardMode: Int
        get() = sp.getInt(KEY_GUARD_MODE, GUARD_NORMAL)
        set(v) = sp.edit().putInt(KEY_GUARD_MODE, v.coerceIn(0, 2)).apply()

    fun guardModeName(): String = when (guardMode) {
        GUARD_STRICT -> "严格"
        GUARD_FULL -> "完全放权"
        else -> "推荐"
    }

    /** 任务结束后要不要抽一次用户偏好 */
    var memoryEnabled: Boolean
        get() = sp.getBoolean(KEY_MEMORY, true)
        set(v) = sp.edit().putBoolean(KEY_MEMORY, v).apply()

    /** 气泡初始位置（屏幕宽度比例 / dp 偏移），拖动后覆盖 */
    var bubbleX: Int
        get() = sp.getInt(KEY_BUBBLE_X, -1)
        set(v) = sp.edit().putInt(KEY_BUBBLE_X, v).apply()

    var bubbleY: Int
        get() = sp.getInt(KEY_BUBBLE_Y, 380)
        set(v) = sp.edit().putInt(KEY_BUBBLE_Y, v).apply()

    /** 三件套齐全才能干活 */
    fun isConfigured(): Boolean = baseUrl.isNotBlank() && model.isNotBlank()

    fun missing(): String = when {
        baseUrl.isBlank() && model.isBlank() -> "接口地址和模型名都还没填"
        baseUrl.isBlank() -> "接口地址还没填"
        model.isBlank() -> "模型名还没填"
        else -> ""
    }

    fun chatHistoryJson(): String = sp.getString(KEY_CHAT_HISTORY, "[]") ?: "[]"

    fun saveChatHistory(json: String) = sp.edit().putString(KEY_CHAT_HISTORY, json).apply()

    fun clearChatHistory() = sp.edit().remove(KEY_CHAT_HISTORY).apply()

    companion object {
        /** 出厂不预置任何模型，必须用户自己填 */
        const val EXAMPLE_BASE_URL = "https://apihub.agnes-ai.cn/v1"

        /** 默认步数。实测打开设置/改开关/填搜索框这类任务 ≤5 步，12 已经留足余量 */
        const val DEFAULT_MAX_STEPS = 12

        /** 步数上下限。上限 300 是为了长任务（几十步的清列表/翻页），
         *  但真要跑满还得把任务超时一起调大，否则会先被超时掐掉。 */
        const val MIN_STEPS = 3
        const val MAX_STEPS = 300

        /** 任务超时上限（秒）。1800 = 半小时，再长基本是写错了 */
        const val MAX_TIMEOUT_SEC = 1800

        /** 深度思考挡位 */
        const val REASONING_OFF = "off"
        const val REASONING_LOW = "low"
        const val REASONING_MEDIUM = "medium"
        const val REASONING_HIGH = "high"

        /** 开思考后每步的输出预算。思考也要吃 max_tokens，512 会被思考吃穿导致回答截断 */
        const val REASONING_MAX_TOKENS = 1500

        /** 备用档上限（不含主配置），再多就没法在一屏里看清了 */
        const val MAX_EXTRAS = 4

        /** 主配置在 chain() 里的固定 id */
        const val MAIN_ID = "main"

        /** 每一步都问 */
        const val GUARD_STRICT = 0
        /** 花钱、删除、授权才问 */
        const val GUARD_NORMAL = 1
        /** 什么都不问，只剩密码硬拦 */
        const val GUARD_FULL = 2

        private const val KEY_BASE_URL = "base_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_BACKUP_KEY = "api_key_backup"
        private const val KEY_MODEL = "model"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_TASK_TIMEOUT = "task_timeout"
        private const val KEY_REASONING = "reasoning_effort"
        private const val KEY_AUTO_LOOK = "auto_look"
        private const val KEY_KEEP_ALIVE = "keep_alive"
        private const val KEY_OVERLAY_ALPHA = "overlay_alpha"
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"
        private const val KEY_CHAT_HISTORY = "chat_history"
        private const val KEY_GUARD_MODE = "guard_mode"
        private const val KEY_MEMORY = "memory_enabled"
        private const val KEY_SEED_VER = "seed_ver"
        private const val KEY_EXTRAS = "extra_providers"

        /** 每次改出厂默认值就 +1，只跑一次迁移 */
        private const val SEED_VER = 2

        @Volatile
        private var inst: Settings? = null

        fun of(ctx: Context): Settings =
            inst ?: synchronized(this) {
                inst ?: Settings(ctx).also { inst = it }
            }
    }
}
