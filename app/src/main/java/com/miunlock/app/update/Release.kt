package com.miunlock.app.update

import org.json.JSONArray
import org.json.JSONObject

/** @param sha256 контрольна сума з GitHub; у старих випусків її може не бути. */
data class Release(
    val tag: String,
    val versionCode: Int,
    val publishedAt: String,
    val notes: String,
    val page: String,
    val apkUrl: String,
    val size: Long,
    val sha256: String?,
    val isPrerelease: Boolean = false,
) {
    companion object {
        private val SHA256 = Regex("sha256:([0-9a-fA-F]{64})")
        private val APK = Regex("""MiUnlockApp-v(\d{1,3})\.(\d{1,2})\.(\d{1,2})(?:-[0-9A-Za-z.]+)??-build(\d{1,9})\.apk""")

        /** Та сама формула, що й у release.yml: номер збірки на пристрої порівнюється саме з нею. */
        internal fun versionCode(apkName: String): Int? {
            val (major, minor, patch, build) = (APK.matchEntire(apkName) ?: return null).destructured
            return major.toInt() * 1_000_000 + minor.toInt() * 10_000 + patch.toInt() * 100 + build.toInt() % 100
        }

        /** Відповідь GitHub, від нового до старого. Випуски без APK пропускаємо: файл з’являється пізніше за випуск. */
        fun parse(json: String, downloads: String = "https://github.com/"): List<Release> {
            val array = JSONArray(json)
            return (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { fromJson(it, downloads) }
            }
                .sortedByDescending { it.versionCode }
        }

        private fun fromJson(json: JSONObject, downloads: String): Release? {
            if (json.optBoolean("draft")) return null
            val assets = json.optJSONArray("assets") ?: return null
            return (0 until assets.length()).firstNotNullOfOrNull { index ->
                val asset = assets.optJSONObject(index) ?: return@firstNotNullOfOrNull null
                val code = versionCode(asset.optString("name")) ?: return@firstNotNullOfOrNull null
                val url = asset.optString("browser_download_url").takeIf { it.startsWith(downloads) } ?: return@firstNotNullOfOrNull null
                if (asset.optString("state", "uploaded") != "uploaded") return@firstNotNullOfOrNull null
                val size = asset.optLong("size")
                if (size <= 0) return@firstNotNullOfOrNull null
                val digest = if (asset.isNull("digest")) null else {
                    val match = SHA256.matchEntire(asset.optString("digest")) ?: return@firstNotNullOfOrNull null
                    match.groupValues[1].lowercase()
                }
                Release(
                    tag = json.optString("tag_name"),
                    versionCode = code,
                    publishedAt = json.optString("published_at").substringBefore('T'),
                    notes = json.optString("body"),
                    page = json.optString("html_url"),
                    apkUrl = url,
                    size = size,
                    sha256 = digest,
                    isPrerelease = json.optBoolean("prerelease"),
                )
            }
        }
    }
}

sealed interface NoteLine {
    val text: String

    data class Heading(override val text: String) : NoteLine
    data class Item(override val text: String) : NoteLine
    data class Plain(override val text: String) : NoteLine
}

private val LINK = Regex("""\[([^\]]+)]\([^)]*\)""")

/** Журнал змін від git-cliff. Заголовок із версією пропускаємо: екран показує її сам. */
fun parseNotes(markdown: String): List<NoteLine> = markdown.lineSequence().map(String::trim)
    .filter { it.isNotEmpty() && !it.startsWith("## ") && !it.startsWith("<!--") }
    .map { line ->
        val clean = line.replace(LINK, "$1").replace("**", "").replace("`", "")
        when {
            line.startsWith("#") -> NoteLine.Heading(clean.trimStart('#', ' '))
            line.startsWith("- ") || line.startsWith("* ") -> NoteLine.Item(clean.drop(2).trim())
            else -> NoteLine.Plain(clean.trimStart('>', ' '))
        }
    }.toList()
