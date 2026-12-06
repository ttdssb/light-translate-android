package com.lighttranslate.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("light_translate_prefs", Context.MODE_PRIVATE)

    fun loadSettings(): AppSettings = AppSettings(
        sourceLang = prefs.getString("source_lang", "auto") ?: "auto",
        targetLang = prefs.getString("target_lang", "zh") ?: "zh",
        engine = TranslationEngine.fromKey(prefs.getString("engine", "opus")),
        selectedGgufId = prefs.getString("selected_gguf_id", "hy-mt1.5-1.8b-q4") ?: "hy-mt1.5-1.8b-q4",
        themeMode = ThemeMode.fromKey(prefs.getString("theme_mode", "system")),
        mirrorSource = MirrorSource.fromKey(prefs.getString("mirror_source", "hf_mirror")),
        autoTranslate = prefs.getBoolean("auto_translate", true),
    )

    fun saveSettings(settings: AppSettings) {
        prefs.edit()
            .putString("source_lang", settings.sourceLang)
            .putString("target_lang", settings.targetLang)
            .putString("engine", settings.engine.key)
            .putString("selected_gguf_id", settings.selectedGgufId)
            .putString("theme_mode", settings.themeMode.key)
            .putString("mirror_source", settings.mirrorSource.key)
            .putBoolean("auto_translate", settings.autoTranslate)
            .apply()
    }

    fun loadHistory(): List<HistoryItem> {
        val raw = prefs.getString("history_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        HistoryItem(
                            id = o.optLong("id", i.toLong()),
                            source = o.optString("source", ""),
                            translated = o.optString("translated", ""),
                            srcLang = o.optString("srcLang", "en"),
                            dstLang = o.optString("dstLang", "zh"),
                            timestamp = o.optLong("timestamp", 0L),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveHistory(items: List<HistoryItem>) {
        val arr = JSONArray()
        items.take(100).forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("source", item.source)
                    put("translated", item.translated)
                    put("srcLang", item.srcLang)
                    put("dstLang", item.dstLang)
                    put("timestamp", item.timestamp)
                }
            )
        }
        prefs.edit().putString("history_json", arr.toString()).apply()
    }
}
