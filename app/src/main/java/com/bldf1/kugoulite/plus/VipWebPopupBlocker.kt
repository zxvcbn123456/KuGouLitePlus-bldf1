package com.bldf1.kugoulite.plus

import android.app.Activity
import android.os.Bundle
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 「领取会员」H5 弹窗（FeeInterceptWebActivity）源头掐掉。
 *
 * 5.3.4 现象（2026-12-23 实机日志）：
 *   启动后偶发：检测到活动WebView getvips/v-4163b2d0/dialogCheck.html
 *   → 检测到活动Activity com.kugou.framework.musicfees.ui.feeintercept.FeeInterceptWebActivity
 *   → 页面切换 …→ FeeInterceptWebFragment（整页空白，WebView 报「无法连接网络」）
 *   → 底部只剩「发现」底栏 + toast「网络不佳，请稍候...」
 *   → AutoClicker 反复注入 JS，页面来回开关数次才收场（用户看到的「发现页全空白」）。
 *
 * 处理：照 KuGouLiteModule 5.3.21 的「去领取会员Web弹窗」做法 ——
 * 在 FeeInterceptWebActivity.onCreate 里 invoke-super 之后立即 finish()。
 * 必须在 super 之后（super 之前 finish 生命周期不完整会崩）。
 *
 * 开关：ui_vip_web_popup（默认开）。关掉后恢复原行为（手动点「设为铃声」这类
 * 付费拦截页也会正常弹出）。
 */
object VipWebPopupBlocker {

    private const val FEE_ACTIVITY =
        "com.kugou.framework.musicfees.ui.feeintercept.FeeInterceptWebActivity"

    fun install(xposed: XposedModule, classLoader: ClassLoader) {
        try {
            val cls = Class.forName(FEE_ACTIVITY, false, classLoader)
            val onCreate = cls.getDeclaredMethod("onCreate", Bundle::class.java)
            xposed.hook(onCreate)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val r = chain.proceed()
                    try {
                        val act = chain.thisObject as? Activity
                        if (act != null && Settings.isFeature(act, Settings.KEY_UI_VIP_WEB_POPUP)) {
                            act.finish()
                            ModuleLog.log("UI净化[领取会员Web] 已关闭 FeeInterceptWebActivity")
                        }
                    } catch (_: Throwable) {
                    }
                    r
                }
            ModuleLog.log("领取会员Web弹窗拦截: 已挂载 FeeInterceptWebActivity.onCreate")
        } catch (t: Throwable) {
            ModuleLog.log("领取会员Web弹窗拦截: 挂载失败 $t")
        }
    }
}
