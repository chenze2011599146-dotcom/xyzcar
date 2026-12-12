package com.ryan.xyzcar.data

import kotlinx.serialization.Serializable

/**
 * 「接下来听什么」的来源。
 *
 * 点某一集播放时，把它所在列表的顺序一起记下来：这就是播放上下文。
 * 它和「播放列表（queue）」是两件不同的事：
 * - queue 是用户显式排的，优先播，播完出队；
 * - context 只是当前这一串的进度锚点，播完自动接下一集，不占用户的队列。
 *
 * 所以「进节目点一集」不需要把整册塞进 queue，也不会再出现「播完就没了」。
 * 顺序就是界面上看到的顺序（从新到旧 / 从旧到新），用户翻过顺序，下一集也跟着那个顺序走。
 */
@Serializable
data class PlayContext(
    val pid: String,
    val title: String = "",
    /** 播放顺序，已去重、已 lite()，最多 [MAX_ITEMS] 条 */
    val items: List<Episode> = emptyList(),
    val savedAt: Long = System.currentTimeMillis(),
) {
    fun indexOf(eid: String): Int = items.indexOfFirst { it.eid == eid }

    /** [eid] 之后第一集还能听的；到末尾 / 不在上下文里返回 null */
    fun nextAfter(eid: String): Episode? {
        val i = indexOf(eid)
        if (i < 0 || i + 1 >= items.size) return null
        return items.subList(i + 1, items.size).firstOrNull { it.playableNext() }
    }

    /** 后面还有几集能听，用来显示「还有 n 集」 */
    fun upcomingAfter(eid: String): Int {
        val i = indexOf(eid)
        if (i < 0 || i + 1 >= items.size) return 0
        return items.subList(i + 1, items.size).count { it.playableNext() }
    }

    companion object {
        /** 一集约 200–300 字节，200 条 ≈ 50 KB，够长又不会把 prefs 撑爆 */
        const val MAX_ITEMS = 200
    }
}

/** 付费集放不了；已经听完的跳过（最后 30 秒算听完，见 [isTodo]） */
private fun Episode.playableNext(): Boolean = !paid && isTodo()
