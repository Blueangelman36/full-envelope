package jetsim.render

/**
 * GLSL ES 3.00 sources. Every shader is a `const val NAME_VS` or `NAME_FS`, built from raw
 * strings and the shared snippets below joined with `+`, so tools/check_shaders.py can
 * assemble them and compile them in CI with glslangValidator: a shader error would
 * otherwise only show up as a crash on the phone. No `$` anywhere (Kotlin templates).
 *
 * Shared conventions: positions arrive camera-relative (the camera sits at the origin),
 * in GL axes: x east, y up, z south. World heights are metres above sea level.
 */
object Shaders {
    private const val HEAD = """#version 300 es
precision highp float;
precision highp int;
"""

    /**
     * Noise. vnoise() is the integer-hashed value noise the terrain is made of; it must
     * match jetsim.physics.Terrain.noise() exactly. fnoise() is a cheaper float hash for
     * surface patterns, where exact agreement with the CPU doesn't matter.
     */
    const val NOISE_GLSL = """
uint hashi(ivec2 c) {
    uint h = uint(c.x + 65536) * 0x8da6b343u ^ uint(c.y + 65536) * 0xd8163841u;
    h = (h ^ (h >> 13u)) * 0x85ebca6bu;
    h ^= h >> 16u;
    return h;
}
float lattice(ivec2 c) {
    return float(hashi(c) & 0xffffffu) / 16777215.0;
}
float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    ivec2 c = ivec2(i);
    float a = lattice(c);
    float b = lattice(c + ivec2(1, 0));
    float cc = lattice(c + ivec2(0, 1));
    float d = lattice(c + ivec2(1, 1));
    float ab = a + (b - a) * u.x;
    float cd = cc + (d - cc) * u.x;
    return ab + (cd - ab) * u.y;
}
float fhash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float fnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = fhash(i);
    float b = fhash(i + vec2(1.0, 0.0));
    float c = fhash(i + vec2(0.0, 1.0));
    float d = fhash(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}
"""

    /** The terrain height function: a copy of jetsim.physics.Terrain. p = (east, north). */
    const val TERRAIN_GLSL = """
float distanceToRunway(vec2 p) {
    return length(vec2(p.x, p.y - clamp(p.y, 0.0, 3000.0)));
}
float mountainRegion(vec2 p, float d) {
    float anchor = 1.0 - smoothstep(15000.0, 45000.0, length(p - vec2(25000.0, 55000.0)));
    float random = smoothstep(0.52, 0.78, vnoise(p / 38000.0 + vec2(5.2, 1.3)));
    return max(random, anchor) * smoothstep(30000.0, 45000.0, d);
}
float lakeMask(vec2 p) {
    return smoothstep(0.75, 0.79, vnoise(p / 4800.0 + vec2(41.3, 17.9)));
}
float terrainHeight(vec2 p, float s) {
    float d = distanceToRunway(p);
    float flatK = smoothstep(5000.0, 14000.0, d);
    if (flatK <= 0.0) return 0.0;
    float base = vnoise(p / 11000.0 + vec2(3.7, 9.1));
    float hill = 0.0;
    float amp = 0.5;
    float wl = 2400.0;
    for (int i = 0; i < 4; i++) {
        float n = vnoise(p / wl + vec2(float(i) * 7.31, float(i) * 3.17));
        hill += amp * (0.5 + (n - 0.5) * smoothstep(3.0 * s, 6.0 * s, wl));
        amp *= 0.5;
        wl *= 0.5;
    }
    hill /= 0.9375;
    float land = 25.0 + 420.0 * base * hill * hill;
    float mreg = mountainRegion(p, d);
    float mtn = 0.0;
    if (mreg > 0.0) {
        float ridge = 0.0;
        amp = 0.5;
        wl = 9000.0;
        for (int i = 0; i < 5; i++) {
            float n = vnoise(p / wl + vec2(float(i) * 5.13 + 11.0, float(i) * 9.71));
            float r = 1.0 - abs(2.0 * n - 1.0);
            ridge += amp * (0.33 + (r * r - 0.33) * smoothstep(3.0 * s, 6.0 * s, wl));
            amp *= 0.5;
            wl *= 0.5;
        }
        ridge /= 0.96875;
        mtn = mreg * mreg * (500.0 + 3000.0 * ridge * ridge);
    }
    float lake = lakeMask(p) * (1.0 - mreg);
    return flatK * (land + mtn) * (1.0 - lake);
}
"""

    /**
     * Sky colour and haze, shared so the ground fades into exactly the colour of the sky
     * at the horizon. Haze density falls off with height (scale height 2.2 km), so from
     * high up the ground below is clear and the horizon is milky.
     */
    const val ATMOS_GLSL = """
uniform vec3 uSunDir;
uniform vec3 uHorizon;
uniform vec3 uZenith;
uniform vec3 uSunGlow;
uniform float uDip;
uniform float uCamY;
uniform float uFogDensity;
vec3 skyColor(vec3 dir) {
    float up = clamp((dir.y + uDip) / (1.0 + uDip), 0.0, 1.0);
    float grad = sqrt(up);
    // Above most of the air, the blue shrinks to a thin band on the horizon under a black sky.
    if (uCamY > 15000.0) grad = mix(grad, 1.0 - exp(-up * 16.0), smoothstep(15000.0, 70000.0, uCamY));
    vec3 col = mix(uHorizon, uZenith, grad);
    float s = max(dot(dir, uSunDir), 0.0);
    col += uSunGlow * (0.45 * pow(s, 6.0) + 0.6 * pow(s, 60.0));
    return col;
}
vec3 fogColor(vec3 dir) {
    // The sky just above the horizon, in the same compass direction.
    vec2 hz = dir.xz;
    float l = length(hz);
    hz = l > 0.0001 ? hz / l : vec2(1.0, 0.0);
    return skyColor(normalize(vec3(hz.x, 0.015 - uDip, hz.y)));
}
float fogAmount(vec3 rel) {
    float dist = length(rel);
    float k = rel.y / 2200.0;
    float f = abs(k) > 0.001 ? (1.0 - exp(-k)) / k : 1.0 - 0.5 * k;
    float od = uFogDensity * exp(-uCamY / 2200.0) * dist * f;
    return 1.0 - exp(-od);
}
vec3 applyFog(vec3 col, vec3 rel) {
    return mix(col, fogColor(normalize(rel)), fogAmount(rel));
}
"""

    const val SKY_VS = HEAD + """
layout(location = 0) in vec2 aPos;
out vec2 vNdc;
void main() {
    vNdc = aPos;
    gl_Position = vec4(aPos, 0.9999, 1.0);
}
"""

    const val SKY_FS = HEAD + ATMOS_GLSL + """
in vec2 vNdc;
uniform mat4 uInvViewProj;
out vec4 frag;
void main() {
    vec4 far = uInvViewProj * vec4(vNdc, 1.0, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    vec3 col = dir.y + uDip < 0.0 ? fogColor(dir) : skyColor(dir);
    // A milky band just above the horizon, thinning out as you climb.
    float above = max(dir.y + uDip, 0.0);
    col = mix(col, fogColor(dir) * 1.03, exp(-above * 40.0) * 0.5);
    float s = max(dot(dir, uSunDir), 0.0);
    col += vec3(1.0, 0.96, 0.88) * smoothstep(0.99975, 0.99990, s) * 4.0;
    frag = vec4(col, 1.0);
}
"""

    /**
     * Terrain: one square ring of a set of nested grids around the camera, each twice as
     * coarse as the one inside it. Heights come from terrainHeight() at each vertex, so
     * they match the flight model; normals from two more samples one grid step away.
     * The Earth's curvature lowers distant ground (drop = d^2 / 2R).
     */
    const val TERRAIN_VS = HEAD + NOISE_GLSL + TERRAIN_GLSL + """
layout(location = 0) in vec2 aGrid;
uniform mat4 uViewProj;
uniform vec2 uCenterRel;
uniform vec2 uCenterWorld;
uniform vec2 uCenterWrap;
uniform float uSpacing;
uniform float uCamY;
out vec3 vRel;
out vec3 vNormal;
out vec2 vWrap;
out vec2 vWorld;
out float vHeight;
void main() {
    vec2 local = aGrid * uSpacing;
    vec2 en = uCenterWorld + vec2(local.x, -local.y);
    float h = terrainHeight(en, uSpacing);
    float he = terrainHeight(en + vec2(uSpacing, 0.0), uSpacing);
    float hn = terrainHeight(en + vec2(0.0, uSpacing), uSpacing);
    vNormal = normalize(vec3(-(he - h) / uSpacing, 1.0, (hn - h) / uSpacing));
    vec2 rel = uCenterRel + local;
    float y = h - uCamY - dot(rel, rel) / 12742000.0;
    vRel = vec3(rel.x, y, rel.y);
    vWrap = uCenterWrap + local;
    vWorld = en;
    vHeight = h;
    gl_Position = uViewProj * vec4(vRel, 1.0);
}
"""

    /**
     * Ground colour. vWrap is GL x (east) and z (south) in metres, wrapped at 48 km, so
     * every pattern size on it must divide 48000: fields 400 m, crop rows 5 m, roads
     * 2400 m, woods 1600/800/400 m, tree canopy 24 and 12 m, rock 40 and 200 m, snow line
     * 1200 m, meadow 600 m, field shading 120 m, light 6000 and 960 m, grain 25 m.
     * Lakes and mountains use the unwrapped vWorld, as the height function does.
     */
    const val TERRAIN_FS = HEAD + NOISE_GLSL + TERRAIN_GLSL + ATMOS_GLSL + """
in vec3 vRel;
in vec3 vNormal;
in vec2 vWrap;
in vec2 vWorld;
in float vHeight;
out vec4 frag;
vec3 fieldColour(float k) {
    if (k < 0.18) return vec3(0.33, 0.44, 0.21);
    if (k < 0.32) return vec3(0.25, 0.37, 0.17);
    if (k < 0.46) return vec3(0.40, 0.48, 0.23);
    if (k < 0.60) return vec3(0.60, 0.55, 0.33);
    if (k < 0.72) return vec3(0.52, 0.47, 0.33);
    if (k < 0.84) return vec3(0.40, 0.32, 0.23);
    if (k < 0.92) return vec3(0.46, 0.46, 0.29);
    return vec3(0.68, 0.64, 0.24);
}
void main() {
    vec2 p = vWrap;
    float px = max(length(dFdx(p)), length(dFdy(p)));
    vec3 n = normalize(vNormal);
    float slope = 1.0 - n.y;
    float dRun = distanceToRunway(vWorld);
    float mreg = mountainRegion(vWorld, dRun);
    float lake = lakeMask(vWorld) * (1.0 - mreg) * smoothstep(5000.0, 6500.0, dRun);

    // Fields: each 400 m square split in two, each half its own crop.
    vec2 cellF = p / 400.0;
    vec2 cell = floor(cellF);
    vec2 f = cellF - cell;
    float h1 = fhash(cell);
    float h2 = fhash(cell + 17.0);
    float h3 = fhash(cell + 31.0);
    bool alongX = h2 > 0.5;
    float split = 0.3 + 0.4 * h3;
    float side = alongX ? step(split, f.x) : step(split, f.y);
    float kind = fhash(cell * 1.37 + side * 13.1 + 5.0);
    vec3 col = fieldColour(kind);
    col *= 0.92 + 0.16 * fnoise(p / 120.0 + h1 * 50.0);

    // Crop rows 5 m apart, only where a pixel is small enough to show them.
    float rowsVis = 1.0 - smoothstep(0.5, 1.5, px);
    float rows = sin((alongX ? p.y : p.x) * 1.2566371);
    col *= 1.0 + rows * 0.08 * rowsVis * step(0.32, kind) * step(kind, 0.84);

    // Hedgerows along the field edges; far away, just a slight darkening.
    float eCell = min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y)) * 400.0;
    float eSplit = abs((alongX ? f.x : f.y) - split) * 400.0;
    float e = min(eCell, eSplit);
    float hedge = (1.0 - smoothstep(2.5 - px, 2.5 + px, e)) * (1.0 - smoothstep(15.0, 60.0, px));
    col = mix(col, vec3(0.12, 0.20, 0.09), hedge * 0.8);
    col *= 1.0 - 0.05 * smoothstep(15.0, 60.0, px);

    // Where a pixel covers a good part of a field, fade towards the fields' average colour:
    // single samples of such small squares sparkle as the camera moves.
    col = mix(col, vec3(0.42, 0.45, 0.25), 0.8 * smoothstep(70.0, 320.0, px));

    // Woods: ragged patches, more of them on slopes, and the odd whole field.
    float wn = 0.5 * fnoise(p / 1600.0 + 3.1) + 0.25 * fnoise(p / 800.0 + 7.7) + 0.125 * fnoise(p / 400.0 + 1.9);
    float woodK = smoothstep(0.55, 0.59, wn + slope * 0.8);
    woodK = max(woodK, step(0.93, fhash(cell + 7.7)));
    // The crowns average 0.5, so the wood is as bright up close as where they are too small
    // to draw; any difference shows as hard-edged triangles on far slopes.
    float canopyVis = 1.0 - smoothstep(1.5, 6.0, px);
    vec3 wood = vec3(0.13, 0.21, 0.10);
    if (canopyVis > 0.0) {
        float crowns = fnoise(p / 12.0) * fnoise(p / 24.0 + 3.0) * 2.0;
        wood *= 1.0 + 0.80 * (crowns - 0.5) * canopyVis;
    }
    col = mix(col, wood, woodK);

    // Country roads every 2.4 km, off the airfield (which repeats with the pattern).
    vec2 q = mod(p + 24000.0, 48000.0) - 24000.0;
    bool airfield = abs(q.x) < 900.0 && q.y > -3400.0 && q.y < 400.0;
    vec2 rr = abs(fract((p + 1200.0) / 2400.0) - 0.5) * 2400.0;
    float rd = min(rr.x, rr.y);
    float road = (1.0 - smoothstep(3.5, 3.5 + max(px * 1.5, 0.5), rd)) * (1.0 - smoothstep(25.0, 80.0, px));
    if (!airfield) col = mix(col, vec3(0.38, 0.37, 0.35), road * (1.0 - mreg) * (1.0 - smoothstep(0.3, 0.5, lake)));

    // Mountain country: forest low down, alpine meadow higher, rock on steep slopes, snow
    // on top. Each only where it can appear, to keep the cost per pixel down.
    if (mreg > 0.15) {
        float m6 = fnoise(p / 600.0);
        vec3 meadow = vec3(0.42, 0.44, 0.28) * (0.9 + 0.2 * m6);
        vec3 wild = mix(wood, meadow, smoothstep(1400.0, 1900.0, vHeight + 250.0 * m6));
        col = mix(col, wild, smoothstep(0.15, 0.45, mreg));
    }
    if (slope > 0.2) {
        // Rock is patterned across the face of the slope (along it and by height, in bands),
        // not from above, which stretched it into streaks on steep ground.
        float r2 = fnoise(p / 200.0);
        vec2 face = vec2(abs(n.x) > abs(n.z) ? p.y : p.x, vHeight * 2.2);
        float strata = fnoise(face / vec2(160.0, 60.0)) * 0.6 + fnoise(face / vec2(40.0, 24.0)) * 0.4;
        vec3 rock = vec3(0.47, 0.45, 0.42) * (0.70 + 0.5 * strata + 0.1 * r2);
        col = mix(col, rock, smoothstep(0.28, 0.45, slope + 0.12 * (r2 - 0.5) + 0.10 * (strata - 0.5)));
    }
    if (vHeight > 1900.0) {
        float snowLine = 2250.0 + 300.0 * fnoise(p / 1200.0);
        float snow = smoothstep(snowLine, snowLine + 150.0, vHeight) * (1.0 - smoothstep(0.42, 0.62, slope));
        col = mix(col, vec3(0.93, 0.95, 0.98), snow);
    }

    // Broad variation in light and colour, then fine grain up close.
    col *= 0.88 + 0.22 * fnoise(p / 6000.0) + 0.10 * (fnoise(p / 960.0) - 0.5);
    if (px < 3.0) col *= 1.0 + (fnoise(p / 25.0) - 0.5) * 0.16 * (1.0 - smoothstep(0.5, 3.0, px));

    // Sunlight on the slopes, scaled so flat ground keeps its colour.
    float diff = max(dot(n, uSunDir), 0.0);
    col *= (0.48 + 0.72 * diff) / (0.48 + 0.72 * uSunDir.y);

    // Lakes: the sky reflected, more so at a glancing angle, and the sun's glint.
    if (lake > 0.45) {
        vec3 v = normalize(vRel);
        vec2 ripple = vec2(fnoise(p / 5.0), fnoise(p / 5.0 + 9.0)) - 0.5;
        vec3 wn2 = normalize(vec3(ripple.x * 0.06, 1.0, ripple.y * 0.06));
        vec3 r = reflect(v, wn2);
        float fres = 0.03 + 0.97 * pow(1.0 - max(-v.y, 0.0), 5.0);
        vec3 water = mix(vec3(0.04, 0.10, 0.13), skyColor(r), fres);
        water += vec3(1.0, 0.95, 0.85) * pow(max(dot(r, uSunDir), 0.0), 400.0) * 5.0;
        col = mix(col, water, smoothstep(0.45, 0.6, lake));
    }

    frag = vec4(applyFog(col, vRel), 1.0);
}
"""

    /** Airfield surfaces (kind 0 runway, 1 taxiway, 2 apron), drawn just over the terrain. */
    const val FLAT_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aLocal;
layout(location = 2) in float aKind;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec2 vLocal;
out vec3 vRel;
flat out float vKind;
void main() {
    vLocal = aLocal;
    vKind = aKind;
    vRel = (uModel * vec4(aPos, 1.0)).xyz;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    const val FLAT_FS = HEAD + NOISE_GLSL + ATMOS_GLSL + """
in vec2 vLocal;
in vec3 vRel;
flat in float vKind;
out vec4 frag;
void main() {
    float x = vLocal.x;
    float y = vLocal.y;
    float ay = abs(y);
    float dist = length(vRel);
    int kind = int(vKind + 0.5);
    float grain = 1.0;
    if (dist < 160.0) grain += (fnoise(vLocal * 7.0) - 0.5) * 0.16 * (1.0 - smoothstep(30.0, 160.0, dist));
    grain *= 0.94 + 0.12 * fnoise(vLocal / 9.0);
    vec3 col;
    if (kind == 1) {
        col = vec3(0.27, 0.27, 0.27) * grain;
        if (ay < 0.25) col = vec3(0.86, 0.68, 0.12);
        if (ay > 10.6 && ay < 11.0) col = vec3(0.80, 0.64, 0.12);
    } else if (kind == 2) {
        col = vec3(0.50, 0.50, 0.48) * grain;
        vec2 g = abs(fract(vLocal / 7.5 + 0.5) - 0.5) * 7.5;
        if (min(g.x, g.y) < 0.1 && dist < 600.0) col *= 0.82;
        col *= 1.0 - 0.15 * smoothstep(0.6, 0.8, fnoise(vLocal / 14.0));
    } else {
        col = vec3(0.21, 0.21, 0.22) * grain;
        // Rubber from touchdowns at both ends.
        float tyre = (smoothstep(250.0, 400.0, x) * (1.0 - smoothstep(700.0, 1000.0, x))
            + smoothstep(2000.0, 2300.0, x) * (1.0 - smoothstep(2600.0, 2750.0, x)))
            * (1.0 - smoothstep(4.0, 9.0, ay));
        col *= 1.0 - 0.35 * tyre * (0.7 + 0.6 * fnoise(vLocal * vec2(0.05, 1.5)));
        bool white = false;
        if (ay < 0.45 && mod(x, 60.0) < 30.0 && x > 120.0 && x < 2880.0) white = true;
        if (ay > 21.3 && ay < 22.2) white = true;
        if ((x > 6.0 && x < 54.0) || (x > 2946.0 && x < 2994.0)) {
            if (ay < 18.0 && mod(y + 18.0, 3.0) < 1.8) white = true;
        }
        if (((x > 400.0 && x < 460.0) || (x > 2540.0 && x < 2600.0)) && ay > 5.0 && ay < 9.5) white = true;
        if (((x > 150.0 && x < 172.0) || (x > 2828.0 && x < 2850.0)) && ay > 5.0 && ay < 8.0) white = true;
        if (x < 0.0 || x > 3000.0) col = vec3(0.33, 0.33, 0.32) * grain;
        if (white) col = vec3(0.86) * grain * (0.9 + 0.1 * fnoise(vLocal * 0.7));
    }
    frag = vec4(applyFog(col, vRel), 1.0);
}
"""

    /**
     * Solid objects. The fourth colour channel is gloss, 0 (matt) to 1 (canopy glass).
     * Gloss below zero marks a light: drawn at full brightness, unlit. With uUnlit set
     * (the afterburner flame) the fourth channel is opacity instead. With uDetail set
     * (the aircraft), surfaces of gloss 0.25-0.35 (the skin) get panel lines and a
     * two-tone camouflage, worked out from their position in the model.
     */
    const val LIT_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColor;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec3 vNormal;
out vec4 vColor;
out vec3 vRel;
out vec3 vLocal;
out vec3 vLocalN;
void main() {
    vNormal = mat3(uModel) * aNormal;
    vColor = aColor;
    vRel = (uModel * vec4(aPos, 1.0)).xyz;
    vLocal = aPos;
    vLocalN = aNormal;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    const val LIT_FS = HEAD + ATMOS_GLSL + """
in vec3 vNormal;
in vec4 vColor;
in vec3 vRel;
in vec3 vLocal;
in vec3 vLocalN;
uniform mat4 uModel;
uniform int uUnlit;
uniform int uDetail;
uniform float uAlpha;
uniform vec3 uGround;
out vec4 frag;
vec3 envColor(vec3 d) {
    if (d.y >= 0.0) return skyColor(d);
    return mix(fogColor(d), uGround, smoothstep(0.0, 0.3, -d.y));
}
float gridLine(float coord, float period, float width) {
    float d = abs(fract(coord / period + 0.5) - 0.5) * period;
    float aa = max(fwidth(coord) * 1.2, 0.0005);
    return 1.0 - smoothstep(width, width + aa, d);
}
void main() {
    vec3 albedo = vColor.rgb;
    float gloss = vColor.a;
    if (uUnlit == 1) {
        // Solid face-on, nothing edge-on: a glow with no hard outline. Measured round the
        // flame's own axis (model x), because from straight behind, where the chase camera
        // is, the whole tube is edge-on and would vanish.
        vec3 v = normalize(vRel);
        float along = dot(v, normalize(uModel[0].xyz));
        float across = sqrt(max(1.0 - along * along, 0.0));
        float facing = min(abs(dot(normalize(vNormal), v)) / max(across, 0.02), 1.0);
        frag = vec4(albedo, uAlpha * gloss * facing * sqrt(facing));
        return;
    }
    float alpha = uAlpha;
    vec3 col;
    if (gloss < 0.0) {
        col = albedo;
    } else {
        vec3 n = normalize(vNormal);
        if (!gl_FrontFacing) n = -n;
        vec3 v = normalize(-vRel);
        float dist = length(vRel);
        if (uDetail == 1 && gloss > 0.25 && gloss < 0.35) {
            vec3 lp = vLocal;
            float camo = sin(lp.x * 0.55 + 1.7 * sin(lp.y * 0.45)) + sin(lp.y * 0.8 + lp.x * 0.3 + 2.0 * sin(lp.x * 0.21));
            albedo *= mix(1.0, 0.87, smoothstep(0.35, 0.65, camo));
            vec3 ln = abs(vLocalN);
            float l1 = gridLine(lp.x, 1.45, 0.012);
            float l2 = ln.z > ln.y ? gridLine(lp.y, 1.1, 0.012) : gridLine(lp.z, 0.7, 0.012);
            float lines = max(l1, l2) * (1.0 - smoothstep(25.0, 90.0, dist));
            albedo *= 1.0 - 0.25 * lines;
        }
        vec3 l = uSunDir;
        vec3 sunCol = vec3(1.0, 0.95, 0.86);
        float diff = max(dot(n, l), 0.0);
        vec3 hemi = mix(uGround * 1.2, uZenith * 0.6 + uHorizon * 0.5, 0.5 + 0.5 * n.y);
        // Light from the whole sky is paler than the sky overhead; unmixed, it turned grey paint blue.
        hemi = mix(vec3(dot(hemi, vec3(0.3, 0.5, 0.2))), hemi, 0.5);
        col = albedo * (hemi * 0.75 + sunCol * diff * 0.85);
        vec3 h = normalize(l + v);
        float spec = pow(max(dot(n, h), 0.0), mix(12.0, 160.0, gloss)) * gloss * 1.5;
        spec *= step(0.0, dot(n, l));
        float fres = pow(1.0 - max(dot(n, v), 0.0), 5.0);
        vec3 env = envColor(reflect(-v, n));
        col += sunCol * spec + env * (0.04 + 0.96 * fres) * gloss * 0.85;
        if (gloss > 0.95) {
            // Glass: see-through face-on, a mirror at a glancing angle.
            col = albedo * 0.35 + env * (0.10 + 0.90 * fres) + sunCol * spec;
            alpha = uAlpha * mix(0.45, 1.0, fres);
        }
    }
    frag = vec4(applyFog(col, vRel), alpha);
}
"""

    /**
     * The aircraft's shadow: its own triangles squashed along the sunlight onto a flat
     * plane at the ground's height. Drawn once per pixel (the stencil buffer stops
     * overlapping triangles from darkening twice).
     */
    const val SHADOW_VS = HEAD + """
layout(location = 0) in vec3 aPos;
uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uSunDir;
uniform float uPlaneY;
void main() {
    vec3 w = (uModel * vec4(aPos, 1.0)).xyz;
    vec3 p = w - uSunDir * ((w.y - uPlaneY) / uSunDir.y);
    gl_Position = uViewProj * vec4(p, 1.0);
}
"""

    const val SHADOW_FS = HEAD + """
uniform float uAlpha;
out vec4 frag;
void main() {
    frag = vec4(0.0, 0.0, 0.0, uAlpha);
}
"""

    /**
     * Cloud puffs: billboards that always face the camera, shaded as if each were a ball
     * lit by the sun, with ragged edges. Curvature lowers the distant ones.
     */
    const val CLOUD_VS = HEAD + """
layout(location = 0) in vec3 aCenter;
layout(location = 1) in vec2 aCorner;
layout(location = 2) in vec2 aSizeShade;
uniform mat4 uView;
uniform mat4 uProj;
uniform mat4 uModel;
out vec2 vCorner;
out float vShade;
out vec3 vRel;
void main() {
    vec4 rel = uModel * vec4(aCenter, 1.0);
    rel.y -= dot(rel.xz, rel.xz) / 12742000.0;
    vRel = rel.xyz;
    vec4 eye = uView * rel;
    eye.xy += aCorner * aSizeShade.x;
    vCorner = aCorner;
    vShade = aSizeShade.y;
    gl_Position = uProj * eye;
}
"""

    const val CLOUD_FS = HEAD + NOISE_GLSL + ATMOS_GLSL + """
in vec2 vCorner;
in float vShade;
in vec3 vRel;
uniform vec3 uSunView;
out vec4 frag;
void main() {
    float r2 = dot(vCorner, vCorner);
    if (r2 > 1.0) discard;
    float r = sqrt(r2);
    vec3 ball = vec3(vCorner, sqrt(1.0 - r2));
    float lit = max(dot(ball, uSunView), 0.0);
    float rag = fnoise(vCorner * 3.0 + vShade * 37.0) + 0.5 * fnoise(vCorner * 7.0 + vShade * 11.0);
    float a = 1.0 - smoothstep(0.30, 0.95, r + 0.22 * (rag - 0.75));
    vec3 shadowSide = mix(vec3(0.50, 0.55, 0.64), uZenith * 0.5 + 0.35, 0.3);
    vec3 col = mix(shadowSide, vec3(1.0, 0.98, 0.95), clamp((0.25 + 0.75 * lit) * vShade, 0.0, 1.0));
    float fog = fogAmount(vRel);
    col = mix(col, fogColor(normalize(vRel)), fog);
    a *= 1.0 - 0.85 * fog;
    a *= smoothstep(40.0, 250.0, length(vRel));
    frag = vec4(col, a * 0.92);
}
"""

    /** Contrails and wingtip vapour: camera-facing ribbons, soft across their width. */
    const val TRAIL_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aAlphaAcross;
uniform mat4 uViewProj;
out vec2 vAlphaAcross;
out vec3 vRel;
void main() {
    vAlphaAcross = aAlphaAcross;
    vRel = aPos;
    gl_Position = uViewProj * vec4(aPos, 1.0);
}
"""

    const val TRAIL_FS = HEAD + ATMOS_GLSL + """
in vec2 vAlphaAcross;
in vec3 vRel;
out vec4 frag;
void main() {
    float across = vAlphaAcross.y;
    float a = vAlphaAcross.x * (1.0 - across * across);
    float fog = fogAmount(vRel);
    vec3 col = mix(vec3(0.97, 0.98, 1.0), fogColor(normalize(vRel)), fog);
    frag = vec4(col, a * (1.0 - 0.7 * fog));
}
"""
}
