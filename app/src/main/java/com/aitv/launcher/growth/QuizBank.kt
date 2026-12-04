package com.aitv.launcher.growth

import com.aitv.launcher.App
import org.json.JSONArray
import org.json.JSONObject
import java.util.Random

/** 一道题：题干、四个选项、正确选项下标、所属知识点 */
data class QuizQuestion(
    val q: String,
    val options: List<String>,
    val answer: Int,
    val kp: String,
    val source: String = "llm"
) {
    fun isValid(): Boolean = q.isNotBlank() && options.size >= 2 && answer in options.indices
}

/**
 * 知识挑战的题库：知识点来自 assets/quiz/curriculum.json，
 * 离线兜底题来自 assets/quiz/seed.json，数学题按年级现场生成。
 *
 * 出题优先用大模型（能按欠缺的知识点加练），离线或模型不可用时用这里的题兜底，
 * 保证电视断网也能玩起来。
 */
object QuizBank {

    val SUBJECTS = listOf("语文", "数学", "英语")

    private var curriculum: JSONObject? = null
    private var seeds: JSONObject? = null

    private fun readAsset(name: String): JSONObject? = runCatching {
        App.ctx.assets.open("quiz/$name").bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
    }.onFailure { App.logWarn("知识库读取失败 $name", it) }.getOrNull()

    @Synchronized
    fun points(grade: Int, subject: String): List<String> {
        val root = curriculum ?: readAsset("curriculum.json").also { curriculum = it } ?: return emptyList()
        val g = root.optJSONObject(grade.toString()) ?: return emptyList()
        val array = g.optJSONArray(subject) ?: return emptyList()
        return (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
    }

    /** 离线种子题：把正确选项打乱，避免孩子记住位置 */
    @Synchronized
    fun seed(grade: Int, subject: String): List<QuizQuestion> {
        val root = seeds ?: readAsset("seed.json").also { seeds = it } ?: return emptyList()
        val array = root.optJSONObject(grade.toString())?.optJSONArray(subject) ?: return emptyList()
        val random = Random(grade * 101L + subject.hashCode())
        val list = ArrayList<QuizQuestion>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val q = item.optString("q").trim()
            val ops = item.optJSONArray("o") ?: continue
            val options = (0 until ops.length()).map { ops.optString(it) }.filter { it.isNotBlank() }
            if (q.isBlank() || options.size < 2) continue
            val correct = options[0]
            val shuffled = options.shuffled(random)
            list.add(
                QuizQuestion(
                    q = q,
                    options = shuffled,
                    answer = shuffled.indexOf(correct),
                    kp = item.optString("kp", points(grade, subject).firstOrNull().orEmpty()),
                    source = "seed"
                )
            )
        }
        return list
    }

    /**
     * 数学题现场生成：按年级出对应难度的计算题。
     * 离线时语文英语靠种子题库，数学靠这里，永远不会没题。
     */
    fun math(grade: Int, count: Int): List<QuizQuestion> {
        val random = Random()
        val list = ArrayList<QuizQuestion>()
        repeat(count) {
            val (text, value, kp) = when (grade) {
                1 -> {
                    if (random.nextBoolean()) {
                        val a = random.nextInt(10) + 1
                        val b = random.nextInt(20 - a) + 1
                        Triple("$a 加 $b 等于多少？", (a + b).toDouble(), "20以内加减法")
                    } else {
                        val a = random.nextInt(15) + 5
                        val b = random.nextInt(a) + 1
                        Triple("$a 减 $b 等于多少？", (a - b).toDouble(), "20以内加减法")
                    }
                }
                2 -> {
                    when (random.nextInt(3)) {
                        0 -> {
                            val a = random.nextInt(50) + 20
                            val b = random.nextInt(30) + 1
                            Triple("$a 加 $b 等于多少？", (a + b).toDouble(), "100以内加减法")
                        }
                        1 -> {
                            val a = random.nextInt(60) + 40
                            val b = random.nextInt(20) + 1
                            Triple("$a 减 $b 等于多少？", (a - b).toDouble(), "100以内加减法")
                        }
                        else -> {
                            val a = random.nextInt(8) + 2
                            val b = random.nextInt(8) + 2
                            Triple("$a 乘 $b 等于多少？", (a * b).toDouble(), "乘法口诀")
                        }
                    }
                }
                3 -> {
                    if (random.nextBoolean()) {
                        val a = random.nextInt(80) + 12
                        val b = random.nextInt(8) + 2
                        Triple("$a 乘 $b 等于多少？", (a * b).toDouble(), "两位数乘一位数")
                    } else {
                        val b = random.nextInt(8) + 2
                        val q = random.nextInt(60) + 10
                        Triple("${b * q} 除以 $b 等于多少？", q.toDouble(), "除数是一位数的除法")
                    }
                }
                4 -> {
                    when (random.nextInt(2)) {
                        0 -> {
                            val a = random.nextInt(700) + 120
                            val b = random.nextInt(80) + 12
                            Triple("$a 乘 $b 等于多少？", (a * b).toDouble(), "三位数乘两位数")
                        }
                        else -> {
                            val a = random.nextInt(40) + 6
                            val b = random.nextInt(60) + 11
                            Triple("$a 乘 $b 加 ${a + b} 等于多少？", (a * b + a + b).toDouble(), "四则运算")
                        }
                    }
                }
                5 -> {
                    val a = (random.nextInt(90) + 10) / 10.0
                    val b = (random.nextInt(90) + 10) / 10.0
                    if (random.nextBoolean()) {
                        Triple("${fmt(a)} 加 ${fmt(b)} 等于多少？", round1(a + b), "小数乘除")
                    } else {
                        val big = maxOf(a, b)
                        val small = minOf(a, b)
                        Triple("${fmt(big)} 减 ${fmt(small)} 等于多少？", round1(big - small), "小数乘除")
                    }
                }
                6 -> {
                    if (random.nextBoolean()) {
                        val p = listOf(10, 20, 25, 40, 50, 75)[random.nextInt(6)]
                        val n = (random.nextInt(9) + 2) * 10
                        Triple("$n 的 $p% 是多少？", (n * p / 100.0), "百分数")
                    } else {
                        val a = random.nextInt(20) + 2
                        val b = random.nextInt(20) + 2
                        Triple("$a 乘 $b 等于多少？", (a * b).toDouble(), "统计图")
                    }
                }
                else -> {
                    // 初中：整数运算 + 一元一次方程
                    if (random.nextBoolean()) {
                        val a = random.nextInt(9) - 4
                        val b = random.nextInt(12) + 2
                        Triple("$a 加 $b 等于多少？", (a + b).toDouble(), "有理数")
                    } else {
                        val k = random.nextInt(6) + 2
                        val x = random.nextInt(9) + 2
                        val b = random.nextInt(15) + 1
                        Triple("方程 ${k}x + $b = ${k * x + b} 的解是？", x.toDouble(), "一元一次方程")
                    }
                }
            }
            val correct = trimNumber(value)
            val options = distractors(correct, random)
            list.add(
                QuizQuestion(
                    q = text,
                    options = options,
                    answer = options.indexOf(correct),
                    kp = kp,
                    source = "math"
                )
            )
        }
        return list
    }

    private fun fmt(v: Double): String = trimNumber(v)

    private fun round1(v: Double): Double = Math.round(v * 10.0) / 10.0

    private fun trimNumber(v: Double): String =
        if (Math.abs(v - Math.round(v)) < 1e-6) Math.round(v).toString() else String.format("%.1f", v)

    /** 三个干扰项：正确值附近但不相等的数 */
    private fun distractors(correct: String, random: Random): List<String> {
        val value = correct.toDoubleOrNull() ?: 0.0
        val isDecimal = correct.contains(".")
        val pool = LinkedHashSet<String>()
        var guard = 0
        while (pool.size < 3 && guard++ < 60) {
            val delta = when (random.nextInt(4)) {
                0 -> 1.0
                1 -> -1.0
                2 -> if (random.nextBoolean()) 10.0 else -10.0
                else -> if (random.nextBoolean()) 2.0 else -2.0
            }
            val v = value + delta
            if (v < 0) continue
            val text = if (isDecimal) String.format("%.1f", v) else Math.round(v).toString()
            if (text != correct) pool.add(text)
        }
        val options = ArrayList<String>(pool)
        while (options.size < 3) options.add((value + options.size + 1).toInt().toString())
        options.add(correct)
        options.shuffle(random)
        return options
    }
}
