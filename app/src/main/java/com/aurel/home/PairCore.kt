package com.aurel.home

import java.security.SecureRandom

/**
 * Players that ask to be let in without a password: the player shows a number, the owner sees the same number on
 * this phone and picks whose account it gets. Nobody is let in by themselves. Plain java: unit tested.
 */
class PairDesk(private val clock: () -> Long = System::currentTimeMillis) {
    /** [person] is the id of the account it was given, null while the owner has not answered. */
    data class Ask(val code: String, val secret: String, val device: String, val from: String, val at: Long, val person: String? = null)

    private val asks = ArrayList<Ask>()

    /** Null when too many wait already. A device that asks again takes back what it asked before. */
    @Synchronized fun ask(device: String, from: String): Ask? {
        tidy()
        asks.removeAll { it.from == from && it.person == null }
        if (asks.size >= MOST) return null
        // The name comes from anybody on the network, so only what can be read is kept.
        val name = device.filter { !it.isISOControl() && it.category != CharCategory.FORMAT }.trim().take(40).ifEmpty { "Aurel Player" }
        var code: String
        do code = "%06d".format(java.util.Locale.ROOT, random.nextInt(1_000_000)) while (asks.any { it.code == code })
        return Ask(code, ServerAccounts.random(16), name, from, clock()).also { asks += it }
    }

    /** What became of the ask with this [secret]; null when it was refused or is too old. */
    @Synchronized fun find(secret: String): Ask? { tidy(); return asks.firstOrNull { java.security.MessageDigest.isEqual(it.secret.toByteArray(), secret.toByteArray()) } }

    @Synchronized fun waiting(): List<Ask> { tidy(); return asks.filter { it.person == null } }

    /** False when nobody shows [code] any more. */
    @Synchronized fun allow(code: String, person: String): Boolean {
        tidy()
        val i = asks.indexOfFirst { it.code == code && it.person == null }
        if (i < 0) return false
        asks[i] = asks[i].copy(person = person)
        return true
    }

    @Synchronized fun refuse(code: String) { asks.removeAll { it.code == code && it.person == null } }

    private fun tidy() { val now = clock(); asks.removeAll { now - it.at !in 0..LASTS_MS } }

    companion object {
        /** "123 456", as the player shows it. */
        fun spaced(code: String) = code.take(3) + " " + code.drop(3)

        const val LASTS_MS = 5 * 60_000L
        private const val MOST = 8
        private val random = SecureRandom()
    }
}
