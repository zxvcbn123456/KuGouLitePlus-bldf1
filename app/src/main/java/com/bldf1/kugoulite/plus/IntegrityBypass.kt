package com.bldf1.kugoulite.plus

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.util.Base64
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 防检测：过签（签名校验绕过）+ 更新检测屏蔽
 *
 * 1. 过签（5.3.4）：把 PackageManager 读到的宿主签名统一换回官方原版证书 DER（621 字节）。
 *    - DetectUtils.d() -> MD5(证书 DER) = fe4a24d80fcf253a00676a808f62c2c6
 *    - libj.so right_signature_or_exit：getApkSignatureMd5() 走 Java PackageManager，硬编码同上
 *    - com.cmic.sso.sdk.e.u.a() -> 一键登录 appSign 取原证书 DER
 *    走全：ApplicationPackageManager 的 getPackageInfo / getCurrentPackageInfo / getInstalledPackages
 *    （含 ParceledListSlice 解包）。
 *    另加三道兜底：DetectUtils.a() 不跳浏览器、e() 恒 true、c() 直接置静态标志；
 *    拦截 libj.so 检测失败路径的 activity.kugou.com/voo/v-ddd50401 浏览器跳转。
 *    无原版证书时退化为「首见签名缓存」（仅保证自身两次查询一致）。
 * 2. 更新检测：由 PopupBlocker 在 block_update 开启时拦截更新弹窗/活动页。
 *
 * 自检：ClaimWorker 启动时连续两次查询自包签名，验证 Hook 拦截与一致性。
 */
object IntegrityBypass {

    private const val TARGET_PACKAGE = "com.kugou.android.lite"
    private const val PM_IMPL_CLASS = "android.app.ApplicationPackageManager"
    private const val FLAGS_CLASS = "android.content.pm.PackageManager\$PackageInfoFlags"

    /** 官方原版证书 DER（621 字节，X509）。MD5 = fe4a24d80fcf253a00676a808f62c2c6 */
    private const val ORIG_CERT_DER_B64 =
        "MIICaTCCAdKgAwIBAgIETYmhCTANBgkqhkiG9w0BAQUFADB4MQ4wDAYDVQQGEwVDaGluYTESMBAGA1UECBMJR3VhbmdEb25nMRIwEAYDVQQHEwlHdWFuZ1pob3UxDjAMBgNVBAoTBUt1R291MRcwFQYDVQQLEw5LdWdvdSBOZXR3b3JrczEVMBMGA1UEAxMMTW9iaWxlIEt1Z291MCAXDTExMDMyMzA3MjgwOVoYDzIxMTEwMjI3MDcyODA5WjB4MQ4wDAYDVQQGEwVDaGluYTESMBAGA1UECBMJR3VhbmdEb25nMRIwEAYDVQQHEwlHdWFuZ1pob3UxDjAMBgNVBAoTBUt1R291MRcwFQYDVQQLEw5LdWdvdSBOZXR3b3JrczEVMBMGA1UEAxMMTW9iaWxlIEt1Z291MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDKsn13YoGW4PFiAaglVNxUnfW3HwtcGGwuV4+uvRNyRkOVN34M645ZTujc9pyEMLGSYZCcX1oTjmVZ+vz+XUDgf2hyvZsz8nep//fZxW7jcVW03ISTzb99QV3Yz7b5fenRWh1jkL83FAB6EdAYdOAzpP4chmFxQClA9nnOvtp5TwIDAQABMA0GCSqGSIb3DQEBBQUAA4GBAIQAcO3fQyeXL7doiSjLRNm/vbJ0dcyq4W/yNFkkQZ6ea9KeuHtPCfbt+LLygVTebmN+6IyZF/8GskENrQGS0Q9Bn81e16eja+cv0HxXPG9Q/B3ZXobSrgsCUHoI/O7p/y+e6Y8SOyM5gpRVuwsJaAisv2eJ4wymFCVCmum8lkg5"

    @Volatile
    private var origDer: ByteArray? = null

    @Volatile
    private var origSig: Signature? = null

    // 首见签名缓存（无原版证书时的退路）
    @Volatile
    private var cachedSignatures: Array<Signature>? = null

    // 调试计数：拦截次数（自包查询），前 10 次打日志避免刷屏
    private var interceptedCalls = 0
    private var origReplacedCalls = 0

    /** 宿主 Context（从 ApplicationPackageManager 的 mContext 字段反射取，拿不到就用默认放行） */
    @Volatile
    private var appContext: Context? = null

    private fun contextOf(obj: Any?): Context? {
        if (obj is Context) return obj
        if (obj == null) return null
        try {
            val f = obj.javaClass.getDeclaredField("mContext")
            f.isAccessible = true
            val v = f.get(obj)
            if (v is Context) return v
        } catch (_: Throwable) {
        }
        return null
    }

    private fun bypassEnabled(ctx: Context?): Boolean {
        if (ctx == null) return true
        return try {
            Settings.isFeature(ctx, Settings.KEY_BYPASS_SIGNATURE)
        } catch (_: Throwable) {
            true
        }
    }

    fun install(xposed: XposedModule, classLoader: ClassLoader? = null) {
        try {
            origDer = Base64.decode(ORIG_CERT_DER_B64, Base64.DEFAULT)
            origSig = Signature(origDer)
        } catch (t: Throwable) {
            ModuleLog.log("防检测: 原版证书解析失败: $t")
        }

        var installed = 0

        // 重载 1: getPackageInfo(String, int)
        if (hookGetPackageInfo(
                xposed, arrayOf(String::class.java, Int::class.javaPrimitiveType), "int"
            )
        ) installed++

        // 重载 2: getPackageInfo(String, PackageInfoFlags) — Android 13+
        try {
            val flagsClass = Class.forName(FLAGS_CLASS)
            if (hookGetPackageInfo(xposed, arrayOf(String::class.java, flagsClass), "flags")) {
                installed++
            }
        } catch (_: Throwable) {
            ModuleLog.log("防检测: PackageInfoFlags 重载不存在，跳过")
        }

        // 绕过路径补堵：
        // - getCurrentPackageInfo：Android 13+ 自包查询可绕过 getPackageInfo
        // - getInstalledPackages：宿主可遍历列表拿到自包签名
        installed += hookCurrentPackageInfo(xposed)
        installed += hookGetInstalledPackages(xposed)

        // DetectUtils / cmic / 浏览器跳转 —— 5.3.4 过签三件
        val cl = classLoader ?: IntegrityBypass::class.java.classLoader
            ?: Thread.currentThread().contextClassLoader
        val du = installDetectUtilsHooks(xposed, cl)
        val cmic = installCmicHooks(xposed, cl)
        val jump = installBlockBrowserJump(xposed, cl)

        ModuleLog.log(
            "防检测(过签) 安装完成: packageManager=$installed detectUtils=$du cmic=$cmic jumpBlock=$jump " +
                "origDer=${origDer?.size ?: 0}B"
        )
    }

    private fun hookGetPackageInfo(
        xposed: XposedModule, paramTypes: Array<Class<*>?>, overloadName: String
    ): Boolean {
        return try {
            val pmClass = Class.forName(PM_IMPL_CLASS)
            val gpi = Reflector.findMethod(pmClass, "getPackageInfo", *paramTypes)
            if (gpi == null) {
                ModuleLog.log("防检测: getPackageInfo($overloadName) 未找到方法")
                return false
            }
            xposed.hook(gpi)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    try {
                        val pkg = chain.getArg(0) as? String
                        if (pkg == TARGET_PACKAGE) {
                            interceptedCalls++
                            if (interceptedCalls <= 10) {
                                ModuleLog.log(
                                    "防检测: 拦截 getPackageInfo($overloadName) 第${interceptedCalls}次"
                                )
                            }
                            val ctx = contextOf(chain.thisObject)
                            if (ctx != null) appContext = ctx
                            if (bypassEnabled(ctx)) {
                                stabilizeSignatures(result)
                            }
                        }
                    } catch (_: Exception) {
                        // 静默
                    }
                    result
                }
            true
        } catch (e: Exception) {
            ModuleLog.log("防检测 Hook 失败($overloadName): $e")
            false
        }
    }

    /**
     * Hook getCurrentPackageInfo（Android 13+，自包签名查询的绕过路径）
     */
    private fun hookCurrentPackageInfo(xposed: XposedModule): Int {
        var ok = 0
        val paramSets = listOf(
            arrayOf<Class<*>>(String::class.java, Int::class.javaPrimitiveType!!),
            try {
                arrayOf<Class<*>>(String::class.java, Class.forName(FLAGS_CLASS))
            } catch (_: Throwable) {
                return ok
            },
        )
        for (params in paramSets) {
            try {
                val pmClass = Class.forName(PM_IMPL_CLASS)
                val m = Reflector.findMethod(pmClass, "getCurrentPackageInfo", *params) ?: continue
                xposed.hook(m)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        try {
                            val ctx = contextOf(chain.thisObject)
                            if (ctx != null) appContext = ctx
                            if (bypassEnabled(ctx)) {
                                stabilizeSignatures(result)
                            }
                        } catch (_: Exception) {
                            // 静默
                        }
                        result
                    }
                ok++
            } catch (_: Throwable) {
            }
        }
        if (ok > 0) ModuleLog.log("防检测: getCurrentPackageInfo 补堵 $ok 个重载")
        return ok
    }

    /**
     * Hook getInstalledPackages：结果列表中自包的签名同样替换，
     * 防宿主遍历列表绕过单包查询 hook（含 ParceledListSlice 解包）。
     */
    private fun hookGetInstalledPackages(xposed: XposedModule): Int {
        return try {
            val pmClass = Class.forName(PM_IMPL_CLASS)
            var ok = 0
            for (m in pmClass.declaredMethods) {
                if (m.name != "getInstalledPackages") continue
                xposed.hook(m)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val result = chain.proceed()
                        try {
                            val ctx = contextOf(chain.thisObject)
                            if (ctx != null) appContext = ctx
                            if (!bypassEnabled(ctx)) {
                                return@intercept result
                            }
                            // List<PackageInfo>（新版可能 wrapped 为 ParceledListSlice）
                            val list: List<*>? = when (result) {
                                is List<*> -> result
                                else -> try {
                                    val gl = result?.javaClass?.getMethod("getList")
                                    gl?.invoke(result) as? List<*>
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                            list?.forEach { pi ->
                                stabilizeSignatures(pi)
                            }
                        } catch (_: Exception) {
                            // 静默
                        }
                        result
                    }
                ok++
            }
            if (ok > 0) ModuleLog.log("防检测: getInstalledPackages 补堵 $ok 个重载")
            ok
        } catch (e: Exception) {
            ModuleLog.log("防检测: getInstalledPackages Hook 失败: $e")
            0
        }
    }

    private fun stabilizeSignatures(result: Any?) {
        val pi = result as? PackageInfo ?: return
        if (pi.packageName != TARGET_PACKAGE) return
        val signatures = pi.signatures ?: return
        if (signatures.isEmpty()) return

        // ⭐ 5.3.4 过签：直接换成官方原版证书 DER。
        // libj.so right_signature_or_exit 硬编码 MD5 = fe4a24d80fcf253a00676a808f62c2c6，
        // 只做「首见缓存」时缓存的是重签后的证书 ⇒ 比对必挂。
        val orig = origSig
        if (orig != null) {
            if (signatures.size == 1 && signatures[0] == orig) return
            pi.signatures = arrayOf(orig)
            origReplacedCalls++
            if (origReplacedCalls <= 10) {
                ModuleLog.log("防检测: 签名→原版DER (hash=${signatureHash(pi)})")
            }
            return
        }

        // 退路：无原版证书时保持首见值稳定
        val cached = cachedSignatures
        if (cached == null) {
            cachedSignatures = signatures.copyOf()
            ModuleLog.log("防检测: 已缓存首见签名 ${signatures.size}个 (hash=${signatureHash(pi)})")
            return
        }
        if (cached.size != signatures.size) {
            // 签名数量变化（宿主升级/查询方式变化）：旧缓存永久失真，
            // 以新见值为准重建缓存，否则后续每次替换都会被跳过
            cachedSignatures = signatures.copyOf()
            ModuleLog.log("防检测: 签名数量变化 ${cached.size}→${signatures.size}，重建缓存")
            return
        }
        var replaced = 0
        for (i in cached.indices) {
            if (signatures[i] != cached[i]) {
                signatures[i] = cached[i]
                replaced++
            }
        }
        if (replaced > 0) {
            ModuleLog.log("防检测: 替换 $replaced 处签名差异 (hash=${signatureHash(pi)})")
        }
    }

    // ------------------------------------------------------------------ DetectUtils

    private fun installDetectUtilsHooks(xposed: XposedModule, cl: ClassLoader): Int {
        var n = 0
        try {
            val du = Class.forName("com.kugou.framework.detect.DetectUtils", false, cl)

            // a(Context) -> 原实现是 startActivity 跳 activity.kugou.com，直接短路
            val a = Reflector.findMethod(du, "a", Context::class.java)
            if (a != null) {
                xposed.hook(a)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { _ -> null }
                n++
            }

            // e()Z -> 恒 true
            val e = Reflector.findMethod(du, "e")
            if (e != null) {
                xposed.hook(e)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { _ -> java.lang.Boolean.TRUE }
                n++
            }

            // c(Context) -> 不跑 checkLegal，直接把静态标志 a 置 true
            val c = Reflector.findMethod(du, "c", Context::class.java)
            if (c != null) {
                val fa = du.getDeclaredField("a")
                fa.isAccessible = true
                xposed.hook(c)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { _ ->
                        try {
                            fa.setBoolean(null, true)
                        } catch (_: Throwable) {
                        }
                        null
                    }
                n++
            }
        } catch (t: Throwable) {
            ModuleLog.log("防检测: DetectUtils hook 失败: $t")
        }
        return n
    }

    // ------------------------------------------------------------------ cmic 一键登录 appSign

    private fun installCmicHooks(xposed: XposedModule, cl: ClassLoader): Int {
        return try {
            val u = Class.forName("com.cmic.sso.sdk.e.u", false, cl)
            val a = Reflector.findMethod(u, "a", Context::class.java, String::class.java)
            if (a != null) {
                xposed.hook(a)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { _ -> origDer?.clone() }
                1
            } else {
                ModuleLog.log("防检测: com.cmic.sso.sdk.e.u.a(Context,String) 未找到")
                0
            }
        } catch (t: Throwable) {
            ModuleLog.log("防检测: cmic hook 失败: $t")
            0
        }
    }

    // ------------------------------------------------------------------ 拦浏览器跳转

    private fun installBlockBrowserJump(xposed: XposedModule, cl: ClassLoader): Int {
        var n = 0
        try {
            val ci = Class.forName("android.app.ContextImpl", false, cl)
            for (m in ci.declaredMethods) {
                if (m.name != "startActivity") continue
                val pt = m.parameterTypes
                if (pt.isEmpty() || pt[0] != Intent::class.java) continue
                try {
                    xposed.hook(m)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                            try {
                                val a0 = chain.getArg(0)
                                if (a0 is Intent && isDetectJump(a0)) {
                                    ModuleLog.log("防检测: 拦截检测跳转 ${a0.dataString}")
                                    return@intercept null
                                }
                            } catch (_: Throwable) {
                            }
                            chain.proceed()
                        }
                    n++
                } catch (t: Throwable) {
                    ModuleLog.log("防检测: hook ContextImpl.startActivity 失败: $t")
                }
            }
        } catch (t: Throwable) {
            ModuleLog.log("防检测: 拦浏览器跳转失败: $t")
        }
        return n
    }

    private fun isDetectJump(it: Intent): Boolean {
        var s: String? = null
        try {
            s = it.dataString
        } catch (_: Throwable) {
        }
        if (s == null) {
            try {
                s = it.data.toString()
            } catch (_: Throwable) {
            }
        }
        return s != null && s.contains("kugou.com/voo/v-ddd50401")
    }

    /**
     * 自检：连续两次查询自包签名（GET_SIGNATURES），
     * 两次 hash 必须一致（且应等于原版证书的 hash）。
     */
    fun selfTest(ctx: Context) {
        try {
            val pm = ctx.packageManager
            val first = pm.getPackageInfo(TARGET_PACKAGE, PackageManager.GET_SIGNATURES)
            val h1 = signatureHash(first)
            val second = pm.getPackageInfo(TARGET_PACKAGE, PackageManager.GET_SIGNATURES)
            val h2 = signatureHash(second)
            ModuleLog.log("防检测自检: 第一次=$h1 第二次=$h2 一致=${h1 == h2}")
        } catch (e: Exception) {
            ModuleLog.log("防检测自检失败: $e")
        }
    }

    private fun signatureHash(pi: PackageInfo?): String {
        val signatures = pi?.signatures ?: return "null"
        if (signatures.isEmpty()) return "empty"
        return "sig" + signatures[0].hashCode()
    }
}
