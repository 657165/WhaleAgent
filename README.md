# 小鲸鱼娘 · Android

一只住在手机里的 AI 小鲸鱼。你一句话，她自己看屏幕、自己点、自己滑、自己打字，把事做完。

<p>
  <img src="docs/screenshots/panel-over-xianyu.jpg" width="210" align="top" />
  <img src="docs/screenshots/judge-redpacket.jpg" width="210" align="top" />
  <img src="docs/screenshots/wechat-type.jpg" width="210" align="top" />
  <img src="docs/screenshots/wechat-closing.jpg" width="210" align="top" />
</p>

> 真机实拍（Android 15，DeepSeek 模型）：
> - 点鲸鱼弹**悬浮面板**，直接叠在闲鱼上面，不切 App（第 1 张）
> - 边做边说，会自己判断——「这页是红包诱导页，差 6.12 元永远差下去，越点越亏。停了。真想赚钱我给你找正经活」（第 2 张）
> - 微信里帮你把回话打好（第 3 张）；任务收尾说人话（第 4 张）

<details>
<summary>展开看完整长任务原图（1080×4684）</summary>
<p><img src="docs/screenshots/long-task.jpg" width="300" /></p>
</details>

---

## 它能做什么

- **看屏幕**：无障碍节点树（文本 / 坐标 / 可点 / 可编辑），Android 11+ 额外支持截图
- **动手**：`dispatchGesture` + `ACTION_CLICK` + `ACTION_SET_TEXT` + 全局键 + 起 App
- **说话**：聊天面板（悬浮）/ 整页聊天双通道；悬浮气泡只播她开口说的话（含失败总结），过程步骤只在面板里滚，不打断你
- **选脑子**：任意 OpenAI 兼容接口，出厂不预置；**主配置 + 最多 4 档备用**（可跨厂商混挂）。限流 / 失效按顺序顺延，整链跑完还不行就回第一档再来一圈
- **记得你**：称呼 / 偏好 / 禁忌 / **经验**（她摸出来的可复用操作知识，如「计算器要从搜索栏里搜」），以及**任务经历**（做过什么、几步、成没成）。全部可在「她的记忆」页查看、单删、清空
- **可控**：确认强度三档（严格 / 推荐 / 完全放权），**密码 / 验证码 / PIN 永远硬拦**；步数上限、任务超时、深度思考四档都能调
- **不掉线**：前台保活通知 + 开机广播 + 国产 ROM 授权引导；无障碍被掐会提示怎么开

## 界面与交互

| 场景 | 她怎么表现 |
|---|---|
| 悬浮面板 | 点鲸鱼弹出，叠在当前 App 上，不切应用；面板里能看到每一步过程、她的每句话、消息时间 |
| 自己做判断 | 遇到明显坑人的页面会停下并说人话，不闷头瞎点 |
| 帮你聊天 | 在微信/QQ 的输入框里现打回复，键盘弹着也能操作 |
| 收尾 | 任务结束说一句总结，鲸鱼旁冒一个气泡（失败时红底） |

---

## 编译

```bash
export JAVA_HOME=/path/to/jdk-17         # 需要 JDK 17
export ANDROID_HOME=/path/to/android-sdk

cd WhaleAgent && gradle :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

- 全局 **Gradle 8.x**（**没有 gradlew**，需自己装）+ AGP 8.13.1 + Kotlin 2.2.21
- compileSdk 36 / targetSdk 29 / minSdk 26
- 想换构建产物目录（比如别放工程内）：在用户级 `gradle.properties` 配 `whale.buildDir=/some/out`
- `sdk.dir` 也可以写在 `local.properties` 里代替 `ANDROID_HOME`（该文件已 gitignore）

## 装机

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell settings put secure enabled_accessibility_services \
  com.kou.whale/com.kou.whale.service.AgentAccessibilityService
adb shell settings put secure accessibility_enabled 1
```

真机再按 App 里的「授权引导」逐项开自启动 / 后台弹窗 / 省电无限制，否则会被 ROM 掐。

> `am force-stop` / `install -r` 后无障碍可能掉线：界面上显示「已授权但还没连上」时，把系统无障碍开关关掉再开一次即可。

## 首次配置

打开 App → 设置 → 填三项 → 点「测这个配置」（只发一次最小请求，**不落盘**）：

| 项 | 例 |
|---|---|
| 接口地址 | `https://apihub.agnes-ai.cn/v1` |
| API Key | `sk-...`（本地桥可以留空） |
| 模型名 | `agnes-3.0-flash`（点「拉取模型列表」可看真实模型名，自动滤掉画图/视频类） |

设置页里还能调：

- **备用配置**：最多再挂 4 档（地址 / Key / 模型各自独立），每档都能「测一下」、卡片上也能测
- **最大步数** 3~300（默认 12）、**任务超时** 60~1800 秒（默认 480）；步数×5 > 超时 时给红字警告
- **深度思考**：关（推荐，最快）/ 低 / 中 / 高。手机操控每步都要快决策，实测开思考每步慢 2~5 倍；且有的网关不区分低中高
- **确认强度**：严格 / 推荐 / 完全放权
- **记住我的偏好**：总开关，关掉后新经历和新记忆都不再记
- **她的记忆**：查看 / 手动添加 / 单删 / 清空（含任务经历列表）

## 记忆怎么工作

两层分工，都只落 `filesDir` 下的小 JSON，不引数据库、不做向量检索：

| 层 | 文件 | 内容 | 谁写入 |
|---|---|---|---|
| **Memory**「你是谁」 | `memory.json`（上限 40 条） | 称呼 / 偏好 / 禁忌 / 经验 | 任务收尾一次小请求抽 0~3 条（失败静默）+ 用户手加 |
| **Journal**「我们做过什么」 | `journal.json`（上限 20 条） | 任务名 / 成败 / 步数 | 每个任务收尾纯本地追加（不花额度） |

- Journal 满 20 条触发**折叠**：旧摘要 + 最老 10 条 → 一次 LLM 调用压成 ≤400 字新摘要（迭代式，不重算全部）；失败静默，下次再试
- 注入 system 时带显式时间感（刚刚 / N 分钟前 / N 小时前 / M月d日）
- 隐私红线：**屏幕内容永不进记忆**；含密码 / 验证码 / 卡号 / 账号 / 身份证的文字直接拒收
- `PromptBuilder` 构造时渲染一次缓存 → 任务内 system 逐字节稳定，前缀缓存友好

## adb 一条命令跑任务（调试用）

```bash
adb shell am start -n com.kou.whale/.ui.MainActivity --es task "打开设置里的存储页面"
```

也可以顺手写配置：

```bash
adb shell am start -n com.kou.whale/.ui.MainActivity \
  --es baseUrl "https://apihub.agnes-ai.cn/v1" --es apiKey "sk-..." --es model "agnes-3.0-flash" \
  --es task "把 WLAN 关掉"
```

> adb 传中文带空格会被设备端 shell 拆开，测试时别用空格。

## 代码地图

```
App.kt                     入口：初始化总线 / 保活
core/      Settings 配置(主+备用档·深度思考·确认强度·步数/超时) · ProviderConfig 备用档 · ModelPresets 常用服务商
           AgentBus 消息总线(4 级角色) · Capability 能力探测 · Logx 日志 · RomGuide 国产 ROM 引导
           Memory 长期记忆 · Journal 任务经历(+折叠)
screen/    ScreenDumper 节点树→紧凑文本+索引 · ActionExecutor 所有动作 · GestureFactory 手势 · ScreenShooter 截图(反射)
agent/     AgentEngine 主循环(档位链/回卷/退避) · ToolRegistry 13 个工具 · ToolCallParser 五级兜底 · LenientJson 脏 JSON 修复
           SensitiveGuard 三层拦截 · PromptBuilder 提示词分层 · MemoryWriter 收尾记忆抽取
llm/       LlmClient 最小 OpenAI 兼容客户端（HttpURLConnection，零依赖，含 reasoning 400 自愈）
overlay/   OverlayManager 悬浮鲸鱼 + 气泡 + 确认卡 · ChatPanel 悬浮聊天面板
service/   AgentAccessibilityService 宿主 · KeepAliveService 保活通知 · BootReceiver 开机拉起
ui/        主界面 / 设置 / 聊天 / 记忆 / 日志 / 授权引导（全部代码构建，无 XML 布局）
assets/    prompt_protocol.md 行为层提示词 · persona_whale_phone.md 人格层提示词
docs/      screenshots 真机实拍
```

工具（13 个）：`observe` `look` `tap` `long_press` `swipe` `scroll` `input_text` `press_key` `open_app` `wait` `say` `ask_user` `finish`

## 几个必须知道的实现约束

- **API 29 没有 `takeScreenshot`**：`ScreenShooter` 全走反射，API 30+ 才真的能截图；29 上 `look` 工具直接返回 `screenshot_unavailable`。
- **`ACTION_IME_ENTER` 是 API 30+ 常量**：代码里用字面量 `0x01000000` 并在 29 上退化成"找搜索/发送按钮点"。
- **索引会失效**：`NodeRef` 只存指纹不存节点，点之前按 `path → 指纹 → BFS 打分` 三级重认，认不出就返回 `index_stale` 逼模型重新观察，**绝不静默点错位置**。
- **不能按包名跳过自己**：只跳过 `TYPE_ACCESSIBILITY_OVERLAY` 窗口，否则前台是自己时屏幕一片空白。
- **档位回卷按错误类型区分**：429 / 5xx（过会儿自己会好）整链倒下允许回卷一圈；401 / 402 / 403 / 404（配置/Key 坏了）不回卷直接报「N 档都试过了」。
- **深度思考先算 token 账**：思考计入 `completion_tokens`，开思考时把每步预算从 512 提到 1500；个别网关报 400 含 `reasoning` 字样时 `LlmClient` 自动剥参数重发一次。
- **提示词分层**：人格层管语气、行为层管协议。改语气别动协议，改协议别动人格。
- **工具调用不靠原生 function calling**：服务端不返回 `tool_calls` 时，靠 `<tool_call>{...}</tool_call>` 契约 + 五级兜底。有些桥（chatglm_web_api）会把提示词里的尖括号转全角，`ToolCallParser.sanitize()` 负责转回来。

## 版本

`v1.3`（versionCode 4）
