package io.kweave.kuikly.core

import com.tencent.kuikly.core.base.Color
import io.kweave.core.theme.KweaveTheme

/**
 * Maps [KweaveTheme] semantic Design Tokens to Kuikly [Color] and layout values.
 */
public object KuiklyThemeMapper {
    public fun color(theme: KweaveTheme, token: String?, defaultHex: Long = 0xFF1F2329): Color =
        Color(theme.resolveColor(token, defaultHex))
}
