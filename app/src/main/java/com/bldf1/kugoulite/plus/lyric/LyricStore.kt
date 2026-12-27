package com.bldf1.kugoulite.plus.lyric

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * 本地 KRC 歌词定位。
 *
 * 酷狗把播放过的歌词缓存成外部私有目录下的
 * `<externalFilesDir>/kugou/lyrics/歌手 - 歌名-<hash>.krc`
 * （个别版本会平铺在 `kugou/` 根下、或换目录名 / 换文件名顺序）。
 * 因为我们在酷狗自己的进程里，`getExternalFilesDir` 拿到的就是这个目录，
 * 不需要任何存储权限。
 *
 * 2026-12-27（5.3.4 适配）：5.3.4 的 `GlobalEnv.y` 仍是 `getExternalFilesDir()/kugou/lyrics`，
 * 但字形/hr 可能变 —— 改成「多候选目录 + 多匹配策略」，任一条命中即用：
 *   ① 目录：external/kugou/lyrics、external/kugou、external/kugou/lyric、external/lyrics、
 *      files/kugou/lyrics、files/lyrics、/sdcard/kugou/lyrics、/sdcard/kugou
 *   ② 匹配：`歌手 - 歌名` 前缀 → 去括号的 `歌手 - 歌名` 前缀 → 去括号 `歌手 - 歌名` 松散
 *      → 编辑距离 fuzzy → 文件名含歌名（兜底）
 */
internal object LyricStore {

    private const val KRC = ".krc"

    /** 去掉标题里的括号内容：`歌名 (Live)` / `歌名（伴奏）` → `歌名` */
    private fun stripBrackets(s: String): String = s
        .replace(Regex("""[（(\[【].*?[）)\]】]"""), "")
        .trim()

    fun find(ctx: Context, artist: String?, title: String?): File? {
        val a = artist?.trim()
        val t = title?.trim()
        if (a.isNullOrEmpty() || t.isNullOrEmpty()) return null

        val files = collectKrc(ctx)
        if (files.isEmpty()) return null

        val target = sanitize("$a - $t")
        val targetNoBracket = sanitize("$a - ${stripBrackets(t)}")

        // ① `歌手 - 歌名` 前缀
        files.firstOrNull { it.first.startsWith(target) }?.let { return it.second }
        // ② 去括号后的前缀
        if (targetNoBracket != target) {
            files.firstOrNull { it.first.startsWith(targetNoBracket) }?.let { return it.second }
        }
        // ③ hasty：取文件名 '-' 前部分 + 歌名首 4 字
        val short = target.substringBefore(" - ").trim()
        val t4 = sanitize(stripBrackets(t)).take(4)
        if (short.isNotEmpty() && t4.isNotEmpty()) {
            files.firstOrNull { it.first.startsWith(short) && it.first.contains(t4) }?.let { return it.second }
        }
        // ④ 编辑距离 fuzzy（阈值与 Lyricon 官方提供器一致：相似度 >0.94 或距离 ≤1.1）
        for ((stem, file) in files) {
            val sim = similarity(target, stem)
            val dist = (1.0 - sim) * maxOf(target.length, stem.length)
            if (sim > 0.94 || dist <= 1.1) return file
            if (targetNoBracket != target) {
                val sim2 = similarity(targetNoBracket, stem)
                val dist2 = (1.0 - sim2) * maxOf(targetNoBracket.length, stem.length)
                if (sim2 > 0.94 || dist2 <= 1.1) return file
            }
        }
        // ⑤ 兜底：文件名含歌名
        val tSan = sanitize(stripBrackets(t))
        if (tSan.length >= 2) {
            files.firstOrNull { it.first.contains(tSan) }?.let { return it.second }
        }
        return null
    }

    /** 候选目录 → 每个目录里所有 .krc（stem = 去掉 `-<hash>` 与扩展名的文件名） */
    private fun collectKrc(ctx: Context): List<Pair<String, File>> {
        val out = ArrayList<Pair<String, File>>(64)
        val seen = HashSet<String>()
        for (dir in candidateDirs(ctx)) scanDir(dir, out, seen)
        // 5.3.4：Sword 壳可能把路径改到别处 ⇒ 再递归扫 app 外部目录 / filesDir（限深 3）
        try {
            ctx.getExternalFilesDir(null)?.let { scanDeep(it, 0, out, seen) }
        } catch (_: Throwable) {
        }
        try {
            scanDeep(ctx.filesDir, 0, out, seen)
        } catch (_: Throwable) {
        }
        return out
    }

    private fun scanDir(dir: File, out: MutableList<Pair<String, File>>, seen: MutableSet<String>) {
        val names = try {
            dir.list()
        } catch (_: Throwable) {
            null
        } ?: return
        for (name in names) {
            if (!name.endsWith(KRC, ignoreCase = true)) continue
            val f = File(dir, name)
            val isFile = try { f.isFile } catch (_: Throwable) { false }
            if (!isFile) continue
            if (!seen.add(f.absolutePath)) continue
            val stem = name.removeSuffix(KRC).substringBeforeLast("-").trim()
            out.add(stem to f)
        }
    }

    /** 限深扫描（跳过 cache 之类大目录），depth ≤ 3 */
    private fun scanDeep(dir: File?, depth: Int, out: MutableList<Pair<String, File>>, seen: MutableSet<String>) {
        if (dir == null || depth > 3) return
        try {
            if (!dir.isDirectory) return
            val n = dir.name.lowercase()
            if (depth > 0 && (n == "cache" || n == "code_cache" || n == "no_backup")) return
        } catch (_: Throwable) {
            return
        }
        if (depth <= 2) scanDir(dir, out, seen)
        val children = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
        for (c in children) {
            if (c.isDirectory) scanDeep(c, depth + 1, out, seen)
        }
    }

    private fun candidateDirs(ctx: Context): List<File> {
        val out = ArrayList<File>(8)
        fun add(f: File?) {
            if (f == null) return
            try {
                if (f.isDirectory && out.none { it.absolutePath == f.absolutePath }) out.add(f)
            } catch (_: Throwable) {
            }
        }
        try {
            val ext = ctx.getExternalFilesDir(null)
            if (ext != null) {
                add(File(ext, "kugou/lyrics"))
                add(File(ext, "kugou/lyric"))
                add(File(ext, "kugou"))
                add(File(ext, "lyrics"))
            }
        } catch (_: Throwable) {
        }
        try {
            val files = ctx.filesDir
            add(File(files, "kugou/lyrics"))
            add(File(files, "lyrics"))
        } catch (_: Throwable) {
        }
        try {
            val root = Environment.getExternalStorageDirectory()
            add(File(root, "kugou/lyrics"))
            add(File(root, "kugou"))
        } catch (_: Throwable) {
        }
        return out
    }

    /** 与酷狗落盘时的非法字符替换保持一致 */
    private fun sanitize(name: String): String = name
        .replace(":", "：")
        .replace("/", "／")
        .replace("\\", "＼")
        .replace("*", "×")
        .replace("?", "？")
        .replace("\"", "＂")
        .replace("|", "｜")

    /** 归一化 Levenshtein 相似度（滚动一维 DP，O(n·m) 时间 / O(m) 空间） */
    private fun similarity(s1: String, s2: String): Double {
        val a = s1.lowercase()
        val b = s2.lowercase()
        if (a == b) return 1.0
        val n = a.length
        val m = b.length
        if (n == 0 || m == 0) return 0.0
        val dp = IntArray(m + 1) { it }
        for (i in 1..n) {
            var prev = i
            var last = i - 1
            for (j in 1..m) {
                val next =
                    if (a[i - 1] == b[j - 1]) last
                    else minOf(last, prev, dp[j]) + 1
                last = dp[j]
                dp[j] = next
                prev = next
            }
        }
        return 1.0 - dp[m].toDouble() / maxOf(n, m)
    }
}
