package dev.centrumum

import android.content.res.Resources
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Material You: the colours come from the user's wallpaper and the fonts from the phone. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CentrumumTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), typography = typography, content = content)
}

private val typography = run {
    val headline = deviceFont("headline")
    val body = deviceFont("body")
    fun TextStyle.headline() = copy(fontFamily = headline, letterSpacing = 0.sp)
    fun TextStyle.body() = copy(fontFamily = body, letterSpacing = 0.sp)
    Typography().run {
        copy(
            displayLarge = displayLarge.headline(), displayMedium = displayMedium.headline(), displaySmall = displaySmall.headline(),
            headlineLarge = headlineLarge.headline(), headlineMedium = headlineMedium.headline(), headlineSmall = headlineSmall.headline(),
            titleLarge = titleLarge.headline(), titleMedium = titleMedium.body(), titleSmall = titleSmall.body(),
            bodyLarge = bodyLarge.body(), bodyMedium = bodyMedium.body(), bodySmall = bodySmall.body(),
            labelLarge = labelLarge.body(), labelMedium = labelMedium.body(), labelSmall = labelSmall.body(),
        )
    }
}

/** The font the phone's own apps use for this [role], such as Google Sans on a Pixel. */
private fun deviceFont(role: String): FontFamily {
    fun name(suffix: String): String? {
        val system = Resources.getSystem()
        val id = system.getIdentifier("config_${role}FontFamily$suffix", "string", "android")
        return if (id == 0) null else system.getString(id).ifEmpty { null }
    }
    val regular = DeviceFontFamilyName(name("") ?: return FontFamily.Default)
    val medium = DeviceFontFamilyName(name("Medium") ?: return FontFamily.Default)
    return FontFamily(
        Font(regular, FontWeight.Normal), Font(regular, FontWeight.Normal, FontStyle.Italic),
        Font(medium, FontWeight.Medium), Font(regular, FontWeight.Bold), Font(regular, FontWeight.Bold, FontStyle.Italic),
    )
}

/** A quiet button for the actions under a message. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SmallIcon(icon: Int, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
        Icon(
            painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

