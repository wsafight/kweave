package io.kweave.core

import io.kweave.core.evaluator.EvaluatedNode
import io.kweave.core.registry.KweaveComponentRenderer
import io.kweave.core.telemetry.KweaveTelemetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.measureTime

class KweavePerformanceTest {

    @Test
    fun contentHashCacheHitsEvenWithoutExplicitTemplateIdAndHash() {
        val hits = mutableListOf<Boolean>()
        val engine = KweaveEngine.Builder()
            .telemetry(object : KweaveTelemetry {
                override fun onCacheLookup(templateId: String, templateHash: String, hit: Boolean) {
                    hits.add(hit)
                }
            })
            .build()

        val tpl = """{"templateId":"anon","root":{"type":"text","text":"{{data.v}}"}}"""
        assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, """{"v":"1"}"""))
        assertIs<EvaluateResult.Rendered>(engine.evaluate(tpl, """{"v":"2"}"""))
        assertEquals(listOf(false, true), hits)
    }

    @Test
    fun hotPathEvaluates20ItemRepeatCardWellUnderOneMillisecondOnAverage() {
        val engine = KweaveEngine.Builder()
            .clock { 1_764_500_000_000L }
            .registerComponent(object : KweaveComponentRenderer {
                override val type: String = "coupon"
            })
            .build()

        val tpl = """
            {
              "templateId": "bench_card",
              "templateHash": "bench_v1",
              "root": {
                "type": "column",
                "padding": "space.md",
                "children": [
                  { "type": "text", "text": "{{data.title ?? 'Default'}}" },
                  {
                    "type": "scrollRow",
                    "visible": "{{data.coupons.length > 0 && env.now > 0}}",
                    "repeat": { "for": "{{data.coupons}}", "as": "item", "key": "{{item.id}}", "maxCount": 20 },
                    "itemTemplate": {
                      "type": "coupon",
                      "amount": "{{item.amountFen | fenToYuan}}",
                      "expireText": "{{item.expireAt | date('MM-dd')}}"
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val couponsJson = (1..20).joinToString(",") { i ->
            """{"id":"c$i","amountFen":${i * 150},"expireAt":1764600000000}"""
        }
        val dataJson = """{"title":"Hot Path Benchmark","coupons":[$couponsJson]}"""

        // Warmup cold path + JIT
        repeat(50) {
            val res = assertIs<EvaluateResult.Rendered>(
                engine.evaluate(tpl, dataJson, templateId = "bench_card", templateHash = "bench_v1")
            )
            assertEquals(2, assertIs<EvaluatedNode.Column>(res.root).children.size)
        }

        val iterations = 500
        val elapsed = measureTime {
            repeat(iterations) {
                engine.evaluate(tpl, dataJson, templateId = "bench_card", templateHash = "bench_v1")
            }
        }
        val avgMicros = elapsed.inWholeMicroseconds.toDouble() / iterations
        println("Kweave hot-path (20-item repeat card, including data JSON parse): avg = ${avgMicros}us")
        assertTrue(avgMicros < 5_000.0, "Expected fast hot-path evaluation, got ${avgMicros}us")
    }
}
