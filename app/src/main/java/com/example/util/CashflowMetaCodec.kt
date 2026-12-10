package com.example.util

import org.json.JSONObject

data class CashflowNoteMeta(
    val cleanNote: String = "",
    val billPhotoUrl: String = ""
)

/**
 * Encodes and decodes optional bill photo URL metadata inside [com.example.data.model.DailyCashflowRecord.note]
 * without changing Room or remote database column schemas.
 */
object CashflowMetaCodec {
    private const val MARKER = "||CFMETA:"

    fun parse(rawNote: String?): CashflowNoteMeta {
        val raw = rawNote.orEmpty()
        val idx = raw.indexOf(MARKER)
        if (idx < 0) return CashflowNoteMeta(cleanNote = raw.trim())
        val humanNote = raw.substring(0, idx).trim()
        val jsonPart = raw.substring(idx + MARKER.length).trim()
        return try {
            val obj = JSONObject(jsonPart)
            CashflowNoteMeta(
                cleanNote = humanNote,
                billPhotoUrl = obj.optString("billPhoto", "").trim()
            )
        } catch (_: Exception) {
            CashflowNoteMeta(cleanNote = raw.trim())
        }
    }

    fun encode(meta: CashflowNoteMeta): String {
        val clean = meta.cleanNote.replace(MARKER, " ").trim()
        val url = meta.billPhotoUrl.trim()
        if (url.isBlank()) return clean
        val obj = JSONObject().apply {
            put("billPhoto", url)
        }
        return if (clean.isBlank()) "$MARKER$obj" else "$clean $MARKER$obj"
    }

    fun cleanNote(rawNote: String?): String = parse(rawNote).cleanNote

    fun billPhotoUrl(rawNote: String?): String = parse(rawNote).billPhotoUrl
}
