package com.aurel.home

import kotlin.math.PI
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** The looks to choose from. Each has a dark and a light side. */
enum class Look { MONO, PURE, SAND, DAWN, SUNSET, ROSE, SEA, AURORA, OASIS, SPECTRUM }

enum class Shade { SYSTEM, DARK, LIGHT }

/**
 * What a look is made of, and the colour sums behind it. Colours are ARGB ints. Plain Kotlin: LookCoreTest checks
 * that text stays readable on every look, wherever its lights drift.
 */
object LookCore {
    /** Every other colour of a look is a step between [ground] and [ink]. With [turning] its [lights] go round the colour wheel. */
    class Tint(val ground: Int, val ink: Int, val accent: Int, val lights: List<Int> = emptyList(), val turning: Boolean = false)

    private const val WHITE = -1
    private const val BLACK = 0xFF000000.toInt()

    private fun tint(ground: Long, ink: Long, accent: Long, vararg lights: Long, turning: Boolean = false) =
        Tint(ground.toInt(), ink.toInt(), accent.toInt(), lights.map { it.toInt() }, turning)

    private const val W = 0xFFFFFFFF

    fun tint(look: Look, dark: Boolean): Tint = when (look) {
        Look.MONO -> if (dark) tint(0xFF09090B, W, 0xFFFF6B3D) else tint(0xFFF6F6F7, 0xFF111113, 0xFFC8410F)
        Look.PURE -> if (dark) tint(0xFF000000, W, 0xFFFF6B3D) else tint(W, 0xFF000000, 0xFFC8410F)
        Look.SAND -> if (dark) tint(0xFF15110C, 0xFFF7EEDF, 0xFFF0A93C) else tint(0xFFF3EBDD, 0xFF2B2117, 0xFFA8480A)
        Look.DAWN -> if (dark) tint(0xFF0A0D26, W, 0xFFFFB25E, 0xFF2C3E9C, 0xFF93344F, 0xFF97471F, 0xFF46308A)
        else tint(0xFFF5F1F8, 0xFF1C1B2E, 0xFFBE3F0C, 0xFFB9CBFF, 0xFFFFBFCC, 0xFFFFD0A1, 0xFFD6C6FF)
        Look.SUNSET -> if (dark) tint(0xFF1D0A12, W, 0xFFFFC44D, 0xFF9E3D1B, 0xFF932743, 0xFF6C2C6C, 0xFF7F4F12)
        else tint(0xFFFCF1EB, 0xFF2D1518, 0xFFB03210, 0xFFFFBB9E, 0xFFFFB2BC, 0xFFF0C2EC, 0xFFFFDB9A)
        Look.ROSE -> if (dark) tint(0xFF1C0A1A, W, 0xFFFF86B7, 0xFF962F69, 0xFF8A2E45, 0xFF5E2F8C, 0xFF8B3C50)
        else tint(0xFFFCF0F5, 0xFF2D1424, 0xFFB81A5B, 0xFFFFB4D0, 0xFFFFC7C0, 0xFFDFC2FF, 0xFFFFD3E3)
        Look.SEA -> if (dark) tint(0xFF041129, W, 0xFFFFC15C, 0xFF0B5E92, 0xFF1A44A0, 0xFF0A646C, 0xFF2B3388)
        else tint(0xFFECF5FC, 0xFF0C2036, 0xFFB8470C, 0xFFA3D9F7, 0xFFB1C8FF, 0xFFA2E7E3, 0xFFCCE1FF)
        Look.AURORA -> if (dark) tint(0xFF03131A, W, 0xFF5BE8AE, 0xFF0D6A59, 0xFF1F4F92, 0xFF2A6B36, 0xFF4F3190)
        else tint(0xFFEDF8F5, 0xFF0B2624, 0xFF04724F, 0xFFA4E9D3, 0xFFB3D3FF, 0xFFC5EFB0, 0xFFD3C8FF)
        Look.OASIS -> if (dark) tint(0xFF0B140A, W, 0xFFFFCF5C, 0xFF33682A, 0xFF645F16, 0xFF0F6550, 0xFF4B5A1B)
        else tint(0xFFF3F7EA, 0xFF1B2412, 0xFF9A4B06, 0xFFC8EAA5, 0xFFF4E493, 0xFFA9E6C8, 0xFFE2EEA3)
        Look.SPECTRUM -> if (dark) tint(0xFF111031, W, 0xFFFFD166, 0xFF3245A1, 0xFF7A2776, 0xFF5E3594, 0xFF8B1D4C, turning = true)
        else tint(0xFFEFEEFD, 0xFF1A1A24, 0xFFB3260F, 0xFFB7CEFF, 0xFFF7B9F0, 0xFFDBC2FF, 0xFFFFB6CE, turning = true)
    }

    /** The colours the screens use. [card] and [control] let the ground through; [sheet] lies over other things and does not. */
    class Scheme(
        val ground: Int, val ink: Int, val quiet: Int, val hint: Int, val hairline: Int, val card: Int, val control: Int, val sheet: Int,
        /** Text on a plate of [ink]. */
        val onInk: Int, val accent: Int, val error: Int, val good: Int, val warn: Int,
    )

    fun scheme(look: Look, dark: Boolean): Scheme {
        val t = tint(look, dark)
        if (look == Look.MONO) return if (dark) Scheme(t.ground, t.ink, 0xFFA1A1AA.toInt(), 0xFF8A8A94.toInt(), 0x14FFFFFF, 0xFF141417.toInt(), 0xFF232328.toInt(),
            0xFF1C1C20.toInt(), 0xFF111113.toInt(), t.accent, 0xFFF87171.toInt(), 0xFF34D399.toInt(), 0xFFFBBF24.toInt())
        else Scheme(t.ground, t.ink, 0xFF55555F.toInt(), 0xFF666671.toInt(), 0x14000000, WHITE, 0xFFE6E6EA.toInt(),
            WHITE, WHITE, t.accent, 0xFFC62828.toInt(), 0xFF15803D.toInt(), 0xFF9A5B00.toInt())
        fun step(amount: Float) = lerp(t.ground, t.ink, amount)
        val card = when {
            // Smoked glass over lights: it holds them back behind the text instead of adding to them.
            dark && t.lights.isNotEmpty() -> alpha(t.ground, 0.4f)
            dark -> alpha(t.ink, 0.08f)
            t.ground == WHITE -> alpha(t.ink, 0.04f)
            else -> alpha(WHITE, 0.62f)
        }
        val plain = if (dark) step(0.08f) else WHITE
        val sheet = t.lights.firstOrNull()?.takeIf { !t.turning }?.let { lerp(plain, it, if (dark) 0.3f else 0.12f) } ?: plain
        return Scheme(t.ground, t.ink, step(if (dark) 0.86f else 0.8f), step(if (dark) 0.76f else 0.74f), alpha(t.ink, 0.1f), card,
            alpha(t.ink, if (dark) 0.12f else 0.07f), sheet, if (dark) lerp(t.ground, BLACK, 0.4f) else WHITE, t.accent,
            if (dark) 0xFFFF9C93.toInt() else 0xFFB3201F.toInt(), if (dark) 0xFF6EE7B7.toInt() else 0xFF0F6B34.toInt(), if (dark) 0xFFFCD34D.toInt() else 0xFF85500A.toInt())
    }

    fun isDark(shade: Shade, system: Boolean) = when (shade) { Shade.SYSTEM -> system; Shade.DARK -> true; Shade.LIGHT -> false }

    fun lookOf(name: String?): Look = Look.values().firstOrNull { it.name == name } ?: Look.MONO
    fun shadeOf(name: String?): Shade = Shade.values().firstOrNull { it.name == name } ?: Shade.DARK

    // --- colour sums ----------------------------------------------------------------------------

    fun alpha(color: Int, alpha: Float) = (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255 + 0.5f).toInt() shl 24)

    /** [top] painted over an opaque [under]. */
    fun over(top: Int, under: Int): Int {
        val a = (top ushr 24) / 255f
        fun ch(s: Int) = (((top shr s) and 255) * a + ((under shr s) and 255) * (1 - a) + 0.5f).toInt()
        return BLACK or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun linear(c: Int): Double = (c / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    private fun coded(l: Double): Int = ((if (l <= 0.0031308) l * 12.92 else 1.055 * l.pow(1 / 2.4) - 0.055) * 255 + 0.5).toInt().coerceIn(0, 255)

    fun luminance(c: Int): Double = 0.2126 * linear((c shr 16) and 255) + 0.7152 * linear((c shr 8) and 255) + 0.0722 * linear(c and 255)

    /** WCAG contrast of two opaque colours. */
    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    private fun lab(c: Int): DoubleArray {
        val r = linear((c shr 16) and 255); val g = linear((c shr 8) and 255); val b = linear(c and 255)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s, 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s)
    }

    private fun rgb(lightness: Double, a: Double, b: Double): Int {
        val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return BLACK or (coded(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s) shl 16) or
            (coded(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s) shl 8) or coded(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)
    }

    /** A step from one opaque colour to another, even to the eye (Oklab). */
    fun lerp(from: Int, to: Int, t: Float): Int {
        val x = lab(from); val y = lab(to)
        return rgb(x[0] + (y[0] - x[0]) * t, x[1] + (y[1] - x[1]) * t, x[2] + (y[2] - x[2]) * t)
    }

    /** This colour [degrees] further round the colour wheel, and as light to the eye as before. */
    fun turned(color: Int, degrees: Float): Int {
        val (l, a, b) = lab(color)
        val angle = degrees * PI / 180
        return rgb(l, a * cos(angle) - b * sin(angle), a * sin(angle) + b * cos(angle))
    }

    /** Channel by channel with alpha; a colour that is not there at all lends no hue. */
    fun mix(a: Int, b: Int, t: Float): Int {
        val from = if (a ushr 24 == 0) b and 0xFFFFFF else a
        val to = if (b ushr 24 == 0) a and 0xFFFFFF else b
        fun ch(s: Int) = (((from ushr s) and 255) * (1 - t) + ((to ushr s) and 255) * t + 0.5f).toInt().coerceIn(0, 255)
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
