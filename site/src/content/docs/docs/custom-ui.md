---
title: 自定义组件与 UI 覆盖
description: 如何在 Kweave 中注册自己的业务语义组件、覆盖任意内置基础积木渲染，以及按需接入埋点与曝光统计。
---

Kweave 采用 **Foundation / Adapter 分层架构**，无论是新增业务语义组件（如 `skuCard`、`coupon`），还是用 App 自己的设计系统组件替换内置基础积木（如用 `AppButton` 替换默认 `button`），都可以零侵入完成注册。

## 1. 注册自定义业务语义组件

当运营位需要封装复杂业务视觉与标准交互时，推荐以**语义组件（Semantic Component）**形式封装，服务端只下发业务数据。

在 **Kuikly 原生 DSL** 中实现 `KuiklySemanticRenderer`：

```kotlin
val skuRenderer = object : KuiklySemanticRenderer {
    override val type = "skuCard"

    override fun ViewContainer<*, *>.renderSemantic(
        node: EvaluatedNode.Semantic,
        ctx: KuiklyRenderContext,
    ) {
        // 1. 从 node.props 读取已完成插值与管道求值的业务属性
        // 2. 用你自己的 Kuikly 组件渲染 UI
        // 3. 通过 ctx.handleClick(node) 复用统一的 Action 路由、白名单校验与埋点
    }
}
```

:::tip[治理建议]
80% 的常规运营位建议由 1~2 个业务语义组件直接完成，长尾定制布局再使用基础积木拼接，可有效控制 Schema 复杂度并保证视觉一致性。
:::

## 2. 覆盖任意内置基础积木

如果业务 App 已有统一的按钮、图片加载器或富文本组件，可以通过 `KuiklyNodeOverrideRenderer`（原生 DSL）或 `KuiklyComposeNodeOverrideRenderer`（Compose）按 `type` 精准覆盖默认渲染。

渲染分发器会优先命中自定义 Override，未覆盖的类型自动回落到内置基础积木渲染器：

```kotlin
val appButtonOverride = object : KuiklyNodeOverrideRenderer {
    override val type = "button"

    override fun ViewContainer<*, *>.renderOverride(
        node: EvaluatedNode,
        ctx: KuiklyRenderContext,
    ) {
        val btn = node as EvaluatedNode.Button
        // 使用业务自定义的 AppButton 渲染，并复用 ctx.handleClick(btn)
    }
}
```

## 3. 局部动态语义组件（不重绘整树）

对于秒级刷新的局部动态场景（例如活动倒计时 `countdown`），不要通过频繁刷新 `dataJson` 或 `env.now` 触发整棵 DSL 树重绘。

推荐在语义组件内部使用 Kuikly 的 `setTimeout` + 局部 `observable` 状态自刷新，将重绘范围严格限制在单个叶子节点内。

## 4. 按需挂载埋点与曝光统计

埋点与曝光能力在 Kweave 中默认零侵入、零开销：

- `trackHandler` 与 `exposureTracker` 均为可选参数（默认 `null`）。
- 模板节点可按需携带 `track: { spm, eventId?, params }`。
- 宿主按需传入 `KweaveTrackHandler` 与 `ExposureTracker`，即可自动接管点击统计与「可见 ≥ 50% 且停留 ≥ 300ms」的去重有效曝光统计。
