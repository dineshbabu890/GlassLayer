
package com.drdisagree.glasslayer.xposed.glass

import android.graphics.Color
import android.graphics.RuntimeShader

object LiquidGlassShader {

    private const val REFRACTION_RATIO = 0.18f
    private const val MAX_EDGE_PX = 40f
    private const val DISPERSION = 0.06f
    private const val SATURATION = 1.15f
    private const val RIM_WIDTH = 2.5f

    private const val SOURCE = """
        uniform shader image;
        uniform float2 origin;
        uniform float2 size;
        uniform float4 radii;
        uniform float refraction;
        uniform float edge;
        uniform float dispersion;
        uniform float rim;
        uniform float rimWidth;
        uniform float overlay;
        uniform float reflection;
        uniform float shadow;
        uniform float saturation;
        uniform float4 dim;
        uniform float join;
        uniform float2 joinOrigin;
        uniform float2 joinSize;
        uniform float4 joinRadii;
        uniform float2 lightDir;

        float corner(float2 a, float r) {
            float2 q = r - a;
            float k = max(min(edge * 0.5, r), 1.0);
            float h = clamp(0.5 + 0.5 * (q.y - q.x) / k, 0.0, 1.0);
            float inside = mix(q.x, q.y, h) + k * h * (1.0 - h);
            return length(max(q, 0.0)) + min(inside, 0.0) - r;
        }

        float roundedBox(float2 p, float2 boxSize, float4 corners) {
            float2 far = boxSize - p;
            float d = corner(p, corners.x);
            d = max(d, corner(float2(far.x, p.y), corners.y));
            d = max(d, corner(far, corners.z));
            return max(d, corner(float2(p.x, far.y), corners.w));
        }

        float shape(float2 coord) {
            float d = roundedBox(coord - origin, size, radii);
            if (join > 0.5) {
                d = min(d, roundedBox(coord - joinOrigin, joinSize, joinRadii));
            }
            return d;
        }

        half4 sampleGlass(float2 point) {
            return image.eval(point);
        }

        half4 main(float2 coord) {
            float2 e = float2(1.0, 0.0);
            float d = shape(coord);

            // Surface normal from the rounded-rectangle distance field.
            float2 normal = float2(
                shape(coord + e.xy) - shape(coord - e.xy),
                shape(coord + e.yx) - shape(coord - e.yx)
            );
            normal = normal / max(length(normal), 0.0001);

            // Glisse-inspired optical bend:
            // the strongest displacement is at the rim and fades inward.
            float x = clamp(-d / max(edge, 0.001), 0.0, 1.0);
            float pullCurve = 1.0 - sqrt(max((2.0 - x) * x, 0.0));
            float pull = refraction * pullCurve;

            // Chromatic separation follows the surface normal.
            // The total red-to-blue separation remains comparable
            // to the previous three-channel dispersion model.
            float2 base = coord - normal * pull;
            float2 spread = normal * pull * dispersion;

            float rimBand = smoothstep(-rimWidth, 0.0, d);
            float light = clamp(dot(normal, lightDir), 0.0, 1.0);
            float shade = clamp(
                dot(normal, normalize(float2(0.5, 0.85))),
                0.0,
                1.0
            );

            if (overlay > 0.5) {
                half highlight = half(clamp(
                    rim * rimBand * (0.18 + 0.5 * light) +
                    reflection * pullCurve * 0.12 * light,
                    0.0,
                    1.0
                ));

                half darken = half(clamp(
                    shadow * pullCurve * 0.06 * shade,
                    0.0,
                    1.0
                ));

                return half4(
                    highlight,
                    highlight,
                    highlight,
                    clamp(highlight + darken, 0.0, 1.0)
                );
            }

            // Seven optical readings along the refracted path.
            // Red samples farther out; blue samples farther inward;
            // green is weighted around the centre.
            half4 color;

            if (dot(spread, spread) < 0.04) {
                color = sampleGlass(base);
            } else {
                half4 a = sampleGlass(base + spread);
                half4 b = sampleGlass(base + spread * 0.6667);
                half4 c = sampleGlass(base + spread * 0.3333);
                half4 mid = sampleGlass(base);
                half4 e1 = sampleGlass(base - spread * 0.3333);
                half4 f = sampleGlass(base - spread * 0.6667);
                half4 g = sampleGlass(base - spread);

                color = half4(
                    (a.r + b.r * 0.6667 + c.r * 0.3333) * 0.5,
                    (b.g * 0.3333 + c.g * 0.6667 +
                     mid.g + e1.g * 0.6667 +
                     f.g * 0.3333) / 3.0,
                    (e1.b * 0.3333 + f.b * 0.6667 +
                     g.b) * 0.5,
                    (a.a + b.a + c.a + mid.a +
                     e1.a + f.a + g.a) / 7.0
                );
            }

            // Preserve GlassLayer's existing tint and saturation behaviour.
            half luma = dot(
                color.rgb,
                half3(0.2126, 0.7152, 0.0722)
            );

            color.rgb = clamp(
                mix(half3(luma), color.rgb, half(saturation)),
                0.0,
                1.0
            );

            color.rgb = mix(
                color.rgb,
                half3(dim.rgb),
                half(dim.a)
            );

            // Existing directional rim and reflection treatment.
            half lit = half(clamp(
                rim * rimBand * (0.18 + 0.5 * light) +
                reflection * pullCurve * 0.12 * light,
                0.0,
                1.0
            ));

            half dark = half(clamp(
                shadow * pullCurve * 0.06 * shade,
                0.0,
                1.0
            ));

            color.rgb += half3(lit);
            color.rgb -= half3(dark * color.a);
            color.a = clamp(max(color.a, lit + dark), 0.0, 1.0);
            color.rgb = clamp(color.rgb, 0.0, color.a);

            if (color.a < 0.02) {
                return half4(0.0);
            }

            return color;
        }
    """

    fun create(): RuntimeShader = RuntimeShader(SOURCE)

    fun join(shader: RuntimeShader, join: GlassJoin, offset: Float, scale: Float) {
        val rect = join.rect
        if (rect.isEmpty) return

        val width = rect.width() * scale
        val height = rect.height() * scale
        val radii = join.radii

        val topLeft = radii[0].coerceAtLeast(0f) * scale
        val topRight = radii[2].coerceAtLeast(0f) * scale
        val bottomRight = radii[4].coerceAtLeast(0f) * scale
        val bottomLeft = radii[6].coerceAtLeast(0f) * scale

        val fit = fitScale(
            width,
            height,
            topLeft,
            topRight,
            bottomRight,
            bottomLeft
        )

        shader.setFloatUniform("join", 1f)
        shader.setFloatUniform(
            "joinOrigin",
            offset + rect.left * scale,
            offset + rect.top * scale
        )
        shader.setFloatUniform("joinSize", width, height)
        shader.setFloatUniform(
            "joinRadii",
            topLeft * fit,
            topRight * fit,
            bottomRight * fit,
            bottomLeft * fit
        )
    }

    fun update(
        shader: RuntimeShader,
        originX: Float,
        originY: Float,
        width: Float,
        height: Float,
        radii: FloatArray,
        tint: Int,
        style: LiquidGlassStyle,
        resolution: Float = 1f,
        lightX: Float = GlassLight.defaultX,
        lightY: Float = GlassLight.defaultY
    ) {
        shader.setFloatUniform("lightDir", lightX, lightY)

        val base = (minOf(width, height) * REFRACTION_RATIO)
            .coerceAtMost(MAX_EDGE_PX * resolution)

        shader.setFloatUniform("origin", originX, originY)
        shader.setFloatUniform("size", width, height)

        val topLeft = radii[0].coerceAtLeast(0f)
        val topRight = radii[1].coerceAtLeast(0f)
        val bottomRight = radii[2].coerceAtLeast(0f)
        val bottomLeft = radii[3].coerceAtLeast(0f)

        val fit = fitScale(
            width,
            height,
            topLeft,
            topRight,
            bottomRight,
            bottomLeft
        )

        shader.setFloatUniform(
            "radii",
            topLeft * fit,
            topRight * fit,
            bottomRight * fit,
            bottomLeft * fit
        )

        shader.setFloatUniform("refraction", base * style.refraction)
        shader.setFloatUniform("edge", base.coerceAtLeast(1f))
        shader.setFloatUniform("dispersion", DISPERSION)
        shader.setFloatUniform("rim", style.rim)
        shader.setFloatUniform("overlay", if (style.overlay) 1f else 0f)
        shader.setFloatUniform(
            "rimWidth",
            (RIM_WIDTH * resolution).coerceAtLeast(1f)
        )
        shader.setFloatUniform("reflection", style.reflection)
        shader.setFloatUniform("shadow", style.shadow)
        shader.setFloatUniform("saturation", SATURATION)
        shader.setFloatUniform("join", 0f)

        shader.setFloatUniform(
            "dim",
            Color.red(tint) / 255f,
            Color.green(tint) / 255f,
            Color.blue(tint) / 255f,
            Color.alpha(tint) / 255f
        )
    }

    private fun fitScale(
        width: Float,
        height: Float,
        topLeft: Float,
        topRight: Float,
        bottomRight: Float,
        bottomLeft: Float
    ): Float {
        var scale = 1f
        scale = minOf(scale, sideScale(width, topLeft + topRight))
        scale = minOf(scale, sideScale(height, topRight + bottomRight))
        scale = minOf(scale, sideScale(width, bottomRight + bottomLeft))
        scale = minOf(scale, sideScale(height, bottomLeft + topLeft))
        return scale
    }

    private fun sideScale(side: Float, sum: Float): Float =
        if (sum > side && sum > 0f) side / sum else 1f
}
