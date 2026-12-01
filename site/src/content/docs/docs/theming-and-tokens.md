---
title: 主题定制与 Design Token 适配
description: 深入了解 KweaveTheme 的设计哲学、完整默认 Light / Dark Token 对照表，以及如何定制品牌主题与适配多端暗黑模式。
---

在服务端驱动 UI（SDUI）实践中，允许运营或后端直接下发 `#FF5500`、字号 `17px`、圆角 `9dp` 往往会导致页面风格迅速失控，并在暗黑模式下出现白底白字等严重视觉事故。

因此，Kweave 强制要求**模板层只引用语义化 Design Token**，由端侧 `KweaveTheme` 负责将 Token 映射为当前品牌与深浅色模式下的真实视觉值。

## Token 分类与默认值一览

`KweaveTheme`（位于 `io.kweave.core.theme`）内置了 `KweaveTheme.Light` 与 `KweaveTheme.Dark` 两套开箱即用的默认主题，包含以下四类 Token。

### 1. 颜色 Token（`colors`）

| Token 名称 | 语义用途 | Light 默认值 | Dark 默认值 |
|---|---|---|---|
| `surface.page` | 页面背景底色 | `#F5F6F7` | `#111214` |
| `surface.card` | 卡片容器背景 | `#FFFFFF` | `#1C1E22` |
| `surface.subtle` | 次级区块、骨架屏、输入框底色 | `#F0F2F5` | `#26292E` |
| `text.primary` | 主标题、正文主文本 | `#1F2329` | `#F2F3F5` |
| `text.secondary` | 次要说明、副文本 | `#646A73` | `#A6ABB5` |
| `text.muted` | 弱提示、时间戳、失效文案 | `#8F959E` | `#7B818C` |
| `text.onBrand` | 品牌色按钮/徽章上的反白文字 | `#FFFFFF` | `#FFFFFF` |
| `brand` / `brand.primary` | 品牌主强调色 | `#FF5500` | `#FF6A1F` |
| `brand.subtle` | 品牌浅底色（如优惠券/标签底色） | `#FFF2EB` | `#332018` |
| `border.subtle` | 卡片细边框、分割线 | `#E5E6EB` | `#2E3138` |
| `border.strong` | 强调边框、描边按钮 | `#C9CDD4` | `#454952` |

### 2. 间距 Token（`spacing`）

| Token 名称 | 默认值（dp） | 常见用途 |
|---|---|---|
| `space.none` | `0` | 无间距 |
| `space.xs` | `4` | 紧凑元素间距、图标与文字间距 |
| `space.sm` | `8` | 卡片内部子项常规间距 |
| `space.md` | `12` | 卡片默认内边距（`padding`） |
| `space.lg` | `16` | 页面级左右留白与区块分隔 |
| `space.xl` | `24` | 大区块呼吸留白 |

### 3. 圆角 Token（`radii`）

| Token 名称 | 默认值（dp） | 常见用途 |
|---|---|---|
| `radius.none` | `0` | 直角 |
| `radius.sm` | `4` | 内部小图、小标签圆角 |
| `radius.card` | `12` | 标准卡片容器圆角 |
| `radius.pill` | `999` | 胶囊按钮、徽章 |

### 4. 字体排版 Token（`textStyles`）

| Token 名称 | 字号（sp） | 行高（sp） | 字重 | Light 颜色 | Dark 颜色 |
|---|---|---|---|---|---|
| `title` | `18` | `24` | `600` | `#1F2329` | `#F2F3F5` |
| `subtitle` | `15` | `22` | `500` | `#1F2329` | `#F2F3F5` |
| `body` | `14` | `20` | `400` | `#1F2329` | `#F2F3F5` |
| `emphasis` | `14` | `20` | `600` | `#FF5500` | `#FF6A1F` |
| `caption` | `12` | `16` | `400` | `#646A73` | `#A6ABB5` |

---

## 自定义品牌主题

不需要从零编写所有键值——基于 `KweaveTheme.Light` / `KweaveTheme.Dark` 使用 `copy()` 增量覆写即可接入业务自己的设计系统：

```kotlin
val appLightTheme = KweaveTheme.Light.copy(
    colors = KweaveTheme.Light.colors + mapOf(
        "brand" to 0xFF7F52FF,
        "brand.primary" to 0xFF7F52FF,
        "brand.subtle" to 0xFFF1ECFF,
        "promo.gold" to 0xFFD97706, // 扩展业务专属语义 Token
    ),
    radii = KweaveTheme.Light.radii + mapOf(
        "radius.card" to 16f,
    ),
)

val appDarkTheme = KweaveTheme.Dark.copy(
    colors = KweaveTheme.Dark.colors + mapOf(
        "brand" to 0xFF9E7BFF,
        "brand.primary" to 0xFF9E7BFF,
        "brand.subtle" to 0xFF231845,
        "promo.gold" to 0xFFFBBF24,
    ),
    radii = appLightTheme.radii,
)
```

在渲染卡片时根据宿主当前深浅色状态传入对应主题即可：

```kotlin
val currentTheme = if (isSystemDarkMode) appDarkTheme else appLightTheme
```

## 未知 Token 的容错回退

当新模板引用了旧版本客户端尚未定义的扩展 Token（例如上文的 `promo.gold`）时，`KweaveTheme` 的解析方法保证**绝不抛异常、绝不白屏**：

- `resolveColor(token, defaultHex)`：未命中时自动回退至 `defaultHex`（默认 `#1F2329`）。
- `resolveSpacing(token, defaultDp)` / `resolveRadius(token, defaultDp)`：未命中时安全回退至 `0f` 或指定默认值。
- `resolveTextStyle(token)`：未命中时自动回退至 `body` 样式。

:::tip[与 Schema 校验联动]
推荐在 CI 中结合 `exportKweaveSchema` 校验模板所使用的 Token 集合，避免拼写错误（如把 `space.md` 错写为 `space.medium`）流入线上。
:::
