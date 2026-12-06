package com.aitv.launcher.growth

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 教材例句仓库：按学段 / 年级去开源项目 jinronga/english-words 拉对应的教材 md，
 * 解析出「单词 → 例句 + 例句翻译 + 音标」，缓存到私有目录，供预习复习页用。
 *
 * 词表本体（单词 / 中文 / 音标）已经打包在 assets 里，这里下载的只是教材例句，
 * 网络不通时页面照样能按内置词表背，只是没有例句。
 */
object TextbookRepo {

    data class Lesson(val ph: String, val example: String, val exampleCn: String)

    const val SOURCE = "github.com/jinronga/english-words"

    private const val RAW = "https://raw.githubusercontent.com/jinronga/english-words/main/"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    private val main = Handler(Looper.getMainLooper())
    private val cache = HashMap<String, Map<String, Lesson>>()

    /** 学段|年级 → 该年级对应的教材册次（开源项目里的 md 路径） */
    private val books: Map<String, List<String>> = mapOf(
        "小学|三年级" to listOf(
            "小学/三年级/人教版小学英语-三年级上册.md",
            "小学/三年级/人教版小学英语-三年级下册.md"
        ),
        "小学|四年级" to listOf(
            "小学/四年级/人教版小学英语-四年级上册.md",
            "小学/四年级/人教版小学英语-四年级下册.md"
        ),
        "小学|五年级" to listOf(
            "小学/五年级/人教版小学英语-五年级上册.md",
            "小学/五年级/人教版小学英语-五年级下册.md"
        ),
        "小学|六年级" to listOf(
            "小学/六年级/人教版小学英语-六年级上册.md",
            "小学/六年级/人教版小学英语-六年级下册.md"
        ),
        "初中|七年级" to listOf(
            "初中/七年级/人教版初中英语-七年级上册.md",
            "初中/七年级/人教版初中英语-七年级下册.md"
        ),
        "初中|八年级" to listOf(
            "初中/八年级/人教版初中英语-八年级上册.md",
            "初中/八年级/人教版初中英语-八年级下册.md"
        ),
        "初中|九年级" to listOf("初中/九年级/人教版初中英语-九年级全册.md"),
        "高中|必修" to listOf(
            "高中/必修/人教版高中英语-必修1.md",
            "高中/必修/人教版高中英语-必修2.md",
            "高中/必修/人教版高中英语-必修3.md",
            "高中/必修/人教版高中英语-必修4.md",
            "高中/必修/人教版高中英语-必修5.md"
        ),
        "高中|选修" to listOf(
            "高中/选修/人教版高中英语-选修6.md",
            "高中/选修/人教版高中英语-选修7.md",
            "高中/选修/人教版高中英语-选修8.md",
            "高中/选修/人教版高中英语-选修9.md",
            "高中/选修/人教版高中英语-选修10.md",
            "高中/选修/人教版高中英语-选修11.md"
        ),
        "大学|四级" to listOf("四级/四级英语词汇.md"),
        "大学|六级" to listOf("六级/六级英语词汇.md")
    )

    fun hasBook(stage: String, grade: String?): Boolean = !booksOf(stage, grade).isEmpty()

    fun isCached(ctx: Context, stage: String, grade: String?): Boolean {
        val file = fileOf(ctx, stage, grade) ?: return false
        return file.exists() && file.length() > 0
    }

    /** 读缓存；还没下载过就是空表 */
    fun load(ctx: Context, stage: String, grade: String?): Map<String, Lesson> {
        if (grade == null) return emptyMap()
        val key = "$stage|$grade"
        cache[key]?.let { return it }
        val file = fileOf(ctx, stage, grade) ?: return emptyMap()
        if (!file.exists()) return emptyMap()
        val map = runCatching { parseCache(file.readText()) }.getOrDefault(emptyMap())
        cache[key] = map
        return map
    }

    /** 后台下载并解析对应教材，回调在主线程 */
    fun download(ctx: Context, stage: String, grade: String?, onDone: (Boolean, String) -> Unit) {
        val g = grade
        if (g == null) {
            onDone(false, "先选一个具体年级，再下载教材")
            return
        }
        val paths = booksOf(stage, g)
        if (paths.isEmpty()) {
            onDone(false, "这个年级还没有对应的开源教材")
            return
        }
        val app = ctx.applicationContext
        Thread {
            val merged = LinkedHashMap<String, Lesson>()
            for (path in paths) {
                val text = runCatching { fetch(path) }.getOrNull() ?: continue
                parseMarkdown(text, merged)
            }
            val ok = merged.isNotEmpty()
            if (ok) {
                runCatching { writeCache(fileOf(app, stage, g)!!, stage, g, merged) }
                cache["$stage|$g"] = merged
            }
            val message = if (ok) "已下载 ${merged.size} 个词的教材例句" else "下载失败，检查网络后重试"
            main.post { onDone(ok, message) }
        }.start()
    }

    private fun booksOf(stage: String, grade: String?): List<String> =
        if (grade == null) emptyList() else books["$stage|$grade"].orEmpty()

    private fun fileOf(ctx: Context, stage: String, grade: String?): File? {
        if (grade == null) return null
        val dir = File(ctx.filesDir, "textbook")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "${stage}_$grade.json")
    }

    private fun fetch(path: String): String {
        val url = RAW + path.split("/").joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val request = Request.Builder().url(url).header("User-Agent", "mytv-study").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    /** md 是 7 列表格：序号 | 单词 | 英式音标 | 美式音标 | 中文 | 例句 | 例句翻译 */
    private fun parseMarkdown(text: String, out: MutableMap<String, Lesson>) {
        val word = Regex("[A-Za-z][A-Za-z\\-' ]{0,30}")
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (!line.startsWith("|")) return@forEach
            val cols = line.trim('|').split('|').map { it.trim() }
            if (cols.size < 5) return@forEach
            val en = cols[1]
            if (!word.matches(en)) return@forEach
            val ph = normPhonetic(cols[2]).ifBlank { normPhonetic(cols.getOrNull(3).orEmpty()) }
            val example = cols.getOrNull(5).orEmpty()
            val exampleCn = cols.getOrNull(6).orEmpty()
            val key = en.lowercase()
            val old = out[key]
            if (old == null || (old.example.isBlank() && example.isNotBlank())) {
                out[key] = Lesson(ph, example, exampleCn)
            }
        }
    }

    private fun normPhonetic(raw: String): String {
        val body = raw.trim().trim('[', ']').trim()
        if (body.isEmpty() || body == "-" || body == "—") return ""
        return "/$body/"
    }

    private fun writeCache(file: File, stage: String, grade: String, words: Map<String, Lesson>) {
        val arr = JSONObject()
        words.forEach { (en, lesson) ->
            arr.put(
                en,
                JSONObject()
                    .put("ph", lesson.ph)
                    .put("ex", lesson.example)
                    .put("cn", lesson.exampleCn)
            )
        }
        file.writeText(
            JSONObject()
                .put("stage", stage)
                .put("grade", grade)
                .put("source", SOURCE)
                .put("words", arr)
                .toString()
        )
    }

    private fun parseCache(text: String): Map<String, Lesson> {
        val root = JSONObject(text)
        val words = root.optJSONObject("words") ?: return emptyMap()
        val out = HashMap<String, Lesson>(words.length())
        words.keys().forEach { en ->
            val o = words.optJSONObject(en) ?: return@forEach
            out[en] = Lesson(o.optString("ph"), o.optString("ex"), o.optString("cn"))
        }
        return out
    }
}
