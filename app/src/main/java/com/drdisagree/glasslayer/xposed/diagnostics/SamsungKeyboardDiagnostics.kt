package com.drdisagree.glasslayer.xposed.diagnostics

import android.graphics.drawable.Drawable
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.Window
import com.drdisagree.glasslayer.xposed.hook.HookEnv
import com.drdisagree.glasslayer.xposed.hook.call
import com.drdisagree.glasslayer.xposed.hook.hookAllAfter
import java.util.Collections
import java.util.IdentityHashMap

/** Logs view metadata only; never reads text, key labels, editor contents, or mutates views. */
object SamsungKeyboardDiagnostics {
    private const val IME_SERVICE = "android.inputmethodservice.InputMethodService"
    private const val MAX_NODES = 350
    private const val MAX_DEPTH = 24
    private const val POST_DELAY_MS = 300L

    private val dumpedRoots = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())

    fun install(): Int = HookEnv.findClass(IME_SERVICE).hookAllAfter("onStartInputView") { chain, _ ->
        try {
            val window = chain.thisObject.call("getWindow")?.call("getWindow") as? Window
            val decor = window?.decorView ?: return@hookAllAfter
            decor.postDelayed({ dumpTree(decor) }, POST_DELAY_MS)
        } catch (t: Throwable) {
            HookEnv.log("Samsung IME diagnostic: unable to obtain IME decor", t)
        }
    }

    private fun dumpTree(root: View) {
        if (!dumpedRoots.add(root)) return
        val seen = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        val out = StringBuilder()
        out.append("SamsungIME_TREE_BEGIN package=com.samsung.android.honeyboard")
        out.append(" root=").append(root.javaClass.name)
        out.append(" size=").append(root.width).append('x').append(root.height)
        var count = 0

        fun walk(view: View, depth: Int) {
            if (count >= MAX_NODES || depth > MAX_DEPTH || !seen.add(view)) return
            count++
            out.append('\n').append("  ".repeat(depth))
            out.append(view.javaClass.name)
            out.append(" id=").append(resourceName(view))
            out.append(" size=").append(view.width).append('x').append(view.height)
            out.append(" pos=").append(view.left).append(',').append(view.top)
            out.append(" shown=").append(view.isShown)
            out.append(" vis=").append(view.visibility)
            out.append(" click=").append(view.isClickable)
            out.append(" bg=").append(drawableName(view.background))
            out.append(" fg=").append(drawableName(view.foreground))
            if (view is ViewGroup) {
                out.append(" children=").append(view.childCount)
                for (i in 0 until view.childCount) walk(view.getChildAt(i), depth + 1)
            }
        }

        walk(root, 0)
        if (count >= MAX_NODES) out.append("\n<NODE_LIMIT_REACHED>")
        out.append("\nSamsungIME_TREE_END nodes=").append(count)
        val lines = out.toString().lines()
        emit(lines.first())
        lines.drop(1).chunked(12).forEach { emit(it.joinToString(" | ")) }
        emit(lines.last())
    }

    private fun emit(message: String) {
        Log.i("GlassLayerIME", message)
        HookEnv.log(message)
    }

    private fun resourceName(view: View): String {
        if (view.id == View.NO_ID) return "-"
        return try {
            view.resources.getResourceName(view.id)
        } catch (_: Throwable) {
            "0x${view.id.toString(16)}"
        }
    }

    private fun drawableName(drawable: Drawable?): String = drawable?.javaClass?.name ?: "-"
}
