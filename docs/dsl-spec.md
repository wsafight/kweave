[← 返回 README](../README.md) · [技术架构](./architecture.md) · **DSL 规范** · [安全与合规](./security-and-compliance.md) · [落地路线](./roadmap.md)

# Kweave DSL 规范与设计系统

本文档定义 Kweave 的声明式节点体系、四档能力语法规范、版本协商与三级降级机制，以及面向多端的 Design Token 适配规则。

---

## 一、两层节点体系

避免将 DSL 做成「Kuikly 组件树的 JSON 直译」，采用**冻结基础积木 + 插件化语义组件**分层：

| 层次 | 归属 | 节点清单 | 定位 |
|---|---|---|---|
| **基础积木（Primitives）** | `kweave-core`（冻结受控） | 容器：`column` / `row` / `stack` / `scrollRow` / `carousel` / `grid`<br/>叶子：`image` / `text` / `richText` / `button` / `badge` / `progress` / `divider` / `spacer` | 覆盖自由排版的最小完备集（支持角标叠加、横滑多卡、响应式金刚位、富文本混排）；宿主可按 `type` 覆盖任意默认 UI |
| **语义组件（Semantic）** | 业务组件包（经 `ComponentRegistry` 注册） | 如 `coupon` / `countdown` / `banner` / `skuCard` | 封装完整业务视觉与标准交互，服务端只填数据；通过 SPI 注入，避免核心引擎膨胀 |

> [!TIP]
> **治理原则**：80% 常规运营位应由 1~2 个语义组件直接完成，长尾定制布局才用基础积木拼接。

---

## 二、四档声明式能力规范

### 第一档：结构、布局与 Design Token 样式
- 样式属性只接受**语义化 Token 枚举**（`surface.*` / `text.*` / `brand.*` / `border.*`、`space.none~xl`、`radius.none/sm/card/pill`、`title/subtitle/body/emphasis/caption`），不开放自由 hex 色值与任意字号。
- **防布局抖动硬约束**：`image` 必须声明 `aspectRatio` 或 `width + height`；缺失或传入非法数值（≤0 / NaN）时校验期报错、渲染期自动按 `16:9` 兜底占位。
- `richText` 通过静态 `spans` 数组表达局部高亮（如「满 **100** 减 **20**」）。

### 第二档：模板插值、空值兜底与纯函数管道
- **语法区分**：模板插值（`{{...}}`，支持拼接、`??` 与 `|` 管道）与 `visible` 布尔条件表达式分属两套语法，后者不支持管道与 `??`。
- **四大只读作用域**：
  - `data.*`（业务数据）、`user.*`（用户态）、`env.*`（`now` / `platform` / `darkMode`）、`item` / `index`（`repeat` 当前项）。
  - 数组与字符串支持内置只读属性 `.length` 与 `.isEmpty`（如 `data.coupons.length`）。
  - `env.now` 为**单次求值快照时间戳**，不会每秒重绘整树；动态倒计时请使用 `countdown` 语义组件。
- **空合并兜底**：`{{data.title ?? '限时活动'}}`；路径缺失且无兜底时安全输出空串。
- **白名单纯函数管道（Pure Pipes）**：

| 管道 | 示例输入 → 输出 | 说明 |
|---|---|---|
| `fenToYuan` | `1050 → "10.5"`、`100 → "1"` | 分转元，自动去尾零 |
| `numberCompact` | `12500 → "1.3万"`、`150000000 → "1.5亿"` | 中文大数紧凑格式 |
| `date(pattern)` | `1764600000000 → "12-01"` | 自动兼容秒/毫秒时间戳，基于 `KweaveDateFormatter` SPI |
| `truncate(maxLen)` | `"超长营销标题" → "超长营…"` | 安全截断，避免撑破单行容器 |

### 第三档：受限条件显隐（`visible`）与有界列表展开（`repeat`）
- **`visible` Formal EBNF 文法**：
  ```ebnf
  expr       := or_expr ;
  or_expr    := and_expr ( "||" and_expr )* ;
  and_expr   := not_expr ( "&&" not_expr )* ;
  not_expr   := "!" not_expr | cmp_expr ;
  cmp_expr   := primary ( ( "==" | "!=" | ">" | ">=" | "<" | "<=" ) primary )? ;
  primary    := literal | path | "(" expr ")" ;
  literal    := boolean | number | string | "null" ;
  path       := ident ( "." ident | "[" uint "]" )* ;  /* 末段支持 .length / .isEmpty */
  ```
  - **严禁**：函数调用、正则、赋值、循环与任意算术；任何非法语法、类型不匹配或步数超限一律安全求值为 `false`（隐藏节点）并异步上报。
- **`repeat` 有界列表展开**：
  - 仅作用于容器节点（`column` / `row` / `scrollRow` / `carousel` / `grid`）。
  - 强制声明 `key`（稳定复用标识）与 `maxCount`（受引擎全局硬上限钳位，默认 ≤ 50），保证复杂度严格为 $O(N)$ 且有界。

### 第四档：声明式 Action 与可选埋点
- **`navigate`**：路由跳转，支持 `url` 与低版本/异常时的 `fallbackUrl`（均受 Scheme / Host 白名单校验）。
- **`dispatch`**：触发宿主静态预注册的具名白名单动作（如 `claim_coupon`、`share`），DSL 只传具名标识与数据参数；业务状态变化后由宿主更新 `data` 驱动重绘。
- **`track`（可选）**：任意节点可附带 `track: { spm, eventId?, params }`，宿主按需挂载 `KweaveTrackHandler` 与 `ExposureTracker` 即可接管点击与有效曝光统计。

---

## 三、完整 Schema 示例

<details>
<summary><b>点击展开：包含四档能力与 <code>fallback</code> 降级的完整模板 JSON</b></summary>

```json
{
  "schemaVersion": 1,
  "templateId": "home_promo_v3",
  "templateHash": "a9f3c2d1",
  "minEngineVersion": "0.1.0",
  "root": {
    "type": "column",
    "padding": "space.md",
    "gap": "space.sm",
    "children": [
      {
        "type": "stack",
        "visible": "{{user.vip == false && data.bannerUrl != null}}",
        "children": [
          {
            "type": "image",
            "src": "{{data.bannerUrl}}",
            "aspectRatio": 2.5,
            "radius": "radius.card",
            "accessibilityLabel": "{{data.bannerTitle ?? '限时活动'}}",
            "action": {
              "type": "navigate",
              "url": "{{data.jumpUrl}}",
              "fallbackUrl": "myapp://home/promo"
            },
            "track": {
              "spm": "home.promo.banner",
              "params": { "activityId": "{{data.activityId}}" }
            }
          },
          {
            "type": "badge",
            "align": "topEnd",
            "margin": "space.xs",
            "text": "{{data.tagText ?? '限时'}}",
            "tone": "brand"
          }
        ]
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
          "title": "{{item.title}}",
          "amount": "{{item.amountFen | fenToYuan}}",
          "deadlineText": "{{item.expireAt | date('MM-dd')}} 到期",
          "claimed": "{{item.claimed}}",
          "action": {
            "type": "dispatch",
            "name": "claim_coupon",
            "params": { "couponId": "{{item.id}}" }
          },
          "track": {
            "spm": "home.promo.coupon",
            "params": { "couponId": "{{item.id}}" }
          }
        }
      },
      {
        "type": "countdown_v2",
        "deadline": "{{data.activityEndTime}}",
        "visible": "{{data.activityEndTime > env.now}}",
        "fallback": {
          "type": "richText",
          "spans": [
            { "text": "活动倒计时：", "textStyle": "body" },
            { "text": "{{data.activityEndTime | date('MM-dd HH:mm')}} 截止", "textStyle": "emphasis" }
          ]
        }
      }
    ]
  }
}
```

</details>

---

## 四、版本协商与三级故障隔离

1. **服务端前置协商**：请求头自动携带 `X-Kweave-Schema`、`X-Kweave-Engine`、`X-Kweave-Cap`，服务端直接返回该客户端兼容的模板版本。
2. **节点级 `fallback`**：遇到未注册的新节点类型（如 `countdown_v2`）时优先渲染 `fallback` 子树，无 `fallback` 则静默跳过。
3. **三级隔离**：
   - **属性级**：未知属性静默忽略，非法 Token 回退主题默认值；
   - **节点级**：表达式异常、非对象子节点或图片 URL 被拦截时仅降级该节点，不影响同级节点；
   - **卡片级**：JSON 损坏、高版本 `schemaVersion` 或超出配额时整卡静默折叠（`EvaluateResult.Degraded`），绝不影响宿主页面主流程。

---

## 五、设计系统与多端适配

| 适配维度 | 机制 |
|---|---|
| **Design Token** | 颜色、间距、圆角、字阶全部经 `KweaveTheme` 映射为具体数值 |
| **深色模式与换肤** | `KweaveCardController.updateTheme()` 响应式切换主题，无需重编模板 |
| **大字号与无障碍** | 文本默认 `maxLines` + `ellipsis` 截断；可交互节点支持 `accessibilityLabel` 透传 |
| **宽屏与折叠屏** | 容器支持 `maxWidth`，`grid` 支持 `columns: { compact, expanded }` 自动响应 `KweaveViewport` 断点 |

---

[← 上一篇：技术架构与工程化](./architecture.md) · [下一篇：合规性与安全边界 →](./security-and-compliance.md)
