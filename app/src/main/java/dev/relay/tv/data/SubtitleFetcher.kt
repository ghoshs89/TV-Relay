package dev.relay.tv.data

import androidx.media3.common.MimeTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Safe external subtitle downloader & normalizer:
 * - Enforces HTTPS or allowed LAN HTTP (rejects loopback & link-local)
 * - Caps downloads at 2 MiB, requests gzip, rejects HTML & ZIP payloads
 * - Sniffs SRT, WebVTT, ASS/SSA, and TTML regardless of URL extension
 * - Normalizes UTF-8 BOM, UTF-16LE/BE BOM, and Windows-1252 to UTF-8 in `cacheDir/subs/<sha256>.<ext>`
 */
class SubtitleFetcher(client: OkHttpClient) {
    private val http = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    data class DownloadedSubtitle(
        val file: File,
        val mimeType: String,
        val extension: String,
        val langCode: String,
    )

    suspend fun fetch(url: String, cacheDir: File, langHint: String = "", diagnostic: (String) -> Unit = {}): DownloadedSubtitle? = withContext(Dispatchers.IO) {
        val parsed = url.trim().toHttpUrlOrNull() ?: return@withContext null
        if (AddonClient.isLoopbackOrLinkLocal(parsed.host)) return@withContext null
        if (parsed.scheme == "http" && !AddonClient.isLanHost(parsed.host)) return@withContext null

        val rawBytes = downloadBounded(parsed, diagnostic) ?: return@withContext null
        if (isZip(rawBytes)) return@withContext null
        val text = decodeToUtf8(rawBytes) ?: return@withContext null
        if (looksLikeHtml(text)) return@withContext null
        val (mimeType, ext) = sniffFormat(text) ?: run {
            diagnostic("Unrecognized subtitle format")
            return@withContext null
        }

        val subsDir = File(cacheDir, "subs").apply { mkdirs() }
        val hash = sha256Hex(url.trim())
        val outFile = File(subsDir, "$hash.$ext")
        try {
            replaceText(outFile, text, "${java.util.UUID.randomUUID()}.tmp")
        } catch (_: Exception) {
            diagnostic("Subtitle cache write failed")
            return@withContext null
        }
        DownloadedSubtitle(
            file = outFile,
            mimeType = mimeType,
            extension = ext,
            langCode = normalizeLangCode(langHint),
        )
    }

    private fun downloadBounded(startUrl: okhttp3.HttpUrl, diagnostic: (String) -> Unit): ByteArray? {
        var current = startUrl
        var hops = 0
        return try {
            while (true) {
                val req = Request.Builder()
                    .url(current)
                    .header("Accept-Encoding", "gzip")
                    .build()
                http.newCall(req).execute().use { r ->
                    if (r.code in 300..399 && r.code != 304) {
                        val loc = r.header("Location")?.trim() ?: return null
                        if (++hops > MAX_REDIRECTS) return null
                        val next = current.resolve(loc) ?: return null
                        if (AddonClient.isLoopbackOrLinkLocal(next.host)) return null
                        if (!next.host.equals(current.host, ignoreCase = true) && AddonClient.privateHost(next.host)) {
                            return null
                        }
                        if (next.scheme == "http" && !AddonClient.isLanHost(next.host)) return null
                        current = next
                        return@use
                    }
                    if (!r.isSuccessful) {
                        diagnostic("Subtitle HTTP ${r.code}")
                        return null
                    }
                    val body = r.body ?: return null
                    if (body.contentLength() > MAX_BYTES) return null
                    val src = body.source()
                    src.request(MAX_BYTES + 1)
                    if (src.buffer.size > MAX_BYTES) return null
                    val bytes = src.buffer.readByteArray()
                    val isGzip = r.header("Content-Encoding")?.equals("gzip", ignoreCase = true) == true ||
                        (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())
                    return if (isGzip) gunzipBounded(bytes) else bytes
                }
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
        private const val MAX_REDIRECTS = 3

        private fun gunzipBounded(compressed: ByteArray): ByteArray? {
            return try {
                GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = gz.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) return null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            } catch (_: Exception) {
                null
            }
        }

        internal fun isZip(bytes: ByteArray): Boolean =
            bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                bytes[2] == 0x03.toByte() &&
                bytes[3] == 0x04.toByte()

        internal fun looksLikeHtml(text: String): Boolean {
            val lead = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').take(32).lowercase(Locale.ROOT)
            return lead.startsWith("<!doctype") || lead.startsWith("<html")
        }

        /**
         * Decodes UTF-8 (with or without BOM), UTF-16LE/BE (with BOM), or falls back to Windows-1252.
         * Preserves valid UTF-8 scripts such as Bengali and Hindi.
         */
        fun decodeToUtf8(bytes: ByteArray): String? {
            if (bytes.isEmpty()) return null
            return when {
                bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                    String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
                bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                    String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
                bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                    String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
                else -> {
                    val decoder = Charsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                    try {
                        decoder.decode(ByteBuffer.wrap(bytes)).toString()
                    } catch (_: Exception) {
                        String(bytes, Charset.forName("windows-1252"))
                    }
                }
            }
        }

        /** Sniffs WebVTT, ASS/SSA, TTML, or SRT from content and returns (MimeTypes, extension). */
        fun sniffFormat(text: String): Pair<String, String>? {
            val trimmed = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("WEBVTT")) return MimeTypes.TEXT_VTT to "vtt"
            if (trimmed.contains("[Script Info]", ignoreCase = true)) return MimeTypes.TEXT_SSA to "ass"
            val leadLower = trimmed.take(256).lowercase(Locale.ROOT)
            if (leadLower.startsWith("<tt") || (leadLower.startsWith("<?xml") && trimmed.contains("<tt", ignoreCase = true))) {
                return MimeTypes.APPLICATION_TTML to "ttml"
            }
            if (SRT_ARROW.containsMatchIn(trimmed)) return MimeTypes.APPLICATION_SUBRIP to "srt"
            return null
        }

        private val SRT_ARROW = Regex("\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}\\s*-->\\s*\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}")

        private fun sha256Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
        }

        private val LANG_MAP = mapOf(
            // ISO 639-2/B & 639-2/T
            "eng" to "en", "ben" to "bn", "hin" to "hi", "spa" to "es",
            "fre" to "fr", "fra" to "fr", "ger" to "de", "deu" to "de",
            "ita" to "it", "por" to "pt", "rus" to "ru", "jpn" to "ja",
            "kor" to "ko", "chi" to "zh", "zho" to "zh", "ara" to "ar",
            "tur" to "tr", "tam" to "ta", "tel" to "te", "mal" to "ml",
            "kan" to "kn", "mar" to "mr", "pan" to "pa", "urd" to "ur",
            "dut" to "nl", "nld" to "nl", "pol" to "pl", "swe" to "sv",
            "nor" to "no", "nob" to "nb", "nno" to "nn", "dan" to "da",
            "fin" to "fi", "gre" to "el", "ell" to "el", "heb" to "he",
            "ind" to "id", "may" to "ms", "msa" to "ms", "tha" to "th",
            "vie" to "vi", "cze" to "cs", "ces" to "cs", "hun" to "hu",
            "rum" to "ro", "ron" to "ro", "ukr" to "uk", "per" to "fa",
            "fas" to "fa", "bul" to "bg", "hrv" to "hr", "srp" to "sr",
            "slk" to "sk", "slo" to "sk", "slv" to "sl", "cat" to "ca",
            "est" to "et", "lav" to "lv", "lit" to "lt", "ice" to "is",
            "isl" to "is", "alb" to "sq", "sqi" to "sq", "mac" to "mk",
            "mkd" to "mk", "geo" to "ka", "kat" to "ka", "arm" to "hy",
            "hye" to "hy", "nep" to "ne", "sin" to "si", "asm" to "as",
            "ori" to "or", "guj" to "gu", "tgl" to "tl", "fil" to "tl",
            // English language names
            "english" to "en", "bengali" to "bn", "bangla" to "bn", "hindi" to "hi",
            "spanish" to "es", "castilian" to "es", "french" to "fr", "german" to "de",
            "italian" to "it", "portuguese" to "pt", "russian" to "ru", "japanese" to "ja",
            "korean" to "ko", "chinese" to "zh", "mandarin" to "zh", "cantonese" to "zh",
            "arabic" to "ar", "turkish" to "tr", "tamil" to "ta", "telugu" to "te",
            "malayalam" to "ml", "kannada" to "kn", "marathi" to "mr", "punjabi" to "pa",
            "urdu" to "ur", "dutch" to "nl", "polish" to "pl", "swedish" to "sv",
            "norwegian" to "no", "danish" to "da", "finnish" to "fi", "greek" to "el",
            "hebrew" to "he", "indonesian" to "id", "malay" to "ms", "thai" to "th",
            "vietnamese" to "vi", "czech" to "cs", "hungarian" to "hu", "romanian" to "ro",
            "ukrainian" to "uk", "persian" to "fa", "farsi" to "fa", "bulgarian" to "bg",
            "croatian" to "hr", "serbian" to "sr", "slovak" to "sk", "slovenian" to "sl",
            "catalan" to "ca", "estonian" to "et", "latvian" to "lv", "lithuanian" to "lt",
            "icelandic" to "is", "albanian" to "sq", "macedonian" to "mk", "georgian" to "ka",
            "armenian" to "hy", "nepali" to "ne", "sinhala" to "si", "gujarati" to "gu",
            "tagalog" to "tl", "filipino" to "tl",
        )

        /** Pure ISO 639-2/B & English language name -> ISO 639-1 mapper. */
        fun normalizeLangCode(raw: String): String {
            val clean = raw.trim().lowercase(Locale.ROOT)
            if (clean.isEmpty()) return ""
            LANG_MAP[clean]?.let { return it }
            val primary = clean.substringBefore('-').substringBefore('_').substringBefore(' ')
            LANG_MAP[primary]?.let { return it }
            if (primary.length == 2 && primary.all { it in 'a'..'z' }) return primary
            return clean
        }
    }
}
