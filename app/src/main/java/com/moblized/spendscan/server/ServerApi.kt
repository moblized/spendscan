package com.moblized.spendscan.server

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

enum class ServerProblem { UNREACHABLE, REFUSED, NO_SUCH_MODEL, NO_USABLE_ANSWER }

sealed interface ServerOutcome {
    /** [usedPhoto] is false when the model couldn't take images and worked from the phone's text instead. */
    data class Read(val receipt: ServerReceipt, val usedPhoto: Boolean) : ServerOutcome
    data class Failed(val problem: ServerProblem) : ServerOutcome
}

sealed interface ModelList {
    data class Found(val names: List<String>) : ModelList
    data class Failed(val problem: ServerProblem) : ModelList
}

/** Talks to your language model server. Every call blocks, so call it off the main thread. */
class ServerApi {
    private class HttpFailure(val code: Int, val text: String) : IOException("HTTP $code") {
        fun mentions(vararg words: String) = words.any { text.contains(it, ignoreCase = true) }

        /** Ollama answers 404 "model not found", Open WebUI 400 "Model not found", vLLM 404 "does not exist". */
        val isMissingModel: Boolean
            get() = (code == 404 || code == 400) && mentions("model") &&
                mentions("not found", "not_found", "does not exist", "doesn't exist", "no such", "unknown model")
    }

    private fun open(config: ServerConfig, path: String, readTimeoutMs: Int): HttpURLConnection =
        (URL(config.apiBase + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            setRequestProperty("Accept", "application/json")
            if (config.key.isNotBlank()) setRequestProperty("Authorization", "Bearer ${config.key.trim()}")
        }

    private fun answer(c: HttpURLConnection): String {
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                val why = runCatching { c.errorStream?.bufferedReader()?.use { it.readText().take(2000) } }.getOrNull()
                throw HttpFailure(code, why.orEmpty())
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun models(config: ServerConfig): ModelList = try {
        ServerJson.parseModels(answer(open(config, "/models", MODELS_TIMEOUT_MS)))?.let { ModelList.Found(it) }
            ?: ModelList.Failed(ServerProblem.NO_USABLE_ANSWER)
    } catch (e: HttpFailure) {
        ModelList.Failed(if (e.code == 401 || e.code == 403) ServerProblem.REFUSED else ServerProblem.NO_USABLE_ANSWER)
    } catch (_: IOException) {
        ModelList.Failed(ServerProblem.UNREACHABLE)
    }

    /**
     * Lists the models, and works out where the API is. A plain address that doesn't answer at "/v1" is tried at
     * "/api", which is where Open WebUI keeps it. The address that worked comes back with the models.
     */
    fun findModels(config: ServerConfig): Pair<ServerConfig, ModelList> {
        val first = models(config)
        val worthAnotherTry = !config.hasPath && (
            (first is ModelList.Failed && first.problem == ServerProblem.NO_USABLE_ANSWER) ||
                (first is ModelList.Found && first.names.isEmpty())
            )
        if (!worthAnotherTry) return config to first
        val openWebUi = config.withOpenWebUiPath()
        val second = models(openWebUi)
        return when {
            // A real model list at /api, even an empty one, means that's where the API is.
            second is ModelList.Found && (second.names.isNotEmpty() || first !is ModelList.Found) -> openWebUi to second
            // The right place, but the key needs sorting out.
            second is ModelList.Failed && second.problem == ServerProblem.REFUSED -> openWebUi to second
            else -> config to first
        }
    }

    private fun post(config: ServerConfig, body: String): String {
        val bytes = body.toByteArray()
        val c = open(config, "/chat/completions", READ_TIMEOUT_MS).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setFixedLengthStreamingMode(bytes.size)
        }
        c.outputStream.use { it.write(bytes) }
        return answer(c)
    }

    /**
     * Asks the model to read a receipt. Servers and models differ in what they accept, so this starts with the best
     * request and falls back: first without the strict answer format, then without the photo if the model can't see.
     *
     * Models that think before they answer, like Qwen 3.5 and Gemma 4, are asked not to, and given room in case the
     * server doesn't pass that on (Open WebUI doesn't), so the thinking can't use up the answer. A server that
     * complains about either gets the same request without it.
     */
    fun read(
        config: ServerConfig,
        pages: List<File>,
        phoneText: String?,
        categories: List<String>,
        today: LocalDate,
        pump: Boolean = false,
    ): ServerOutcome {
        val images = pages.take(MAX_PAGES).mapNotNull(::encode)
        val text = phoneText?.takeIf { it.isNotBlank() }
        val attempts = buildList {
            if (images.isNotEmpty()) {
                add(true to true)
                add(true to false)
            }
            if (text != null) {
                add(false to true)
                add(false to false)
            }
        }
        var noThinking = true
        var roomy = true
        for ((usePhoto, useSchema) in attempts) {
            attempt@ while (true) {
                try {
                    val body = ServerJson.request(
                        config.model,
                        if (usePhoto) images else emptyList(),
                        text,
                        categories,
                        today,
                        useSchema,
                        pump,
                        maxTokens = if (roomy) ROOMY_TOKENS else SNUG_TOKENS,
                        noThinking = noThinking,
                    )
                    val receipt = ServerJson.parseResponse(post(config, body), today)
                    if (receipt != null) return ServerOutcome.Read(receipt, usePhoto)
                } catch (e: HttpFailure) {
                    when {
                        e.code == 401 || e.code == 403 -> return ServerOutcome.Failed(ServerProblem.REFUSED)
                        e.isMissingModel -> return ServerOutcome.Failed(ServerProblem.NO_SUCH_MODEL)
                        noThinking && e.mentions("reasoning", "think") -> {
                            noThinking = false
                            continue@attempt
                        }
                        roomy && e.mentions("max_tokens", "max_completion_tokens", "context") -> {
                            roomy = false
                            continue@attempt
                        }
                    }
                } catch (_: IOException) {
                    return ServerOutcome.Failed(ServerProblem.UNREACHABLE)
                }
                break
            }
        }
        return ServerOutcome.Failed(ServerProblem.NO_USABLE_ANSWER)
    }

    /** Shrinks a page to a size models handle well, the right way up, as base64. Null if it isn't a readable picture. */
    private fun encode(file: File): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val matrix = Matrix()
        val scale = min(1f, MAX_SIDE.toFloat() / max(decoded.width, decoded.height))
        if (scale < 1f) matrix.postScale(scale, scale)
        val rotation = ExifInterface(file).rotationDegrees
        if (rotation != 0) matrix.postRotate(rotation.toFloat())
        val upright = if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        val bytes = ByteArrayOutputStream().use {
            upright.compress(Bitmap.CompressFormat.JPEG, 85, it)
            it.toByteArray()
        }
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }.getOrNull()

    private companion object {
        const val MAX_PAGES = 5
        const val MAX_SIDE = 2000

        // Room for a long receipt's items, plus thinking. A server with a short context window asks for the snug one.
        const val ROOMY_TOKENS = 16_384
        const val SNUG_TOKENS = 4_000
        const val CONNECT_TIMEOUT_MS = 6_000
        const val MODELS_TIMEOUT_MS = 15_000

        // A model that isn't in memory yet can take a while to load before it starts answering.
        const val READ_TIMEOUT_MS = 180_000
    }
}
