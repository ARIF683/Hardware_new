package com.example.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Manages store-specific handwriting and abbreviation aliases for the AI Bill Scanner.
 * Prioritizes merchant-trained aliases ahead of built-in Indian hardware & paint defaults,
 * supports prefix/word-boundary substitution with pack-size preservation, and auto-learns
 * from merchant corrections during bill review.
 */
object BillAliasManager {
    private const val PREF_NAME = "bill_ocr_aliases_pref"
    private const val KEY_ALIASES = "learned_aliases_json"
    private const val KEY_USER_ALIASES = "user_learned_aliases_json"
    private const val KEY_REMOVED_DEFAULTS = "removed_default_aliases_json"
    private const val MAX_PROMPT_USER_ALIASES = 120
    private const val MAX_PROMPT_TOTAL_ALIASES = 160

    private val WHITESPACE_REGEX = Regex("\\s+")

    // Default seed aliases for Indian hardware & paint trade
    private val DEFAULT_ALIASES = linkedMapOf(
        "phirozi" to "Phirozi (Turquoise Blue)",
        "firozi" to "Phirozi (Turquoise Blue)",
        "phyrozi" to "Phirozi (Turquoise Blue)",
        "p.o.red" to "P.O. Red (Post Office Red)",
        "p.o. red" to "P.O. Red (Post Office Red)",
        "po red" to "P.O. Red (Post Office Red)",
        "pored" to "P.O. Red (Post Office Red)",
        "r.oxeed" to "Red Oxide Primer",
        "r.oxide" to "Red Oxide Primer",
        "wood pr" to "Wood Primer",
        "metal" to "Metal Primer / Enamel",
        "wild purple" to "Wild Purple",
        "g.brn" to "Golden Brown",
        "g. brown" to "Golden Brown",
        "kathi" to "C.H. Kathi",
        "checkball" to "Rubber Checkball",
        "tarbrush" to "Tar Brush",
        "sparc int" to "Sparc Interior Emulsion",
        "u/c terracotta" to "Undercoat Terracotta"
    )

    private fun normalizeKey(raw: String): String =
        raw.lowercase(Locale.ROOT).trim().replace(WHITESPACE_REGEX, " ")

    private fun readJsonMap(jsonStr: String?): LinkedHashMap<String, String> {
        val map = linkedMapOf<String, String>()
        if (jsonStr.isNullOrBlank()) return map
        try {
            val json = JSONObject(jsonStr)
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val normKey = normalizeKey(key)
                val value = json.optString(key, "").trim()
                if (normKey.isNotBlank() && value.isNotBlank()) {
                    map[normKey] = value
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("BillAliasManager", "Failed parsing saved bill aliases", e)
        }
        return map
    }

    private fun readRemovedDefaults(prefs: android.content.SharedPreferences): MutableSet<String> {
        val raw = prefs.getString(KEY_REMOVED_DEFAULTS, null) ?: return mutableSetOf()
        val result = mutableSetOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val item = normalizeKey(arr.optString(i, ""))
                if (item.isNotBlank()) result.add(item)
            }
        } catch (_: Exception) {
        }
        return result
    }

    /**
     * Returns only aliases explicitly taught or overridden by the store user.
     */
    fun getUserAliases(context: Context): Map<String, String> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val explicitUser = readJsonMap(prefs.getString(KEY_USER_ALIASES, null))
        if (explicitUser.isNotEmpty()) return explicitUser

        // Migrate / infer custom entries from legacy combined KEY_ALIASES
        val legacy = readJsonMap(prefs.getString(KEY_ALIASES, null))
        val migrated = linkedMapOf<String, String>()
        for ((k, v) in legacy) {
            val defaultVal = DEFAULT_ALIASES[k]
            if (defaultVal == null || !defaultVal.equals(v, ignoreCase = true)) {
                migrated[k] = v
            }
        }
        return migrated
    }

    /**
     * Returns all active aliases with user-trained aliases ordered BEFORE built-in defaults.
     */
    fun getAliases(context: Context): Map<String, String> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val userAliases = getUserAliases(context)
        val removedDefaults = readRemovedDefaults(prefs)

        val result = linkedMapOf<String, String>()
        // User-trained aliases come first for prompt & UI priority
        result.putAll(userAliases)
        for ((k, v) in DEFAULT_ALIASES) {
            val normK = normalizeKey(k)
            if (normK !in result && normK !in removedDefaults) {
                result[normK] = v
            }
        }
        return result
    }

    fun saveAlias(context: Context, rawHandwritten: String, mappedItemName: String) {
        autoLearnBatch(context, listOf(rawHandwritten to mappedItemName))
    }

    /**
     * Batch-saves one or more merchant handwriting corrections as user-trained aliases.
     */
    fun autoLearnBatch(context: Context, corrections: List<Pair<String, String>>) {
        if (corrections.isEmpty()) return
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val userAliases = getUserAliases(context).toMutableMap()
        val removedDefaults = readRemovedDefaults(prefs)
        var changed = false

        for ((raw, mapped) in corrections) {
            val cleanRaw = normalizeKey(raw)
            val cleanMapped = mapped.trim()
            if (cleanRaw.isBlank() || cleanMapped.isBlank()) continue
            if (cleanRaw.equals(cleanMapped, ignoreCase = true)) continue
            if (userAliases[cleanRaw] != cleanMapped) {
                userAliases[cleanRaw] = cleanMapped
                removedDefaults.remove(cleanRaw)
                changed = true
            }
        }

        if (!changed) return

        val combined = linkedMapOf<String, String>().apply {
            putAll(userAliases)
            for ((k, v) in DEFAULT_ALIASES) {
                val nk = normalizeKey(k)
                if (nk !in this && nk !in removedDefaults) put(nk, v)
            }
        }

        prefs.edit()
            .putString(KEY_USER_ALIASES, JSONObject(userAliases as Map<*, *>).toString())
            .putString(KEY_ALIASES, JSONObject(combined as Map<*, *>).toString())
            .putString(KEY_REMOVED_DEFAULTS, JSONArray(removedDefaults.toList()).toString())
            .apply()
    }

    fun removeAlias(context: Context, rawHandwritten: String) {
        val cleanRaw = normalizeKey(rawHandwritten)
        if (cleanRaw.isBlank()) return
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val userAliases = getUserAliases(context).toMutableMap()
        userAliases.remove(cleanRaw)

        val removedDefaults = readRemovedDefaults(prefs)
        if (DEFAULT_ALIASES.containsKey(cleanRaw)) {
            removedDefaults.add(cleanRaw)
        }

        val combined = linkedMapOf<String, String>().apply {
            putAll(userAliases)
            for ((k, v) in DEFAULT_ALIASES) {
                val nk = normalizeKey(k)
                if (nk !in this && nk !in removedDefaults) put(nk, v)
            }
        }

        prefs.edit()
            .putString(KEY_USER_ALIASES, JSONObject(userAliases as Map<*, *>).toString())
            .putString(KEY_ALIASES, JSONObject(combined as Map<*, *>).toString())
            .putString(KEY_REMOVED_DEFAULTS, JSONArray(removedDefaults.toList()).toString())
            .apply()
    }

    fun formatPromptAliases(context: Context): String {
        val userAliases = getUserAliases(context)
        val allAliases = getAliases(context)
        if (allAliases.isEmpty()) return ""

        val selected = linkedMapOf<String, String>()
        for ((k, v) in userAliases.entries.take(MAX_PROMPT_USER_ALIASES)) {
            selected[k] = v
        }
        for ((k, v) in allAliases) {
            if (selected.size >= MAX_PROMPT_TOTAL_ALIASES) break
            selected.putIfAbsent(k, v)
        }

        return buildString {
            appendLine("LEARNED STORE-SPECIFIC HANDWRITING CORRECTIONS (FROM PREVIOUS STORE BILLS):")
            for ((raw, corrected) in selected) {
                appendLine("- When handwritten as \"$raw\" -> It means \"$corrected\"")
            }
        }
    }

    /**
     * Resolves supplier shorthand/handwriting aliases in OCR particulars while preserving
     * trailing pack sizes (e.g., "phirozi 1L" -> "Phirozi (Turquoise Blue) 1L") and
     * avoiding partial corruption inside unrelated words (e.g., "metallic").
     */
    fun applyAliases(particulars: String, aliases: Map<String, String>): String {
        val trimmed = particulars.trim()
        if (trimmed.isEmpty() || aliases.isEmpty()) return particulars

        val normalizedInput = normalizeKey(trimmed)
        val sortedEntries = aliases.entries
            .map { normalizeKey(it.key) to it.value.trim() }
            .filter { it.first.isNotBlank() && it.second.isNotBlank() }
            .sortedByDescending { it.first.length }

        for ((rawKey, target) in sortedEntries) {
            if (normalizedInput.contains(target.lowercase(Locale.ROOT))) {
                continue
            }

            // 1. Exact match
            if (normalizedInput == rawKey) {
                return target
            }

            // 2. Clear prefix match preserving pack size / suffix (e.g., "phirozi 1L", "p.o.red-500ml")
            if (normalizedInput.startsWith("$rawKey ") || normalizedInput.startsWith("$rawKey-")) {
                val remainder = normalizedInput.substring(rawKey.length).trimStart(' ', '-', ':')
                if (remainder.isBlank()) return target
                return if (target.lowercase(Locale.ROOT).contains(remainder)) {
                    target
                } else {
                    "$target $remainder".trim()
                }
            }

            // 3. Bounded token / phrase replacement inside multi-word descriptions (e.g., "Asian p.o.red 500ml")
            val pattern = Regex(
                "(?i)(^|[\\s,(/\\-])(${Regex.escape(rawKey)})(?=$|[\\s,)/\\-])"
            )
            val match = pattern.find(trimmed)
            if (match != null) {
                val keyRangeStart = match.groups[2]?.range?.first ?: continue
                val keyRangeEnd = match.groups[2]?.range?.last ?: continue
                val before = trimmed.substring(0, keyRangeStart)
                val after = trimmed.substring(keyRangeEnd + 1)
                return "$before$target$after".replace(WHITESPACE_REGEX, " ").trim()
            }
        }
        return particulars
    }
}
