---
title: 服务端 DSL Builder
description: 使用 kweave-dsl-builder 以类型安全的 Kotlin DSL 生产模板 JSON，替代手写裸 JSON，并在构建期联动校验器提前拦截错误。
---

`kweave-dsl-builder` 是面向**服务端 / 配置平台**的强类型模板生产工具：用 Kotlin DSL 替代手写裸 JSON，编译期即可获得类型检查与 IDE 自动补全，配合 `KweaveTemplateValidator` 在构建期拦截绝大多数配置错误。

## 引入依赖

```kotlin
dependencies {
    implementation("io.github.kweave:kweave-dsl-builder:0.1.0-SNAPSHOT")
}
```

## 基本用法

`kweaveTemplate` 是入口函数，要求恰好产出一个根节点；调用 `toJsonString()` 序列化为可下发的模板 JSON：

```kotlin
val templateJson = kweaveTemplate(
    templateId = "home_promo_card",
    templateHash = "v1",
    minEngineVersion = "0.1.0",
) {
    column(
        padding = KweaveTokens.Space.MD,
        gap = KweaveTokens.Space.SM,
        bg = KweaveTokens.Color.SURFACE_CARD,
        radius = KweaveTokens.Radius.CARD,
        track = trackSpec("feed.promo_card"),
    ) {
        row(justify = "spaceBetween", align = "center") {
            text(text = "{{data.title ?? '限时特惠'}}", textStyle = KweaveTokens.TextStyle.TITLE)
            badge(text = "{{data.sold | numberCompact}} 已购", tone = KweaveTokens.Color.BRAND_PRIMARY)
        }
        scrollRow(gap = KweaveTokens.Space.SM) {
            repeat(`for` = "{{data.coupons}}", key = "{{item.id}}", maxCount = 6) {
                root {
                    semantic(
                        type = "coupon",
                        action = dispatchAction("claim_coupon") { put("id", "{{item.id}}") },
                    ) {
                        put("amount", "{{item.amountFen | fenToYuan}}")
                        put("title", "{{item.title}}")
                        put("claimed", "{{item.claimed}}")
                    }
                }
            }
        }
        button(
            text = "立即前往会场",
            action = navigateAction("https://m.example.com/promo"),
            track = trackSpec("feed.promo_card.cta"),
        )
    }
}.toJsonString()
```

:::note
`repeat` 的 `for` 是 Kotlin 关键字，使用反引号 `` `for` `` 传参。插值与管道表达式（`{{...}}`、`??`、`| fenToYuan`）以字符串原样透传，由端侧引擎求值——DSL 不做预计算。
:::

## API 速查

### 节点构建器（14 个基础积木 + 语义组件）

| 构建器 | 对应节点 | 常用参数 |
|---|---|---|
| `column` / `row` / `stack` | 线性 / 层叠容器 | `padding`、`gap`、`bg`、`radius`、`justify`、`align`、`visible` |
| `scrollRow` | 横向滚动容器 | `gap`、配合 `repeat` 展开列表 |
| `carousel` | 轮播容器 | `repeat` + `itemTemplate` |
| `grid` | 网格容器 | `columns`（支持响应式 `ResponsiveColumns`）、`gap` |
| `text` | 文本 | `text`、`textStyle`、`maxLines`、`ellipsis` |
| `richText` | 富文本 | `spans`（逐段样式） |
| `image` | 图片 | `src`、`aspectRatio`、`radius`、`accessibilityLabel` |
| `button` | 按钮 | `text`、`action`、`track` |
| `badge` | 徽标 | `text`、`tone` |
| `progress` | 进度条 | `value`（支持插值） |
| `divider` / `spacer` | 分隔 / 占位 | `size`（Token） |
| `semantic` | 业务语义组件 | `type` + `JsonObjectBuilder` 自定义 props |

### 辅助函数

| 函数 | 作用 |
|---|---|
| `navigateAction(url, fallbackUrl)` | 构建路由跳转 Action |
| `dispatchAction(name) { ... }` | 构建具名业务动作，`params` 支持插值 |
| `trackSpec(spm, eventId?)` | 构建曝光/点击埋点描述 |
| `KweaveTokens.Color/Space/Radius/TextStyle` | Design Token 类型安全常量，与引擎默认主题一一对应 |

### 序列化与校验

```kotlin
val template: KweaveTemplate = kweaveTemplate(templateId = "x") { /* ... */ }

// 序列化（compact 为默认，prettyPrint = true 输出美化格式）
val json = template.toJsonString(prettyPrint = true)

// 构建期联动校验器：语法、配额、安全白名单、mock 数据试跑一步到位
val validator = KweaveTemplateValidator(
    registeredComponentTypes = setOf("coupon", "countdown", "banner", "collapsible", "skeleton"),
    allowedSchemes = setOf("myapp", "https"),
    allowedHosts = setOf("m.example.com"),
)
val report = template.validateWith(
    validator = validator,
    mockDataJson = """{"title": "双十二", "coupons": []}""",
)
check(report.valid) { "模板校验失败: ${report.issues}" }
```

## 与 JSON Schema 校验的分工

| 手段 | 阶段 | 拦截的问题 |
|---|---|---|
| **DSL Builder 类型系统** | 编码期 | 字段拼写错误、类型错误、非法枚举值 |
| **`validateWith` 构建期校验** | CI / 单测 | 表达式语法、配额超限、白名单违规、缺必填字段 |
| **JSON Schema (Draft 2020-12)** | 配置平台发布前 | 手写/拼装 JSON 的结构与取值约束 |

三者叠加可使运营模板在到达客户端前消除几乎全部配置类故障。手写 JSON 的场景仍应以 Schema 校验为准，参考[后端 JSON 契约与校验](../backend-contract/)。
