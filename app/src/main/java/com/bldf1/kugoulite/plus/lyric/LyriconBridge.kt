package com.bldf1.kugoulite.plus.lyric

import android.app.Application
import android.content.Context
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import com.bldf1.kugoulite.plus.ModuleLog
import com.bldf1.kugoulite.plus.Settings
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.proify.lyricon.lyric.model.Song
import io.github.proify.lyricon.provider.ConnectionListener
import io.github.proify.lyricon.provider.LyriconFactory
import io.github.proify.lyricon.provider.LyriconProvider
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 词幕（Lyricon）歌词提供器。
 *
 * 链路：
 * ```
 *  酷狗播放服务(.support 进程)         我们                SystemUI 中心服务        词幕
 *  MediaSession.setMetadata  ──hook──▶ 找本地 .krc ──▶ IProviderService ──▶ 状态栏歌词
 *  MediaSession.setPlaybackState ────▶ setPlaybackState(PlaybackState)
 * ```
 *
 * ⚠️ **只在 `.support` 进程工作**：实测 `dumpsys media_session` 里
 * `KugouPlaybackService` 的 ownerPid 就是 `com.kugou.android.lite.support`，
 * 主进程里根本没有 MediaSession 实例，装上去也不会被调用。
 *
 * 2026-12-27（5.3.4 适配）：
 * - 5.3.4 的播放会话走 `android.support.v4.media.session.MediaSessionCompat`（support v4）
 *   —— 它内部仍会调用 framework 的 MediaSession，但为了不依赖那一层的实现细节，
 *   **同时 hook MediaSessionCompat.setMetadata / setPlaybackState**（双通道）。
 * - 日志同时写 `/storage/emulated/0/Download/KuGouLyric.log`（用户可直接看，排查用）。
 */
internal object LyriconBridge {

    /** 提供给词幕识别的「提供者」身份＝本模块包名 */
    private const val PROVIDER_PACKAGE = "com.bldf1.kugoulite.plus"

    /** 歌词还没落盘时的重试次数与间隔（酷狗点播时才下载歌词） */
    private const val MAX_ATTEMPTS = 6
    private const val RETRY_MS = 600L

    /** 开关轮询节流：面板在主进程写、这里在 .support 读，靠这个把改动带过来 */
    private const val RECONCILE_THROTTLE_MS = 3_000L

    /** 诊断日志（用户可见） */
    private const val DLOG_PATH = "/storage/emulated/0/Download/KuGouLyric.log"
    private const val DLOG_MAX = 256L * 1024L

    @Volatile
    private var installed = false

    /** 是否已和词幕中心服务（SystemUI 里）真正连上 —— 连不上说明词幕没装/没启用 */
    @Volatile
    private var connected = false

    /** 上次发起注册的时刻（用来判定「这次注册是不是已经等太久没连上」） */
    @Volatile
    private var lastRegisterAt = 0L

    @Volatile
    private var compatInstalled = false

    private var appCtx: Context? = null
    private var provider: LyriconProvider? = null
    private var worker: Handler? = null

    @Volatile
    private var lastSignature: String? = null

    @Volatile
    private var lastReconcileAt = 0L

    /** 记录「已经试过但没找到」的签名，避免同一首歌反复扫目录 */
    private val missed = java.util.Collections.synchronizedSet(HashSet<String>())

    /** 诊断日志：ModuleLog + /sdcard/Download/KuGouLyric.log */
    private fun dlog(msg: String) {
        ModuleLog.log("词幕歌词: $msg")
        try {
            val f = File(DLOG_PATH)
            if (f.length() > DLOG_MAX) f.delete()
            val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            f.appendText("$ts $msg\n")
        } catch (_: Throwable) {
        }
    }

    // ==================== 安装 ====================

    /**
     * 安装 MediaSession 钩子。非 `.support` 进程直接跳过（本 App 只有那边有播放会话）。
     *
     * @param processName 当前进程名（来自 ModuleLoadedParam）
     */
    fun install(module: XposedModule, classLoader: ClassLoader, processName: String) {
        if (installed) return
        if (!isSupportProcess(processName)) {
            ModuleLog.log("词幕歌词: 进程 $processName 无 MediaSession，跳过")
            return
        }
        installed = true
        dlog("安装钩子 进程=$processName")

        try {
            val cls = Class.forName("android.media.session.MediaSession", false, classLoader)

            module.hook(cls.getDeclaredMethod("setPlaybackState", PlaybackState::class.java))
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        onPlaybackState(chain.getArg(0) as? PlaybackState)
                    } catch (_: Throwable) {
                    }
                    result
                }

            module.hook(cls.getDeclaredMethod("setMetadata", MediaMetadata::class.java))
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        onMetadata(chain.getArg(0) as? MediaMetadata)
                    } catch (_: Throwable) {
                    }
                    result
                }

            dlog("MediaSession 钩子已安装 ($processName)")
        } catch (t: Throwable) {
            dlog("MediaSession 钩子安装失败 ${t.javaClass.simpleName}: ${t.message}")
        }

        // 5.3.4：同时 hook support-v4 的 MediaSessionCompat（双通道，防 framework 层不触发）
        hookCompat(module, classLoader)
    }

    private fun hookCompat(module: XposedModule, classLoader: ClassLoader) {
        if (compatInstalled) return
        // 5.3.4 用 android.support.v4.*；有些版本会切成 androidx.media.* —— 两套都试
        for (pkg in arrayOf("android.support.v4.media", "androidx.media")) {
            if (hookCompatOne(module, classLoader, pkg)) return
        }
        dlog("MediaSessionCompat 钩子失败：两套包名都没找到")
    }

    private fun hookCompatOne(module: XposedModule, classLoader: ClassLoader, pkg: String): Boolean {
        try {
            val cls = Class.forName(
                "$pkg.session.MediaSessionCompat", false, classLoader
            )
            val mmCls = Class.forName(
                "$pkg.MediaMetadataCompat", false, classLoader
            )
            val psCls = Class.forName(
                "$pkg.session.PlaybackStateCompat", false, classLoader
            )
            module.hook(cls.getDeclaredMethod("setMetadata", mmCls))
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        onCompatMetadata(chain.getArg(0))
                    } catch (_: Throwable) {
                    }
                    result
                }
            module.hook(cls.getDeclaredMethod("setPlaybackState", psCls))
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        onCompatPlaybackState(chain.getArg(0))
                    } catch (_: Throwable) {
                    }
                    result
                }
            compatInstalled = true
            dlog("MediaSessionCompat 钩子已安装 ($pkg)")
            return true
        } catch (t: Throwable) {
            dlog("MediaSessionCompat 钩子尝试失败($pkg) ${t.javaClass.simpleName}: ${t.message}")
            return false
        }
    }

    private fun isSupportProcess(name: String): Boolean =
        name.endsWith(":support") || name.endsWith(".support")

    /** 探一下词幕客户端包（Android 11 包可见性可能挡掉 → 只是提示，不作为开关条件） */
    private fun probeLyriconClient(ctx: Context): String {
        val pm = ctx.packageManager
        val names = arrayOf("io.github.proify.lyricon", "io.github.kifranei.lyricon.fork")
        for (n in names) {
            try {
                pm.getPackageInfo(n, 0)
                return "已装($n)"
            } catch (_: Throwable) {
            }
        }
        return "未检出（没装，或被 Android 11+ 包可见性挡住）"
    }

    // ==================== 生命周期 ====================

    /** 在 Application.onCreate 里调用：拿到 Context，创建并提供歌词 */
    fun onAppCreate(context: Context) {
        if (!installed) return
        appCtx = context
        val ok = reconcile(force = true)
        val pn = if (android.os.Build.VERSION.SDK_INT >= 28) {
            Application.getProcessName()
        } else {
            context.applicationInfo.processName ?: ""
        }
        dlog("初始化完成，注册=${if (ok) "ok" else "跳过"} 进程=$pn")
        try {
            dlog("词幕客户端检测: ${probeLyriconClient(context)}")
        } catch (_: Throwable) {
        }
    }

    /**
     * 对开关做一次「对账」：开＝注册，关＝注销。
     * 节流调用（播放状态变化频率低，足够把面板里的改动带进来）。
     *
     * @return 当前是否处于已注册状态
     */
    private fun reconcile(force: Boolean = false): Boolean {
        val ctx = appCtx ?: return false
        val now = System.currentTimeMillis()
        if (!force && now - lastReconcileAt < RECONCILE_THROTTLE_MS) {
            return provider != null
        }
        lastReconcileAt = now

        // ⚠️ 必须用 readLyricProvider（直读 XML）：开关由主进程（面板）写入，
        //    本进程的 SharedPreferences 与 featureCache 都不会失效，
        //    走它们会出现「改了开关要重启 App 才生效」。
        if (Settings.readLyricProvider(ctx)) return ensureRegistered()
        unregister()
        return false
    }

    /**
     * 注册提供器 —— 带「连上词幕中心服务才算数」的条件（2026-12-27）：
     *  - 注册后 4s 内没连上（`onConnectTimeout`）＝ 词幕没装 / 没启用 / 没勾 SystemUI 作用域；
     *  - 15s 后仍没连上 ⇒ 这次注册作废，重建再试（下次播放回调 / reconcile 时自动重试）；
     *  - 连上（`onConnected`）后才保持 `provider` 不重建。
     */
    private fun ensureRegistered(): Boolean {
        val ctx = appCtx ?: return false
        val now = System.currentTimeMillis()
        provider?.let { p ->
            if (connected) return true
            // 刚注册还在等连接窗口内 → 先别动它
            if (now - lastRegisterAt < 15_000L) return true
            dlog("上次注册 15s 内没连上词幕中心服务，重建提供器")
            try {
                p.unregister()
                p.destroy()
            } catch (_: Throwable) {
            }
            provider = null
        }
        return try {
            val p = LyriconFactory.createProvider(
                context = ctx,
                providerPackageName = PROVIDER_PACKAGE,
                playerPackageName = ctx.packageName,
                logo = null,
                metadata = null,
                processName = if (android.os.Build.VERSION.SDK_INT >= 28) {
                    Application.getProcessName()
                } else {
                    ctx.applicationInfo.processName ?: ""
                },
            )
            // 断线重连后 CachedRemotePlayer 会自动把这些状态补发
            p.player.setDisplayTranslation(true)
            p.player.setDisplayRoma(false)
            p.autoSync = true
            // 条件监听：连上 = 词幕在跑；4s 超时 = 没有词幕中心服务
            try {
                p.service.addConnectionListener(object : ConnectionListener {
                    override fun onConnected(provider: LyriconProvider) {
                        connected = true
                        dlog("已连上词幕中心服务")
                    }

                    override fun onReconnected(provider: LyriconProvider) {
                        connected = true
                        dlog("已重连词幕中心服务")
                    }

                    override fun onDisconnected(provider: LyriconProvider) {
                        connected = false
                        dlog("与词幕中心服务断开")
                    }

                    override fun onConnectTimeout(provider: LyriconProvider) {
                        connected = false
                        dlog(
                            "4s 内未连上词幕中心服务 —— 词幕未安装 / 未启用 / 未在 LSPosed 勾「系统界面」作用域" +
                                "（装好后自动重试）"
                        )
                    }
                })
            } catch (t: Throwable) {
                dlog("注册连接监听失败 ${t.javaClass.simpleName}: ${t.message}")
            }
            val ok = p.register()
            provider = p
            lastRegisterAt = now
            dlog(
                "提供器注册${if (ok) "已发起" else "未被接受"}" +
                    " (player=${ctx.packageName})"
            )
            ok
        } catch (t: Throwable) {
            dlog("创建提供器失败 ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    private fun unregister() {
        val p = provider ?: return
        provider = null
        connected = false
        lastRegisterAt = 0L
        try {
            p.unregister()
            p.destroy()
            dlog("提供器已注销（开关关闭）")
        } catch (_: Throwable) {
        }
    }

    // ==================== 回调 ====================

    private fun onPlaybackState(state: PlaybackState?) {
        if (state == null) return
        if (!reconcile()) return
        // PlaybackState 自带播放位置/倍速，词幕据此自行推进进度，比布尔值精确
        provider?.player?.setPlaybackState(state)
    }

    /** 5.3.4：MediaSessionCompat.setPlaybackState(PlaybackStateCompat) → framework PlaybackState */
    private fun onCompatPlaybackState(stateCompat: Any?) {
        if (stateCompat == null) return
        if (!reconcile()) return
        try {
            val c = stateCompat.javaClass
            val state = (c.getMethod("getState").invoke(stateCompat) as? Int) ?: 0
            val pos = (c.getMethod("getPosition").invoke(stateCompat) as? Long) ?: 0L
            val speed = (c.getMethod("getPlaybackSpeed").invoke(stateCompat) as? Float) ?: 0f
            val updateTime = (c.getMethod("getLastPositionUpdateTime").invoke(stateCompat) as? Long) ?: 0L
            val pb = PlaybackState.Builder()
                .setState(state, pos, speed, updateTime)
                .build()
            provider?.player?.setPlaybackState(pb)
        } catch (t: Throwable) {
            dlog("compat state 转换失败 ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun onMetadata(metadata: MediaMetadata?) {
        if (metadata == null) return
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val id = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        var duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
        if (duration < 0) duration = 0
        handleMetadata(id, title, artist, album, duration)
    }

    /** 5.3.4：从 MediaMetadataCompat 取字段（getDescription / getString / getLong） */
    private fun onCompatMetadata(mm: Any?) {
        if (mm == null) return
        try {
            val c = mm.javaClass
            val desc = runCatching { c.getMethod("getDescription").invoke(mm) }.getOrNull()
            var title: String? = null
            var artist: String? = null
            var id: String? = null
            if (desc != null) {
                val dc = desc.javaClass
                title = (runCatching { dc.getMethod("getTitle").invoke(desc) }.getOrNull() as? CharSequence)?.toString()
                artist = (runCatching { dc.getMethod("getSubtitle").invoke(desc) }.getOrNull() as? CharSequence)?.toString()
                id = runCatching { dc.getMethod("getMediaId").invoke(desc) }.getOrNull() as? String
            }
            val gs = c.getMethod("getString", String::class.java)
            val gl = c.getMethod("getLong", String::class.java)
            if (title.isNullOrBlank()) title = runCatching { gs.invoke(mm, "android.media.metadata.TITLE") }.getOrNull() as? String
            if (artist.isNullOrBlank()) artist = runCatching { gs.invoke(mm, "android.media.metadata.ARTIST") }.getOrNull() as? String
            val album = runCatching { gs.invoke(mm, "android.media.metadata.ALBUM") }.getOrNull() as? String
            if (id.isNullOrBlank()) id = runCatching { gs.invoke(mm, "android.media.metadata.MEDIA_ID") }.getOrNull() as? String
            var duration = (runCatching { gl.invoke(mm, "android.media.metadata.DURATION") }.getOrNull() as? Long) ?: 0L
            if (duration < 0) duration = 0
            handleMetadata(id, title, artist, album, duration)
        } catch (t: Throwable) {
            dlog("compat metadata 解析失败 ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun handleMetadata(
        id: String?,
        title: String?,
        artist: String?,
        album: String?,
        durationIn: Long,
    ) {
        if (title.isNullOrBlank()) return
        val duration = if (durationIn < 0) 0L else durationIn

        val signature = signatureOf(id, title, artist, album)
        if (signature == lastSignature) return
        lastSignature = signature
        missed.remove(signature)

        if (!reconcile()) return
        val player = provider?.player ?: return

        dlog("换歌: $artist - $title (id=$id dur=$duration)")

        // 先发一份「没有歌词」的歌曲信息：立刻清掉上一首的残留歌词，标题也换成新歌
        runCatching { player.setSong(Song(id, title, artist, duration, null, null)) }

        val ctx = appCtx ?: return
        handler().post { resolveAndPublish(ctx, signature, id, title, artist, duration) }
    }

    /** 后台线程：定位 → 解密 → 解析 → 投递 */
    private fun resolveAndPublish(
        ctx: Context,
        signature: String,
        id: String?,
        title: String,
        artist: String?,
        duration: Long,
    ) {
        var file: File? = null
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            attempt++
            file = runCatching { LyricStore.find(ctx, artist, title) }.getOrNull()
            if (file != null) break
            try {
                Thread.sleep(RETRY_MS)
            } catch (_: InterruptedException) {
                return
            }
            // 期间用户可能已经切歌 / 关掉了开关
            if (signature != lastSignature || !reconcile()) return
        }

        if (file == null) {
            if (missed.add(signature)) {
                dlog("未找到本地歌词「$artist - $title」（重试 $attempt 次）")
            }
            return
        }

        val lines = try {
            val bytes = file.readBytes()
            val plain = KrcDecryptor.decrypt(bytes)
            KrcParser.parse(plain)
        } catch (t: Throwable) {
            dlog("解析失败 ${t.javaClass.simpleName}: ${t.message}")
            emptyList()
        }

        if (lines.isEmpty()) {
            if (missed.add(signature)) {
                dlog("${file.name} 解密/解析为空")
            }
            return
        }

        if (signature != lastSignature) return
        val player = provider?.player ?: return
        val realDuration = if (duration > 0) duration else (lines.lastOrNull()?.end ?: 0L)
        val ok = runCatching {
            player.setSong(
                Song(
                    id = id,
                    name = title,
                    artist = artist,
                    duration = realDuration,
                    metadata = null,
                    lyrics = lines,
                )
            )
        }.getOrDefault(false)

        val worded = lines.count { !it.words.isNullOrEmpty() }
        val trans = lines.count { !it.translation.isNullOrBlank() }
        dlog("已投递 ${file.name}｜${lines.size} 行（逐字 $worded、翻译 $trans）｜发送=$ok")
    }

    private fun handler(): Handler {
        worker?.let { return it }
        synchronized(this) {
            worker?.let { return it }
            val t = HandlerThread("KuGouLyricProvider")
            t.start()
            val h = Handler(t.looper)
            worker = h
            return h
        }
    }

    private fun signatureOf(vararg parts: String?): String {
        val sb = StringBuilder()
        for (p in parts) sb.append(p ?: "").append('\u0000')
        return md5(sb.toString())
    }

    private fun md5(s: String): String = try {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        d.joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) {
        s.hashCode().toString()
    }
}
