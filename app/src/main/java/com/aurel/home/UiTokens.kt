package com.aurel.home

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.os.Build

/**
 * Design tokens for the phone screens: colour roles, type scale, shapes and spacing.
 *
 * The colours come from the look the user picked ([LookCore]): a ground, an ink, one accent and steps between them.
 * What is chosen or to be pressed first is a plate of the ink itself; the accent is for small marks only. Cards and
 * controls let the ground through, sheets do not.
 */
data class Palette(
    val dark: Boolean,
    /** The ground, its drifting lights and whether they change colour: see [Ground]. */
    val tint: LookCore.Tint,
    val background: Int,
    /** Sheets, menus: opaque. */
    val surfaceLow: Int,
    /** Cards. */
    val surfaceContainer: Int,
    /** Controls, fields and tracks. */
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
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    /** The one accent. */
    val tertiary: Int,
    val error: Int,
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
    fun alpha(color: Int, alpha: Float) = LookCore.alpha(color, alpha)

    companion object {
        /** A mix of two colours; either may be see-through. */
        fun mix(a: Int, b: Int, t: Float): Int = LookCore.mix(a, b, t)

        fun of(look: Look, dark: Boolean): Palette {
            val c = LookCore.scheme(look, dark)
            fun tone(color: Int) = LookCore.alpha(color, if (dark) 0.16f else 0.12f)
            return Palette(dark, LookCore.tint(look, dark), c.ground, c.sheet, c.card, c.control, c.control, c.ink, c.quiet, c.hint, c.hairline,
                primary = c.ink, onPrimary = c.onInk, primaryContainer = c.control, onPrimaryContainer = c.ink, secondaryContainer = c.control, onSecondaryContainer = c.ink,
                tertiary = c.accent, error = c.error, errorContainer = tone(c.error), onErrorContainer = c.ink, success = c.good, successContainer = tone(c.good), onSuccessContainer = c.ink,
                warning = c.warn, warningContainer = tone(c.warn), onWarningContainer = c.ink, inverseSurface = c.ink, inverseOnSurface = c.onInk, inversePrimary = c.onInk)
        }

        fun of(ctx: Context): Palette = Config(ctx).let { of(it.look, isDark(ctx, it)) }

        fun isDark(ctx: Context, cfg: Config = Config(ctx)) =
            LookCore.isDark(cfg.shade, ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    }
}

/** Type scale: size (sp), weight and line height (sp). */
enum class TypeStyle(val size: Float, val weight: Int, val line: Float) {
    /** The number in the middle of a dial. */
    DisplaySmall(44f, 600, 52f),
    /** A page says what it is, or how things stand, in this size. */
    HeadlineMedium(26f, 600, 34f),
    HeadlineSmall(22f, 600, 30f),
    TitleLarge(19f, 600, 27f),
    TitleMedium(17f, 600, 24f),
    TitleSmall(15f, 600, 22f),
    BodyLarge(16f, 500, 24f),
    BodyMedium(15f, 400, 22f),
    BodySmall(13f, 400, 18f),
    LabelLarge(15f, 600, 20f),
    LabelMedium(13f, 500, 18f),
    LabelSmall(12f, 500, 16f);

    private var made: Typeface? = null

    /** Inter for Latin and IBM Plex Sans Arabic for Arabic, as in Aurel Player. */
    fun typeface(res: Resources): Typeface = made ?: face(res, weight).also { made = it }

    private fun face(res: Resources, weight: Int): Typeface {
        val settings = "'wght' $weight"
        // Android 9 cannot chain a second font: Arabic is then the system's.
        if (Build.VERSION.SDK_INT < 29) return Typeface.create(res.getFont(R.font.inter), if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        val arabic = when { weight >= 700 -> R.font.plex_arabic_bold; weight >= 600 -> R.font.plex_arabic_semibold; weight >= 500 -> R.font.plex_arabic_medium; else -> R.font.plex_arabic_regular }
        fun family(font: Font) = FontFamily.Builder(font).build()
        return Typeface.CustomFallbackBuilder(family(Font.Builder(res, R.font.inter).setFontVariationSettings(settings).setWeight(weight).build()))
            .addCustomFallback(family(Font.Builder(res, arabic).build()))
            .setStyle(FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT)).setSystemFallback("sans-serif").build()
    }
}

/** Corner radii in dp: chips and marks, buttons and rows, cards, sheets. */
object Shape {
    const val SM = 8
    const val MD = 12
    const val LG = 16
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
