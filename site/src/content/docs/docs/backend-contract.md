---
title: 后端 JSON 契约与校验
description: 了解 Kweave 的模板与数据分离下发规范、4 条后端接入约定、完整 JSON 示例与 CI 强校验工作流。
---

Kweave 推荐将**布局模板（`template`）**与**业务数据（`data`）**分离下发：模板可放置于 CDN 或客户端本地缓存，业务接口只下发 `templateId` + `templateHash` + `data`（也支持同接口一并返回）。

## 后端接入 4 条核心约定

:::tip[上线前必读]
1. **仅使用 Design Token**：样式字段只填语义化 Token（如 `surface.card`、`space.md`、`radius.card`、`title`），不下发硬编码 hex 色值与任意字号。
2. **图片防布局抖动**：`image` 节点必须提供 `aspectRatio` 或 `width + height`（消除信息流高度跳变），且 `src` 仅允许 HTTPS。
3. **新组件附带 `fallback`**：新增业务语义组件建议附带 `fallback` 子树，保障老版本客户端平滑降级。
4. **CI 强校验**：通过 `./gradlew :kweave-components:exportKweaveSchema` 导出标准 **JSON Schema (Draft 2020-12)** 接入后端与配置平台发布前强校验。
:::

## 完整下发示例

### 1. 模板 JSON（`templateJson`）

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

### 2. 业务数据 JSON（`dataJson`）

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

## 契约导出与发布前 Dry-run 校验

### 导出 JSON Schema

以 `kweave-core/contract` 与业务语义组件 `KweaveSemanticSchema` 为唯一真相源（Single Source of Truth），导出标准 JSON Schema (Draft 2020-12)：

```bash
./gradlew :kweave-components:exportKweaveSchema
```

导出路径：`kweave-components/build/kweave/kweave.schema.json`。可直接接入运营配置平台与后端 CI 流水线。

### CI 兼容性检查（防 Breaking Change）

Schema 演进只允许**新增**节点类型、字段与 Token；删除或改名会导致老版本客户端解析失败。`checkKweaveSchemaCompatibility` 任务将当前导出的 schema 与线上基线（`site/public/schema/v1/kweave.schema.json`）比对，发现破坏性变更即以非零退出码失败：

```bash
./gradlew :kweave-components:checkKweaveSchemaCompatibility
```

建议将其纳入引擎仓库的 CI 流水线；运营平台侧则可直接引用固定 URL 的 `kweave.schema.json` 获得 IDE `$schema` 自动补全。

### 弱网与冷启动：客户端多级模板分发

服务端按 `templateId` + `templateHash` 下发引用后，端侧 `KweaveTemplateStore`（`kweave-core` 内置，零网络/存储库依赖）以四级管线解析模板：**内存 LRU → 磁盘缓存 → 远端拉取 → 内置兜底**。宿主按需注入 SPI 实现：

```kotlin
val store = KweaveTemplateStore(
    engine = kweaveEngine,
    diskCache = myDiskCache,           // KweaveTemplateDiskCache SPI：持久化原始模板 JSON
    fetcher = myCdnFetcher,            // 同步 KweaveTemplateFetcher SPI
    asyncFetcher = myAsyncFetcher,     // 可选：回调式异步拉取
    bundledTemplates = mapOf("home_promo_card" to bundledJson), // App 打包内置兜底
)

when (val res = store.resolve(templateId, templateHash)) {
    is TemplateResolveResult.Hit -> renderCard(res.template)  // res.source 标识命中层级
    is TemplateResolveResult.Miss -> showFallback()           // 四级全部失败才走到这里
}
```

- 信息流滑动前可调用 `store.prefetch(keys)` 批量预热；
- 拉取到的新版本模板自动写入磁盘缓存，下次冷启动零网络可用；
- 远端模板编译失败会自动降级到内置兜底，杜绝弱网白屏。

### 服务端模板生产方式

手写裸 JSON 易错且无法获得类型检查，推荐使用 [`kweave-dsl-builder`](../dsl-builder/) 以强类型 Kotlin DSL 生产模板，并在构建期联动 `KweaveTemplateValidator` 校验。

### 发布前 Dry-run 校验

在配置上线前，使用真实模板与 Mock 数据执行端侧同源编译器与求值器校验，提前拦截语法错误、配额超限与白名单违规：

```bash
./gradlew :kweave-components:validateKweaveTemplate \
  -Ptemplate=path/to/template.json \
  -Pdata=path/to/mock_data.json
```
