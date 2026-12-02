package io.kweave.components

import io.kweave.core.KweaveEngine
import io.kweave.core.debug.KweaveInspector
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Golden tree-dump snapshots for the five built-in semantic components.
 * Any change in evaluation semantics, slot extraction, or prop typing fails here loudly.
 */
class BuiltinComponentsGoldenTest {

    private fun engine(clockMs: Long = 1_764_500_000_000L): KweaveEngine = KweaveEngine.Builder()
        .clock { clockMs }
        .allowedImageHosts(setOf("cdn.example.com"))
        .allowedSchemes(setOf("https", "myapp"))
        .allowedHosts(setOf("m.example.com"))
        .allowedDispatchNames(setOf("claim_coupon"))
        .registerBuiltinComponents(clock = { clockMs })
        .build()

    @Test
    fun goldenBuiltinComponentsCompositeTreeRemainsDeterministic() {
        val composite = """
            {
              "templateId": "golden_components",
              "root": {
                "type": "column",
                "children": [
                  {
                    "type": "coupon",
                    "amount": "{{data.amountFen | fenToYuan}}",
                    "title": "新人专享券",
                    "expireText": "{{data.expireAt | date('MM-dd')}} 到期",
                    "claimed": "{{data.claimed}}",
                    "action": { "type": "dispatch", "name": "claim_coupon", "params": { "id": "cp1" } },
                    "track": { "spm": "feed.coupon" }
                  },
                  {
                    "type": "countdown",
                    "deadline": "{{data.endTime}}",
                    "prefix": "距结束 "
                  },
                  {
                    "type": "banner",
                    "imageUrl": "https://cdn.example.com/banner.png",
                    "badgeText": "HOT",
                    "aspectRatio": 2.0,
                    "action": { "type": "navigate", "url": "https://m.example.com/banner" }
                  },
                  {
                    "type": "collapsible",
                    "title": "规则详情",
                    "collapsedTitle": "收起",
                    "defaultExpanded": true,
                    "content": {
                      "type": "column",
                      "children": [
                        { "type": "text", "text": "满减不可叠加" },
                        { "type": "text", "text": "{{data.rule2 ?? '最终解释权归平台'}}" }
                      ]
                    }
                  },
                  {
                    "type": "skeleton",
                    "lines": 3,
                    "lineHeight": 16
                  }
                ]
              }
            }
        """.trimIndent()

        val data = """
            {
              "amountFen": 550,
              "expireAt": 1764600000000,
              "claimed": false,
              "endTime": 1764600000000
            }
        """.trimIndent()

        val snapshot = KweaveInspector.inspect(engine().evaluate(composite, data))
        assertEquals("RENDERED", snapshot.status)
        assertEquals(9, snapshot.nodeCount)

        val expectedGolden = """
            column [key=root]
              coupon [key=root/0] props={"amount":"5.5","title":"新人专享券","expireText":"12-01 到期","claimed":false} action=Dispatch(name=claim_coupon, params={"id":"cp1"}) spm=feed.coupon
              countdown [key=root/1] props={"deadline":1764600000000,"prefix":"距结束 "}
              banner [key=root/2] props={"imageUrl":"https://cdn.example.com/banner.png","badgeText":"HOT","aspectRatio":2.0} action=Navigate(url=https://m.example.com/banner, fallbackUrl=null)
              collapsible [key=root/3] props={"title":"规则详情","collapsedTitle":"收起","defaultExpanded":true}
                column [key=root/3:slot:content]
                  text [key=root/3:slot:content/0] text="满减不可叠加"
                  text [key=root/3:slot:content/1] text="最终解释权归平台"
              skeleton [key=root/4] props={"lines":3,"lineHeight":16}
        """.trimIndent()

        assertEquals(expectedGolden, snapshot.treeDump)
    }

    @Test
    fun goldenCountdownExpiredBoundaryRemainsDeterministic() {
        val tpl = """
            {
              "templateId": "golden_countdown_boundary",
              "root": {
                "type": "column",
                "children": [
                  { "type": "countdown", "deadline": 1764500000000, "visible": "{{data.endTime > env.now}}" },
                  { "type": "text", "text": "still-visible-sibling" }
                ]
              }
            }
        """.trimIndent()

        // deadline < clock: the countdown hides itself; the sibling must survive with a stable key
        val snapshot = KweaveInspector.inspect(
            engine().evaluate(tpl, """{"endTime": 1764500000000}"""),
        )
        assertEquals("RENDERED", snapshot.status)
        assertEquals(2, snapshot.nodeCount)
        val expectedGolden = """
            column [key=root]
              text [key=root/1] text="still-visible-sibling"
        """.trimIndent()
        assertEquals(expectedGolden, snapshot.treeDump)
    }

    @Test
    fun goldenCollapsibleWithoutSlotContentRendersPropsOnly() {
        val tpl = """
            {
              "templateId": "golden_collapsible_noslot",
              "root": {
                "type": "collapsible",
                "title": "静态卡片",
                "meta": { "note": "plain object stays a prop" }
              }
            }
        """.trimIndent()

        val snapshot = KweaveInspector.inspect(engine().evaluate(tpl, "{}"))
        assertEquals("RENDERED", snapshot.status)
        val expectedGolden = """
            collapsible [key=root] props={"title":"静态卡片","meta":{"note":"plain object stays a prop"}}
        """.trimIndent()
        assertEquals(expectedGolden, snapshot.treeDump)
    }
}
