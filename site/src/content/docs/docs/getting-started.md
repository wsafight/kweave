---
title: 快速上手
description: 3 分钟完成 Kweave 依赖引入、引擎初始化、在 Kuikly 原生 DSL 或 Compose 中嵌入卡片，以及本地构建与校验。
---

**Kweave**（Kuikly + Weave）是面向 **Kuikly** 生态的纯 Kotlin Multiplatform (KMP) 服务端驱动布局引擎（Server-Driven UI）。将服务端下发的声明式 JSON 模板与业务数据「编织」为 Kuikly 原生组件树，让营销卡片、运营位、信息流嵌卡与金刚位**免发版、免热更新**。

## 模块一览（按需引入）

| 模块 | 定位 | 是否必选 | 说明 |
|---|---|---|---|
| `kweave-core` | Foundation 核心引擎 | **必选** | 100% `commonMain`、零 `expect/actual`，包含 Compiler、LRU Cache、Evaluator、CardController、安全策略、Schema 导出、可选 `ExposureTracker` 与 `KweaveTemplateStore` 多级模板分发 |
| `kweave-kuikly-core` | Kuikly 原生 DSL 适配层 | 按需 | 对接 `com.tencent.kuikly-open:core`，内置 14 个基础积木渲染与 `KweaveCard` 组件 |
| `kweave-kuikly-compose` | Kuikly Compose 适配层 | 按需 | 对接 `com.tencent.kuikly-open:compose`，提供 `@Composable KweaveComposeCard` |
| `kweave-components` | 参考语义组件 + CLI 工具 | 可选 | 提供 `coupon` / `countdown` / `banner` / `collapsible` / `skeleton` 参考实现，`exportKweaveSchema` / `checkKweaveSchemaCompatibility` / `validateKweaveTemplate` 任务 |
| `kweave-dsl-builder` | 服务端强类型模板 DSL | 可选 | 类型安全的 Kotlin DSL 替代手写裸 JSON，内置 Design Token 常量，构建期即可联动 `KweaveTemplateValidator` 校验 |

## 依赖配置

在你的 KMP 模块 `build.gradle.kts` 中按需添加依赖（Group ID 为 `io.github.kweave`）：

```kotlin
commonMain.dependencies {
    implementation("io.github.kweave:kweave-core:0.1.0-SNAPSHOT")

    // 按需选择 Kuikly 原生 DSL 或 Kuikly Compose 适配层
    implementation("io.github.kweave:kweave-kuikly-core:0.1.0-SNAPSHOT")
    // implementation("io.github.kweave:kweave-kuikly-compose:0.1.0-SNAPSHOT")

    // 可选：参考业务语义组件包
    implementation("io.github.kweave:kweave-components:0.1.0-SNAPSHOT")
}
```

服务端 / 配置平台如需以类型安全方式生产模板，可额外引入 `kweave-dsl-builder`（详见[服务端 DSL Builder](../dsl-builder/)）。

## 第一步：初始化全局引擎

建议在应用启动或业务模块初始化时构建单例 `KweaveEngine`，集中配置时钟、白名单安全策略与 LRU 模板缓存容量：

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

:::tip[能力协商头]
在调用运营位接口时附带 `kweaveEngine.capabilityHeaders()`，服务端即可根据客户端当前引擎版本与已注册组件能力，直接返回兼容模板版本。
:::

## 第二步：在页面中嵌入卡片

### 方式 A：Kuikly 原生 DSL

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

### 方式 B：Kuikly Compose

```kotlin
KweaveComposeCard(
    engine = kweaveEngine,
    templateJson = marketingTemplateJson,
    dataJson = apiResponseJson,
    actionHandler = hostActionHandler,
)
```

## 第三步：本地构建、测试与 Dry-run 校验

在项目根目录可使用内置 Gradle 任务完成全量单测、JSON Schema 导出与发布前 Dry-run 校验：

```bash
# 运行全部 JVM 单元测试（400+ 用例）
./gradlew jvmTest

# 运行 iOS 模拟器测试（需本机存在 iOS 模拟器设备）
./gradlew iosSimulatorArm64Test

# 导出 Single-Source-of-Truth JSON Schema -> kweave-components/build/kweave/kweave.schema.json
./gradlew :kweave-components:exportKweaveSchema

# CI 兼容性检查：比对线上基线 schema，拦截删除/改名等 Breaking Change
./gradlew :kweave-components:checkKweaveSchemaCompatibility

# 发布前 Dry-run 校验（检查语法、配额、安全白名单与求值树）
./gradlew :kweave-components:validateKweaveTemplate \
  -Ptemplate=path/to/template.json \
  -Pdata=path/to/mock_data.json

# 运行端到端示例工程（信息流混排 + 多级缓存降级演示）
./gradlew :kweave-sample:runSample
```

## 下一步

- 了解服务端模板与数据如何分离下发：[后端 JSON 契约与校验](../backend-contract/)
- 用类型安全 Kotlin DSL 生产模板：[服务端 DSL Builder](../dsl-builder/)
- 查阅内置 5 个语义组件与 Pure Pipes：[内置语义组件与 Pure Pipes](../builtin-components/)
- 定制品牌色与深浅色主题 Token：[主题定制与 Design Token](../theming-and-tokens/)
- 注册自己的业务语义组件或替换默认基础积木：[自定义组件与 UI 覆盖](../custom-ui/)
- 接入 APM 监控、调试快照与信息流调优：[可观测性、调试与性能优化](../observability-and-debugging/)
- 查阅完整的 14 个基础积木、四档语法与 EBNF：[DSL 规范与设计系统](../dsl-spec/)
