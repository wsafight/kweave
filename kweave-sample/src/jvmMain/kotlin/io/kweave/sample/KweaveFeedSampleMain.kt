package io.kweave.sample

object KweaveFeedSampleMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val summary = KweaveFeedSample.runEndToEnd()
        println("=== Kweave Sample: Primary Card Tree ===")
        println(summary.primaryTreeDump)
        println()
        println("=== Kweave Sample: Offline Bundled Fallback Tree ===")
        println(summary.fallbackTreeDump)
        println()
        println("Dark mode switched: ${summary.darkModeEvaluated}")
        println("Exposed SPMs: ${summary.exposedEvents}")
        println("Navigated URLs (debounced): ${summary.navigatedUrls}")
    }
}
