package com.williamsfyi.keyboardmouse.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** The phone's own colours (Material You), or a calm blue on phones before Android 12; Google Sans Flex throughout. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun KmTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFFA8C8FF), primaryContainer = Color(0xFF004494), secondaryContainer = Color(0xFF3E4759))
        else -> lightColorScheme(primary = Color(0xFF2B5EA7), primaryContainer = Color(0xFFD6E3FF), secondaryContainer = Color(0xFFDAE2F9))
    }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = PostTypography, content = content)
}
