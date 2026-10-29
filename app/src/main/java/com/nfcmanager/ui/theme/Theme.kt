package com.nfcmanager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nfcmanager.R

// Palette: warm off-white, black text, ONE muted accent (forest green).
val Cream = Color(0xFFFCFBF4)
val Ink = Color(0xFF000000)
val InkSoft = Color(0xFF1A1A1A)
val Accent = Color(0xFF3F6B54)

/** The single app font: IBM Plex Mono for titles, body text and hex dumps. */
val PlexMono = FontFamily(
    Font(R.font.ibmplexmono_light, FontWeight.Light),
    Font(R.font.ibmplexmono_regular, FontWeight.Normal),
    Font(R.font.ibmplexmono_italic, FontWeight.Normal, FontStyle.Italic),
    Font(R.font.ibmplexmono_medium, FontWeight.Medium),
    Font(R.font.ibmplexmono_semibold, FontWeight.SemiBold),
    Font(R.font.ibmplexmono_bold, FontWeight.Bold)
)

private val Light = lightColorScheme(
    primary = Accent, onPrimary = Color.White,
    primaryContainer = Color(0xFFE4ECE6), onPrimaryContainer = Ink,
    secondary = Accent, onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4ECE6), onSecondaryContainer = Ink,
    tertiary = Accent, onTertiary = Color.White,
    background = Cream, onBackground = Ink,
    surface = Cream, onSurface = Ink,
    surfaceVariant = Color(0xFFF3F1E6), onSurfaceVariant = InkSoft,
    surfaceTint = Color.Transparent,
    outline = Color(0xFFB9B6A6), outlineVariant = Color(0xFFDDDACB),
    error = Color(0xFF9B2C2C),
    surfaceContainerLowest = Cream, surfaceContainerLow = Cream, surfaceContainer = Color(0xFFF7F5EA),
    surfaceContainerHigh = Color(0xFFF3F1E6), surfaceContainerHighest = Color(0xFFEEECE0)
)

private val Dark = darkColorScheme(
    primary = Accent, onPrimary = Color.White,
    primaryContainer = Color(0xFF243529), onPrimaryContainer = Color(0xFFF2EFE6),
    secondary = Accent, onSecondary = Color.White,
    secondaryContainer = Color(0xFF243529), onSecondaryContainer = Color(0xFFF2EFE6),
    tertiary = Accent, onTertiary = Color.White,
    background = Color(0xFF141614), onBackground = Color(0xFFF2EFE6),
    surface = Color(0xFF141614), onSurface = Color(0xFFF2EFE6),
    surfaceVariant = Color(0xFF1E211E), onSurfaceVariant = Color(0xFFE2DFD6),
    surfaceTint = Color.Transparent,
    outline = Color(0xFF5A5E58), outlineVariant = Color(0xFF343833),
    error = Color(0xFFE08A8A),
    surfaceContainerLowest = Color(0xFF141614), surfaceContainerLow = Color(0xFF181A18),
    surfaceContainer = Color(0xFF1B1D1B), surfaceContainerHigh = Color(0xFF1E211E),
    surfaceContainerHighest = Color(0xFF232622)
)

private fun body(size: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = PlexMono, fontSize = size.sp, fontWeight = weight)

private fun display(size: Int) = TextStyle(fontFamily = PlexMono, fontSize = size.sp, fontWeight = FontWeight.SemiBold)

val AppTypography = Typography(
    displayLarge = display(40), displayMedium = display(34), displaySmall = display(30),
    headlineLarge = display(30), headlineMedium = display(26), headlineSmall = display(22),
    titleLarge = display(22), titleMedium = display(17), titleSmall = display(15),
    bodyLarge = body(15), bodyMedium = body(13), bodySmall = body(11),
    labelLarge = body(13, FontWeight.Medium), labelMedium = body(12, FontWeight.Medium), labelSmall = body(10, FontWeight.Medium)
)

private val AppShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
)

@Composable
fun NfcTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) Dark else Light,
        typography = AppTypography,
        shapes = AppShapes
    ) {
        // Safety net: anything without an explicit style still uses IBM Plex Mono.
        ProvideTextStyle(TextStyle(fontFamily = PlexMono), content)
    }
}
