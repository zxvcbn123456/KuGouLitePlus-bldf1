package com.bldf1.kugoulite.plus

import android.content.res.Resources
import android.os.SystemClock
import android.view.View
import java.lang.reflect.Modifier

/**
 * 自适应适配层（v1.4.0）。
 *
 * 背景：酷狗每个版本都会把资源 id 重新编号 / 换混淆名。
 * 5.3.4 → 5.3.5：底栏整棵树从 fx4/fm2/fm1/fm3/atl/fly 变成 fx9/fm7/fm6/fm8/ath/fm3，
 * 旧 id 在 5.3.5 表里还指向**别的控件**（不是 0）⇒ 写死的 id 名一升级就静默误伤。
 *
 * 宿主的语义名没有变：它把自己的 R 类字段名保留成语义名
 * （nl.i.common_young_bar_bottom_container = 0x7f0a0848 这种），只是 arsc 里的短名换了。
 * 所以这里做一层「语义解析」：
 *
 *   ① 启动时反射宿主的 R 类（nl.i / com.kugou.common.R$id）拿「语义名 → 当前版本 id」表；
 *   ② 模块代码里写死的 5.3.4 混淆名，先按 [LEGACY_TO_SEM] 换成语义名，再查当前版本的 id
 *      （idOf）；查不到才退回 resources.getIdentifier(legacyName)；
 *   ③ 反向：拿到一个 View 的 id，先用「当前版本 id → 语义名 → 5.3.4 混淆名」归一化（nameOf），
 *      于是 UiCleaner / FloatingTabBar 里所有 `resourceName(v) == "dl4"` 这类比较
 *      在 5.3.5 及以后仍然命中（比较的是同一套 5.3.4 命名空间）。
 *
 * 换版本只改一张表（LEGACY_TO_SEM），或什么都不改——语义名不变就不用动。
 *
 * 日志前缀 `autoadapt:`，走 ModuleLog（/data/data/.../files/kugou_vip_module.log）。
 */
object AutoAdapt {

    /**
     * 5.3.4 混淆名 → 宿主语义名（宿主 R 类字段名，跨版本稳定）。
     *
     * 数据来源：5.3.4 的 nl.i（11710 个 id→语义名）与 aapt2 dump resources 的
     * 短名表逐条对齐。只有真被代码当 id 用的项才收进来。
     *
     * ⚠️ ajd：bldf1 原代码 STACK_ID="ajd" 注释说是 FragmentStackView，但 5.3.4 的
     * nl.i 里 ajd(0x7f0a06d2) 的语义是 comm_apply_friend_layout（申请好友布局），
     * 真正的 FragmentStackView 语义是 comm_framework_pager（5.3.4 = ak2 = 0x7f0a06eb，
     * 5.3.5 同为 ak2）⇒ 这里按语义修正到 comm_framework_pager。
     */
    private val LEGACY_TO_SEM: Map<String, String> = mapOf(
        "ajd" to "comm_framework_pager",
        "at5" to "common_title_count_text_header_view",
        "at6" to "common_title_count_text_layout",
        "atl" to "common_young_bar_bottom_container",
        "atm" to "common_young_bar_discovery_home",
        "ato" to "common_young_bar_discovery_home_indicator",
        "atp" to "common_young_bar_discovery_mine",
        "atr" to "common_young_bar_discovery_mine_indicator",
        "ats" to "common_young_bar_mine_guide_text",
        "att" to "common_young_bar_mine_icon_count",
        "atu" to "common_young_bar_mine_icon_count_layout",
        "atv" to "common_young_bar_mine_icon_guide_layout",
        "atw" to "common_young_bar_mine_icon_image",
        "av7" to "content_description_view",
        "b5w" to "disc_iv",
        "b6b" to "discovery_card_artist_name",
        "b6d" to "discovery_card_cover",
        "b72" to "discovery_card_title",
        "b7g" to "discovery_radio_cover_v5",
        "b85" to "discovery_recycler_view",
        "bt2" to "free_mode_layout_container",
        "c6u" to "imgKgMusicCirclePlayState",
        "c6x" to "imgNavigationUserInfoMsg",
        "c70" to "imgUserMsgCount",
        "c71" to "imgUserVip",
        "c72" to "imgUserVip_layout",
        "dgt" to "kg_listen_free_button",
        "dk5" to "kg_month",
        "dk_" to "kg_msg_comment_favor_pic",
        "dka" to "kg_msg_comment_favor_pic_2",
        "dkc" to "kg_msg_comment_item_layout",
        "dl3" to "kg_music_b_button",
        "dl4" to "kg_music_c_button",
        "dlw" to "kg_music_dialog_listen",
        "dqy" to "kg_player_channel_layout",
        "dt7" to "kg_player_overlay_observer",
        "dup" to "kg_player_song_fav_iv",
        "duq" to "kg_player_song_fav_webp",
        "dvr" to "kg_player_song_menu_layout",
        "elq" to "lav_cd_bg",
        "f73" to "main_search_btn",
        "f75" to "main_setting_red_point",
        "flw" to "navigation_bar_albumart",
        "fly" to "navigation_bar_albumart_layout",
        "fm1" to "navigation_bar_clickable_bg",
        "fm2" to "navigation_bar_clickable_bg_container",
        "fm3" to "navigation_bar_clickable_bg_content",
        "fm4" to "navigation_bar_clickable_bg_shadow",
        "fx4" to "playbar_mainlayout",
        "gw9" to "search_main_banner_indicator",
        "gw_" to "search_main_banner_layout",
        "gwg" to "search_main_channel_layout",
        "irs" to "txtUserMsgCount",
        "iss" to "ugc_singer_select_header_bg",
        "isv" to "ugc_singer_select_list_header_layout",
        "iva" to "userMainLayout",
        "ivb" to "userMainLayout_bg_wrapper",
        "ivc" to "userMainLayout_func_content",
        "iwg" to "user_center_task_container",
        "iwh" to "user_center_vip_tip_container",
        "ixp" to "user_invite_friend_new_ui_container",
        "ixq" to "user_invite_friend_win_vip",
        "ixr" to "user_invite_friend_win_vip_new",
        "iy1" to "user_medal_entry_layout",
        "izb" to "user_vip_symbol",
    )

    private val SEM_TO_LEGACY: Map<String, String> =
        LEGACY_TO_SEM.entries.associate { (k, v) -> v to k }

    /** 只收这 66 个语义（不把宿主 1.2 万个 id 全塞进内存） */
    private val WANTED: Set<String> = LEGACY_TO_SEM.values.toSet()

    /** 自检清单：语义名 → 中文说明（不写死版本值，只验证「解析到了」） */
    private val CHECK_LIST: List<Pair<String, String>> = listOf(
        "playbar_mainlayout" to "底栏根",
        "navigation_bar_clickable_bg_container" to "胶囊底板",
        "navigation_bar_clickable_bg" to "HnVisualEffect",
        "navigation_bar_clickable_bg_content" to "实心底",
        "navigation_bar_albumart_layout" to "播放球",
        "common_young_bar_bottom_container" to "tab区",
        "common_young_bar_discovery_home" to "发现tab",
        "common_young_bar_discovery_mine" to "我的tab",
        "discovery_recycler_view" to "发现页feed",
        "userMainLayout_bg_wrapper" to "我的页白卡底",
        "comm_framework_pager" to "FragmentStack",
        "kg_music_c_button" to "发现页免字入口",
        "kg_music_b_button" to "我的页赚钱入口",
        "kg_listen_free_button" to "我的页免图标",
    )

    @Volatile
    private var classLoader: ClassLoader? = null

    @Volatile
    private var built = false

    private val semToId = HashMap<String, Int>(128)
    private val idToSem = HashMap<Int, String>(128)
    private val missedLegacy = LinkedHashSet<String>()

    /** MainHook.onPackageLoaded 里最先调（拿到宿主 ClassLoader） */
    @JvmStatic
    fun init(cl: ClassLoader) {
        classLoader = cl
        ensureBuilt()
    }

    // ---------------------------------------------------------------- 正向：名字 → id

    /**
     * 5.3.4 混淆名（或直接给语义名）→ 当前版本的资源 id。
     * 解析不到才退回 resources.getIdentifier(legacy)。
     */
    @JvmStatic
    fun idOf(res: Resources?, pkg: String, legacy: String): Int {
        ensureBuilt()
        val sem = LEGACY_TO_SEM[legacy] ?: legacy
        val v = semToId[sem]
        if (v != null && v != 0) return v
        synchronized(missedLegacy) { missedLegacy.add(legacy) }
        return try {
            res?.getIdentifier(legacy, "id", pkg) ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    /** 语义名是否解析到了（不记 miss） */
    @JvmStatic
    fun has(semantic: String): Boolean {
        ensureBuilt()
        return semToId.containsKey(semantic)
    }

    @JvmStatic
    fun idCount(): Int {
        ensureBuilt()
        return semToId.size
    }

    // ---------------------------------------------------------------- 反向：id → 归一化名

    /**
     * 当前版本 id → 归一化名（5.3.4 混淆名）。
     * 不在表里的 id 原样返回 getResourceEntryName 的结果。
     */
    @JvmStatic
    fun nameOf(res: Resources?, id: Int): String? {
        ensureBuilt()
        val sem = idToSem[id]
        if (sem != null) {
            val legacy = SEM_TO_LEGACY[sem]
            if (legacy != null) return legacy
            return sem
        }
        return try {
            res?.getResourceEntryName(id)
        } catch (_: Throwable) {
            null
        }
    }

    /** 等价写法：给一个 View，拿归一化名（同 UiCleaner.resourceName 的返回值） */
    @JvmStatic
    fun nameOf(v: View?): String? {
        if (v == null || v.id == View.NO_ID) return null
        return nameOf(v.resources, v.id)
    }

    // ---------------------------------------------------------------- 建表

    private fun ensureBuilt() {
        if (built) return
        synchronized(this) {
            if (built) return
            val t0 = SystemClock.uptimeMillis()
            val cl = classLoader ?: AutoAdapt::class.java.classLoader
            var total = 0
            // 候选 R 类：先固定名（5.3.4/5.3.5 实测 nl.i + com.kugou.common.R$id）
            val cands = LinkedHashSet<String>()
            cands.add("nl.i")
            cands.add("com.kugou.common.R\$id")
            for (cn in cands) {
                try {
                    val c = Class.forName(cn, false, cl)
                    var n = 0
                    for (f in c.declaredFields) {
                        if (!Modifier.isStatic(f.modifiers)) continue
                        if (f.type != Int::class.javaPrimitiveType) continue
                        val nm = f.name
                        if (nm !in WANTED) continue
                        try {
                            f.isAccessible = true
                            val v = f.getInt(null)
                            if (v != 0) {
                                if (!semToId.containsKey(nm)) semToId[nm] = v
                                if (!idToSem.containsKey(v)) idToSem[v] = nm
                                n++
                            }
                        } catch (_: Throwable) {
                        }
                    }
                    total += n
                    ModuleLog.log("autoadapt: 反射 $cn 命中语义字段=$n")
                } catch (_: Throwable) {
                    // 候选类不存在属正常（换版本/换混淆名），静默跳过
                }
            }
            // 固定名一个都没解析到 → 宿主把 R 类名也换了：扫宿主 dex 的字段名反查类名（慢，只在失败时跑）
            if (total == 0) {
                try {
                    val found = findRClassByDex(cl)
                    if (found != null) {
                        ModuleLog.log("autoadapt: dex 字段名反查 R 类 = $found")
                        total += reflectInto(found, cl)
                    }
                } catch (t: Throwable) {
                    ModuleLog.log("autoadapt: dex 反查 R 类失败: $t")
                }
            }
            built = true
            ModuleLog.log(
                "autoadapt: 语义 id 表=" + semToId.size + " 项（宿主 R 类反射，用时 " +
                    (SystemClock.uptimeMillis() - t0) + "ms）"
            )
            selfCheck(total)
        }
    }

    /** 把某个 R 类的语义字段反射进表（返回命中数） */
    private fun reflectInto(cn: String, cl: ClassLoader): Int {
        var n = 0
        try {
            val c = Class.forName(cn, false, cl)
            for (f in c.declaredFields) {
                if (!Modifier.isStatic(f.modifiers)) continue
                if (f.type != Int::class.javaPrimitiveType) continue
                val nm = f.name
                if (nm !in WANTED) continue
                try {
                    f.isAccessible = true
                    val v = f.getInt(null)
                    if (v != 0) {
                        if (!semToId.containsKey(nm)) semToId[nm] = v
                        if (!idToSem.containsKey(v)) idToSem[v] = nm
                        n++
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
        return n
    }

    private fun selfCheck(total: Int) {
        var pass = 0
        val miss = StringBuilder()
        for ((sem, label) in CHECK_LIST) {
            val v = semToId[sem]
            if (v != null && v != 0) {
                pass++
            } else {
                miss.append('|').append(label).append('=').append(sem).append('|')
            }
        }
        ModuleLog.log("autoadapt: 自检 $pass/${CHECK_LIST.size}" +
            if (pass == CHECK_LIST.size) " 全部通过" else " 未命中 $miss")
        if (total == 0) {
            ModuleLog.log("autoadapt: ⚠️ 宿主 R 类一个语义字段都没解析到（类名可能已变），全部走 5.3.4 旧 id fallback")
        }
    }

    /** 启动后打一行：哪些 5.3.4 旧名没解析到（说明该语义在宿主里改名/删除） */
    @JvmStatic
    fun reportMisses() {
        val s: String
        synchronized(missedLegacy) {
            if (missedLegacy.isEmpty()) {
                ModuleLog.log("autoadapt: 全部语义 id 命中（无 fallback）")
                return
            }
            s = missedLegacy.joinToString("|", "|", "|")
        }
        ModuleLog.log("autoadapt: 未命中(走 fallback) $s")
    }

    /** 调试：当前版本某语义对应的 id（拿不到 0） */
    @JvmStatic
    fun rawId(semantic: String): Int {
        ensureBuilt()
        return semToId[semantic] ?: 0
    }

    // ---------------------------------------------------------------- dex 反查 R 类

    /**
     * 宿主 dex 扫字段名反查「语义 id 表」的类名（不依赖固定名 nl.i）。
     *
     * 原理：语义名（common_young_bar_bottom_container 等）在 dex 的 string 池里，
     * 只要找 field_ids 里 name_idx == 该串 的项，就能拿到它所属类的类型描述符。
     * 只需读 APK 里的 classes*.dex，纯字节解析，不需要 DexKit / 反射枚举类。
     */
    private fun findRClassByDex(cl: ClassLoader): String? {
        val apk = hostApkPath(cl) ?: return null
        val zf = java.util.zip.ZipFile(apk)
        try {
            val probe = "common_young_bar_bottom_container"
            val entries = zf.entries().asSequence().filter {
                it.name.startsWith("classes") && it.name.endsWith(".dex")
            }.toList()
            for (e in entries) {
                val b = zf.getInputStream(e).use { it.readBytes() }
                val r = scanDexForField(b, probe)
                if (r != null) return r
            }
        } finally {
            try { zf.close() } catch (_: Throwable) {}
        }
        return null
    }

    private fun hostApkPath(cl: ClassLoader): String? {
        try {
            // 宿主 ApplicationInfo.sourceDir 拿不到就直接从 /proc 里找
            val ai = Class.forName("android.app.ActivityThread", false, cl)
                .getDeclaredMethod("currentApplicationInfo").invoke(null)
            if (ai != null) {
                val f = ai.javaClass.getField("sourceDir")
                val p = f.get(ai) as? String
                if (p != null && p.isNotEmpty()) return p
            }
        } catch (_: Throwable) {
        }
        return null
    }

    /** 在单个 dex 里找「字段名 = name」的字段所属类（返回 Java 类名，如 nl.i） */
    private fun scanDexForField(dex: ByteArray, name: String): String? {
        if (dex.size < 0x70) return null
        val strSize = le32(dex, 0x38)
        val strOff = le32(dex, 0x3c)
        val fldSize = le32(dex, 0x50)
        val fldOff = le32(dex, 0x54)
        if (strSize <= 0 || strOff <= 0 || fldSize <= 0 || fldOff <= 0) return null
        var hit = -1
        for (i in 0 until strSize) {
            val off = le32(dex, strOff + i * 4)
            if (off <= 0 || off >= dex.size) continue
            var p = off
            // uleb128 长度
            var len = 0
            var shift = 0
            while (p < dex.size) {
                val v = dex[p].toInt() and 0xff
                p++
                len = len or ((v and 0x7f) shl shift)
                if (v < 0x80) break
                shift += 7
            }
            if (len != name.length) continue
            if (p + len > dex.size) continue
            var ok = true
            for (k in 0 until len) {
                if (dex[p + k].toInt().toChar() != name[k]) { ok = false; break }
            }
            if (ok) { hit = i; break }
        }
        if (hit < 0) return null
        for (i in 0 until fldSize) {
            val base = fldOff + i * 8
            if (base + 8 > dex.size) break
            val nameIdx = le32(dex, base + 4)
            if (nameIdx != hit) continue
            val typeIdx = le16(dex, base + 2)
            // type_idx → string_idx（type_ids 表每项 4 字节 = descriptor 的 string idx）
            val typeOff = le32(dex, 0x44) // type_ids_off
            if (typeIdx < 0 || typeOff <= 0) return null
            val descStrIdx = le32(dex, typeOff + typeIdx * 4)
            val soff = le32(dex, strOff + descStrIdx * 4)
            if (soff <= 0 || soff >= dex.size) return null
            var p = soff
            var len = 0
            var shift = 0
            while (p < dex.size) {
                val v = dex[p].toInt() and 0xff
                p++
                len = len or ((v and 0x7f) shl shift)
                if (v < 0x80) break
                shift += 7
            }
            if (p + len > dex.size) return null
            val desc = String(dex, p, len, Charsets.UTF_8)
            // 描述符 Lnl/i; → nl.i
            return if (desc.startsWith("L") && desc.endsWith(";")) {
                desc.substring(1, desc.length - 1).replace('/', '.')
            } else null
        }
        return null
    }

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)

    private fun le16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
}
