[← 返回 README](../README.md) · **技术架构** · [DSL 规范](./dsl-spec.md) · [安全与合规](./security-and-compliance.md) · [落地路线](./roadmap.md)

# Kweave 技术架构与工程化设计

本文档描述 Kweave 的 **Foundation / Adapter** 分层架构、冷热两阶段渲染管线、卡片生命周期保护机制，以及契约驱动工程化与可观测体系。

---

## 一、模块与代码分层

核心引擎与 UI 渲染适配彻底解耦，确保核心库轻量、零平台依赖、可独立测试：

```text
kweave/
├── kweave-core/                  # Foundation：100% KMP commonMain，零 UI 框架依赖
│   ├── contract/                 # KweaveTemplate、14 基础积木模型、容错 KweaveNodeSerializer
│   ├── compiler/                 # 冷路径：JSON → CompiledTemplate（EBNF AST + 模板段预解析 + 配额校验）
│   ├── cache/                    # 纯 Kotlin LRU 缓存（按 templateId + templateHash 或内容指纹命中）
│   ├── evaluator/                # 热路径：CompiledTemplate + DataContext → EvaluatedNode
│   ├── state/                    # KweaveCardController（重入排队 / 过期校验 / 幂等 destroy）
│   ├── registry/                 # ComponentRegistry SPI、KweaveSecurityPolicy、Clock/DateFormatter SPI
│   ├── render/                   # 渲染桥接 SPI 与可选 ExposureTracker
│   ├── schema/                   # Contract-as-Code JSON Schema (Draft 2020-12) 导出器
│   ├── debug/                    # KweaveInspector 诊断树快照
│   ├── theme/                    # Design Token 与 KweaveTheme（Light / Dark）
│   └── telemetry/                # KweaveTelemetry 可观测回调接口
├── kweave-kuikly-core/           # Adapter A：Kuikly 原生 DSL 渲染层
│   ├── KweaveCardView.kt         # Kuikly ComposeView & ViewContainer.KweaveCard DSL
│   ├── KuiklyNodeRenderer.kt     # 节点分发入口（优先命中自定义 Override，再走内置积木/语义组件）
│   ├── KuiklySemanticRenderer.kt # 语义组件 SPI 与基础积木覆盖 SPI
│   └── internal/                 # Container / Leaf / StyleHelpers 细粒度拆分
├── kweave-kuikly-compose/        # Adapter B：Kuikly Compose @Composable 渲染层
│   ├── KweaveComposeCard.kt      # @Composable 入口（LaunchedEffect 冷热分离 + 自动销毁）
│   └── internal/                 # ComposeNodeRenderer
└── kweave-components/            # 可选参考语义组件包（coupon / countdown / banner）与 Schema CLI
```

> [!IMPORTANT]
> **关键架构约束**：
> - `kweave-core` 100% 位于 `commonMain`，无任何 `expect/actual`；全部模块启用 Kotlin `explicitApi()` 强制公共 API 边界。
> - 多态节点采用**分层容错反序列化**：14 个内置基础积木强类型解码；语义组件、未知节点乃至畸形节点统一降级为 `SemanticNode(type, props, fallback)`，绝不抛出 `SerializationException`。

---

## 二、冷热分离两阶段渲染管线

信息流（Feed）中若每张卡片复用都重做 JSON 解析与词法分析，会在主线程引发明显掉帧与 GC 抖动。Kweave 将管线拆为**冷路径（编译缓存）**与**热路径（纯内存求值）**：

```mermaid
flowchart TB
    subgraph Cold["冷路径（同模板仅执行 1 次）"]
        J["Template JSON"] --> Q["零分配 UTF-8 字节配额检查"]
        Q --> D["容错反序列化 + 深度/节点数校验"]
        D --> P["预编译 {{...}} 模板段 & visible EBNF AST"]
        P --> C["存入 LRU TemplateCache<br/>(templateId + hash / FNV-1a 指纹)"]
    end

    subgraph Hot["热路径（实测 ~100 µs / 20 条列表卡）"]
        C --> E["KweaveEvaluator<br/>链式 LocalFrame · 零 Map 拷贝 · PurePipes"]
        CTX["DataContext (data + user + env)"] --> E
        E --> T["不可变 EvaluatedNode 树"]
        T --> R["UI Adapter (Kuikly Core / Compose / 自定义)"]
    end
```

---

## 三、Foundation / Adapter 与生命周期保障

Kweave 选择**两层 Foundation / Adapter 架构**（纯声明式引擎无需引入富文本级三层运行时）：

### Foundation（`KweaveCardController`）四项契约
1. **冷热分离与模板短路**：`updateData()` 只跑热路径；`bind()` 若模板未变直接跳过重编。
2. **同步提交 + FIFO 重入队列**：订阅回调内再次触发 `updateData()` / `bind()` 时自动排队顺序执行，杜绝状态乱序。
3. **异步结果过期校验（`generation`）**：每次 `bind()` 递增代次令牌；业务动作（如领券）异步回调携带 `expectedGeneration`，信息流卡片复用后过期响应自动丢弃。
4. **不可变快照去重与幂等 `destroy()`**：状态未变不重复广播；视图销毁后调用 `destroy()` 清空监听并忽略一切迟到更新。

### Kuikly 深度集成要点
- **任意 UI 可自定义/覆盖**：除新增语义组件外，宿主也可通过 `KuiklyNodeOverrideRenderer`（原生 DSL）或 `KuiklyComposeNodeOverrideRenderer`（Compose）覆盖任意内置积木（如 `button` / `image`）。
- **局部动态语义组件**：如 `countdown` 内部用 Kuikly `setTimeout` + 局部 `observable` 每秒自刷新，**不触发整棵 DSL 树重绘**。
- **埋点零侵入可选**：`trackHandler` 与 `exposureTracker` 均为可选参数（默认 `null`），按需传入即可启用「可见 ≥ 50% 且停留 ≥ 300ms」去重曝光统计。

---

## 四、明确不做的事

- **不内置网络层**：模板拉取、CDN 缓存与预置兜底包由宿主配置 SDK 负责。
- **不做服务端人群/频控规则**：人群圈选与 AB 分桶由服务端计算，端侧仅处理实时态（登录态、主题、`env.now`）。
- **不做通用动画编排 DSL**：预置语义组件可内置微动效，不向 JSON 开放关键帧动画描述。
- **不支持事件脚本与自定义逻辑**：一切强交互需求回归原生发版或 H5 容器。

---

## 五、工程化、可观测性与工具链

### 5.1 契约即代码（Single Source of Truth）
以 `kweave-core/contract` 与业务语义组件 `KweaveSemanticSchema` 为唯一真相源，通过 Gradle 任务一键导出标准 **JSON Schema (Draft 2020-12)**：
```bash
./gradlew :kweave-components:exportKweaveSchema
```
导出产物可直接同步至**运营配置平台**（发布前强校验）、**服务端 CI**（静态检查）与**客户端 Golden Test**。

### 5.2 可观测性指标（`KweaveTelemetry`）

| 指标类别 | 核心指标 | 用途 |
|---|---|---|
| **性能** | 冷路径编译耗时、热路径求值耗时、LRU 缓存命中率 | 监控信息流帧率影响，识别异常复杂模板 |
| **稳定性** | 模板解析失败率、卡片级静默降级率、配额超限次数 | 运营配错 JSON 后分钟级感知与回滚 |
| **兼容性** | 未知节点命中分布（`templateId` + `nodeType`）、`fallback` 触发率 | 评估老版本占比，指导旧模板下线 |
| **安全性** | 表达式异常率、URL/图片/Action 被白名单拦截次数 | 及时发现配置错误或潜在注入风险 |

### 5.3 调试与预览
- **Debug Inspector**：[KweaveInspector](file:///Users/wangshian/Desktop/learn/kuilty/kweave-core/src/commonMain/kotlin/io/kweave/core/debug/KweaveInspector.kt) 提供结构化状态快照与节点树文本 Dump，便于开发包浮层诊断与单测断言。
- **扫码真机热预览**：配置平台生成草稿 JSON 预览二维码，测试包扫码直接喂给 `KweaveCardView` 实时验收视觉。

---

[← 返回 README](../README.md) · [下一篇：DSL 规范与设计系统 →](./dsl-spec.md)
