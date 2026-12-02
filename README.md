# Kweave

> **Kuikly + Weave** —— 面向 **Kuikly** 生态的纯 Kotlin Multiplatform (KMP) 服务端驱动布局引擎（Server-Driven UI）。  
> 将服务端下发的**声明式 JSON 模板**与**业务数据**「编织」为 Kuikly 原生组件树，让营销卡片、运营位、信息流嵌卡与金刚位**免发版、免热更新**。

![Kotlin](https://img.shields.io/badge/Kotlin-2.1.21%20(K2)-7F52FF?logo=kotlin&logoColor=white)
![KMP](https://img.shields.io/badge/Build%20Targets-JVM%20%7C%20iOS-0EA5E9)
![Kuikly](https://img.shields.io/badge/Kuikly-2.x%20Compatible-10B981)
![License](https://img.shields.io/badge/License-Apache%202.0-blue)

> **平台说明**：本仓库构建 JVM 与 iOS 目标。Android 宿主通过 `kweave-core` / `kweave-kuikly-core` 的 **JVM artifact** 消费（Kuikly core 亦以 `core-jvm` 形式供 Android 使用）；HarmonyOS / Ohos 宿主按其 Kuikly 运行时对应方式集成。引擎本体为纯 Kotlin `commonMain`，如需原生 Android/OHOS target 可自行在下游添加。

---

## 为什么选择 Kweave？

| 维度 | 核心设计 |
|---|---|
| **纯声明式、零热更新风险** | 严守四档非图灵完备边界（布局与 Token、插值与纯函数管道、受限 `visible` 与有界 `repeat`、声明式 Action），无脚本、无反射、不侵入 Kuikly 本体 |
| **Foundation / Adapter 分层** | `kweave-core` 零 UI 依赖；`kweave-kuikly-core` / `kweave-kuikly-compose` 提供薄渲染适配，**任意基础积木与业务语义组件均可自己写 UI 并注册替换** |
| **信息流级性能** | 冷热两阶段管线 + LRU 模板缓存 + 零 `Map` 拷贝热路径；实测 20 条 `repeat` 优惠券卡片（含 JSON 解析）平均仅 **`~100 µs`** |
| **防御工程与三级降级** | 内置 Payload/树深度/节点数/表达式步数配额、URL/图片白名单（防 `javascript:` / 反斜杠 / Userinfo 钓鱼）、服务端能力协商与节点级 `fallback` |

```mermaid
flowchart LR
    S["服务端 / CDN"] -->|Template JSON 可缓存| C["冷路径 Compiler - AST 预编译与配额校验"]
    S -->|Data JSON 动态数据| E["热路径 Evaluator - 插值 / 管道 / visible / repeat"]
    C -->|LRU TemplateCache| E
    E -->|EvaluatedNode 不可变树| A1["Kuikly 原生 DSL - kweave-kuikly-core"]
    E -->|EvaluatedNode 不可变树| A2["Kuikly Compose - kweave-kuikly-compose"]
    E -->|EvaluatedNode 不可变树| A3["自定义渲染器 - 按需注册或覆盖 UI"]
```

---

## 模块一览（按需引入）

| 模块 | 定位 | 是否必选 | 说明 |
|---|---|---|---|
| **`kweave-core`** | Foundation 核心引擎 | **必选** | 100% `commonMain`、零 `expect/actual`，包含 Compiler、LRU Cache、Evaluator、CardController、安全策略、Schema 导出、可选 `ExposureTracker` 与 `KweaveTemplateStore` 多级模板分发 |
| **`kweave-kuikly-core`** | Kuikly 原生 DSL 适配层 | 按需 | 对接 `com.tencent.kuikly-open:core`，内置 14 个基础积木渲染与 `KweaveCard` 组件 |
| **`kweave-kuikly-compose`** | Kuikly Compose 适配层 | 按需 | 对接 `com.tencent.kuikly-open:compose`，提供 `@Composable KweaveComposeCard` |
| **`kweave-components`** | 参考语义组件 + CLI 工具 | 可选 | 提供 `coupon` / `countdown` / `banner` / `collapsible` / `skeleton` 参考实现，`exportKweaveSchema` / `checkKweaveSchemaCompatibility` / `validateKweaveTemplate` 任务 |
| **`kweave-dsl-builder`** | 服务端强类型模板 DSL | 可选 | 类型安全的 Kotlin DSL 替代手写裸 JSON，内置 Design Token 常量，构建期即可联动 `KweaveTemplateValidator` 校验 |
| **`kweave-sample`** | 最小可运行示例 | 参考 | 演示信息流混排、多级模板缓存降级、埋点曝光与自定义组件覆盖的端到端用法 |

---

## 3 分钟快速上手

### 第一步：初始化全局引擎

```kotlin
val kweaveEngine = KweaveEngine.Builder()
    .clock { currentTimeMillis() }
    .registerBuiltinComponents(clock = { currentTimeMillis() }) // 可选：也可只注册自己的 UI 组件
    .allowedSchemes(setOf("myapp", "https"))
    .allowedHosts(setOf("m.example.com"))
    .allowedDispatchNames(setOf("claim_coupon"))
    .cacheCapacity(64)
    .build()

// 发起业务请求时附带能力协商头（X-Kweave-Schema / X-Kweave-Engine / X-Kweave-Cap）
val headers = kweaveEngine.capabilityHeaders()
```

### 第二步：在页面中嵌入卡片

**方式 A：Kuikly 原生 DSL**
```kotlin
KweaveCard {
    attr {
        engine = kweaveEngine
        templateJson = marketingTemplateJson
        dataJson = apiResponseJson
        actionHandler = hostActionHandler
        // trackHandler 与 exposureTracker 均为可选参数（默认 null，不用零开销）
    }
}
```

**方式 B：Kuikly Compose**
```kotlin
KweaveComposeCard(
    engine = kweaveEngine,
    templateJson = marketingTemplateJson,
    dataJson = apiResponseJson,
    actionHandler = hostActionHandler,
)
```

### 第三步：自己写 UI 并注册（支持新增语义组件或覆盖默认积木）

```kotlin
// 1. 注册自定义业务语义组件（如 skuCard）
val skuRenderer = object : KuiklySemanticRenderer {
    override val type = "skuCard"
    override fun ViewContainer<*, *>.renderSemantic(node: EvaluatedNode.Semantic, ctx: KuiklyRenderContext) {
        // 用你自己的 Kuikly 组件渲染，通过 ctx.handleClick(node) 复用统一动作与埋点
    }
}

// 2. 覆盖任意内置基础积木（如用 AppButton 替换默认 button）
val appButtonOverride = object : KuiklyNodeOverrideRenderer {
    override val type = "button"
    override fun ViewContainer<*, *>.renderOverride(node: EvaluatedNode, ctx: KuiklyRenderContext) {
        val btn = node as EvaluatedNode.Button
        // 渲染你自己的 AppButton
    }
}
```

---

## 服务端模板生产：强类型 DSL Builder

服务端/配置平台可使用 `kweave-dsl-builder` 以类型安全的 Kotlin DSL 生产模板，告别手写裸 JSON，并在构建期联动 `KweaveTemplateValidator` 提前拦截错误：

```kotlin
val templateJson = kweaveTemplate(templateId = "home_promo_card", templateHash = "v1") {
    column(padding = KweaveTokens.Space.MD, bg = KweaveTokens.Color.SURFACE_CARD) {
        row(justify = "spaceBetween") {
            text(text = "{{data.title ?? '限时特惠'}}", textStyle = KweaveTokens.TextStyle.TITLE)
            badge(text = "{{data.sold | numberCompact}} 已购", tone = KweaveTokens.Color.BRAND_PRIMARY)
        }
        scrollRow(gap = KweaveTokens.Space.SM) {
            repeat(`for` = "{{data.coupons}}", key = "{{item.id}}", maxCount = 6) {
                root {
                    semantic("coupon", action = dispatchAction("claim_coupon") { put("id", "{{item.id}}") }) {
                        put("amount", "{{item.amountFen | fenToYuan}}")
                        put("claimed", "{{item.claimed}}")
                    }
                }
            }
        }
    }
}.toJsonString()
```

## 弱网与冷启动韧性：多级模板分发（`KweaveTemplateStore`）

`kweave-core` 内置纯 KMP 的四级模板分发管线 **`内存 LRU → 磁盘缓存 → 远端拉取 → 内置兜底`**，不绑定任何网络/存储库，由宿主注入 SPI 实现：

```kotlin
val store = KweaveTemplateStore(
    engine = kweaveEngine,
    diskCache = myDiskCache,          // KweaveTemplateDiskCache SPI
    fetcher = myCdnFetcher,           // 同步 KweaveTemplateFetcher SPI
    asyncFetcher = myAsyncFetcher,    // 可选异步拉取
    bundledTemplates = mapOf("home_promo_card" to bundledJson), // 打包内置兜底
)

// 同步解析；异步场景用 resolveAsync，列表滑动前用 prefetch 预热
when (val res = store.resolve(templateId, templateHash)) {
    is TemplateResolveResult.Hit -> renderCard(res.template)
    is TemplateResolveResult.Miss -> showFallback()
}
```

---

## 后端下发 JSON 契约

Kweave 推荐将**布局模板（`template`）**与**业务数据（`data`）**分离下发：模板可放 CDN/本地缓存，业务接口只下发 `templateId` + `templateHash` + `data`（也支持同接口一并返回）。

> [!TIP]
> **后端接入 4 条核心约定**：
> 1. 样式只填 **Design Token**（如 `surface.card`、`space.md`、`radius.card`、`title`），不下发硬编码 hex 色值；
> 2. `image` 必须提供 `aspectRatio` 或 `width + height`（消除列表高度跳变），且 URL 仅允许 HTTPS；
> 3. 新增自定义组件建议附带 `fallback` 子树，保障老版本客户端平滑降级；
> 4. 运行 `./gradlew :kweave-components:exportKweaveSchema` 导出标准 **JSON Schema (Draft 2020-12)** 接入后端 CI 强校验。

<details>
<summary><b>点击展开：完整 <code>templateJson</code> 与 <code>dataJson</code> 下发示例</b></summary>

**1. 模板 JSON（`templateJson`）**
```json
{
  "schemaVersion": 1,
  "templateId": "home_promo_card",
  "templateHash": "sha256:9f3a1c",
  "minEngineVersion": "0.1.0",
  "root": {
    "type": "column",
    "padding": "space.md",
    "gap": "space.sm",
    "bg": "surface.card",
    "radius": "radius.card",
    "children": [
      {
        "type": "image",
        "src": "{{data.bannerUrl}}",
        "aspectRatio": 2.5,
        "radius": "radius.sm",
        "action": {
          "type": "navigate",
          "url": "{{data.jumpUrl}}",
          "fallbackUrl": "myapp://home/promo"
        }
      },
      {
        "type": "text",
        "text": "{{data.title ?? '限时活动'}}",
        "textStyle": "title",
        "maxLines": 2
      },
      {
        "type": "scrollRow",
        "gap": "space.sm",
        "visible": "{{data.coupons.length > 0}}",
        "repeat": {
          "for": "{{data.coupons}}",
          "as": "item",
          "key": "{{item.id}}",
          "maxCount": 10
        },
        "itemTemplate": {
          "type": "coupon",
          "amount": "{{item.amountFen | fenToYuan}}",
          "deadlineText": "{{item.expireAt | date('MM-dd')}} 到期",
          "claimed": "{{item.claimed}}",
          "action": {
            "type": "dispatch",
            "name": "claim_coupon",
            "params": { "couponId": "{{item.id}}" }
          }
        }
      }
    ]
  }
}
```

**2. 业务数据 JSON（`dataJson`）**
```json
{
  "bannerUrl": "https://cdn.example.com/promo-banner.png",
  "jumpUrl": "https://m.example.com/activity/2026",
  "title": "双十二限时补贴",
  "coupons": [
    { "id": "c_101", "amountFen": 1500, "expireAt": 1764600000000, "claimed": false },
    { "id": "c_102", "amountFen": 550, "expireAt": 1764600000000, "claimed": true }
  ]
}
```

</details>

---

## 本地构建、测试、Schema 导出与 Dry-run 校验

```bash
# 运行全部 JVM 单元测试（400+ 用例）
./gradlew jvmTest

# 运行 iOS 模拟器测试（需本机存在 iOS 模拟器设备：
# xcrun simctl create "iPhone" com.apple.CoreSimulator.SimDeviceType.iPhone-17 com.apple.CoreSimulator.SimRuntime.iOS-26-4）
./gradlew iosSimulatorArm64Test

# 导出 Single-Source-of-Truth JSON Schema -> kweave-components/build/kweave/kweave.schema.json
./gradlew :kweave-components:exportKweaveSchema

# CI 兼容性检查：比对线上基线 schema，拦截删除/改名等 Breaking Change
./gradlew :kweave-components:checkKweaveSchemaCompatibility

# 发布前 Dry-run 校验（检查语法、配额、安全白名单与求值树）
./gradlew :kweave-components:validateKweaveTemplate -Ptemplate=path/to/template.json -Pdata=path/to/mock_data.json

# 运行端到端示例工程（信息流混排 + 多级缓存降级演示）
./gradlew :kweave-sample:runSample
```

---

## 深入阅读

完整文档统一维护在 [`site/src/content/docs/docs/`](./site/src/content/docs/docs)（支持在线浏览 [Kweave 文档站](https://wsafight.github.io/kweave/)）：

| 文档 | 核心内容 |
|---|---|
| [快速上手](./site/src/content/docs/docs/getting-started.md) | 3 分钟依赖引入、引擎初始化、Kuikly DSL / Compose 嵌入与 CLI 校验 |
| [后端 JSON 契约与校验](./site/src/content/docs/docs/backend-contract.md) | 模板与数据分离下发规范、4 条后端接入约定、Schema CI 兼容检查与多级模板分发 |
| [服务端 DSL Builder](./site/src/content/docs/docs/dsl-builder.md) | 类型安全的 Kotlin 模板 DSL、Design Token 常量与构建期校验 |
| [内置语义组件与 Pure Pipes](./site/src/content/docs/docs/builtin-components.md) | 5 个参考业务组件 Props 清单与 4 个白名单纯函数格式化管道 |
| [主题定制与 Design Token](./site/src/content/docs/docs/theming-and-tokens.md) | Light / Dark 默认 Token 表、自定义品牌主题与未知 Token 容错 |
| [自定义组件与 UI 覆盖](./site/src/content/docs/docs/custom-ui.md) | 业务语义组件注册、基础积木覆盖、局部自刷新与埋点曝光接入 |
| [DSL 规范与设计系统](./site/src/content/docs/docs/dsl-spec.md) | 14 个基础积木、四档声明式语法与 Formal EBNF、能力协商与三级降级 |
| [技术架构与工程化](./site/src/content/docs/docs/architecture.md) | Foundation / Adapter 分层、冷热两阶段管线、状态生命周期保护 |
| [可观测性、调试与性能优化](./site/src/content/docs/docs/observability-and-debugging.md) | `KweaveTelemetry` 监控指标、`KweaveInspector` 树快照与 Feed 调优 |
| [合规性与安全边界](./site/src/content/docs/docs/security-and-compliance.md) | App Store 3.2.2 / Google Play 合规论证、Kuikly 许可证边界与四道安全防线 |
| [需求定位、风险与落地路线](./site/src/content/docs/docs/roadmap.md) | 立项背景、能力红线、风险应对清单、量化验收指标与 P0~P3 里程碑进度 |
