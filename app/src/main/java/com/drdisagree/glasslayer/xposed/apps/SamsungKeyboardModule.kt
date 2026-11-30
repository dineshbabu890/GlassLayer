package com.drdisagree.glasslayer.xposed.apps

import com.drdisagree.glasslayer.xposed.diagnostics.SamsungKeyboardDiagnostics
import com.drdisagree.glasslayer.xposed.hook.HookEnv
import io.github.libxposed.api.XposedInterface

/** Diagnostic-only entry point. It deliberately does not start the generic AppModule installers. */
object SamsungKeyboardModule {
    const val PACKAGE = "com.samsung.android.honeyboard"

    fun start(module: XposedInterface, classLoader: ClassLoader) {
        HookEnv.init(module, classLoader)
        HookEnv.owner = "SamsungKeyboardDiagnostics"
        try {
            val hooks = SamsungKeyboardDiagnostics.install()
            HookEnv.log("Samsung Keyboard diagnostic hooks installed: $hooks")
        } finally {
            HookEnv.owner = ""
        }
    }
}
