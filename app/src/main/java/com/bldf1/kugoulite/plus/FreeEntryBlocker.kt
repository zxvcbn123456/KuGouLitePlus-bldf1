package com.bldf1.kugoulite.plus

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 5.3.4 去「免」字入口（源头控制，不留空容器）。
 *
 * 背景：UiCleaner 的「免费听入口」规则只把 dl4（MainTopImageView，「免」字图）GONE 掉，
 * 它外面那圈白圆底（容器）还留在发现页顶栏 —— 用户 2026-12-23 报「免字还有容器在那里」。
 *
 * 5.3.4 的「免」入口全部由 ListenFreeEntry 的 canShowEntry 系列开关控制
 * （与 KuGouLiteModule 的 NoFreeEntry 同一套坐标）：
 *   ListenFreeEntry.q()Z                                 static 桥 → Companion.canShowEntry()
 *   ListenFreeEntry$Companion.canShowEntry()Z
 *   ListenFreeEntry$Companion.canShowEntry(Z)Z
 *   ListenFreeEntryV5HomePage$Companion.canShowEntry()Z
 * 四个一起恒 false ⇒ 入口整块不显示（图标 + 容器一起没有），我的页免模板进度条也不显示。
 * 方法体头有 SwordSwitches 壳，Xposed 入口拦截直接返回 false，绕开壳。
 *
 * 开关：沿用 ui_free_listen_entry（「免费听入口」，默认开）。
 */
object FreeEntryBlocker {

    private const val ENTRY = "com.kugou.android.app.home.discovery.ListenFreeEntry"
    private const val COMPANION = ENTRY + "\$Companion"
    private const val V5_COMPANION =
        "com.kugou.android.app.home.discovery.ListenFreeEntryV5HomePage\$Companion"

    private fun enabled(): Boolean {
        val a = UiCleaner.currentActivity?.get() ?: return true
        return Settings.isFeature(a, Settings.KEY_UI_FREE_LISTEN_ENTRY)
    }

    private fun hookFalse(xposed: XposedModule, cls: Class<*>, name: String, vararg params: Class<*>): Boolean {
        return try {
            val m = cls.getDeclaredMethod(name, *params)
            xposed.hook(m)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain -> if (enabled()) false else chain.proceed() }
            true
        } catch (t: Throwable) {
            ModuleLog.log("免字入口: $name 挂载失败: $t")
            false
        }
    }

    fun install(xposed: XposedModule, classLoader: ClassLoader) {
        var n = 0
        try {
            val entry = Class.forName(ENTRY, false, classLoader)
            if (hookFalse(xposed, entry, "q")) n++
        } catch (t: Throwable) {
            ModuleLog.log("免字入口: ListenFreeEntry 未找到: $t")
        }
        try {
            val comp = Class.forName(COMPANION, false, classLoader)
            if (hookFalse(xposed, comp, "canShowEntry")) n++
            if (hookFalse(xposed, comp, "canShowEntry", Boolean::class.java)) n++
        } catch (t: Throwable) {
            ModuleLog.log("免字入口: Companion 未找到: $t")
        }
        try {
            val v5 = Class.forName(V5_COMPANION, false, classLoader)
            if (hookFalse(xposed, v5, "canShowEntry")) n++
        } catch (t: Throwable) {
            ModuleLog.log("免字入口: V5HomePage Companion 未找到: $t")
        }
        ModuleLog.log("免字入口: 安装完成 hooks=$n")
    }
}
