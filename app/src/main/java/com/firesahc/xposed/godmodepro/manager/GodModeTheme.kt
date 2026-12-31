package com.firesahc.xposed.godmodepro.manager

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.MaterialTheme
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import com.firesahc.xposed.godmodepro.R

/** Keep small labels legible on both surfaces while retaining the brand blue for controls. */
@Composable
internal fun GodModeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val background = colorResource(R.color.manager_background)
    val primary = if (dark) Color(0xff79d0ff) else Color(0xff006b9c)
    val accent = if (dark) primary else colorResource(R.color.manager_accent)
    val colors = if (dark) darkColors() else lightColors(onSurface = Color(0xff212121))
    MaterialTheme(
        colors = colors.copy(
            background = background,
            surface = background,
            primary = primary,
            onPrimary = if (dark) Color(0xff002d43) else Color.White,
            secondary = accent,
            secondaryVariant = accent
        ),
        content = content
    )
}
