package io.kweave.core.theme

/**
 * Typography token resolved by [KweaveTheme].
 */
public data class KweaveTextStyle(
    val fontSizeSp: Float,
    val lineHeightSp: Float,
    val fontWeight: Int = 400,
    val colorHex: Long,
)

/**
 * Semantic Design Token mapping layer.
 * Templates reference token names (e.g. `space.md`, `surface.card`, `textStyle.emphasis`),
 * never raw hex colors or arbitrary pixel sizes, ensuring Light/Dark mode and brand consistency.
 */
public data class KweaveTheme(
    val isDark: Boolean,
    val colors: Map<String, Long>,
    val spacing: Map<String, Float>,
    val radii: Map<String, Float>,
    val textStyles: Map<String, KweaveTextStyle>,
) {
    public fun resolveColor(token: String?, defaultHex: Long = 0xFF1F2329): Long =
        token?.let { colors[it] } ?: defaultHex

    public fun resolveSpacing(token: String?, defaultDp: Float = 0f): Float =
        token?.let { spacing[it] } ?: defaultDp

    public fun resolveRadius(token: String?, defaultDp: Float = 0f): Float =
        token?.let { radii[it] } ?: defaultDp

    public fun resolveTextStyle(token: String?): KweaveTextStyle =
        token?.let { textStyles[it] } ?: textStyles["body"] ?: DefaultBodyStyle

    public companion object {
        private val DefaultBodyStyle = KweaveTextStyle(14f, 20f, 400, 0xFF1F2329)

        public val Light: KweaveTheme = KweaveTheme(
            isDark = false,
            colors = mapOf(
                "surface.page" to 0xFFF5F6F7,
                "surface.card" to 0xFFFFFFFF,
                "surface.subtle" to 0xFFF0F2F5,
                "text.primary" to 0xFF1F2329,
                "text.secondary" to 0xFF646A73,
                "text.muted" to 0xFF8F959E,
                "text.onBrand" to 0xFFFFFFFF,
                "brand" to 0xFFFF5500,
                "brand.primary" to 0xFFFF5500,
                "brand.subtle" to 0xFFFFF2EB,
                "border.subtle" to 0xFFE5E6EB,
                "border.strong" to 0xFFC9CDD4,
            ),
            spacing = mapOf(
                "space.none" to 0f,
                "space.xs" to 4f,
                "space.sm" to 8f,
                "space.md" to 12f,
                "space.lg" to 16f,
                "space.xl" to 24f,
            ),
            radii = mapOf(
                "radius.none" to 0f,
                "radius.sm" to 4f,
                "radius.card" to 12f,
                "radius.pill" to 999f,
            ),
            textStyles = mapOf(
                "title" to KweaveTextStyle(18f, 24f, 600, 0xFF1F2329),
                "subtitle" to KweaveTextStyle(15f, 22f, 500, 0xFF1F2329),
                "body" to KweaveTextStyle(14f, 20f, 400, 0xFF1F2329),
                "emphasis" to KweaveTextStyle(14f, 20f, 600, 0xFFFF5500),
                "caption" to KweaveTextStyle(12f, 16f, 400, 0xFF646A73),
            ),
        )

        public val Dark: KweaveTheme = KweaveTheme(
            isDark = true,
            colors = mapOf(
                "surface.page" to 0xFF111214,
                "surface.card" to 0xFF1C1E22,
                "surface.subtle" to 0xFF26292E,
                "text.primary" to 0xFFF2F3F5,
                "text.secondary" to 0xFFA6ABB5,
                "text.muted" to 0xFF7B818C,
                "text.onBrand" to 0xFFFFFFFF,
                "brand" to 0xFFFF6A1F,
                "brand.primary" to 0xFFFF6A1F,
                "brand.subtle" to 0xFF332018,
                "border.subtle" to 0xFF2E3138,
                "border.strong" to 0xFF454952,
            ),
            spacing = Light.spacing,
            radii = Light.radii,
            textStyles = mapOf(
                "title" to KweaveTextStyle(18f, 24f, 600, 0xFFF2F3F5),
                "subtitle" to KweaveTextStyle(15f, 22f, 500, 0xFFF2F3F5),
                "body" to KweaveTextStyle(14f, 20f, 400, 0xFFF2F3F5),
                "emphasis" to KweaveTextStyle(14f, 20f, 600, 0xFFFF6A1F),
                "caption" to KweaveTextStyle(12f, 16f, 400, 0xFFA6ABB5),
            ),
        )
    }
}
