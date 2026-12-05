package com.aitv.launcher.growth

import android.os.Handler
import android.os.Looper
import android.widget.TextView
import kotlin.random.Random

/**
 * 常见的背单词方法，一句话讲清怎么做。
 *
 * 萌宠家园和开心农场里各放一份，用 [Player] 随机轮播，孩子陪着宠物的时候顺带看一眼，
 * 不打断当前操作（纯展示，不抢焦点）。
 */
object WordTips {

    data class Tip(val title: String, val detail: String)

    val ALL: List<Tip> = listOf(
        Tip("间隔重复", "今天背的词，隔 1、2、4、7、15 天各回看一遍，比一次背 50 遍牢"),
        Tip("睡前过一遍", "睡前 10 分钟看新词，睡觉时大脑会帮你把这些词存下来"),
        Tip("早上回想", "起床用 5 分钟回想昨晚的词，想不起来的做记号，晚上重点看"),
        Tip("词根词缀", "记 port＝搬：import、export、transport 一串一起拿下"),
        Tip("语境例句", "每个词配一句短句，别只背孤零零的中文意思"),
        Tip("图像联想", "把词想成一幅画，抽象词给它配个具体场景"),
        Tip("谐音救急", "只给特别难记的词用谐音，整张表都谐音反而记混"),
        Tip("分类词群", "按主题记：天气、食物、身体，用的时候整组调出来"),
        Tip("听说跟读", "跟着音频读三遍，发音对了，拼写也更容易记"),
        Tip("遮中文默写", "盖住中文写英文，写错的直接进错词本，下次先练它"),
        Tip("闪卡自测", "会的词少看、错的词多看，别所有词平均用力"),
        Tip("造句输出", "用新词造一句跟自己有关的句子，用过的词才真的是你的"),
        Tip("词块搭配", "记 a heavy rain、take a shower 这样的搭配，别单记 rain"),
        Tip("拆音节", "长词按音节拆开读：com-pu-ter，边读边拼"),
        Tip("首字母回忆", "复习时只看首字母，先自己想全词，比直接看答案有效"),
        Tip("影视与歌曲", "剧里、歌里听到的词顺手记下来，这类词印象最深"),
        Tip("错词优先", "每次先过错词本，已经会的词别重复花时间"),
        Tip("每天少量", "一天 10 个新词 + 复习旧词，比周末一次突击一整天有效")
    )

    fun random(except: String? = null): Tip {
        if (ALL.size <= 1) return ALL.first()
        var tip = ALL[Random.nextInt(ALL.size)]
        var guard = 0
        while (tip.title == except && guard++ < 8) {
            tip = ALL[Random.nextInt(ALL.size)]
        }
        return tip
    }

    fun textOf(tip: Tip): String = "${tip.title} · ${tip.detail}"

    /** 每 [intervalMs] 换一条，[start] 立即播一条；页面 onPause 时一定要 [stop] */
    class Player(
        private val view: TextView,
        private val intervalMs: Long = 18_000L
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private var current: String? = null

        private val tick = object : Runnable {
            override fun run() {
                val tip = random(current)
                current = tip.title
                view.text = textOf(tip)
                handler.postDelayed(this, intervalMs)
            }
        }

        fun start() {
            stop()
            handler.post(tick)
        }

        fun stop() {
            handler.removeCallbacks(tick)
        }
    }
}
