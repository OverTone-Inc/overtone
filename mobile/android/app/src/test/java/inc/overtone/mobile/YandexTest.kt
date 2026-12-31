package inc.overtone.mobile

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class YandexTest {
    private val id = "k".repeat(43)
    private fun start() = JSONObject().put("handle", id).put("user_code","TEST1234")
        .put("interval", 5).put("expires_in", 30)

    @Test fun onlyExplicitSearchSetsTheTextParameter() {
        assertEquals("/collection", musicUri().path)
        val q = "Север & рассвет?x=1#test"
        assertEquals("music.yandex.ru", musicUri(q).host)
        assertEquals(q, musicUri(q).getQueryParameter("text"))
        assertEquals(setOf("text"), musicUri(q).queryParameterNames)
    }

    @Test fun pollWaitsAndSlowsDown() = runBlocking {
        var time = 0L
        val calls = mutableListOf<Long>()
        val login = DeviceLogin(this, { action, handle ->
            if (action == "start") start() else {
                assertEquals(id, handle)
                calls.add(time)
                val response = listOf("pending","slow_down","ok")[calls.lastIndex]
                JSONObject().put("status", response).put("display_name", "Саша")
            }
        }, { time }, { time += it })
        login.begin()
        yield()
        assertEquals(listOf(5000L, 10000L, 20000L), calls)
        assertEquals("Саша", (login.state.value as DeviceState.Profile).name)
        login.clear()
        assertSame(DeviceState.Idle, login.state.value)
    }

    @Test fun expiredCodesAreNeverPolled() = runBlocking {
        var time = 0L
        val login = DeviceLogin(this, { action, _ ->
            assertEquals("start",action)
            start().put("expires_in", 2)
        }, {time}, {time += it})
        login.begin()
        yield()
        assertTrue((login.state.value as DeviceState.Failed).expired)
    }

    @Test fun cancelStopsPolling() = runBlocking {
        val login = DeviceLogin(this, { action, _ ->
            assertEquals("start", action)
            start()
        }, {0L}, { awaitCancellation() })
        login.begin()
        yield()
        assertEquals("TEST1234", (login.state.value as DeviceState.Waiting).code)
        login.clear()
        yield()
        assertSame(DeviceState.Idle, login.state.value)
    }

    @Test fun rejectedCodeDoesNotSignIn() = runBlocking {
        val login = DeviceLogin(this, { action, _ ->
            if (action == "start") start() else JSONObject().put("status","denied")
        }, {0L}, {})
        login.begin()
        yield()
        assertFalse((login.state.value as DeviceState.Failed).expired)
    }
}
