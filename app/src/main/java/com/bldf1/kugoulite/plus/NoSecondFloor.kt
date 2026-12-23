package com.bldf1.kugoulite.plus

import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * 5.3.4 去发现页下拉「二楼 / 消消乐」容器，保留下拉刷新。
 *
 * 坐标与 KuGouLiteModule 的 NoSecondFloor 对齐（5.3.4 实测可用）：
 * 1) PullStatusBehavior.onDependentViewChanged(CoordinatorLayout, View, View)Z
 *    下拉超过 ENTRY_FLOOR → 把状态字段 k 置 5（进二楼态）+ 调 C()。
 *    after hook 把 k 5→3（退回「释放刷新」态）→ 只停在下拉刷新，不进二楼。
 * 2) PullStatusBehavior.C()V（private）—— 进二楼 + 震动的触发点，入口短路。
 * 3) SecondFloorContainerBehavior.onLayoutChild / onDependentViewChanged
 *    after hook 里把二楼容器（字段 l）强制 GONE + alpha 0。
 *    （二楼内容加载 floor.b.i() 已由 ChannelGestureBlocker 拦掉；容器还在 = 用户看到
 *     一张空白页 + 底部「回到首页」条）
 *
 * 背景：bldf1 原版只有「频道手势拦截」，没有 5.3.4 的 behaviors 包两个 hook，
 * 所以 5.3.4 上二楼容器还是会被拉出来（空壳）。
 */
object NoSecondFloor {

    private const val PULL = "com.kugou.android.app.home.discovery.behaviors.PullStatusBehavior"
    private const val CONTAINER =
        "com.kugou.android.app.home.discovery.behaviors.SecondFloorContainerBehavior"

    private fun enabled(): Boolean {
        val a = UiCleaner.currentActivity?.get() ?: return true
        return Settings.isFeature(a, Settings.KEY_UI_SECOND_FLOOR)
    }

    fun install(xposed: XposedModule, classLoader: ClassLoader) {
        var n = 0

        // 1) PullStatusBehavior.onDependentViewChanged after: k=5（进二楼）→ 3（释放刷新）
        try {
            val pull = Class.forName(PULL, false, classLoader)
            val m = findBoolMethod(pull, "onDependentViewChanged", 3)
            if (m != null) {
                xposed.hook(m)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val r = chain.proceed()
                        try {
                            if (enabled()) fixPullState(chain.thisObject)
                        } catch (_: Throwable) {
                        }
                        r
                    }
                n++
            } else {
                ModuleLog.log("二楼: PullStatusBehavior.onDependentViewChanged 未找到")
            }
        } catch (t: Throwable) {
            ModuleLog.log("二楼: hook PullStatusBehavior.onDependentViewChanged 失败: $t")
        }

        // 2) PullStatusBehavior.C() 入口短路（进二楼 + 震动）
        try {
            val pull = Class.forName(PULL, false, classLoader)
            val c = pull.getDeclaredMethod("C")
            xposed.hook(c)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain -> if (enabled()) null else chain.proceed() }
            n++
        } catch (t: Throwable) {
            ModuleLog.log("二楼: hook PullStatusBehavior.C 失败: $t")
        }

        // 3) SecondFloorContainerBehavior：二楼容器常 GONE / alpha 0
        try {
            val container = Class.forName(CONTAINER, false, classLoader)
            val layout = findBoolMethod(container, "onLayoutChild", 3)
            if (layout != null) {
                xposed.hook(layout)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val r = chain.proceed()
                        try {
                            if (enabled()) hideContainer(chain.thisObject)
                        } catch (_: Throwable) {
                        }
                        r
                    }
                n++
            } else {
                ModuleLog.log("二楼: SecondFloorContainerBehavior.onLayoutChild 未找到")
            }
            val dep = findBoolMethod(container, "onDependentViewChanged", 3)
            if (dep != null) {
                xposed.hook(dep)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val r = chain.proceed()
                        try {
                            if (enabled()) hideContainer(chain.thisObject)
                        } catch (_: Throwable) {
                        }
                        r
                    }
                n++
            } else {
                ModuleLog.log("二楼: SecondFloorContainerBehavior.onDependentViewChanged 未找到")
            }
        } catch (t: Throwable) {
            ModuleLog.log("二楼: hook SecondFloorContainerBehavior 失败: $t")
        }

        ModuleLog.log("二楼: 安装完成 hooks=$n")
    }

    private fun findBoolMethod(cls: Class<*>, name: String, argc: Int): Method? {
        for (m in cls.declaredMethods) {
            if (m.name == name && m.parameterCount == argc &&
                m.returnType == Boolean::class.javaPrimitiveType
            ) return m
        }
        for (m in cls.declaredMethods) {
            if (m.name == name && m.parameterCount == argc) return m
        }
        return null
    }

    private fun fixPullState(self: Any?) {
        if (self == null) return
        try {
            val k = self.javaClass.getDeclaredField("k")
            k.isAccessible = true
            if (k.getInt(self) == 5) {
                k.setInt(self, 3)
                return
            }
        } catch (_: Throwable) {
        }
        // 名字不符时兜底：任意 int 字段值为 5 → 3
        try {
            for (f in self.javaClass.declaredFields) {
                if (f.type != Int::class.javaPrimitiveType) continue
                try {
                    f.isAccessible = true
                    if (f.getInt(self) == 5) {
                        f.setInt(self, 3)
                        ModuleLog.log("二楼: pull state fallback 5->3 field=${f.name}")
                    }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun hideContainer(self: Any?) {
        if (self == null) return
        try {
            var v: Any? = null
            try {
                val l = self.javaClass.getDeclaredField("l")
                l.isAccessible = true
                v = l.get(self)
            } catch (_: Throwable) {
            }
            if (v !is View) {
                for (f in self.javaClass.declaredFields) {
                    if (View::class.java.isAssignableFrom(f.type)) {
                        try {
                            f.isAccessible = true
                            val o = f.get(self)
                            if (o is View) {
                                v = o
                                break
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            if (v is View) {
                if (v.visibility != View.GONE) v.visibility = View.GONE
                if (v.alpha != 0f) v.alpha = 0f
            }
        } catch (_: Throwable) {
        }
    }
}
