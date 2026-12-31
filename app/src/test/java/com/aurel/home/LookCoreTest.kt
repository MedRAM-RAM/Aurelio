package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LookCoreTest {
    /** Text stays readable wherever the lights drift: a mix of lights is never worse than the worst of them. */
    @Test fun textIsReadableOnEveryLook() {
        val poor = mutableListOf<String>()
        for (look in Look.values()) for (dark in listOf(true, false)) {
            val t = LookCore.tint(look, dark); val c = LookCore.scheme(look, dark)
            fun check(what: String, ink: Int, ground: Int, least: Double) {
                val seen = LookCore.contrast(LookCore.over(ink, ground), ground)
                if (seen < least) poor += "$look dark=$dark $what %.2f < $least".format(seen)
            }
            val still = listOf(t.ground) + t.lights
            val lights = if (t.turning) (0..359 step 3).flatMap { d -> still.map { LookCore.turned(it, d.toFloat()) } } else still
            for ((i, light) in lights.withIndex()) {
                val card = LookCore.over(c.card, light)
                for ((name, ground) in listOf("page" to light, "card" to card, "control" to LookCore.over(c.control, card))) {
                    check("text on $name, light $i", c.ink, ground, 6.0)
                    check("quiet text on $name, light $i", c.quiet, ground, 4.5)
                    check("the accent on $name, light $i", c.accent, ground, 3.0)
                }
                check("hint on card, light $i", c.hint, card, 4.5)
                check("tab icon, light $i", c.hint, light, 3.0)
                check("error on card, light $i", c.error, card, 3.0)
                check("good on card, light $i", c.good, card, 3.0)
                check("warning on card, light $i", c.warn, card, 3.0)
            }
            check("text on sheet", c.ink, c.sheet, 7.0)
            check("quiet text on sheet", c.quiet, c.sheet, 4.5)
            check("hint on sheet", c.hint, c.sheet, 4.5)
            check("error on sheet", c.error, c.sheet, 4.5)
            check("text on a plate", c.onInk, c.ink, 7.0)
        }
        assertTrue(poor.take(40).joinToString("\n", "\n"), poor.isEmpty())
    }

    @Test fun lightsGoRoundTheWheelWithoutAJump() {
        for (light in LookCore.tint(Look.SPECTRUM, true).lights) {
            val round = (0..360).map { LookCore.turned(light, it.toFloat()) }
            for ((a, b) in round.zipWithNext()) for (s in listOf(0, 8, 16)) assertTrue(abs(((a shr s) and 255) - ((b shr s) and 255)) < 16)
            assertEquals(round.first(), round.last())
        }
    }

    @Test fun colourSums() {
        val black = 0xFF000000.toInt()
        assertEquals(21.0, LookCore.contrast(-1, black), 0.01)
        assertEquals(-1, LookCore.lerp(-1, -1, 0.5f))
        assertEquals(black, LookCore.lerp(black, -1, 0f))
        assertEquals(0xFF808080.toInt(), LookCore.over(0x80FFFFFF.toInt(), black))
        assertEquals("a colour that is not there lends no hue", 0x80FFFFFF.toInt(), LookCore.mix(0, -1, 0.5f))
    }

    @Test fun unknownNamesFallBack() {
        assertEquals(Look.MONO, LookCore.lookOf("GONE")); assertEquals(Look.SEA, LookCore.lookOf("SEA"))
        assertEquals(Shade.DARK, LookCore.shadeOf(null))
        assertTrue(LookCore.isDark(Shade.SYSTEM, true)); assertTrue(!LookCore.isDark(Shade.LIGHT, true))
    }
}
