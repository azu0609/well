package computer.bake.well.composer

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

internal data class AuroraPalette(val core: Color, val drift: Color, val edge: Color) {
    fun mix(other: AuroraPalette, t: Float) =
        AuroraPalette(
            lerp(core, other.core, t),
            lerp(drift, other.drift, t),
            lerp(edge, other.edge, t),
        )
}

@Composable
internal fun rememberMaterialAurora(): AuroraPalette {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            AuroraPalette(
                core = Color(context.getColor(android.R.color.system_primary_fixed_dim)),
                drift = Color(context.getColor(android.R.color.system_tertiary_fixed_dim)),
                edge = Color(context.getColor(android.R.color.system_secondary_fixed_dim)),
            )
        } else {
            AuroraPalette(
                core = Color(context.getColor(android.R.color.system_accent1_200)),
                drift = Color(context.getColor(android.R.color.system_accent3_200)),
                edge = Color(context.getColor(android.R.color.system_accent2_200)),
            )
        }
    }
}

internal fun DrawScope.aurora(
    shader: RuntimeShader,
    horizon: Float,
    focus: Float,
    time: Float,
    level: Float,
    dark: Boolean,
    palette: AuroraPalette,
) {
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("horizon", horizon)
    shader.setFloatUniform("focus", focus)
    shader.setFloatUniform("time", time)
    shader.setFloatUniform("level", level)
    shader.setFloatUniform("dark", if (dark) 1f else 0f)
    shader.setColorUniform("colorA", palette.core.toArgb())
    shader.setColorUniform("colorB", palette.drift.toArgb())
    shader.setColorUniform("colorC", palette.edge.toArgb())
    drawRect(ShaderBrush(shader))
}

internal const val AuroraShader =
    """
uniform float2 size;
uniform float horizon;
uniform float focus;
uniform float time;
uniform float level;
uniform float dark;
layout(color) uniform half4 colorA;
layout(color) uniform half4 colorB;
layout(color) uniform half4 colorC;

float hash(float2 q) {
    return fract(sin(dot(q, float2(127.1, 311.7))) * 43758.5453);
}

float drift(float2 q, float t) {
    float a = sin(q.x * 2.2 + t * 0.48 + 0.8 * cos(q.y * 1.9 - t * 0.34));
    float b = cos(q.y * 2.4 - t * 0.40 + 0.8 * sin(q.x * 1.7 + t * 0.42));
    return 0.25 * (a + b);
}

float ribbon(float y, float center, float thickness, float trail) {
    float d = y - center;
    float sigma = mix(thickness, trail, smoothstep(-thickness, thickness, d));
    float t = d / sigma;
    return exp(-t * t);
}

half4 main(float2 xy) {
    float width = max(size.x, 1.0);
    float2 p = float2((xy.x - width * 0.5) / width, (horizon - xy.y) / width);
    float dx = p.x - focus * 0.26;

    float w1 = drift(float2(p.x * 1.4, p.y * 0.9), time);
    float w2 = drift(float2(p.x * 1.6 + 2.3, p.y * 1.0 - 1.5), -time * 0.85);

    float y = p.y - 0.075 * (1.0 - 2.2 * dx * dx);

    float c1 = 0.04 + 0.11 * level
        + 0.09 * sin(p.x * 3.1 + time * 0.55 + w1 * 2.0)
        + 0.035 * cos(p.x * 5.0 - time * 0.35);
    float r1 = ribbon(y, c1, 0.10 + 0.04 * level, 0.26 + 0.14 * level);

    float c2 = 0.18 + 0.22 * level
        + 0.11 * sin(p.x * 2.4 - time * 0.42 + w2 * 2.2 + 1.4)
        + 0.035 * sin(p.x * 4.2 + time * 0.30);
    float r2 = ribbon(y, c2, 0.095 + 0.045 * level, 0.34 + 0.18 * level);

    float c3 = 0.32 + 0.30 * level
        + 0.12 * cos(p.x * 2.0 + time * 0.34 + w1 * 1.8 - 0.8);
    float r3 = ribbon(y, c3, 0.11 + 0.05 * level, 0.38 + 0.20 * level) * (0.45 + 0.55 * level);

    float focusBeam = exp(-dx * dx * 3.2);
    float baseGlow = smoothstep(0.36 + 0.20 * level + w1 * 0.12, -0.24, y)
        * (0.65 + 0.35 * focusBeam);

    float t1 = (y - c1) / (0.045 + 0.025 * level);
    float t2 = (y - c2) / (0.055 + 0.030 * level);
    float fold = clamp(
        (exp(-t1 * t1) * (0.45 + 0.55 * (0.5 + w2)) * 0.42
            + exp(-t2 * t2) * (0.40 + 0.60 * (0.5 + w1)) * 0.32)
            * (0.55 + 0.65 * level),
        0.0,
        0.70
    );

    float wA = baseGlow * 0.78 + r1 * 0.85;
    float wB = r2 * 0.95 + r1 * (0.30 + 0.35 * smoothstep(-0.42, 0.42, p.x + w1 * 0.45));
    float wC = r3 * 1.00 + r1 * (0.30 + 0.35 * smoothstep(0.42, -0.42, p.x + w2 * 0.45));
    float3 col = (float3(colorA.rgb) * wA + float3(colorB.rgb) * wB + float3(colorC.rgb) * wC)
        / max(wA + wB + wC, 0.001);

    float lift = mix(fold * 0.18, fold * 0.32, dark);
    col = mix(col, float3(1.0), lift);

    float upperFade = smoothstep(1.12 + 0.36 * level, 0.0, y);
    float density = (baseGlow * 0.50 + r1 * 0.40 + r2 * 0.34 + r3 * 0.26 + fold * 0.24) * upperFade;
    float intensity = mix(0.60 + 0.30 * level, 0.48 + 0.32 * level, dark);
    float a = clamp(density * intensity + (hash(xy) - 0.5) / 255.0, 0.0, 0.88);
    return half4(half3(clamp(col, 0.0, 1.0) * a), half(a));
}
"""
