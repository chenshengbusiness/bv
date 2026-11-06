package dev.aaa1115910.bv.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountInfoCacheTest {
    private data class Info(val uid: Long, val expires: Long = 0, val name: String = "user")

    @Test
    fun `concurrent consumers and subsequent startup read reuse successful response`() = runBlocking {
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires })
        val session = cache.activate(1)
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        val loader: suspend () -> Info = { requests++; gate.await(); Info(1) }
        val first = async(start = CoroutineStart.UNDISPATCHED) { cache.get(session, load = loader) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { cache.get(session, load = loader) }
        gate.complete(Unit)
        assertEquals(Info(1), first.await())
        assertEquals(Info(1), second.await())
        assertEquals(Info(1), cache.get(session, load = loader))
        assertEquals(1, requests)
    }

    @Test
    fun `switch discards old response and does not block new account refresh`() = runBlocking {
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires })
        val oldSession = cache.activate(1)
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val old = async { cache.get(oldSession) { started.complete(Unit); gate.await(); Info(1) } }
        started.await()
        val current = cache.activate(2)
        assertNull(cache.values.value)
        assertEquals(Info(2), cache.get(current) { Info(2) })
        gate.complete(Unit)
        assertNull(old.await())
        assertEquals(Info(2), cache.values.value)
    }

    @Test
    fun `logout and same uid relogin invalidate outstanding session`() = runBlocking {
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires })
        val old = cache.activate(1)
        cache.get(old) { Info(1) }
        val loggedOut = cache.activate(0)
        assertNull(cache.values.value)
        assertNull(cache.get(loggedOut) { error("Logged out must not request") })
        val current = cache.activate(1)
        assertNull(cache.get(old) { error("Old session must not request") })
        assertEquals(Info(1, name = "new"), cache.get(current) { Info(1, name = "new") })
    }

    @Test
    fun `membership expiry refreshes once even when server returns expired membership`() = runBlocking {
        var now = 100L
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires }, clock = { now })
        val session = cache.activate(1)
        var requests = 0
        val loader: suspend () -> Info = { requests++; Info(1, expires = 200) }
        cache.get(session, load = loader)
        now = 199
        cache.get(session, load = loader)
        assertEquals(1, requests)
        now = 200
        cache.get(session, load = loader)
        cache.get(session, load = loader)
        assertEquals(2, requests)
    }

    @Test
    fun `ordinary cache TTL refreshes and failures are throttled even for forced refresh`() = runBlocking {
        var now = 0L
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires }, clock = { now }, maxAgeMillis = 100, retryMillis = 50)
        val session = cache.activate(1)
        cache.get(session) { Info(1) }
        now = 100
        var requests = 0
        val fail: suspend () -> Info = { requests++; error("offline") }
        assertTrue(runCatching { cache.get(session, load = fail) }.isFailure)
        assertEquals(Info(1), cache.get(session, force = true, load = fail))
        assertEquals(1, requests)
        now = 150
        assertEquals(Info(1, name = "fresh"), cache.get(session) { Info(1, name = "fresh") })
    }

    @Test
    fun `wrong uid response is never cached`() = runBlocking {
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires })
        val session = cache.activate(1)
        assertTrue(runCatching { cache.get(session) { Info(2) } }.isFailure)
        assertNull(cache.values.value)
    }

    @Test
    fun `cancelled consumer does not cancel shared startup request`() = runBlocking {
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires })
        val session = cache.activate(1)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        val loader: suspend () -> Info = { requests++; started.complete(Unit); gate.await(); Info(1) }
        val first = async { cache.get(session, load = loader) }
        started.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { cache.get(session, load = loader) }
        first.cancel()
        first.join()
        gate.complete(Unit)
        assertEquals(Info(1), second.await())
        assertEquals(Info(1), cache.values.value)
        assertEquals(1, requests)
    }

    @Test
    fun `old session failure does not invalidate or throttle a relogin with same uid`() = runBlocking {
        val cache = AccountInfoCache<Info>(this, { it.uid }, { it.expires })
        val oldSession = cache.activate(1)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val old = async {
            cache.get(oldSession) { started.complete(Unit); gate.await(); error("Old credentials expired") }
        }
        started.await()
        val current = cache.activate(1)
        val fresh = Info(1, name = "fresh")
        assertEquals(fresh, cache.get(current) { fresh })
        gate.complete(Unit)
        assertNull(old.await())
        assertEquals(fresh, cache.values.value)
        val forced = Info(1, name = "forced")
        assertEquals(forced, cache.get(current, force = true) { forced })
    }

    @Test
    fun `vip requires type active status and unexpired due date`() {
        assertTrue(isActiveMembership(2, 1, 200, 100))
        assertFalse(isActiveMembership(0, 1, 200, 100))
        assertFalse(isActiveMembership(2, 0, 200, 100))
        assertFalse(isActiveMembership(2, 1, 100, 100))
        assertFalse(isActiveMembership(2, 1, 0, 100))
    }
}
