---
title: 可观测性、调试与性能优化
description: 如何使用 KweaveTelemetry 接入 APM 监控告警、利用 KweaveInspector 进行树快照诊断与 Golden Test，以及信息流场景性能优化建议。
---

服务端驱动 UI 将部分布局决策前移到了服务端配置，因此**可观测性、离线诊断能力与信息流性能治理**是决定能否在大型 App 中稳定上线的关键。

## 一、接入结构化监控（`KweaveTelemetry`）

`kweave-core` 提供零外部依赖的 `KweaveTelemetry` 接口，覆盖缓存、冷路径编译、热路径求值、降级、未知节点、表达式异常、安全拦截与配额超限共 **9 个核心事件回调**：

| 回调方法 | 触发时机 | 推荐监控指标 / 告警 |
|---|---|---|
| `onCacheLookup(templateId, templateHash, hit)` | 每次查询 LRU 模板缓存 | 模板缓存命中率（目标 > 95%） |
| `onTemplateCompiled(templateId, nodeCount, success, reason)` | 冷路径编译结束 | 编译失败率、按 `reason` 聚合定位脏配置 |
| `onTemplateCompiledMetrics(templateId, nodeCount, durationMicros, success)` | 冷路径编译耗时统计 | 冷编译 P95 / P99 耗时 |
| `onTemplateEvaluated(templateId, nodeCount, durationMicros, hidden)` | 热路径求值完成 | 热求值 P95 / P99 耗时、卡片隐藏率 |
| `onCardDegraded(templateId, reason)` | 卡片整体触发降级 | 降级率（超过阈值立即触发运营告警） |
| `onUnknownNode(templateId, nodeType, usedFallback)` | 遇到未注册节点类型 | 版本覆盖率分析、`fallback` 兜底覆盖率 |
| `onExpressionError(templateId, expression, reason)` | `visible` 或插值求值出错 | 配置错误巡检 |
| `onSecurityBlocked(templateId, category, target)` | URL / Action 白名单拦截 | 安全异常与疑似注入告警 |
| `onQuotaExceeded(templateId, quotaName, actual, limit)` | Payload / 深度 / 节点数 / 步数超限 | 异常大包或深层嵌套配置拦截 |

### 接入 APM 示例

```kotlin
class HostApmTelemetry : KweaveTelemetry {
    override fun onCacheLookup(templateId: String, templateHash: String, hit: Boolean) {
        apm.increment("kweave.cache.lookup", mapOf("templateId" to templateId, "hit" to hit.toString()))
    }

    override fun onTemplateEvaluated(templateId: String, nodeCount: Int, durationMicros: Long, hidden: Boolean) {
        apm.recordTimer("kweave.evaluate.us", durationMicros, mapOf("templateId" to templateId))
    }

    override fun onCardDegraded(templateId: String?, reason: String) {
        apm.reportError("kweave.degraded", mapOf("templateId" to (templateId ?: "unknown"), "reason" to reason))
    }

    override fun onSecurityBlocked(templateId: String, category: String, target: String) {
        securityMonitor.alert("kweave.security.blocked", templateId, category, target)
    }
}

val engine = KweaveEngine.Builder()
    .telemetry(HostApmTelemetry())
    .build()
```

---

## 二、离线诊断与 Golden Test（`KweaveInspector`）

`KweaveInspector`（纯 KMP）可以将任意 `EvaluateResult` 转换为确定性的可读树快照，适用于以下两类场景：

1. **端侧 Debug 浮层**：测试同学长按卡片即可查看 `templateId`、状态（`RENDERED` / `HIDDEN` / `DEGRADED`）、节点总数与完整求值树。
2. **CI Golden Test（快照回归测试）**：对关键营销模板与 Mock 数据执行求值并比对 `treeDump`，确保引擎升级或模板重构不引入意外渲染变更。

```kotlin
val result = engine.evaluate(templateJson, dataJson)
val snapshot = KweaveInspector.inspect(result)

println("status=${snapshot.status}, nodes=${snapshot.nodeCount}")
println(snapshot.treeDump)
```

典型 `treeDump` 输出如下：

```text
column [key=root]
  banner [key=root.0] props={imageUrl="https://cdn.example.com/promo.png", badgeText="限时补贴"}
  text [key=root.1] text="双十二限时补贴"
  scrollRow [key=root.2]
    coupon [key=c_101] props={amount="15", deadlineText="12-12 到期"} action=Dispatch(name=claim_coupon, ...)
    coupon [key=c_102] props={amount="5.5", deadlineText="12-12 到期"} action=Dispatch(name=claim_coupon, ...)
```

---

## 三、信息流（Feed）性能优化清单

在高频滚动的信息流中嵌入 Kweave 卡片时，遵循以下实践可稳定保持 60/120fps 流畅度：

1. **复用全局单例 `KweaveEngine`**：切勿在列表 Item 内部反复创建引擎实例，否则 LRU `TemplateCache` 将无法命中。
2. **合理配置 `cacheCapacity`**：默认可设为 `64`；若业务运营位模板种类较多，可结合 `onCacheLookup` 命中率调优至 `128`。
3. **坚持模板与数据分离**：模板 JSON 通过 CDN/本地持久化缓存并携带稳定 `templateHash`；业务接口仅下发动态 `dataJson`，避免重复编译。
4. **滑动前预求值（`KweaveFeedPreEvaluator`）**：在卡片进入视口**之前**于后台完成求值，主线程挂载时零编译零求值：

   ```kotlin
   val preEvaluator = KweaveFeedPreEvaluator(engine, maxCapacity = 32)

   // 列表数据到达后，在后台线程预求值接下来的 N 张卡片
   preEvaluator.preEvaluate(
       upcomingCards.map { FeedCardRequest(it.key, it.templateJson, it.dataJson) }
   )

   // 卡片即将进入视口时直接取出不可变求值树（consume 一次性取出即失效）
   val result = preEvaluator.consume(cardKey)
   ```

   同样地，模板 JSON 本身可用 `KweaveTemplateStore.prefetch(keys)` 提前拉取，两级预热叠加后主线程几乎只剩挂载成本。
5. **局部高频状态绝不重绘整树**：倒计时、轮播指示器、展开收起等局部动态 UI，统一收敛到语义组件内部（参考内置 `countdown` 与 `collapsible` 实现）。
6. **所有图片声明固定尺寸或 `aspectRatio`**：提前锁定卡片高度，杜绝信息流滑动过程中的布局回流与跳动。
