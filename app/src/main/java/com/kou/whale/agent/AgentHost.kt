package com.kou.whale.agent

import android.content.Context
import com.kou.whale.screen.ActionExecutor

/**
 * Agent 需要从宿主（无障碍服务）拿到的东西，抽出来方便以后换承载方式。
 */
interface AgentHost {
    val executor: ActionExecutor
    val hostContext: Context

    /** 弹一个确认卡片给用户：true 同意 / false 拒绝 / null 没人理（超时） */
    suspend fun confirm(question: String): Boolean?

    /** 截一张图（base64 jpeg），不支持时返回 null */
    suspend fun captureScreen(): String?

    /** 任务开始时把鲸鱼挪开一点，别挡住要点的东西 */
    fun onTaskStart() {}

    /** 任务结束 */
    fun onTaskEnd(success: Boolean, summary: String) {}
}
