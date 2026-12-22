package com.selfcare.app.data.remote

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

const val DEFAULT_MAX_API_RESPONSE_BYTES = 2L * 1024L * 1024L

/**
 * Reads a response body as UTF-8 with an upper byte limit to prevent OOM on oversized responses.
 */
fun ResponseBody?.readBoundedUtf8(maxBytes: Long = DEFAULT_MAX_API_RESPONSE_BYTES): String {
    if (this == null) return ""
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0L
    byteStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IOException("Response exceeds maximum allowed size ($maxBytes bytes)")
            }
            out.write(buffer, 0, read)
        }
    }
    return out.toString(StandardCharsets.UTF_8.name())
}

data class GroundedSourceRef(
    val title: String,
    val sourceLabel: String,
    val url: String? = null
)

data class RemoteProductItem(
    val barcode: String,
    val name: String,
    val brand: String = "",
    val ingredientsText: String = "",
    val imageUrl: String? = null,
    val sourceUrl: String? = null,
    val category: String = "OTHER",
    val routineSlot: String = "NONE"
)

sealed interface ProductWebLookupResult {
    data class Found(val product: RemoteProductItem) : ProductWebLookupResult
    data class NotFound(val barcode: String) : ProductWebLookupResult
    data class Error(val reason: String) : ProductWebLookupResult
}

sealed interface ProductWebSearchResult {
    data class Success(val products: List<RemoteProductItem>) : ProductWebSearchResult
    data class Error(val reason: String) : ProductWebSearchResult
}
