package com.drdisagree.glasslayer.xposed.apps

import android.content.pm.ApplicationInfo
import com.drdisagree.glasslayer.data.source.PrefKeys
import com.drdisagree.glasslayer.xposed.hook.HookEnv
import com.drdisagree.glasslayer.xposed.prefs.ModulePrefs
import com.drdisagree.glasslayer.xposed.systemui.CapturePacing
import com.drdisagree.glasslayer.xposed.systemui.GlassConfig
import com.drdisagree.glasslayer.xposed.systemui.SamsungKeyboardGlass
import com.drdisagree.glasslayer.xposed.systemui.ViewGlassUnderlay
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean

/** Samsung Keyboard has its own renderer and never enters the generic AppModule installers. */
object SamsungKeyboardModule {
    const val PACKAGE = "com.samsung.android.honeyboard"

    private val started = AtomicBoolean(false)

    fun start(module: XposedInterface, classLoader: ClassLoader, info: ApplicationInfo?) {
        if (!started.compareAndSet(false, true)) return

        HookEnv.init(module, classLoader)
        ModulePrefs.init(module, info?.deviceProtectedDataDir)
        GlassConfig.reload()

        ModulePrefs.addListener {
            GlassConfig.reload()
            SamsungKeyboardGlass.refresh()
        }

        var drawHooks = 0
        var keyboardHooks = 0
        try {
            HookEnv.owner = "ViewGlassUnderlay"
            drawHooks = ViewGlassUnderlay.install()

            HookEnv.owner = "SamsungKeyboardGlass"
            keyboardHooks = SamsungKeyboardGlass.install()

            CapturePacing.start(SamsungKeyboardGlass::refresh)
            HookEnv.log(
                "Samsung Keyboard glass ready: drawHooks=$drawHooks imeHooks=$keyboardHooks " +
                    "enabled=${GlassConfig.enabled} keyboard=${GlassConfig.keyboard}"
            )
        } catch (throwable: Throwable) {
            HookEnv.log("Samsung Keyboard glass initialization failed", throwable)
        } finally {
            HookEnv.owner = ""
        }
    }
}
