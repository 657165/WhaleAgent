package com.kou.whale

import android.app.Application
import com.kou.whale.core.AgentBus
import com.kou.whale.core.Capability
import com.kou.whale.core.Logx
import com.kou.whale.core.Memory
import com.kou.whale.core.Settings
import com.kou.whale.service.KeepAliveService

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AgentBus.init(this)
        Settings.of(this)
        Memory.init(this)
        // 保活必须早于无障碍起来，否则她掉线后进程权重会塌回最低档、更容易被冻结
        KeepAliveService.sync(this)
        Logx.d("App", "启动 · ${Capability.summary()} · 记忆 ${Memory.size()} 条")
    }
}
