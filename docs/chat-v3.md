# Smath 3.0 主对话与工具协议

Smath 3.0 的主对话使用 OpenAI 兼容的原生 function calling。旧的 `[$$kind_start$$]` 文本协议只用于显示和迁移 2.x 历史消息，不再用于新请求的模型回灌。

## 一轮对话

1. `ChatViewModel` 固化本次请求所需的会话、模型和工具设置。
2. `NativeChatEngine` 发送带 `tools` 与 `tool_choice=auto` 的流式请求。
3. `ChatApi` 按 `tool_calls[].index` 聚合流式工具分片；同一轮可包含多个工具调用。
4. `ToolRunner` 复用原有的计算器、绘图、线性代数与 Lean 执行器。
5. 引擎把 `assistant(tool_calls)` 和逐条 `role=tool`、`tool_call_id` 结果加入本轮协议历史，然后请求下一条 assistant 消息。
6. 没有工具调用时保存最终回答。工具轮数没有固定上限；停止生成或协程取消会立即终止本轮。

工具参数错误或执行失败会作为失败工具结果回灌，让模型修正，而不是中断整个对话。绘图工具只向模型返回简洁执行摘要，避免把 SVG、位图或大段 JSON 当作推理内容重复发送。

## 数据与旧会话

- `ChatMessage.toolCalls`：assistant 消息携带的原生调用定义。
- `ChatMessage.toolCallId`：tool 消息对应的调用 id。
- `ChatMessage.toolTrace`：最终回答下用于展示的完整工具轨迹，不发送给模型。
- `ChatMessage.internal`：本轮 assistant/tool 协议消息，不在普通消息列表显示。
- `TurnStatistics`：记录模型请求数、模型请求加工具执行的总步数、累计 token、缓存 token 与耗时。

读取 2.x 数据时，`AppStore` 会补齐新增集合并修复旧 JSON 中可能为 null 的字段。续聊旧会话时，`migrateSystemPromptToNative` 只移除旧工具协议，保留用户自定义提示，并按当前工具开关加入原生协议说明。

## 状态栏口径

- **轮**：一次用户生成操作计 1 轮；其中可包含多次模型请求。HTTP 请求数另存于 `TurnStatistics.requests` 供诊断。
- **步**：模型请求数加实际工具执行数。
- **tok/s**：本轮累计 completion token 除以本轮耗时。
- **token**：所有模型请求的 prompt、completion token 总和。
- **缓存命中**：累计 cached prompt token / 累计 prompt token，采用 token 加权。
- **上下文**：最近一次请求的 prompt token / 模型上下文窗口；输出 token 不重复计入。

思考内容和工具参数/结果默认折叠，点击后展开。Lean 工具卡片和设置页均可查看脱敏请求文档与真实服务输出；API Key 始终以 `<redacted>` 显示。

## 测试

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

JVM 测试覆盖流式 tool call 分片聚合、完整调用覆盖、标准请求 JSON、工具开关、真实计算执行、错误参数、连续九次工具调用（突破旧八轮限制）、模型列表获取与合并、旧提示迁移，以及 Lean 请求文档的密钥脱敏。
