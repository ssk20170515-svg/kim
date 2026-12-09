package com.kim.dwgviewer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * 연 도면을 앱 안(내부 저장소)에 복사해 두고 "최근 연 파일" 목록을 관리한다.
 * 카카오톡 등에서 넘겨받은 파일은 앱을 닫으면 다시 읽을 수 없어서 복사본을 쓴다.
 */
class RecentFiles(private val context: Context) {

    data class Entry(val id: String, val name: String, val size: Long, val time: Long)

    private val dir: File = File(context.filesDir, "recent").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("recent", Context.MODE_PRIVATE)

    /** 내용 제공자(content://)에서 파일을 복사하고 목록 맨 앞에 넣는다. */
    @Throws(IOException::class)
    fun importFile(uri: Uri): Entry {
        val name = displayName(uri)
        val id = "${System.currentTimeMillis()}_${safeFileName(name)}"
        val target = File(dir, id)
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("파일을 열 수 없습니다")
        var copied = 0L
        try {
            input.use { inp ->
                target.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_BYTES) throw IOException("파일이 너무 큽니다 (최대 ${MAX_BYTES / 1024 / 1024}MB)")
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        }
        if (copied == 0L) {
            target.delete()
            throw IOException("빈 파일입니다")
        }
        val entry = Entry(id, name, copied, System.currentTimeMillis())
        synchronized(this) {
            val list = load().filterNot { it.name == entry.name && it.size == entry.size }.toMutableList()
            list.add(0, entry)
            save(prune(list))
        }
        return entry
    }

    /** 최근 목록 (최신순). 복사본이 사라진 항목은 뺀다. */
    @Synchronized
    fun list(): List<Entry> = load().filter { File(dir, it.id).isFile }

    @Synchronized
    fun touch(id: String): Entry? {
        val list = load().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0 || !File(dir, id).isFile) return null
        val e = list.removeAt(i).copy(time = System.currentTimeMillis())
        list.add(0, e)
        save(list)
        return e
    }

    /** WebView 에 내줄 파일. id 는 이 폴더 안의 이름만 허용 (경로 조작 방지). */
    fun file(id: String): File? {
        if (!isSafeId(id)) return null
        val f = File(dir, id)
        return if (f.isFile) f else null
    }

    fun toJson(): String {
        val arr = JSONArray()
        for (e in list()) {
            arr.put(JSONObject().put("uri", e.id).put("name", e.name).put("size", e.size).put("time", e.time))
        }
        return arr.toString()
    }

    private fun prune(list: List<Entry>): List<Entry> {
        val keep = keepWithinLimits(list, MAX_ENTRIES, MAX_TOTAL_BYTES)
        val keepIds = keep.map { it.id }.toSet()
        dir.listFiles()?.forEach { if (it.name !in keepIds) it.delete() }
        return keep
    }

    private fun load(): List<Entry> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Entry(o.getString("id"), o.getString("name"), o.optLong("size"), o.optLong("time"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) arr.put(JSONObject().put("id", e.id).put("name", e.name).put("size", e.size).put("time", e.time))
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0) c.getString(i)?.takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
            } catch (_: Exception) {
                // 이름을 못 읽어도 열기는 계속
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "도면.dwg"
    }

    companion object {
        private const val KEY = "entries"
        const val MAX_ENTRIES = 10
        const val MAX_BYTES = 300L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 400L * 1024 * 1024

        /** 파일 이름에 쓸 수 없는 문자를 바꾸고 길이를 줄인다. */
        fun safeFileName(name: String): String {
            val cleaned = name.replace(Regex("[\\\\/:*?\"<>|%#\\u0000-\\u001f]"), "_").trim().trimStart('.')
            val short = if (cleaned.length > 80) cleaned.takeLast(80) else cleaned
            return short.ifEmpty { "drawing" }
        }

        fun isSafeId(id: String): Boolean =
            id.isNotEmpty() && !id.contains('/') && !id.contains('\\') && id != "." && id != ".." && !id.startsWith(".")

        /** 최신 항목부터 개수/전체 용량 한도 안에서 남긴다. 가장 최근 것은 항상 남김. */
        fun keepWithinLimits(list: List<Entry>, maxEntries: Int, maxTotal: Long): List<Entry> {
            val out = ArrayList<Entry>()
            var total = 0L
            for (e in list) {
                if (out.size >= maxEntries) break
                if (out.isNotEmpty() && total + e.size > maxTotal) continue
                out.add(e)
                total += e.size
            }
            return out
        }
    }
}
