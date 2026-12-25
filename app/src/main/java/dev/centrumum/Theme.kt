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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The orange of Centrum's own app. */
val ORANGE = Color(0xFFEF6600)

private val Dark = darkColorScheme(
    primary = ORANGE, onPrimary = Color(0xFF2A1000), primaryContainer = Color(0xFF5A2600), onPrimaryContainer = Color(0xFFFFDBC7),
    secondary = Color(0xFFE7BEA8), onSecondary = Color(0xFF442A1C), secondaryContainer = Color(0xFF43281A), onSecondaryContainer = Color(0xFFFFDCC9),
    tertiary = Color(0xFFD9C58D), onTertiary = Color(0xFF3B2F05), tertiaryContainer = Color(0xFF534619), onTertiaryContainer = Color(0xFFF6E1A7),
    background = Color(0xFF131313), onBackground = Color(0xFFE5E2E1), surface = Color(0xFF131313), onSurface = Color(0xFFE5E2E1),
    surfaceVariant = Color(0xFF474645), onSurfaceVariant = Color(0xFFC8C5C3), outline = Color(0xFF92908E), outlineVariant = Color(0xFF474645),
    surfaceDim = Color(0xFF131313), surfaceBright = Color(0xFF3A3939), surfaceContainerLowest = Color(0xFF0E0E0E), surfaceContainerLow = Color(0xFF1C1B1B),
    surfaceContainer = Color(0xFF201F1F), surfaceContainerHigh = Color(0xFF2A2A29), surfaceContainerHighest = Color(0xFF353534),
    inverseSurface = Color(0xFFE5E2E1), inverseOnSurface = Color(0xFF313030), inversePrimary = Color(0xFFBA4A00), surfaceTint = ORANGE,
)

private val Light = lightColorScheme(
    // The orange itself is too light to read as small text on white.
    primary = Color(0xFFBA4A00), onPrimary = Color.White, primaryContainer = Color(0xFFFFDBC7), onPrimaryContainer = Color(0xFF5A2600),
    secondary = Color(0xFF765848), onSecondary = Color.White, secondaryContainer = Color(0xFFFFE8DA), onSecondaryContainer = Color(0xFF442A1C),
    tertiary = Color(0xFF6B5D2E), onTertiary = Color.White, tertiaryContainer = Color(0xFFF6E1A7), onTertiaryContainer = Color(0xFF534619),
    background = Color(0xFFFCF9F8), onBackground = Color(0xFF1C1B1B), surface = Color(0xFFFCF9F8), onSurface = Color(0xFF1C1B1B),
    surfaceVariant = Color(0xFFE5E2E0), onSurfaceVariant = Color(0xFF494644), outline = Color(0xFF7A7674), outlineVariant = Color(0xFFCAC6C3),
    surfaceDim = Color(0xFFDDD9D8), surfaceBright = Color(0xFFFCF9F8), surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F3F2),
    surfaceContainer = Color(0xFFF1EDEC), surfaceContainerHigh = Color(0xFFEBE7E6), surfaceContainerHighest = Color(0xFFE5E2E1),
    inverseSurface = Color(0xFF313030), inverseOnSurface = Color(0xFFF4F0EF), inversePrimary = Color(0xFFFFB68E), surfaceTint = Color(0xFFBA4A00),
)

/** Centrum's orange on neutral greys, with the fonts of the phone. The backgrounds are also in the themes.xml files. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CentrumumTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) Dark else Light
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

