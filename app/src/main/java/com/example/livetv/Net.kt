package com.example.livetv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

object Net {
    const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /**
     * 取一个地址（手动跟随重定向，含 http→https），最多读 max 字节。
     * 状态码 >= 400 返回 null。stopIfNotPlaylist=true 时，开头不是 #EXTM3U 就只读第一块（用于判断直播流）。
     */
    fun get(
        target: String,
        max: Int,
        range: String? = null,
        timeoutMs: Int = 8000,
        stopIfNotPlaylist: Boolean = false
    ): Pair<String, ByteArray>? {
        var url = target
        for (hop in 0..5) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Accept", "*/*")
                if (range != null) conn.setRequestProperty("Range", range)
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    url = URL(URL(url), loc).toString()
                    continue
                }
                if (code >= 400) return null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                conn.inputStream.use { ins ->
                    while (out.size() < max) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (stopIfNotPlaylist && !startsWithPlaylist(out.toByteArray())) break
                    }
                }
                return Pair(url, out.toByteArray())
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun startsWithPlaylist(b: ByteArray): Boolean {
        if (b.size < 7) return true // 还不够判断，继续读
        return String(b, 0, 7, Charsets.ISO_8859_1) == "#EXTM3U"
    }

    fun text(url: String): String {
        val r = get(url, 20 * 1024 * 1024, null, 15000)
            ?: throw IOException("无法读取（HTTP 错误或被拒绝）")
        return String(r.second, Charsets.UTF_8)
    }

    private fun resolve(base: String, ref: String): String = URL(URL(base), ref).toString()

    /** 是不是视频数据：MPEG-TS（0x47 每 188 字节）、fMP4、带 ID3 的音频 */
    fun looksMedia(b: ByteArray): Boolean {
        val sync = 0x47.toByte()
        if (b.size >= 189 && b[0] == sync && b[188] == sync) return true
        if (b.isNotEmpty() && b.size < 189 && b[0] == sync) return true
        val head = String(b, 0, minOf(b.size, 16), Charsets.ISO_8859_1)
        if (Regex("ftyp|styp|moof|sidx").containsMatchIn(head)) return true
        if (head.startsWith("ID3")) return true
        val lim = minOf(b.size, 1200)
        var i = 0
        while (i + 376 < lim) {
            if (b[i] == sync && b[i + 188] == sync && b[i + 376] == sync) return true
            i++
        }
        return false
    }

    /** 真实取流验证：读播放列表，再取第一个分片的前几 KB，确认是视频数据 */
    fun probe(url: String): Boolean = try {
        probeOnce(url, 0)
    } catch (e: Exception) {
        false
    }

    private fun probeOnce(u: String, depth: Int): Boolean {
        if (depth > 4) return false
        val r = get(u, 1024 * 1024, null, 8000, true) ?: return false
        val url = r.first
        val buf = r.second
        if (buf.isEmpty()) return false
        if (buf.size >= 7 && String(buf, 0, 7, Charsets.ISO_8859_1) == "#EXTM3U") {
            val body = String(buf, Charsets.UTF_8)
            val lines = body.lines().map { it.trim() }
            if (body.contains("#EXT-X-STREAM-INF")) {
                val i = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
                val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return false
                return probeOnce(resolve(url, uri), depth + 1)
            }
            val seg = lines.firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return false
            val enc = Regex("#EXT-X-KEY:[^\\n]*METHOD=(?!NONE)").containsMatchIn(body)
            return probeSegment(resolve(url, seg), enc, depth + 1)
        }
        return looksMedia(buf)
    }

    private fun probeSegment(u: String, enc: Boolean, depth: Int): Boolean {
        var r = get(u, 4096, "bytes=0-4095")
        if (r == null) r = get(u, 4096)
        if (r == null) return false
        val url = r.first
        val buf = r.second
        if (buf.size < 16) return false
        if (String(buf, 0, 7, Charsets.ISO_8859_1) == "#EXTM3U") return probeOnce(url, depth + 1)
        if (enc) return true
        return looksMedia(buf)
    }

    /** 取央视网公开的节目单接口。失败返回空列表。 */
    fun epg(id: String, date: String): List<Prog> {
        val q = "api.cntv.cn/epg/epginfo?serviceId=tvcctv&c=$id&d=$date"
        for (scheme in listOf("https://", "http://")) {
            try {
                val conn = URL(scheme + q).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 8000
                    conn.readTimeout = 8000
                    conn.setRequestProperty("User-Agent", UA)
                    conn.setRequestProperty("Referer", "http://tv.cntv.cn/epg")
                    if (conn.responseCode >= 400) continue
                    val body = conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
                    val list = parseEpg(body, id)
                    if (list.isNotEmpty()) return list
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                // 换下一个协议
            }
        }
        return emptyList()
    }

    private fun parseEpg(body: String, id: String): List<Prog> {
        val root = JSONObject(body)
        var ch: JSONObject? = root.optJSONObject(id)
        if (ch == null) {
            val keys = root.keys()
            while (keys.hasNext()) {
                val o = root.optJSONObject(keys.next())
                if (o != null && o.has("program")) {
                    ch = o
                    break
                }
            }
        }
        val arr = ch?.optJSONArray("program") ?: return emptyList()
        val out = ArrayList<Prog>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("t", o.optString("title", "")).trim()
            val st = o.optString("st", "0").toLongOrNull() ?: 0L
            var et = o.optString("et", "0").toLongOrNull() ?: 0L
            if (title.isEmpty() || st <= 0L) continue
            if (et <= st) et = st + o.optLong("duration", 0L)
            out.add(Prog(title, st * 1000, et * 1000))
        }
        out.sortBy { it.start }
        return out
    }
}
