package com.drdisagree.glasslayer.xposed.systemui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.core.graphics.ColorUtils
import com.drdisagree.glasslayer.data.source.PrefKeys
import com.drdisagree.glasslayer.xposed.hook.Guard
import com.drdisagree.glasslayer.xposed.glass.BackdropCapture
import com.drdisagree.glasslayer.xposed.hook.HookEnv
import com.drdisagree.glasslayer.xposed.hook.call
import com.drdisagree.glasslayer.xposed.hook.hookAllAfter
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Samsung Keyboard adapter for the HoneyBoard / HoneyTea hierarchy observed on-device.
 * The adapter only changes drawable alpha while the keyboard surface is active. Key labels,
 * icons, touch layers, click dispatch and Samsung's view objects remain untouched.
 */
object SamsungKeyboardGlass {

    private const val IME_SERVICE = "android.inputmethodservice.InputMethodService"
    private const val HONEY_BOARD_LAYOUT = "com.samsung.android.honeyboard.keyboard.view.HoneyBoardLayout"
    private const val HONEY_TEA_HOLDER = "com.samsung.android.keyscafe.honeytea.widget.HoneyTeaKeyboardViewHolder"
    private const val HONEY_TEA_KEY = "com.samsung.android.keyscafe.honeytea.widget.HoneyTeaKeyView"
    private const val TOOLBAR_ENTRY = "beehive_primary_constraint_layout"
    private const val TOP_RADIUS_DP = 12f
    private const val LOG_TAG = "SamsungKeyboardGlass"

    private val trackedDecor = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val panelRadiusDp = WeakHashMap<View, Float>()
    private val panelBackgrounds = WeakHashMap<View, PanelBackground>()
    private val blurDrawables = WeakHashMap<View, Drawable>()
    private val mutated = Collections.newSetFromMap(WeakHashMap<Drawable, Boolean>())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastReport: String? = null

    private data class PanelBackground(
        val original: Drawable,
        val replacement: GradientDrawable
    )

    private data class BoardViews(
        var board: View? = null,
        var toolbar: View? = null,
        var keyboardHolder: View? = null,
        val keys: MutableList<View> = ArrayList()
    )

    fun install(): Int = HookEnv.findClass(IME_SERVICE).hookAllAfter("onStartInputView") { chain, _ ->
        try {
            val window = chain.thisObject.call("getWindow")?.call("getWindow") as? Window
                ?: return@hookAllAfter
            val decor = window.decorView
            decor.post { Guard.run("$LOG_TAG.attach", Unit) { track(decor) } }
        } catch (throwable: Throwable) {
            HookEnv.log("Samsung Keyboard: unable to obtain IME window", throwable)
        }
    }

    private fun track(decor: View) {
        if (trackedDecor.add(decor)) {
            decor.viewTreeObserver.addOnGlobalLayoutListener {
                Guard.run("$LOG_TAG.layout", Unit) { scan(decor) }
            }
        }
        scan(decor)
    }

    private fun scan(decor: View) {
        if (!decor.isAttachedToWindow || decor.width <= 0) return
        val found = BoardViews()
        findBoard(decor, found)
        val board = found.board ?: return
        if (!board.isShown || board.width <= 0 || board.height <= 0) return

        var panelsAttached = 0
        val toolbar = found.toolbar
        if (toolbar != null && toolbar.isShown && attachPanel(toolbar, TOP_RADIUS_DP)) panelsAttached++

        val holder = found.keyboardHolder
        if (holder != null && holder.isShown && attachPanel(holder, 0f)) panelsAttached++

        var keysAttached = 0
        found.keys.forEach { key ->
            if (key.isShown && attachKey(key)) keysAttached++
        }

        val state = "board=${board.width}x${board.height} panels=$panelsAttached keys=$keysAttached " +
            "nativeGlass=${BackdropCapture.isAvailable} active=${GlassConfig.samsungKeyboardActive}"
        if (state != lastReport) {
            lastReport = state
            HookEnv.log("$LOG_TAG: $state")
        }
    }

    private fun findBoard(view: View, found: BoardViews) {
        if (view.javaClass.name == HONEY_BOARD_LAYOUT && view.isShown && view.width > 0 && view.height > 0) {
            found.board = view
            collectBoardChildren(view, found)
            return
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findBoard(view.getChildAt(index), found)
        }
    }

    private fun collectBoardChildren(view: View, found: BoardViews) {
        if (entryName(view) == TOOLBAR_ENTRY && view.width > 0 && view.height > 0) found.toolbar = view
        when (view.javaClass.name) {
            HONEY_TEA_HOLDER -> found.keyboardHolder = view
            HONEY_TEA_KEY -> found.keys.add(view)
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) collectBoardChildren(view.getChildAt(index), found)
        }
    }

    private fun entryName(view: View): String? {
        if (view.id == View.NO_ID) return null
        return try {
            view.resources.getResourceEntryName(view.id)
        } catch (_: Throwable) {
            null
        }
    }

    private fun attachPanel(view: View, radiusDp: Float): Boolean {
        if (view.background == null || view.width <= 0 || view.height <= 0) return false
        panelRadiusDp[view] = radiusDp

        val slab = KeyboardSlabDrawable(
            blur = { blurOf(view) },
            color = { slabColor(view) },
            topRadius = { radiusPx(view) },
            extend = { 0 }
        )
        ViewGlassUnderlay.attach(
            view = view,
            surfaceKey = PrefKeys.SAMSUNG_KEYBOARD,
            active = { GlassConfig.samsungKeyboardActive },
            tint = { 0f },
            source = { panelSource(it) },
            rimOnTop = true,
            sheenOnTop = true,
            backdrop = { target -> slab.also { it.setBounds(0, 0, target.width, target.height) } },
            glassAvailable = { BackdropCapture.isAvailable }
        )
        updateBlur(view)
        return true
    }

    private fun attachKey(view: View): Boolean {
        val background = view.background ?: return false
        if (SolidShapes.of(background) == null) return false

        ViewGlassUnderlay.attach(
            view = view,
            surfaceKey = PrefKeys.SAMSUNG_KEYBOARD,
            active = { GlassConfig.samsungKeyboardActive },
            tint = {
                if (AccentColors.isAccent(view)) GlassConfig.samsungKeyboardAccentTint
                else GlassConfig.samsungKeyboardKeyTint
            },
            source = { keySource(it) },
            tintInGlass = true,
            rimOnTop = true,
            sheenOnTop = false,
            glassAvailable = { BackdropCapture.isAvailable },
            afterDraw = { key, canvas -> SamsungKeyBevel.draw(key, canvas) }
        )
        return true
    }

    /**
     * ColorDrawable has no useful corner geometry for ViewGlassDrawable. When the keyboard
     * glass setting is active, replace only the two identified, non-interactive panel fills
     * with an equivalent GradientDrawable. The original drawable is restored when disabled.
     */
    private fun panelSource(view: View): Drawable? {
        if (!GlassConfig.samsungKeyboardActive) return null
        val current = view.background ?: return null
        val existing = panelBackgrounds[view]
        if (existing != null && current === existing.replacement) return existing.replacement

        if (existing != null) panelBackgrounds.remove(view)
        val colorBackground = current as? ColorDrawable
        if (colorBackground != null) {
            val radius = radiusPx(view)
            val replacement = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(colorBackground.color)
                alpha = colorBackground.alpha
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
                state = colorBackground.state
                level = colorBackground.level
            }
            panelBackgrounds[view] = PanelBackground(current, replacement)
            view.background = replacement
            return replacement
        }

        val fill = SolidShapes.of(current) ?: current
        if (mutated.add(fill)) fill.mutate()
        return fill
    }

    private fun keySource(view: View): Drawable? {
        val background = view.background ?: return null
        val fill = SolidShapes.of(background) ?: background
        if (mutated.add(fill)) fill.mutate()
        return fill
    }

    private fun slabColor(view: View): Int {
        val color = panelBackgrounds[view]?.replacement?.color?.getColorForState(view.drawableState, Color.TRANSPARENT)
            ?: (view.background as? ColorDrawable)?.color
            ?: SolidShapes.of(view.background)?.color?.getColorForState(view.drawableState, Color.TRANSPARENT)
            ?: Color.TRANSPARENT
        if (Color.alpha(color) == 0) return Color.TRANSPARENT
        val alpha = (Color.alpha(color) * GlassConfig.samsungKeyboardTint).roundToInt().coerceIn(0, 255)
        return ColorUtils.setAlphaComponent(color, alpha)
    }

    private fun blurOf(view: View): Drawable? {
        blurDrawables[view]?.let { return it }
        val blur = view.call("getViewRootImpl")
            .call("createBackgroundBlurDrawable") as? Drawable ?: return null
        blurDrawables[view] = blur
        updateBlur(view)
        return blur
    }

    private fun updateBlur(view: View) {
        val blur = blurDrawables[view] ?: return
        val radius = radiusPx(view)
        blur.call("setCornerRadius", radius, radius, 0f, 0f)
        val blurRadius = if (GlassConfig.samsungKeyboardActive) {
            GlassConfig.surface(PrefKeys.SAMSUNG_KEYBOARD).blurRadiusPx.roundToInt()
        } else {
            0
        }
        blur.call("setBlurRadius", blurRadius)
    }

    private fun radiusPx(view: View): Float =
        (panelRadiusDp[view] ?: 0f) * view.resources.displayMetrics.density

    private fun restorePanelBackgrounds() {
        panelBackgrounds.entries.toList().forEach { (view, record) ->
            if (view.background === record.replacement) view.background = record.original
            panelBackgrounds.remove(view)
        }
    }

    fun refresh() {
        mainHandler.post {
            if (!GlassConfig.samsungKeyboardActive) restorePanelBackgrounds()
            blurDrawables.keys.toList().forEach(::updateBlur)
            ViewGlassUnderlay.refresh()
            trackedDecor.toList().forEach { decor ->
                Guard.run("$LOG_TAG.refresh", Unit) { scan(decor) }
            }
        }
    }
}
