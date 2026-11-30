package com.drdisagree.glasslayer.xposed.systemui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.View
import com.drdisagree.glasslayer.data.source.PrefKeys
import com.drdisagree.glasslayer.xposed.glass.BackdropCapture
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Adds a subtle, Samsung-only glass-cap bevel after the native key content is drawn.
 * It never replaces the key background, label, icon, ripple or touch handling.
 */
internal object SamsungKeyBevel {

    private val states = WeakHashMap<View, KeyState>()

    fun draw(view: View, canvas: Canvas) {
        if (!GlassConfig.samsungKeyboardActive || !BackdropCapture.isAvailable) return
        val shape = SolidShapes.of(view.background) ?: return
        val style = GlassConfig.surface(PrefKeys.SAMSUNG_KEYBOARD).style
        states.getOrPut(view) { KeyState() }.draw(
            view,
            shape,
            canvas,
            style.reflection,
            style.shadow
        )
    }

    private class KeyState {
        private val bounds = RectF()
        private val path = Path()
        private val radii = FloatArray(RADII)
        private val nextRadii = FloatArray(RADII)
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }

        private var left = Float.NaN
        private var top = Float.NaN
        private var right = Float.NaN
        private var bottom = Float.NaN
        private var density = Float.NaN
        private var reflection = Float.NaN
        private var shadow = Float.NaN

        fun draw(
            view: View,
            shape: GradientDrawable,
            canvas: Canvas,
            reflectionValue: Float,
            shadowValue: Float
        ) {
            val source = shape.bounds
            val newLeft = if (source.isEmpty) 0f else source.left.toFloat()
            val newTop = if (source.isEmpty) 0f else source.top.toFloat()
            val newRight = if (source.isEmpty) view.width.toFloat() else source.right.toFloat()
            val newBottom = if (source.isEmpty) view.height.toFloat() else source.bottom.toFloat()
            if (newRight <= newLeft || newBottom <= newTop) return

            val newDensity = view.resources.displayMetrics.density
            val newReflection = reflectionValue.coerceIn(0f, 1.5f)
            val newShadow = shadowValue.coerceIn(0f, 1.5f)
            val maxRadius = minOf(newRight - newLeft, newBottom - newTop) / 2f
            val sourceRadii = shape.cornerRadii

            if (shape.shape == GradientDrawable.OVAL) {
                nextRadii.fill(maxRadius)
            } else if (sourceRadii != null && sourceRadii.size == RADII) {
                sourceRadii.forEachIndexed { index, value ->
                    nextRadii[index] = value.coerceIn(0f, maxRadius)
                }
            } else {
                nextRadii.fill(shape.cornerRadius.coerceIn(0f, maxRadius))
            }

            val changed = left != newLeft || top != newTop || right != newRight ||
                bottom != newBottom || density != newDensity ||
                reflection != newReflection || shadow != newShadow ||
                !radii.contentEquals(nextRadii)

            if (changed) {
                left = newLeft
                top = newTop
                right = newRight
                bottom = newBottom
                density = newDensity
                reflection = newReflection
                shadow = newShadow
                bounds.set(left, top, right, bottom)
                nextRadii.copyInto(radii)
                rebuild()
            }

            val save = canvas.save()
            canvas.clipPath(path)
            canvas.drawRect(bounds, bodyPaint)
            canvas.restoreToCount(save)
            canvas.drawPath(path, edgePaint)
        }

        private fun rebuild() {
            path.rewind()
            path.addRoundRect(bounds, radii, Path.Direction.CW)

            bodyPaint.shader = LinearGradient(
                0f,
                bounds.top,
                0f,
                bounds.bottom,
                intArrayOf(
                    white(0.12f * reflection),
                    white(0.025f * reflection),
                    Color.TRANSPARENT,
                    black(0.16f * shadow)
                ),
                floatArrayOf(0f, 0.22f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )

            edgePaint.strokeWidth = 0.85f * density
            edgePaint.shader = LinearGradient(
                0f,
                bounds.top,
                0f,
                bounds.bottom,
                intArrayOf(
                    white(0.34f * reflection),
                    white(0.10f * reflection),
                    Color.TRANSPARENT,
                    black(0.30f * shadow)
                ),
                floatArrayOf(0f, 0.22f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        private fun white(alpha: Float): Int =
            Color.argb((alpha.coerceIn(0f, 0.45f) * 255f).roundToInt(), 255, 255, 255)

        private fun black(alpha: Float): Int =
            Color.argb((alpha.coerceIn(0f, 0.40f) * 255f).roundToInt(), 0, 0, 0)
    }

    private const val RADII = 8
}
