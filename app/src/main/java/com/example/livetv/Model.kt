package com.example.livetv

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 一条原始源（来自订阅列表的一行） */
data class Raw(val name: String, val group: String, val logo: String, val url: String)

/** 合并后的频道：同名频道的多个源放在一起，用于自动换源 */
class Channel(val key: String, val name: String, val group: String) {
    val sources = ArrayList<String>()
}

object Lists {
    private val cctv = Regex("""^CCTV[-_]?(\d{1,2}\+?)(?![\dA-Z])""")

    private fun normName(n: String): String =
        n.uppercase()
            .replace(Regex("""[\s\u3000]+"""), "")
            .replace(Regex("超高清|高清|标清|FHD|UHD|HD|SD"), "")
            .replace(Regex("""[\[\]()（）【】]"""), "")

    fun key(r: Raw): String {
        val n = normName(r.name)
        val m = cctv.find(n)
        return if (m != null) "CCTV-" + m.groupValues[1] else r.group + "|" + n
    }

    /** 忽略大小写、空格和连字符，方便按名称查找（CCTV5 能找到 CCTV-5） */
    fun squash(s: String): String = s.uppercase().replace(Regex("""[\s\-_]+"""), "")

    fun search(pool: List<Channel>, query: String): List<Channel> {
        val q = squash(query)
        if (q.isEmpty()) return emptyList()
        return pool.filter { squash(it.name).contains(q) || squash(it.key).contains(q) }
    }

    fun merge(list: List<Raw>): List<Channel> {
        val map = LinkedHashMap<String, Channel>()
        for (r in list) {
            val k = key(r)
            val ch = map.getOrPut(k) { Channel(k, r.name, r.group) }
            if (!ch.sources.contains(r.url)) ch.sources.add(r.url)
        }
        return map.values.toList()
    }

    private fun attr(line: String, name: String): String {
        val m = Regex(name + "=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(line)
        return if (m != null) m.groupValues[1] else ""
    }

    /** 支持 M3U / M3U8，以及“名称,地址”和“分组,#genre#”的文本格式 */
    fun parse(text: String): List<Raw> {
        val out = ArrayList<Raw>()
        val seen = HashSet<String>()
        var name = ""
        var grp = ""
        var logo = ""
        var hasMeta = false
        var genre = "未分组"

        fun add(n: String, u: String, g: String, lg: String) {
            val okUrl = u.startsWith("http://", true) || u.startsWith("https://", true)
            if (!okUrl || g.contains("更新时间") || !seen.add(u)) return
            out.add(Raw(if (n.isBlank()) u else n.trim(), if (g.isBlank()) "未分组" else g, lg, u))
        }

        for (raw in text.lines()) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            if (l.startsWith("#EXTINF")) {
                name = l.substringAfterLast(",").trim()
                if (name.isEmpty()) name = attr(l, "tvg-name")
                grp = attr(l, "group-title")
                logo = attr(l, "tvg-logo")
                hasMeta = true
            } else if (l.startsWith("#")) {
                continue
            } else if (l.startsWith("http://", true) || l.startsWith("https://", true)) {
                if (hasMeta) add(name, l, grp, logo) else add(l, l, genre, "")
                hasMeta = false
            } else {
                val i = l.indexOf(',')
                if (i > 0) {
                    val a = l.substring(0, i).trim()
                    val b = l.substring(i + 1).trim()
                    if (b.contains("#genre#", true)) genre = a else add(a, b, genre, "")
                }
            }
        }
        return out
    }
}

/** 节目单里的一个节目（时间为毫秒时间戳） */
class Prog(val title: String, val start: Long, val end: Long)

object Epg {
    private val china: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    /** 频道 key（如 CCTV-5、CCTV-5+）对应央视网节目单接口里的频道 id；非央视频道返回 null */
    fun channelId(key: String): String? {
        if (key == "CCTV-5+") return "cctv5plus"
        if (key == "CCTV-9") return "cctvjilu"
        val m = Regex("""^CCTV-(\d{1,2})$""").find(key) ?: return null
        return "cctv" + m.groupValues[1]
    }

    private fun fmt(pattern: String, ms: Long): String {
        val f = SimpleDateFormat(pattern, Locale.CHINA)
        f.timeZone = china
        return f.format(Date(ms))
    }

    /** 北京时间的日期（yyyyMMdd），offsetDays 为相对今天的天数 */
    fun dateStr(nowMs: Long, offsetDays: Int = 0): String = fmt("yyyyMMdd", nowMs + offsetDays * 86400000L)

    fun dateLabel(nowMs: Long, offsetDays: Int = 0): String = fmt("M月d日", nowMs + offsetDays * 86400000L)

    fun timeStr(ms: Long): String = fmt("HH:mm", ms)

    fun currentIndex(list: List<Prog>, nowMs: Long): Int = list.indexOfFirst { nowMs >= it.start && nowMs < it.end }

    fun current(list: List<Prog>, nowMs: Long): Prog? = list.getOrNull(currentIndex(list, nowMs))
}
