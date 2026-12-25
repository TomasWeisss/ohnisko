package dev.centrumum

import android.content.res.Resources
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import kotlinx.coroutines.delay

/** The orange of Centrum's own app. */
val ORANGE = Color(0xFFEF6600)

// Made from ORANGE by Google's material-color-utilities, in the Tonal Spot style, but with the greys of its
// Monochrome style, so only the accents are orange. Android itself only makes colours from the wallpaper.
private val Dark = darkColorScheme(
    primary = Color(0xFFFFB692), onPrimary = Color(0xFF542103), primaryContainer = Color(0xFF703717), onPrimaryContainer = Color(0xFFFFDBCB),
    inversePrimary = Color(0xFF8D4E2C), secondary = Color(0xFFE6BEAC), onSecondary = Color(0xFF432A1E), secondaryContainer = Color(0xFF5C4033),
    onSecondaryContainer = Color(0xFFFFDBCB), tertiary = Color(0xFFD0C890), onTertiary = Color(0xFF353107), tertiaryContainer = Color(0xFF4D481C),
    onTertiaryContainer = Color(0xFFECE4AA), background = Color(0xFF131313), onBackground = Color(0xFFE2E2E2), surface = Color(0xFF131313),
    onSurface = Color(0xFFE2E2E2), surfaceVariant = Color(0xFF474747), onSurfaceVariant = Color(0xFFC6C6C6), surfaceTint = Color(0xFFFFB692),
    inverseSurface = Color(0xFFE2E2E2), inverseOnSurface = Color(0xFF303030), error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6), outline = Color(0xFF919191), outlineVariant = Color(0xFF474747),
    surfaceBright = Color(0xFF393939), surfaceDim = Color(0xFF131313), surfaceContainerLowest = Color(0xFF0E0E0E), surfaceContainerLow = Color(0xFF1B1B1B),
    surfaceContainer = Color(0xFF1F1F1F), surfaceContainerHigh = Color(0xFF2A2A2A), surfaceContainerHighest = Color(0xFF353535),
)

private val Light = lightColorScheme(
    primary = Color(0xFF8D4E2C), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFFFDBCB), onPrimaryContainer = Color(0xFF703717),
    inversePrimary = Color(0xFFFFB692), secondary = Color(0xFF765849), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFFFDBCB),
    onSecondaryContainer = Color(0xFF5C4033), tertiary = Color(0xFF655F31), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFECE4AA),
    onTertiaryContainer = Color(0xFF4D481C), background = Color(0xFFF9F9F9), onBackground = Color(0xFF1B1B1B), surface = Color(0xFFF9F9F9),
    onSurface = Color(0xFF1B1B1B), surfaceVariant = Color(0xFFE2E2E2), onSurfaceVariant = Color(0xFF474747), surfaceTint = Color(0xFF8D4E2C),
    inverseSurface = Color(0xFF303030), inverseOnSurface = Color(0xFFF1F1F1), error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF93000A), outline = Color(0xFF777777), outlineVariant = Color(0xFFC6C6C6),
    surfaceBright = Color(0xFFF9F9F9), surfaceDim = Color(0xFFDADADA), surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF3F3F3),
    surfaceContainer = Color(0xFFEEEEEE), surfaceContainerHigh = Color(0xFFE8E8E8), surfaceContainerHighest = Color(0xFFE2E2E2),
)

/** Material You accents from Centrum's orange on neutral greys, with the fonts of the phone. The backgrounds are also in the colors.xml files. */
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

/** Only shown when it takes a moment, or it would just flash. */
@Composable
fun Waiting() {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        long = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AnimatedVisibility(long, enter = fadeIn()) { CircularProgressIndicator() } }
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
