// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import kotlinx.coroutines.suspendCancellableCoroutine
import local.music.core.Asker
import local.music.core.Jellyfin
import local.music.core.Question
import local.music.core.ServerException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Talks to the user's servers. */
internal object Http : Asker {
    const val AGENT = "Music (Escale)"
    val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    override suspend fun ask(question: Question): String = get(question, 64L shl 20).decodeToString()

    /** The answer, unless it is an error or longer than [limit]. */
    suspend fun get(question: Question, limit: Long): ByteArray {
        val request = try {
            Request.Builder().url(question.url).header("User-Agent", AGENT).apply { for ((name, value) in question.headers) header(name, value) }
                .method(question.method, question.body?.toRequestBody(json) ?: if (question.method == "POST") ByteArray(0).toRequestBody() else null).build()
        } catch (e: IllegalArgumentException) { // an address that cannot be
            throw IOException("Not an address")
        }
        val call = client.newCall(request)
        return suspendCancellableCoroutine { waiting ->
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    val bytes = try {
                        response.use {
                            when {
                                it.code == 401 -> throw Jellyfin.Refused()
                                it.code == 403 -> throw ServerException(ServerException.Why.Login, "")
                                it.code == 404 -> throw ServerException(ServerException.Why.Gone, "")
                                !it.isSuccessful -> throw ServerException(ServerException.Why.Other, "HTTP ${it.code}")
                            }
                            val source = it.body.source()
                            if (source.request(limit + 1)) throw IOException("Too long an answer")
                            source.readByteArray()
                        }
                    } catch (e: IOException) {
                        return waiting.resumeWithException(e)
                    }
                    waiting.resume(bytes)
                }
            })
        }
    }

    private val json = "application/json".toMediaType()
}
