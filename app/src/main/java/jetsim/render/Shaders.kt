package jetsim.render

/**
 * GLSL ES 3.00 sources. Every shader is a `const val NAME_VS` or `NAME_FS` raw string so
 * tools/check_shaders.py can pull them out and compile them in CI with glslangValidator:
 * a shader error would otherwise only show up as a crash on the phone.
 *
 * Shared conventions: positions arrive camera-relative (the camera sits at the origin),
 * so length(position) is the distance used for fog.
 */
object Shaders {
    const val SKY_VS = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vNdc;
void main() {
    vNdc = aPos;
    gl_Position = vec4(aPos, 0.9999, 1.0);
}
"""

    const val SKY_FS = """#version 300 es
precision highp float;
in vec2 vNdc;
uniform mat4 uInvViewProj;
uniform vec3 uSunDir;
uniform float uAltitude;
out vec4 frag;
void main() {
    vec4 far = uInvViewProj * vec4(vNdc, 1.0, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    float high = clamp(uAltitude / 30000.0, 0.0, 1.0);
    vec3 zenith = mix(vec3(0.20, 0.40, 0.80), vec3(0.01, 0.02, 0.08), high);
    vec3 horizon = mix(vec3(0.74, 0.83, 0.93), vec3(0.42, 0.58, 0.82), high);
    float up = max(dir.y, 0.0);
    vec3 col = mix(horizon, zenith, pow(up, 0.45));
    // A thin bright haze band right at the horizon.
    col = mix(col, horizon * 1.06, exp(-up * 30.0) * (1.0 - high));
    if (dir.y < 0.0) col = horizon * 0.92;
    float sun = max(dot(dir, uSunDir), 0.0);
    col += vec3(1.0, 0.92, 0.75) * pow(sun, 600.0) * 3.0;
    col += vec3(0.30, 0.24, 0.12) * pow(sun, 10.0) * (1.0 - 0.6 * high);
    frag = vec4(col, 1.0);
}
"""

    const val GROUND_VS = """#version 300 es
layout(location = 0) in vec2 aPos;
uniform mat4 uViewProj;
uniform float uCamAlt;
uniform vec2 uOffset;
out vec2 vWorld;
out float vDist;
void main() {
    vec3 rel = vec3(aPos.x, -uCamAlt, aPos.y);
    vWorld = aPos + uOffset;
    vDist = length(rel);
    gl_Position = uViewProj * vec4(rel, 1.0);
}
"""

    /**
     * Farmland. vWorld is GL x (east) and z (south) in metres, wrapped at 48 km, so every
     * pattern size here must divide 48000: fields 400 m, crop rows 5 m, roads 2400 m,
     * woods 1500 m, light 6000 m and 960 m, grain 25 m.
     */
    const val GROUND_FS = """#version 300 es
precision highp float;
in vec2 vWorld;
in float vDist;
uniform vec3 uFogColor;
uniform float uFogDensity;
out vec4 frag;
float hash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash(i);
    float b = hash(i + vec2(1.0, 0.0));
    float c = hash(i + vec2(0.0, 1.0));
    float d = hash(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}
void main() {
    vec2 p = vWorld;
    vec2 cell = floor(p / 400.0);
    float field = hash(cell);
    float field2 = hash(cell + 17.0);
    float detailFade = 1.0 - smoothstep(20000.0, 60000.0, vDist);

    vec3 col = vec3(0.30, 0.42, 0.22);
    if (field > 0.80) col = vec3(0.54, 0.49, 0.31);
    else if (field > 0.62) col = vec3(0.42, 0.46, 0.24);
    else if (field < 0.12) col = vec3(0.44, 0.35, 0.25);
    else if (field < 0.25) col = vec3(0.21, 0.33, 0.18);
    col = mix(vec3(0.31, 0.41, 0.23), col, detailFade);

    // Crop rows, 5 m apart, running north-south or east-west by field.
    float near = 1.0 - smoothstep(800.0, 5000.0, vDist);
    vec2 rowDir = field2 > 0.5 ? vec2(1.0, 0.0) : vec2(0.0, 1.0);
    float rows = sin(dot(p, rowDir) * 1.2566371);
    col *= 1.0 + rows * 0.07 * near * step(0.25, field);

    // Hedgerows along field edges.
    vec2 f = fract(p / 400.0);
    float edge = min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y)) * 400.0;
    float hedge = 1.0 - smoothstep(1.5, 4.5, edge);
    col = mix(col, vec3(0.11, 0.19, 0.09), hedge * 0.75 * (1.0 - smoothstep(2500.0, 10000.0, vDist)));

    // Woods.
    float wood = smoothstep(0.66, 0.70, noise(p / 1500.0 + 3.1));
    col = mix(col, vec3(0.12, 0.21, 0.11), wood);

    // Country roads every 2.4 km, kept off the airfield (which repeats with the pattern).
    vec2 q = mod(p + 24000.0, 48000.0) - 24000.0;
    bool airfield = abs(q.x) < 900.0 && q.y > -3400.0 && q.y < 400.0;
    vec2 r = abs(fract((p + 1200.0) / 2400.0) - 0.5) * 2400.0;
    float rd = min(r.x, r.y);
    float aa = max(fwidth(rd) * 1.5, 0.5);
    float road = 1.0 - smoothstep(3.5, 3.5 + aa, rd);
    if (!airfield) col = mix(col, vec3(0.36, 0.35, 0.33), road * (1.0 - smoothstep(15000.0, 35000.0, vDist)));

    // Broad light and colour variation, then fine grain up close.
    col *= 0.82 + 0.30 * noise(p / 6000.0) + 0.10 * (noise(p / 960.0) - 0.5);
    col *= 1.0 + (noise(p / 25.0) - 0.5) * 0.18 * (1.0 - smoothstep(400.0, 3000.0, vDist));

    float fog = 1.0 - exp(-vDist * uFogDensity);
    frag = vec4(mix(col, uFogColor, fog), 1.0);
}
"""

    /** Airfield surfaces (kind 0 runway, 1 taxiway, 2 apron) and, with uMode 1, the shadow. */
    const val FLAT_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aLocal;
layout(location = 2) in float aKind;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec2 vLocal;
out float vDist;
flat out float vKind;
void main() {
    vLocal = aLocal;
    vKind = aKind;
    vDist = length((uModel * vec4(aPos, 1.0)).xyz);
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    const val FLAT_FS = """#version 300 es
precision highp float;
in vec2 vLocal;
in float vDist;
flat in float vKind;
uniform int uMode;
uniform float uAlpha;
uniform vec3 uFogColor;
uniform float uFogDensity;
out vec4 frag;
float hash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
void main() {
    if (uMode == 1) {
        float r = length(vLocal);
        frag = vec4(0.0, 0.0, 0.0, uAlpha * (1.0 - smoothstep(0.55, 1.0, r)));
        return;
    }
    float x = vLocal.x;
    float y = vLocal.y;
    float ay = abs(y);
    int kind = int(vKind + 0.5);
    float grain = 1.0 + (hash(floor(vLocal * 3.0)) - 0.5) * 0.10 * (1.0 - smoothstep(60.0, 300.0, vDist));
    vec3 col;
    if (kind == 1) {
        col = vec3(0.26, 0.26, 0.26) * grain;
        if (ay < 0.25) col = vec3(0.86, 0.68, 0.12);
        if (ay > 10.6 && ay < 11.0) col = vec3(0.80, 0.64, 0.12);
    } else if (kind == 2) {
        col = vec3(0.47, 0.47, 0.45) * grain;
        vec2 g = abs(fract(vLocal / 7.5 + 0.5) - 0.5) * 7.5;
        if (min(g.x, g.y) < 0.1 && vDist < 600.0) col *= 0.82;
    } else {
        col = vec3(0.20, 0.20, 0.21) * grain;
        // Rubber from touchdowns at both ends.
        float tyre = (smoothstep(250.0, 400.0, x) * (1.0 - smoothstep(700.0, 1000.0, x))
            + smoothstep(2000.0, 2300.0, x) * (1.0 - smoothstep(2600.0, 2750.0, x)))
            * (1.0 - smoothstep(4.0, 9.0, ay));
        col *= 1.0 - 0.35 * tyre;
        bool white = false;
        if (ay < 0.45 && mod(x, 60.0) < 30.0 && x > 120.0 && x < 2880.0) white = true;
        if (ay > 21.3 && ay < 22.2) white = true;
        if ((x > 6.0 && x < 54.0) || (x > 2946.0 && x < 2994.0)) {
            if (ay < 18.0 && mod(y + 18.0, 3.0) < 1.8) white = true;
        }
        if (((x > 400.0 && x < 460.0) || (x > 2540.0 && x < 2600.0)) && ay > 5.0 && ay < 9.5) white = true;
        if (((x > 150.0 && x < 172.0) || (x > 2828.0 && x < 2850.0)) && ay > 5.0 && ay < 8.0) white = true;
        if (x < 0.0 || x > 3000.0) col = vec3(0.32, 0.32, 0.31) * grain;
        if (white) col = vec3(0.86) * grain;
    }
    float fog = 1.0 - exp(-vDist * uFogDensity);
    frag = vec4(mix(col, uFogColor, fog), 1.0);
}
"""

    /**
     * Solid objects. The fourth colour channel is gloss, 0 (matt) to 1 (canopy glass).
     * Gloss below zero marks a light: drawn at full brightness, unlit. With uUnlit set
     * (the afterburner flame) the fourth channel is opacity instead.
     */
    const val LIT_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColor;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec3 vNormal;
out vec4 vColor;
out vec3 vRel;
void main() {
    vNormal = mat3(uModel) * aNormal;
    vColor = aColor;
    vRel = (uModel * vec4(aPos, 1.0)).xyz;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    const val LIT_FS = """#version 300 es
precision highp float;
in vec3 vNormal;
in vec4 vColor;
in vec3 vRel;
uniform vec3 uSunDir;
uniform vec3 uSkyColor;
uniform int uUnlit;
uniform float uAlpha;
uniform vec3 uFogColor;
uniform float uFogDensity;
out vec4 frag;
void main() {
    vec3 albedo = vColor.rgb;
    float gloss = vColor.a;
    if (uUnlit == 1) {
        frag = vec4(albedo, uAlpha * gloss);
        return;
    }
    vec3 col;
    if (gloss < 0.0) {
        col = albedo;
    } else {
        vec3 n = normalize(vNormal);
        if (!gl_FrontFacing) n = -n;
        vec3 v = normalize(-vRel);
        vec3 l = uSunDir;
        vec3 sunCol = vec3(1.0, 0.95, 0.86);
        float diff = max(dot(n, l), 0.0);
        vec3 hemi = mix(vec3(0.30, 0.28, 0.24), uSkyColor, 0.5 + 0.5 * n.y);
        col = albedo * (hemi * 0.60 + sunCol * diff * 0.85);
        vec3 h = normalize(l + v);
        float spec = pow(max(dot(n, h), 0.0), mix(10.0, 120.0, gloss)) * gloss * 1.4;
        spec *= step(0.0, dot(n, l));
        float fres = pow(1.0 - max(dot(n, v), 0.0), 5.0) * gloss;
        col += sunCol * spec + uSkyColor * fres * 0.45;
    }
    float fog = 1.0 - exp(-length(vRel) * uFogDensity);
    frag = vec4(mix(col, uFogColor, fog), uAlpha);
}
"""

    /** Cloud puffs: billboards that always face the camera, soft round edges, lit from above. */
    const val CLOUD_VS = """#version 300 es
layout(location = 0) in vec3 aCenter;
layout(location = 1) in vec2 aCorner;
layout(location = 2) in vec2 aSizeShade;
uniform mat4 uView;
uniform mat4 uProj;
uniform mat4 uModel;
out vec2 vCorner;
out float vShade;
out float vDist;
void main() {
    vec4 rel = uModel * vec4(aCenter, 1.0);
    vDist = length(rel.xyz);
    vec4 eye = uView * rel;
    eye.xy += aCorner * aSizeShade.x;
    vCorner = aCorner;
    vShade = aSizeShade.y;
    gl_Position = uProj * eye;
}
"""

    const val CLOUD_FS = """#version 300 es
precision highp float;
in vec2 vCorner;
in float vShade;
in float vDist;
uniform vec3 uFogColor;
uniform float uFogDensity;
out vec4 frag;
void main() {
    float r = length(vCorner);
    if (r > 1.0) discard;
    float a = 1.0 - smoothstep(0.30, 1.0, r);
    float lit = clamp(0.55 + 0.45 * vCorner.y, 0.0, 1.0) * vShade;
    vec3 col = mix(vec3(0.60, 0.64, 0.71), vec3(1.0, 0.99, 0.97), lit);
    float fog = 1.0 - exp(-vDist * uFogDensity * 0.8);
    col = mix(col, uFogColor, fog);
    a *= 1.0 - 0.8 * fog;
    a *= smoothstep(30.0, 200.0, vDist);
    frag = vec4(col, a * 0.9);
}
"""

    /** Contrails and wingtip vapour: camera-facing ribbons, soft across their width. */
    const val TRAIL_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aAlphaAcross;
uniform mat4 uViewProj;
out vec2 vAlphaAcross;
out float vDist;
void main() {
    vAlphaAcross = aAlphaAcross;
    vDist = length(aPos);
    gl_Position = uViewProj * vec4(aPos, 1.0);
}
"""

    const val TRAIL_FS = """#version 300 es
precision highp float;
in vec2 vAlphaAcross;
in float vDist;
uniform vec3 uFogColor;
uniform float uFogDensity;
out vec4 frag;
void main() {
    float across = vAlphaAcross.y;
    float a = vAlphaAcross.x * (1.0 - across * across);
    float fog = 1.0 - exp(-vDist * uFogDensity);
    vec3 col = mix(vec3(0.97, 0.98, 1.0), uFogColor, fog);
    frag = vec4(col, a * (1.0 - 0.7 * fog));
}
"""
}
