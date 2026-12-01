---
title: 内置语义组件与 Pure Pipes
description: 详尽查阅 kweave-components 提供的 5 个参考业务语义组件 Props 清单，以及 kweave-core 内置的 4 个白名单纯函数格式化管道。
---

`kweave-components` 提供了一组开箱即用的参考业务语义组件，覆盖营销卡片最常见的运营形态；`kweave-core` 则内置了白名单纯函数格式化管道（`PurePipes`），在不引入脚本解释器的前提下满足金额、大数、日期与文本截断等高频展示需求。

## 快速注册内置组件

在构建 `KweaveEngine` 时调用 `registerBuiltinComponents` 即可一键注册全部 5 个参考语义组件：

```kotlin
val kweaveEngine = KweaveEngine.Builder()
    .clock { currentTimeMillis() }
    .registerBuiltinComponents(clock = { currentTimeMillis() })
    .build()
```

:::tip[按需裁剪]
如果你的业务只需要其中部分组件，或者希望用自己的视觉风格实现同名组件，可以直接调用 `.registerComponent(...)` 单独注册，无需引入全量参考实现。
:::

---

## 一、内置语义组件清单

### 1. `coupon`（营销优惠券）

展示金额、有效期与领取状态的标准优惠券卡片，常搭配 `scrollRow` + `repeat` 使用。

| 属性 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `amount` | `string` | 是 | 展示金额文本，推荐配合 `fenToYuan` 管道生成（如 `"15"`、`"5.5"`） |
| `title` | `string` | 否 | 优惠券副标题或门槛说明（如 `"满 100 可用"`） |
| `deadlineText` | `string` | 否 | 过期时间文案（如 `"12-12 到期"`） |
| `expireText` | `string` | 否 | 兼容别名，作为过期文案回退字段 |
| `claimed` | `boolean` | 否 | 是否已领取；为 `true` 时自动切换为置灰已领态 |

```json
{
  "type": "coupon",
  "amount": "{{item.amountFen | fenToYuan}}",
  "title": "全场通用",
  "deadlineText": "{{item.expireAt | date('MM-dd')}} 到期",
  "claimed": "{{item.claimed}}",
  "action": {
    "type": "dispatch",
    "name": "claim_coupon",
    "params": { "couponId": "{{item.id}}" }
  }
}
```

### 2. `countdown`（局部自刷新倒计时）

面向秒杀与限时活动的倒计时组件。内部通过独立定时机制与局部状态自刷新，**不会触发整棵 DSL 树重绘或重新求值**。

| 属性 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `deadline` | `number` | 是 | 截止时间戳（毫秒，基于引擎注入的 `clock` 计算剩余时间） |
| `prefix` | `string` | 否 | 倒计时前缀文案（如 `"距结束"`） |
| `expiredText` | `string` | 否 | 倒计时归零后的展示文案（如 `"活动已结束"`） |

```json
{
  "type": "countdown",
  "deadline": "{{data.endAtMillis}}",
  "prefix": "距结束",
  "expiredText": "已结束"
}
```

### 3. `banner`（营销头图横幅）

带角标与固定宽高比保护的营销主图组件，避免信息流图片加载导致的高度跳变。

| 属性 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `imageUrl` | `string` | 是 | 图片 HTTPS 地址 |
| `title` | `string` | 否 | 横幅底部或叠加标题 |
| `badgeText` | `string` | 否 | 左上角角标文案（如 `"限时补贴"`、`"广告"`） |
| `aspectRatio` | `number` | 否 | 宽高比（如 `2.5`），建议始终提供以防止布局抖动 |

```json
{
  "type": "banner",
  "imageUrl": "{{data.bannerUrl}}",
  "badgeText": "限时补贴",
  "title": "{{data.bannerTitle}}",
  "aspectRatio": 2.5,
  "action": {
    "type": "navigate",
    "url": "{{data.jumpUrl}}",
    "fallbackUrl": "myapp://home/promo"
  }
}
```

### 4. `collapsible`（纯声明式折展容器）

用于次要优惠券、会员细则、协议说明等需要点击展开/收起的局部交互，纯声明式配置无需脚本。

| 属性 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `title` | `string` | 是 | 展开态显示的标题（如 `"收起权益细则"`） |
| `collapsedTitle` | `string` | 否 | 收起态显示的标题（如 `"展开 3 项专享权益"`）；未填则复用 `title` |
| `defaultExpanded` | `boolean` | 否 | 初始是否展开，默认 `false` |
| `content` | `node` | 是 | 嵌套的 Kweave 子节点树，由引擎继承全部安全策略与配额进行求值 |

```json
{
  "type": "collapsible",
  "title": "收起权益细则",
  "collapsedTitle": "展开 3 项专享权益",
  "defaultExpanded": false,
  "content": {
    "type": "column",
    "gap": "space.xs",
    "children": [
      { "type": "text", "text": "• 每月 4 张无门槛 15 元补贴券", "textStyle": "caption" },
      { "type": "text", "text": "• 全场自营商品 95 折叠加优惠", "textStyle": "caption" }
    ]
  }
}
```

### 5. `skeleton`（骨架屏占位）

基于当前主题 Design Token（如 `surface.subtle`）自动适配深浅色模式的占位骨架条，适合数据异步加载期间的占位展示。

| 属性 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `lines` | `integer` | 否 | 骨架条行数 |
| `lineHeight` | `number` | 否 | 单行高度（dp） |

```json
{
  "type": "skeleton",
  "lines": 3,
  "lineHeight": 16
}
```

---

## 二、白名单纯函数管道（Pure Pipes）

为严守应用商店审核边界，Kweave **刻意禁止外部注册任意自定义函数**，仅内置 4 个无副作用、确定性的格式化管道。遇到未知管道名时，引擎会安全降级并原样返回输入值，不会抛出异常。

| 管道名 | 参数 | 适用场景 | 输入示例 | 输出示例 |
|---|---|---|---|---|
| `fenToYuan` | 无 | 金额「分 → 元」转换，自动去除多余尾零 | `1500` / `550` / `105` | `"15"` / `"5.5"` / `"1.05"` |
| `numberCompact` | 无 | 大数缩写，受引擎 `KweaveLocale`（`ZH` / `EN`）控制 | `ZH`: `12800` / `150000000`<br/>`EN`: `12800` / `1500000` | `ZH`: `"1.3万"` / `"1.5亿"`<br/>`EN`: `"12.8K"` / `"1.5M"` |
| `date('pattern')` | 日期格式串，默认 `yyyy-MM-dd` | 时间戳格式化；自动将 10 位 Unix 秒级时间戳归一为毫秒 | `1764600000000 \| date('MM-dd')` | `"12-02"` |
| `truncate(maxLen)` | 最大字符数，默认 `20` | 超长文本截断并追加省略号 `…` | `"双十二年度跨店满减活动" \| truncate(6)` | `"双十二年度跨…"` |

:::note[链式组合与空值保护]
管道支持与空值回退 `??` 搭配使用，例如 `{{data.title ?? '限时活动' | truncate(12)}}`。若输入为 `null` 或缺失字段，管道会安全透传而不触发崩溃。
:::
