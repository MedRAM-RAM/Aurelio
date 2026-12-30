package com.aurel.home

import android.graphics.Color
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.os.Build

/**
 * Design tokens for the phone screens: colour roles, type scale, shapes and spacing.
 *
 * Colour roles follow Material 3. On Android 12+ they come from the wallpaper-based system
 * palette (unless the user turned that off); otherwise from a curated Aurel teal scheme.
 * Success and warning have no system palette, so they always use the curated values.
 */
data class Palette(
    val dark: Boolean,
    val background: Int,
    val surfaceLowest: Int,
    val surfaceLow: Int,
    val surfaceContainer: Int,
    val surfaceHigh: Int,
    val surfaceHighest: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val outline: Int,
    val outlineVariant: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondary: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val tertiary: Int,
    val tertiaryContainer: Int,
    val onTertiaryContainer: Int,
    val error: Int,
    val onError: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val success: Int,
    val successContainer: Int,
    val onSuccessContainer: Int,
    val warning: Int,
    val warningContainer: Int,
    val onWarningContainer: Int,
    val inverseSurface: Int,
    val inverseOnSurface: Int,
    val inversePrimary: Int,
) {
    /** [color] at [alpha] (0–1), for state layers and scrims. */
    fun alpha(color: Int, alpha: Float) = (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)

    companion object {
        fun c(hex: String) = Color.parseColor(hex)

        /** Linear mix of two colours; used to reach tones between the system palette's steps. */
        fun mix(a: Int, b: Int, t: Float): Int {
            fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt()
            return Color.rgb(ch(16), ch(8), ch(0))
        }

        /** Aurel Player's colours: near black, white for what is chosen or primary, violet for small marks. Dark only. */
        fun create() = Palette(
            dark = true,
            background = c("#09090B"), surfaceLowest = c("#09090B"), surfaceLow = c("#0C0C0F"),
            surfaceContainer = c("#141417"), surfaceHigh = c("#1C1C20"), surfaceHighest = c("#232328"),
            onSurface = c("#FFFFFF"), onSurfaceVariant = c("#A1A1AA"), outline = c("#71717A"), outlineVariant = c("#27272C"),
            primary = c("#FFFFFF"), onPrimary = c("#09090B"), primaryContainer = c("#232328"), onPrimaryContainer = c("#FFFFFF"),
            secondary = c("#A1A1AA"), secondaryContainer = c("#232328"), onSecondaryContainer = c("#FFFFFF"),
            tertiary = c("#9D88FF"), tertiaryContainer = c("#26213D"), onTertiaryContainer = c("#D6CCFF"),
            error = c("#F87171"), onError = c("#2A0A0A"), errorContainer = c("#3A1518"), onErrorContainer = c("#FECACA"),
            success = c("#34D399"), successContainer = c("#0F3327"), onSuccessContainer = c("#A7F3D0"),
            warning = c("#FBBF24"), warningContainer = c("#3A2A08"), onWarningContainer = c("#FDE68A"),
            inverseSurface = c("#FFFFFF"), inverseOnSurface = c("#09090B"), inversePrimary = c("#5B45C9"),
        )
    }
}

/** Material 3 type scale: size (sp), weight, line height (sp) and tracking. */
enum class TypeStyle(val size: Float, val weight: Int, val line: Float, val tracking: Float = 0f) {
    DisplaySmall(36f, 600, 44f),
    HeadlineMedium(28f, 600, 36f),
    HeadlineSmall(24f, 600, 32f),
    TitleLarge(22f, 600, 28f),
    TitleMedium(16f, 600, 24f),
    TitleSmall(14f, 500, 20f, 0.007f),
    BodyLarge(16f, 400, 24f, 0.03f),
    BodyMedium(14f, 400, 20f, 0.018f),
    BodySmall(12f, 400, 16f, 0.033f),
    LabelLarge(15f, 600, 20f),
    LabelMedium(12f, 500, 16f, 0.04f),
    LabelSmall(11f, 500, 16f, 0.045f);

    private var made: Typeface? = null

    /** Inter for Latin and IBM Plex Sans Arabic for Arabic, as in Aurel Player. */
    fun typeface(res: Resources): Typeface = made ?: face(res, weight).also { made = it }

    private fun face(res: Resources, weight: Int): Typeface {
        val settings = "'wght' $weight"
        // Android 9 cannot chain a second font: Arabic is then the system's.
        if (Build.VERSION.SDK_INT < 29) return Typeface.create(res.getFont(R.font.inter), Typeface.NORMAL)
        val arabic = when { weight >= 700 -> R.font.plex_arabic_bold; weight >= 600 -> R.font.plex_arabic_semibold; weight >= 500 -> R.font.plex_arabic_medium; else -> R.font.plex_arabic_regular }
        fun family(font: Font) = FontFamily.Builder(font).build()
        return Typeface.CustomFallbackBuilder(family(Font.Builder(res, R.font.inter).setFontVariationSettings(settings).setWeight(weight).build()))
            .addCustomFallback(family(Font.Builder(res, arabic).build()))
            .setStyle(FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT)).setSystemFallback("sans-serif").build()
    }
}

/** Corner radii in dp. */
object Shape {
    const val XS = 6
    const val SM = 8
    const val MD = 10
    const val LG = 12
    const val XL = 20
    const val FULL = 999
}

/** Spacing in dp, on a 4 dp grid. */
object Space {
    const val XXS = 2
    const val XS = 4
    const val SM = 8
    const val MD = 12
    const val LG = 16
    const val XL = 20
    const val XXL = 24
    /** Screen side margin. */
    const val GUTTER = 16
}

/** Semantic tone for pills, banners, tiles and buttons. */
enum class Tone { Neutral, Primary, Success, Warning, Error }
