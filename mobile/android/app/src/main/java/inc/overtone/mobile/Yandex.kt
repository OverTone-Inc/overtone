package inc.overtone.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal fun musicUri(query: String? = null): Uri =
    if (query.isNullOrBlank()) Uri.parse("https://music.yandex.ru/collection")
    else Uri.parse("https://music.yandex.ru/search").buildUpon()
        .appendQueryParameter("text", query.trim().take(500)).build()

internal fun openOfficial(context: Context, uri: Uri, vm: Studio) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { vm.note("Не удалось открыть ссылку", "Unable to open link") }
}

internal sealed interface DeviceState {
    object Idle : DeviceState
    object Starting : DeviceState
    class Waiting(val code: String) : DeviceState
    class Profile(val name: String) : DeviceState
    class Failed(val expired: Boolean) : DeviceState
}

// The broker owns the OAuth secret, device_code and bearer token.
// Keep only an expiring handle in the coroutine and no account data on disk.
internal class DeviceLogin(
    private val scope: CoroutineScope,
    private val post: suspend (String, String?) -> JSONObject = ::brokerPost,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val pause: suspend (Long) -> Unit = { delay(it) }
) {
    private val status = MutableStateFlow<DeviceState>(DeviceState.Idle)
    val state = status.asStateFlow()
    private var job: Job? = null

    fun clear() {
        job?.cancel()
        status.value = DeviceState.Idle
    }

    fun begin() {
        clear()
        job = scope.launch {
            status.value = DeviceState.Starting
            try {
                val start = post("start", null)
                ensureActive()
                val handle = start.getString("handle")
                val code = start.getString("user_code")
                require(handle.matches(Regex("[a-zA-Z0-9_-]{32,100}")))
                require(code.matches(Regex("[a-zA-Z0-9-]{4,16}")))
                val deadline = now() + start.getInt("expires_in").coerceIn(1, 600) * 1000L
                var interval = start.getInt("interval").coerceIn(1, 600) * 1000L
                status.value = DeviceState.Waiting(code)
                while (now() < deadline) {
                    pause(minOf(interval, (deadline - now()).coerceAtLeast(0)))
                    ensureActive()
                    if (now() >= deadline) break
                    val reply = try { post("poll", handle) } catch (_: java.io.IOException) {
                        interval = maxOf(5000L, interval)
                        continue
                    }
                    ensureActive()
                    when (reply.getString("status")) {
                        "pending" -> continue
                        "slow_down" -> interval += 5000
                        "expired" -> break
                        "ok" -> {
                            val name = reply.getString("display_name").trim().take(80)
                            require(name.isNotEmpty())
                            status.value = DeviceState.Profile(name)
                            return@launch
                        }
                        else -> error("Authorization declined")
                    }
                }
                status.value = DeviceState.Failed(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                status.value = DeviceState.Failed(false)
            }
        }
    }
}

private suspend fun brokerPost(action: String, handle: String?): JSONObject = withContext(Dispatchers.IO) {
    val endpoint = URL(BuildConfig.IDENTITY_ORIGIN + "/v1/device/" + action)
    val connection = endpoint.openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 8000
        connection.readTimeout = 12000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        val body = JSONObject().apply { if (handle != null) put("handle", handle) }
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        check(connection.responseCode == 200)
        val buffer = ByteArray(4096)
        var size = 0
        connection.inputStream.use {
            while (size < buffer.size) {
                val count = it.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
        }
        check(size < buffer.size)
        JSONObject(String(buffer, 0, size, Charsets.UTF_8))
    } finally {
        connection.disconnect()
    }
}
