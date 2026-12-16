package app.write.core

import app.write.core.crypto.Argon2Params

/** The security floor: fast enough for tests while exercising the real Argon2id code path. */
val FAST = Argon2Params.FLOOR
fun pw(s: String) = s.toCharArray()

class FakeClock(var now: Long = 1_700_000_000_000L) : () -> Long {
    override fun invoke() = now
    fun advance(ms: Long) { now += ms }
}
