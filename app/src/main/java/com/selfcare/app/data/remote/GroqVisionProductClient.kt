package com.selfcare.app.data.remote

import android.graphics.Bitmap
import android.util.Base64
import com.selfcare.app.domain.inci.InciConflictDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class IdentifiedProductInfo(
    val name: String,
    val brand: String,
    val category: String,
    val routineSlot: String,
    val ingredientsText: String
)

sealed interface GeminiVisionResult {
    data class Success(val product: IdentifiedProductInfo, val modelUsed: String = "") : GeminiVisionResult
    data class Error(val reason: String) : GeminiVisionResult
}

sealed interface GeminiKeyTestResult {
    data class Success(val modelUsed: String) : GeminiKeyTestResult
    data class Failure(val reason: String) : GeminiKeyTestResult
}

data class AiCoachChatMessage(
    val role: String, // "user" or "assistant"
    val content: String
)

sealed interface AiCoachChatResult {
    data class Success(val reply: String, val modelUsed: String = "") : AiCoachChatResult
    data class Error(val reason: String) : AiCoachChatResult
}

interface ProductVisionClient {
    suspend fun identifyProduct(bitmap: Bitmap, apiKey: String): GeminiVisionResult
    suspend fun testApiKey(apiKey: String): GeminiKeyTestResult = GeminiKeyTestResult.Failure("Not supported")
    suspend fun lookupProductBarcodeOnWeb(
        barcode: String,
        apiKey: String
    ): ProductWebLookupResult = ProductWebLookupResult.Error("Not supported")
    suspend fun searchProductOnWeb(
        query: String,
        apiKey: String
    ): ProductWebSearchResult = ProductWebSearchResult.Error("Not supported")
    suspend fun chatWithCoach(
        systemContext: String,
        history: List<AiCoachChatMessage>,
        userMessage: String,
        apiKey: String
    ): AiCoachChatResult = AiCoachChatResult.Error("Not supported")
}

/**
 * Groq Vision client using OpenAI-compatible chat completions with Meta Llama 4 Scout / Maverick.
 * Fast (~1s), generous free tier (1,000 req/day), and resilient to Gemini AI Studio 503 spikes.
 */
data class GroqUsageEvent(
    val model: String,
    val totalTokens: Int,
    val limitRequests: Int? = null,
    val remainingRequests: Int? = null,
    val resetRequests: String? = null,
    val limitTokensPerMin: Int? = null,
    val remainingTokensPerMin: Int? = null
)

class GroqVisionProductClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val onUsageRecorded: ((GroqUsageEvent) -> Unit)? = null
) : ProductVisionClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Volatile
    private var cachedVisionModels: List<String>? = null

    private fun isTransientRetryableStatus(code: Int): Boolean =
        code == 429 || code == 500 || code == 502 || code == 503 || code == 504

    /**
     * Queries Groq's live `/openai/v1/models` endpoint to discover active vision-capable models
     * enabled on the user's account, preventing hardcoded 404s when preview models rotate.
     */
    private fun discoverVisionModels(cleanKey: String, useCache: Boolean): List<String> {
        if (useCache) {
            cachedVisionModels?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val discovered = runCatching {
            val url = "${baseUrl.trimEnd('/')}/openai/v1/models"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $cleanKey")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList<String>()
                val body = resp.body.readBoundedUtf8()
                val root = json.parseToJsonElement(body).jsonObject
                val data = root["data"]?.jsonArray.orEmpty()
                val allIds = data.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.trim() }
                    .filter { it.isNotBlank() }
                selectVisionModelsFromCatalog(allIds)
            }
        }.getOrDefault(emptyList())

        val resolved = if (discovered.isNotEmpty()) discovered else DEFAULT_VISION_MODELS
        cachedVisionModels = resolved
        return resolved
    }

    override suspend fun testApiKey(apiKey: String): GeminiKeyTestResult =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                return@withContext GeminiKeyTestResult.Failure("API key is empty")
            }

            val modelsToTry = discoverVisionModels(cleanKey, useCache = false)
            val errors = mutableListOf<String>()
            val url = "${baseUrl.trimEnd('/')}/openai/v1/chat/completions"
            for (model in modelsToTry) {
                val payload = buildJsonObject {
                    put("model", model)
                    put("max_tokens", 16)
                    put("temperature", 0.0)
                    put("messages", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", "Reply with OK")
                        })
                    })
                }.toString()

                for (attempt in 0 until MAX_TRANSIENT_ATTEMPTS) {
                    try {
                        val request = Request.Builder()
                            .url(url)
                            .header("Authorization", "Bearer $cleanKey")
                            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                            .build()

                        var shouldRetry = false
                        httpClient.newCall(request).execute().use { response ->
                            val bodyStr = response.body.readBoundedUtf8()
                            if (response.isSuccessful) {
                                return@withContext GeminiKeyTestResult.Success(shortModelLabel(model))
                            }
                            val apiMsg = extractApiErrorMessage(bodyStr, cleanKey)
                            val err = "HTTP ${response.code} (${shortModelLabel(model)}): $apiMsg"
                            if (response.code == 400 || response.code == 401 || response.code == 403) {
                                return@withContext GeminiKeyTestResult.Failure(err)
                            }
                            shouldRetry = isTransientRetryableStatus(response.code) &&
                                attempt < MAX_TRANSIENT_ATTEMPTS - 1
                            if (!shouldRetry) {
                                errors.add(err)
                            }
                        }
                        if (shouldRetry) {
                            delayFn(RETRY_BACKOFF_MS[attempt])
                            continue
                        }
                        break
                    } catch (e: Exception) {
                        errors.add(sanitizeExceptionReason(shortModelLabel(model), e))
                        break
                    }
                }
            }
            GeminiKeyTestResult.Failure(errors.joinToString(" | ").ifBlank { "Unknown Groq error" })
        }

    override suspend fun identifyProduct(bitmap: Bitmap, apiKey: String): GeminiVisionResult =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                return@withContext GeminiVisionResult.Error("API key is empty")
            }

            val base64Image = try {
                encodeBitmapToBase64Jpeg(bitmap)
            } catch (e: Exception) {
                return@withContext GeminiVisionResult.Error("Image encode error (${e::class.simpleName})")
            }

            val modelsToTry = discoverVisionModels(cleanKey, useCache = true)
            val errors = mutableListOf<String>()
            val url = "${baseUrl.trimEnd('/')}/openai/v1/chat/completions"
            for (model in modelsToTry) {
                val payload = buildVisionPayload(model, base64Image)
                val label = shortModelLabel(model)
                for (attempt in 0 until MAX_TRANSIENT_ATTEMPTS) {
                    try {
                        val request = Request.Builder()
                            .url(url)
                            .header("Authorization", "Bearer $cleanKey")
                            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                            .build()

                        var shouldRetry = false
                        httpClient.newCall(request).execute().use { response ->
                            val bodyStr = response.body.readBoundedUtf8()
                            if (!response.isSuccessful) {
                                val apiMsg = extractApiErrorMessage(bodyStr, cleanKey)
                                val err = "HTTP ${response.code} ($label): $apiMsg"
                                if (response.code == 401 || response.code == 403) {
                                    return@withContext GeminiVisionResult.Error(err)
                                }
                                shouldRetry = isTransientRetryableStatus(response.code) &&
                                    attempt < MAX_TRANSIENT_ATTEMPTS - 1
                                if (!shouldRetry) {
                                    errors.add(err)
                                }
                                return@use
                            }
                            recordUsageFromResponse(response, bodyStr, label)
                            when (val parsed = parseGroqResponseJson(bodyStr)) {
                                is GeminiVisionResult.Success -> {
                                    return@withContext parsed.copy(modelUsed = "$label (Groq)")
                                }
                                is GeminiVisionResult.Error -> {
                                    errors.add("$label: ${parsed.reason}")
                                }
                            }
                        }
                        if (shouldRetry) {
                            delayFn(RETRY_BACKOFF_MS[attempt])
                            continue
                        }
                        break
                    } catch (e: Exception) {
                        errors.add(sanitizeExceptionReason(label, e))
                        break
                    }
                }
            }
            GeminiVisionResult.Error(errors.joinToString(" | ").ifBlank { "Unknown Groq error" })
        }

    internal fun parseWebSearchSources(responseBody: String): List<GroundedSourceRef> {
        val out = mutableListOf<GroundedSourceRef>()
        val seenUrls = HashSet<String>()

        fun addUrl(rawUrl: String?, rawTitle: String? = null) {
            val clean = rawUrl?.trim()?.trimEnd('.', ',', ';', ')', ']') ?: return
            if (!clean.startsWith("https://") && !clean.startsWith("http://")) return
            if (!seenUrls.add(clean)) return
            val host = clean.removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.")
            val title = rawTitle?.trim()?.takeIf { it.isNotBlank() } ?: host
            out.add(
                GroundedSourceRef(
                    title = title.take(72),
                    sourceLabel = "Web Search",
                    url = clean
                )
            )
        }

        runCatching {
            val root = json.parseToJsonElement(responseBody).jsonObject
            val msg = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                ?: return@runCatching

            // 1. Standard Groq executed_tools[].search_results.results[] or executed_tools[].output
            msg["executed_tools"]?.jsonArray?.forEach { toolEl ->
                val toolObj = toolEl.jsonObject
                toolObj["search_results"]?.jsonObject?.get("results")?.jsonArray?.forEach { resEl ->
                    val resObj = resEl.jsonObject
                    addUrl(
                        rawUrl = resObj["url"]?.jsonPrimitive?.contentOrNull,
                        rawTitle = resObj["title"]?.jsonPrimitive?.contentOrNull
                    )
                }
                val outputBlob = toolObj["output"]?.jsonPrimitive?.contentOrNull
                    ?: toolObj["result"]?.toString()
                if (!outputBlob.isNullOrBlank()) {
                    URL_REGEX.findAll(outputBlob).forEach { match ->
                        addUrl(match.value)
                    }
                }
            }

            // 2. OpenAI-style annotations[].url_citation
            msg["annotations"]?.jsonArray?.forEach { annEl ->
                val citation = annEl.jsonObject["url_citation"]?.jsonObject ?: annEl.jsonObject
                addUrl(
                    rawUrl = citation["url"]?.jsonPrimitive?.contentOrNull,
                    rawTitle = citation["title"]?.jsonPrimitive?.contentOrNull
                )
            }
        }
        return out.take(5)
    }

    private data class WebSearchRawOutcome(
        val body: String? = null,
        val modelLabel: String = "",
        val sources: List<GroundedSourceRef> = emptyList(),
        val error: String? = null
    )

    private fun executeWebSearchPrompt(prompt: String, apiKey: String): WebSearchRawOutcome {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return WebSearchRawOutcome(error = "API key is empty")
        val url = "${baseUrl.trimEnd('/')}/openai/v1/chat/completions"
        val errors = mutableListOf<String>()
        for (model in DEFAULT_WEB_SEARCH_MODELS) {
            val payload = buildJsonObject {
                put("model", model)
                put("temperature", 0.1)
                put("max_completion_tokens", WEB_SEARCH_MAX_COMPLETION_TOKENS)
                put("reasoning_effort", "low")
                put(
                    "tools",
                    buildJsonArray {
                        add(buildJsonObject { put("type", "browser_search") })
                    }
                )
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put("content", prompt)
                            }
                        )
                    }
                )
            }.toString()
            val label = shortModelLabel(model)
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $cleanKey")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    val bodyStr = response.body.readBoundedUtf8()
                    if (!response.isSuccessful) {
                        val apiMsg = extractApiErrorMessage(bodyStr, cleanKey)
                        val err = "HTTP ${response.code} ($label): $apiMsg"
                        if (response.code == 401 || response.code == 403) {
                            return WebSearchRawOutcome(error = err)
                        }
                        errors.add(err)
                        return@use
                    }
                    recordUsageFromResponse(response, bodyStr, label)
                    return WebSearchRawOutcome(
                        body = bodyStr,
                        modelLabel = "$label Web (Groq)",
                        sources = parseWebSearchSources(bodyStr)
                    )
                }
            } catch (e: Exception) {
                errors.add(sanitizeExceptionReason(label, e))
            }
        }
        return WebSearchRawOutcome(error = errors.joinToString(" | ").ifBlank { "Web search unavailable" })
    }

    override suspend fun lookupProductBarcodeOnWeb(barcode: String, apiKey: String): ProductWebLookupResult =
        withContext(Dispatchers.IO) {
            val clean = barcode.trim()
            if (clean.isEmpty()) return@withContext ProductWebLookupResult.NotFound(barcode)
            val prompt = """
                Use browser_search to look up skincare/haircare/vitamin/medication product barcode "$clean" and its INCI ingredients list.
                Return ONLY a single raw JSON object (no markdown, no explanation) with keys:
                "name" (exact product name, empty string if barcode not found), "brand" (brand), "category" (one of: OTHER, RX_TREATMENT, SHAMPOO, VITAMIN, MEDICATION), "routineSlot" (one of: MORNING, EVENING, BOTH, HAIR, NONE), "ingredients" (comma-separated INCI ingredients or active vitamins/dosages).
            """.trimIndent()
            val raw = executeWebSearchPrompt(prompt, apiKey)
            val body = raw.body ?: return@withContext ProductWebLookupResult.Error(raw.error ?: "Web search failed")
            when (val parsed = parseGroqResponseJson(body)) {
                is GeminiVisionResult.Success -> ProductWebLookupResult.Found(
                    RemoteProductItem(
                        barcode = clean,
                        name = parsed.product.name,
                        brand = parsed.product.brand,
                        ingredientsText = parsed.product.ingredientsText,
                        sourceUrl = raw.sources.firstOrNull()?.url,
                        category = parsed.product.category,
                        routineSlot = parsed.product.routineSlot
                    )
                )
                is GeminiVisionResult.Error -> ProductWebLookupResult.NotFound(clean)
            }
        }

    override suspend fun searchProductOnWeb(query: String, apiKey: String): ProductWebSearchResult =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isEmpty()) return@withContext ProductWebSearchResult.Success(emptyList())
            val prompt = """
                Use browser_search to look up skincare/haircare/vitamin/medication product "$clean" and its INCI ingredients list.
                Return ONLY a single raw JSON object (no markdown, no explanation) with keys:
                "name" (exact product name, empty string if not found), "brand" (brand), "category" (one of: OTHER, RX_TREATMENT, SHAMPOO, VITAMIN, MEDICATION), "routineSlot" (one of: MORNING, EVENING, BOTH, HAIR, NONE), "ingredients" (comma-separated INCI ingredients or active vitamins/dosages).
            """.trimIndent()
            val raw = executeWebSearchPrompt(prompt, apiKey)
            val body = raw.body ?: return@withContext ProductWebSearchResult.Error(raw.error ?: "Web search failed")
            when (val parsed = parseGroqResponseJson(body)) {
                is GeminiVisionResult.Success -> ProductWebSearchResult.Success(
                    listOf(
                        RemoteProductItem(
                            barcode = "",
                            name = parsed.product.name,
                            brand = parsed.product.brand,
                            ingredientsText = parsed.product.ingredientsText,
                            sourceUrl = raw.sources.firstOrNull()?.url,
                            category = parsed.product.category,
                            routineSlot = parsed.product.routineSlot
                        )
                    )
                )
                is GeminiVisionResult.Error -> ProductWebSearchResult.Success(emptyList())
            }
        }

    private fun recordUsageFromResponse(
        response: okhttp3.Response,
        bodyStr: String,
        modelLabel: String
    ) {
        val cb = onUsageRecorded ?: return
        runCatching {
            val totalTokens = runCatching {
                val root = json.parseToJsonElement(bodyStr).jsonObject
                root["usage"]?.jsonObject?.get("total_tokens")?.jsonPrimitive?.intOrNull ?: 0
            }.getOrDefault(0)
            cb(
                GroqUsageEvent(
                    model = modelLabel,
                    totalTokens = totalTokens,
                    limitRequests = response.header("x-ratelimit-limit-requests")?.toIntOrNull(),
                    remainingRequests = response.header("x-ratelimit-remaining-requests")?.toIntOrNull(),
                    resetRequests = response.header("x-ratelimit-reset-requests")?.trim()?.takeIf { it.isNotEmpty() },
                    limitTokensPerMin = response.header("x-ratelimit-limit-tokens")?.toIntOrNull(),
                    remainingTokensPerMin = response.header("x-ratelimit-remaining-tokens")?.toIntOrNull()
                )
            )
        }
    }

    private fun extractAssistantText(responseBody: String): Pair<String?, String?> {
        val root = json.parseToJsonElement(responseBody).jsonObject
        val firstChoice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return null to "EMPTY_CHOICES"
        val messageObj = firstChoice["message"]?.jsonObject ?: return null to "EMPTY_TEXT"
        val rawContent = messageObj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawText = if (rawContent.isNotEmpty()) {
            rawContent
        } else {
            // Reasoning models occasionally place JSON at the end of `reasoning` if truncated
            messageObj["reasoning"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        }
        if (rawText.isEmpty()) return null to "EMPTY_TEXT"
        val withoutThink = rawText
            .replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
            .trim()
        return withoutThink.ifEmpty { null } to if (withoutThink.isEmpty()) "EMPTY_TEXT" else null
    }

    private fun extractJsonObjectSlice(responseBody: String): Pair<String?, String?> {
        val (text, err) = extractAssistantText(responseBody)
        if (err != null || text.isNullOrBlank()) return null to (err ?: "EMPTY_TEXT")
        val cleaned = text
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null to "NO_JSON_OBJECT"
        return cleaned.substring(start, end + 1) to null
    }

    fun parseGroqResponseJson(responseBody: String): GeminiVisionResult {
        return try {
            val (jsonSlice, err) = extractJsonObjectSlice(responseBody)
            if (err != null || jsonSlice == null) return GeminiVisionResult.Error(err ?: "EMPTY_TEXT")
            val dto = json.decodeFromString(GroqProductDto.serializer(), jsonSlice)
            val name = dto.name.trim()
            if (name.isBlank()) {
                return GeminiVisionResult.Error("NO_PRODUCT_IDENTIFIED")
            }
            val normalizedCategory = when (dto.category.trim().uppercase()) {
                "RX_TREATMENT", "RX", "PRESCRIPTION" -> "RX_TREATMENT"
                "SHAMPOO", "HAIR", "HAIRCARE" -> "SHAMPOO"
                "VITAMIN", "VITAMINS", "SUPPLEMENT", "SUPPLEMENTS" -> "VITAMIN"
                "MEDICATION", "MEDICINE", "PHARMACY", "OINTMENT", "OTC" -> "MEDICATION"
                else -> "OTHER"
            }
            val normalizedSlot = when (dto.routineSlot.trim().uppercase()) {
                "MORNING", "AM" -> InciConflictDetector.SLOT_MORNING
                "EVENING", "PM", "NIGHT" -> InciConflictDetector.SLOT_EVENING
                "BOTH", "AM/PM" -> InciConflictDetector.SLOT_BOTH
                "HAIR", "SHAMPOO" -> InciConflictDetector.SLOT_HAIR
                else -> when (normalizedCategory) {
                    "SHAMPOO" -> InciConflictDetector.SLOT_HAIR
                    "VITAMIN" -> InciConflictDetector.SLOT_MORNING
                    else -> InciConflictDetector.SLOT_NONE
                }
            }
            GeminiVisionResult.Success(
                IdentifiedProductInfo(
                    name = name,
                    brand = dto.brand.trim(),
                    category = normalizedCategory,
                    routineSlot = normalizedSlot,
                    ingredientsText = dto.ingredients.trim()
                )
            )
        } catch (e: Exception) {
            GeminiVisionResult.Error("Parse error: ${e.message ?: "invalid json"}")
        }
    }

    private fun buildVisionPayload(model: String, base64Jpeg: String): String =
        buildVisionPayloadWithPrompt(model, base64Jpeg, SYSTEM_PROMPT)

    private fun buildVisionPayloadWithPrompt(model: String, base64Jpeg: String, prompt: String): String {
        return buildJsonObject {
            put("model", model)
            put("temperature", 0.1)
            put("max_tokens", 512)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", prompt)
                        })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject {
                                put("url", "data:image/jpeg;base64,$base64Jpeg")
                            })
                        })
                    })
                })
            })
        }.toString()
    }

    private fun extractApiErrorMessage(bodyStr: String, apiKey: String): String {
        val extracted = runCatching {
            val root = json.parseToJsonElement(bodyStr).jsonObject
            root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val raw = (extracted ?: bodyStr.take(140)).ifBlank { "Request failed" }
        return sanitizeSensitiveText(raw, apiKey)
    }

    private fun sanitizeExceptionReason(model: String, e: Exception): String {
        val raw = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "Network error"
        return "$model: ${sanitizeSensitiveText(raw, "")}"
    }

    private fun sanitizeSensitiveText(text: String, apiKey: String): String {
        var cleaned = text
        if (apiKey.isNotBlank()) {
            cleaned = cleaned.replace(apiKey, "[REDACTED]")
        }
        cleaned = cleaned.replace(Regex("""gsk_[A-Za-z0-9_-]{12,}"""), "[REDACTED]")
        cleaned = cleaned.replace(Regex("""https?://\S+"""), "[URL]")
        return cleaned.take(160)
    }

    private fun encodeBitmapToBase64Jpeg(bitmap: Bitmap): String {
        val maxDim = 1024
        val largest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (largest > maxDim && largest > 0) {
            val scale = maxDim.toFloat() / largest.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    @Serializable
    private data class GroqProductDto(
        val name: String = "",
        val brand: String = "",
        val category: String = "OTHER",
        val routineSlot: String = "NONE",
        val ingredients: String = ""
    )

    override suspend fun chatWithCoach(
        systemContext: String,
        history: List<AiCoachChatMessage>,
        userMessage: String,
        apiKey: String
    ): AiCoachChatResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val cleanMsg = userMessage.trim()
        if (cleanKey.isEmpty()) return@withContext AiCoachChatResult.Error("Groq API key is missing")
        if (cleanMsg.isEmpty()) return@withContext AiCoachChatResult.Error("Message is empty")

        val modelsToTry = discoverVisionModels(cleanKey, useCache = true)
        val url = "${baseUrl.trimEnd('/')}/openai/v1/chat/completions"
        var lastError = "Unable to reach Groq AI"
        for (model in modelsToTry) {
            val payload = buildCoachChatPayload(model, systemContext, history, cleanMsg)
            val req = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $cleanKey")
                .addHeader("Content-Type", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            try {
                httpClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body.readBoundedUtf8()
                    if (resp.isSuccessful) {
                        recordUsageFromResponse(resp, bodyStr, shortModelLabel(model))
                        val parsed = parseGroqCoachReplyJson(bodyStr)
                        if (parsed is AiCoachChatResult.Success) {
                            return@withContext parsed.copy(modelUsed = shortModelLabel(model))
                        }
                        if (parsed is AiCoachChatResult.Error) {
                            lastError = parsed.reason
                        }
                    } else if (resp.code == 401 || resp.code == 403) {
                        return@withContext AiCoachChatResult.Error("Invalid Groq API key (HTTP ${resp.code})")
                    } else {
                        lastError = "Groq HTTP ${resp.code}"
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Network error"
            }
        }
        AiCoachChatResult.Error(lastError)
    }

    internal fun parseGroqCoachReplyJson(rawJson: String): AiCoachChatResult {
        return try {
            val (cleaned, err) = extractAssistantText(rawJson)
            if (err != null || cleaned.isNullOrEmpty()) {
                AiCoachChatResult.Error(err ?: "Empty AI response")
            } else {
                AiCoachChatResult.Success(reply = cleaned)
            }
        } catch (e: Exception) {
            AiCoachChatResult.Error("Parse error: ${e.message}")
        }
    }

    private fun buildCoachChatPayload(
        model: String,
        systemContext: String,
        history: List<AiCoachChatMessage>,
        userMessage: String
    ): String {
        val langRule = if (isLikelyHungarian(userMessage)) {
            "LANGUAGE RULE: The user wrote in Hungarian. Reply ONLY in natural Hungarian using singular informal 2nd-person ('tegezés': 'Szia', 'ápoltad', 'ittál', 'érdemes') — NEVER plural 'Sziasztok' and NEVER confuse 1st person ('ápoltam') with 2nd person ('ápoltál')."
        } else {
            "CRITICAL LANGUAGE RULE: Reply 100% in the exact same language as the user's latest message (e.g. if the user wrote in English, reply 100% in English). NEVER switch to Hungarian even if product or habit names in the context below are Hungarian!"
        }
        val systemFull = "$COACH_SYSTEM_PROMPT\n$langRule\n\n$systemContext"
        val obj = buildJsonObject {
            put("model", model)
            put("temperature", 0.4)
            put("max_tokens", 700)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", systemFull)
                        }
                    )
                    history.takeLast(10).forEach { msg ->
                        add(
                            buildJsonObject {
                                put("role", if (msg.role == "assistant") "assistant" else "user")
                                put("content", msg.content)
                            }
                        )
                    }
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", userMessage)
                        }
                    )
                }
            )
        }
        return obj.toString()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.groq.com"
        const val MAX_TRANSIENT_ATTEMPTS = 3
        val RETRY_BACKOFF_MS = longArrayOf(800L, 1800L)
        val DEFAULT_VISION_MODELS = listOf(
            "qwen/qwen3.8-27b",
            "meta-models/muse-spark-open"
        )
        val DEFAULT_WEB_SEARCH_MODELS = listOf(
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b"
        )
        const val WEB_SEARCH_MAX_COMPLETION_TOKENS = 3072
        private val URL_REGEX = Regex("""https?://[^\s"'<>\\]+""")

        fun selectVisionModelsFromCatalog(modelIds: List<String>): List<String> {
            val visionCandidates = modelIds.filter { id ->
                val lower = id.lowercase()
                !lower.contains("guard") &&
                    !lower.contains("whisper") &&
                    !lower.contains("tts") &&
                    (
                        lower.contains("qwen3.8") ||
                            lower.contains("qwen3.6") ||
                            lower.contains("muse-spark") ||
                            lower.contains("vision") ||
                            lower.contains("-vl") ||
                            lower.contains("pixtral") ||
                            lower.contains("llava") ||
                            lower.contains("llama-4-scout")
                        )
            }
            return visionCandidates.sortedBy { id ->
                val lower = id.lowercase()
                when {
                    lower.contains("qwen3.8") -> 0
                    lower.contains("muse-spark") -> 1
                    lower.contains("qwen3.6") -> 2
                    lower.contains("vision") || lower.contains("-vl") -> 3
                    else -> 4
                }
            }
        }

        fun shortModelLabel(fullModelId: String): String =
            fullModelId.substringAfter('/').removeSuffix("-instruct")

        private const val SYSTEM_PROMPT =
            "Identify the skincare, haircare, vitamin/supplement, or medication/pharmacy ointment product in this photo. " +
                "Return ONLY a single raw JSON object (no markdown, no explanation) with keys: " +
                "\"name\" (exact product name without promotional tags like NEW, empty string if no product visible), " +
                "\"brand\" (brand/manufacturer), " +
                "\"category\" (one of: OTHER, RX_TREATMENT, SHAMPOO, VITAMIN, MEDICATION), " +
                "\"routineSlot\" (one of: MORNING, EVENING, BOTH, HAIR, NONE), " +
                "\"ingredients\" (comma-separated key active ingredients or vitamins/dosages visible or known for this exact product, e.g. 'Niacinamide, Salicylic Acid' or 'Vitamin D3 2000 IU')."

        private const val COACH_SYSTEM_PROMPT =
            "You are Sera AI Coach (powered by Qwen) — a warm, sharp, human skincare, grooming & hydration coach. " +
                "STRICT STYLE RULES:\n" +
                "1. DO NOT repeat or list back the raw numbers, scores, or ml that the user already sees on their dashboard! Mention at most 1-2 numbers ONLY if strictly needed to explain a concrete recommendation. Focus on qualitative insights, skin/hair patterns, ingredient layering, and practical next-step routine or hydration habits.\n" +
                "2. ALWAYS respect CURRENT LOCAL TIME from the context! For example, in the morning (e.g. 09:00), NEVER criticize low daily water totals or missing evening routine — instead comment on how their morning started and suggest what to focus on for the rest of the day.\n" +
                "3. Keep replies short and punchy: 3-5 natural sentences (or 2-3 brief bullet points). No giant headings, no emojis, no stat tables.\n" +
                "4. Base your advice ONLY on the anonymized context below. Never give medical diagnoses."

        internal fun isLikelyHungarian(text: String): Boolean {
            val lower = text.lowercase()
            if (lower.any { it in "áéíóöőúüű" }) return true
            val huWords = setOf(
                "szia", "mit", "ma", "ettem", "igyak", "mennyi", "kaloria", "feherje",
                "hogyan", "milyen", "vagyok", "kene", "szeretnem", "vacsora", "ebed", "reggeli",
                "kaja", "viz", "rutin", "borom", "szerinted", "miert", "tudok", "ehetek"
            )
            val tokens = lower.split(Regex("""[^a-z]+""")).filter { it.isNotEmpty() }
            return tokens.count { it in huWords } >= 1
        }

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
