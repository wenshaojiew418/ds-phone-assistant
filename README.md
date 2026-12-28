# DS 手机助手

一个原生 Android 端、以「对话 + 工具调用 + 手机操控」为核心的 AI Agent Harness。基于 DeepSeek API，用 Kotlin + Jetpack Compose 从头实现，不依赖 Flutter / WebView，安装包约 12 MB。

> 个人开源项目，非任何模型厂商的官方应用。手机操控等功能可能触发第三方 App 的风控，请自行评估并承担风险。

## 功能

- **对话与推理**：DeepSeek 官方 API 流式输出（SSE），支持深度思考、自定义模型与 API 地址、系统提示词、迭代上限、Markdown 渲染、代码块、TTS 朗读与语音输入。
- **Agent 工具管线**：工具注册表 + 调用管线 + 审批策略；有副作用的工具调用默认先经用户审批（悬浮审批卡 / 通知审批 / 应用内确认）。
- **手机操控（需手动开启无障碍，sideloadOnly 变体支持 Shizuku）**：读屏、点击、输入文本、全局动作（返回 / 主页 / 最近任务等）；前台服务常驻通知，随时可停。
- **文件读写**：通过系统 SAF 选择器明确授权的文件或目录才能读写；支持列出、搜索、读取、新建文件，二进制文件会拒绝读取。
- **联网搜索**：可选 DeepSeek 官方搜索、DuckDuckGo、Tavily、Serper、SearXNG；带 SSRF / 私有地址校验。
- **电脑助手（局域网）**：连接同一 Wi-Fi 下运行电脑端 DeepSeek Harness 服务的 PC，让电脑帮你处理文件或命令；仅允许私有网段地址。
- **多端适配**：内置豆包助手（经你自备的豆包连接服务）与 WorkBuddy 控制面适配器。
- **本地持久化**：Room 数据库保存会话、消息、轮次、附件、待办、工具轨迹与审批状态。
- **隐私优先**：无统计 / 广告 / 崩溃上报 SDK；API Key 使用 Android Keystore + `EncryptedSharedPreferences` 加密保存；`allowBackup=false`，禁止明文 HTTP；对模型接口启用证书固定（CertificatePinner）。
- **个性化**：多套主题配色、字体缩放、图标样式、流式触感反馈、启动引导。

## 截图

| 空状态 | 流式输出与工具卡片 | 审批卡展开 |
| --- | --- | --- |
| ![空状态](docs/screenshots/01_empty_state.png) | ![流式输出](docs/screenshots/02_streaming_tool_card.png) | ![审批](docs/screenshots/03_approval_expanded.png) |

| 基础设置 | 高级设置 | 主界面（待办 / Markdown） |
| --- | --- | --- |
| ![基础设置](docs/screenshots/04_settings_basic.png) | ![高级设置](docs/screenshots/05_settings_advanced.png) | ![主界面](docs/screenshots/07_main_todo_markdown.png) |

## 技术栈

- Kotlin 2.x / Jetpack Compose（Material 3）
- Room（KSP）本地数据库
- OkHttp 4 + 手写 SSE 解析
- Coroutines / StateFlow / ViewModel
- AndroidX Security Crypto（Keystore 加密存储）
- Shizuku API（仅 sideloadOnly 变体）
- minSdk 26 / targetSdk 36

## 模块结构

```
app/src/main/java/com/deepseek/android/harness/
├── ui/        Compose 界面、ViewModel、主题、Markdown、流式呈现、TTS
├── data/      Room 实体与 DAO、设置仓库、快照与存储
├── harness/   Agent 内核：LLM 客户端、工具注册表与管线、审批策略、上下文投影
├── llm/       DeepSeek SSE 客户端与连接测试
├── phone/     无障碍读屏/点击/输入、Shizuku 后端、前台服务、手机能力状态机
├── remote/    电脑助手（局域网）、豆包适配器、WorkBuddy 控制面
├── web/       联网搜索、DuckDuckGo 解析、SSRF 策略
└── files/     SAF 授权目录访问与文件安全策略
```

变体说明：

- `sideloadOnly`：直接安装版本，包含 Shizuku 依赖与无障碍手机操控。
- `play`：应用商店渠道变体。

## 构建

需要 JDK 17 与 Android SDK（compileSdk 36）。

```bash
# 调试包（sideloadOnly 变体）
./gradlew :app:assembleSideloadOnlyDebug

# 单元测试
./gradlew :app:testSideloadOnlyDebugUnitTest
```

Windows 下把 `./gradlew` 换成 `gradlew.bat`。首次构建需联网下载依赖。生成的 APK 位于 `app/build/outputs/apk/sideloadOnly/debug/app-sideloadOnly-debug.apk`。

### 使用

1. 安装后在设置中填入你自己的 DeepSeek API Key（也可以配置自定义模型地址）。
2. 需要手机操控时，按引导手动开启无障碍服务；不需要手机操控也可以正常聊天。
3. 电脑助手需要在同一局域网内运行电脑端 DeepSeek Harness 服务，并填写其地址与密钥。

## 隐私说明

- 应用不内置任何 API Key，所有密钥由用户自行填写并仅保存在本机加密存储中。
- 应用会连接 `api.deepseek.com`（或你自定义的模型地址）、你选择的搜索服务，以及你主动配置的局域网电脑 / 豆包连接服务；不会向开发者服务器上报任何数据。
- 无障碍权限用于读取屏幕节点并在你审批后执行点击 / 输入；`MANAGE_EXTERNAL_STORAGE` 仅在需要直接访问文件时手动开启，默认走系统文件选择器授权。
- 悬浮窗权限用于悬浮审批条与桌宠式状态提示，通知权限用于审批提醒与前台服务常驻通知。

## 测试

- `app/src/test`：JVM 单元测试（Agent 内核、审批策略、工具管线、文件访问、SSE 解析等）。
- `app/src/androidTestSideloadOnly`：真机 / 模拟器仪器测试。
- `scripts/`：基于 ADB 与模拟器的端到端验收脚本（Windows 路径，按需修改 `ADB` 与 `SERIAL` 后使用）。

## 致谢

- 对话模型由 [DeepSeek](https://www.deepseek.com/) API 提供。
- 手机操控提权功能使用 [Shizuku](https://github.com/RikkaApps/Shizuku)。

## License

[MIT](LICENSE)