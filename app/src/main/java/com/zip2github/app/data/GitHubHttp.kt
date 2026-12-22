package com.zip2github.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class GitHubApiException(
    val statusCode: Int,
    override val message: String
) : IOException(message)

internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

internal data class HttpResult(val code: Int, val body: String)

/** Meldet Rate-Limit-Pausen an die UI, ohne jeden Aufruf mit einem Callback zu belasten. */
private class RateLimitNotice(val onWait: (String) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RateLimitNotice>
}

internal suspend fun <T> withRateLimitNotice(
    onWait: (String) -> Unit,
    block: suspend CoroutineScope.() -> T
): T = withContext(RateLimitNotice(onWait), block)

/** HTTP-Schicht: abbrechbare Requests, Wiederholungen und Einhaltung der GitHub-Rate-Limits. */
internal class GitHubHttp(
    private val userAgent: String,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val now: () -> Long = System::currentTimeMillis
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    /**
     * @param retryOnNetworkError false für Aufrufe, die bei verlorener Antwort nicht doppelt
     * ausgeführt werden dürfen (z. B. Repository oder Release anlegen).
     */
    suspend fun execute(
        method: String,
        url: String,
        token: String,
        body: RequestBody? = null,
        retryOnNetworkError: Boolean = true
    ): HttpResult {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", userAgent)
            .method(method, body ?: if (method == "GET") null else "{}".toRequestBody(JSON_MEDIA_TYPE))
            .build()

        var transientFailures = 0
        var rateLimitWaits = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val raw = try {
                client.newCall(request).await()
            } catch (e: IOException) {
                // Bei Abbruch wirft OkHttp ebenfalls IOException – das ist kein Netzwerkfehler.
                currentCoroutineContext().ensureActive()
                transientFailures++
                if (!retryOnNetworkError || transientFailures >= MAX_TRANSIENT_ATTEMPTS) {
                    throw GitHubApiException(
                        0,
                        "Netzwerkfehler: ${e.localizedMessage ?: "Keine Verbindung zu GitHub"}"
                    )
                }
                sleep(1000L * transientFailures)
                continue
            }

            if (raw.code in 200..299) return HttpResult(raw.code, raw.body)

            if (raw.isRateLimited()) {
                val waitSec = raw.rateLimitWaitSeconds(rateLimitWaits)
                if (rateLimitWaits >= MAX_RATE_LIMIT_WAITS || waitSec > MAX_RATE_LIMIT_WAIT_SECONDS) {
                    val minutes = (waitSec + 59) / 60
                    throw GitHubApiException(
                        raw.code,
                        "GitHub-Rate-Limit erreicht. Bitte in etwa $minutes Minute(n) erneut versuchen – " +
                            "dein Token ist in Ordnung."
                    )
                }
                rateLimitWaits++
                currentCoroutineContext()[RateLimitNotice]
                    ?.onWait?.invoke("GitHub-Rate-Limit erreicht – warte $waitSec Sekunden...")
                sleep(waitSec * 1000L)
                continue
            }

            if (raw.code in TRANSIENT_SERVER_ERRORS && retryOnNetworkError) {
                transientFailures++
                if (transientFailures < MAX_TRANSIENT_ATTEMPTS) {
                    sleep(2000L * transientFailures)
                    continue
                }
            }
            throw GitHubApiException(raw.code, buildFriendlyError(raw.code, raw.body))
        }
    }

    private class RawResponse(
        val code: Int,
        val body: String,
        val retryAfterSeconds: Long?,
        val limitRemaining: Long?,
        val limitResetEpochSeconds: Long?
    )

    private fun RawResponse.isRateLimited(): Boolean = code == 429 ||
        (code == 403 && (retryAfterSeconds != null || limitRemaining == 0L ||
            body.contains("rate limit", ignoreCase = true)))

    private fun RawResponse.rateLimitWaitSeconds(previousWaits: Int): Long {
        retryAfterSeconds?.let { return it.coerceAtLeast(1L) }
        if (limitRemaining == 0L && limitResetEpochSeconds != null) {
            return (limitResetEpochSeconds - now() / 1000L + 1L).coerceAtLeast(1L)
        }
        // GitHub empfiehlt ohne Header mindestens eine Minute und danach exponentiell länger.
        return 60L shl previousWaits.coerceAtMost(4)
    }

    private suspend fun Call.await(): RawResponse = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        RawResponse(
                            code = it.code,
                            body = it.body?.string().orEmpty(),
                            retryAfterSeconds = it.header("Retry-After")?.toLongOrNull(),
                            limitRemaining = it.header("x-ratelimit-remaining")?.toLongOrNull(),
                            limitResetEpochSeconds = it.header("x-ratelimit-reset")?.toLongOrNull()
                        )
                    }
                } catch (e: IOException) {
                    cont.resumeWithException(e)
                    return
                }
                cont.resume(result)
            }
        })
    }

    private fun buildFriendlyError(code: Int, rawBody: String): String {
        val apiMessage = runCatching {
            val json = JSONObject(rawBody)
            val mainMsg = json.optString("message", "")
            val detail = json.optJSONArray("errors")
                ?.optJSONObject(0)?.optString("message", "").orEmpty()
            listOf(mainMsg, detail).filter { it.isNotBlank() }.joinToString(" – ")
        }.getOrDefault("")

        return when (code) {
            401 -> "Authentifizierung fehlgeschlagen (401): Token ungültig oder abgelaufen."
            403 -> "Zugriff verweigert (403): Prüfe die Token-Berechtigungen ('repo' bzw. Contents, Secrets & Administration Read/Write). $apiMessage".trim()
            404 -> "Nicht gefunden (404): Repository, Branch oder Actions-Endpoint nicht verfügbar. $apiMessage".trim()
            409 -> "Konflikt (409): ${apiMessage.ifBlank { "Repository-Zustand erlaubt diese Aktion nicht." }}"
            422 -> "Ungültige Anfrage (422): ${apiMessage.ifBlank { "Name existiert möglicherweise schon oder Eingabe ist ungültig." }}"
            else -> "GitHub API Fehler ($code): ${apiMessage.ifBlank { rawBody.take(180) }}"
        }
    }

    private companion object {
        const val MAX_TRANSIENT_ATTEMPTS = 3
        const val MAX_RATE_LIMIT_WAITS = 6
        const val MAX_RATE_LIMIT_WAIT_SECONDS = 15L * 60L
        val TRANSIENT_SERVER_ERRORS = setOf(500, 502, 503, 504)
    }
}
