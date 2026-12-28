package com.kou.whale.core

/**
 * 常见 OpenAI 兼容厂商的接入地址。
 *
 * 只保证 **baseUrl 稳定**，模型名给的是「建议值」——带版本号的模型名几个月就换一茬，
 * 所以设置页里有「拉模型」按钮，直接问厂商当前有哪些再选，别靠这张表硬编。
 *
 * 第 0 个是用户自己给的 agnes，放最前面。
 */
object ModelPresets {

    data class Preset(val vendor: String, val baseUrl: String, val model: String)

    val all: List<Preset> = listOf(
        Preset("agnes", "https://apihub.agnes-ai.cn/v1", "agnes-3.0-flash"),
        Preset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        Preset("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash"),
        Preset("月之暗面", "https://api.moonshot.cn/v1", "moonshot-v1-8k"),
        Preset("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
        Preset("硅基流动", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct"),
    )
}
