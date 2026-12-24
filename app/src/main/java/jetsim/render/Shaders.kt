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
// The same for a runway that starts at a and runs along way for len metres.
float distanceAlong(vec2 p, vec2 a, vec2 way, float len) {
    vec2 q = p - a;
    return length(q - way * clamp(dot(q, way), 0.0, len));
}
// The other airports, jetsim.physics.Airport: by the lake, and the strip in the mountains.
float distanceToLake(vec2 p) { return distanceAlong(p, vec2(1818.0, -25208.0), vec2(0.98480775, 0.17364818), 2400.0); }
float distanceToStrip(vec2 p) { return distanceAlong(p, vec2(8370.0, 53239.0), vec2(0.17364818, -0.98480775), 1500.0); }
float levelled(float h, float level, float wide, float slope, float s, float d) {
    float r = max(wide, 1.5 * s);
    return mix(level, h, smoothstep(r, r + slope, d));
}
// How far from the nearest runway, for what must keep clear of one: Terrain.clearing.
float clearing(vec2 p) {
    return min(distanceToRunway(p), min(distanceToLake(p), distanceToStrip(p) * 2.2));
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
    float h = flatK * (land + mtn) * (1.0 - lake);
    h = levelled(h, 44.0, 1300.0, 1000.0, s, distanceToLake(p));
    h = levelled(h, 1183.0, 500.0, 1100.0, s, distanceToStrip(p));
    return h;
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
uniform vec3 uHorizonSun;
uniform vec3 uSunCol;
uniform vec3 uSkyLight;
uniform float uDip;
uniform float uCamY;
uniform float uFogDensity;
uniform float uBright; // of a white thing in full light: 1 all day, little by moonlight
vec3 skyColor(vec3 dir) {
    float up = clamp((dir.y + uDip) / (1.0 + uDip), 0.0, 1.0);
    float grad = sqrt(up);
    // Above most of the air, the blue shrinks to a thin band on the horizon under a black sky.
    if (uCamY > 15000.0) grad = mix(grad, 1.0 - exp(-up * 16.0), smoothstep(15000.0, 70000.0, uCamY));
    float toSun = dot(dir, uSunDir);
    vec3 col = mix(mix(uHorizon, uHorizonSun, smoothstep(-0.2, 1.0, toSun)), uZenith, grad);
    float s = max(toSun, 0.0);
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
float hazeDepth(vec3 rel) {
    float dist = length(rel);
    float k = rel.y / 2200.0;
    float f = abs(k) > 0.001 ? (1.0 - exp(-k)) / k : 1.0 - 0.5 * k;
    return uFogDensity * exp(-uCamY / 2200.0) * dist * f;
}
float fogAmount(vec3 rel) {
    return 1.0 - exp(-hazeDepth(rel));
}
// Less than one step of the screen's brightness, different at each pixel: without it the
// smooth sky shows as rings, each one step darker than the next.
float dither() {
    return (fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5) / 255.0;
}
// Air scatters blue light most: hills a long way off turn blue before they turn pale.
vec3 applyFog(vec3 col, vec3 rel) {
    return mix(col, fogColor(normalize(rel)), 1.0 - exp(-hazeDepth(rel) * vec3(0.78, 1.0, 1.30)));
}
// The last step for everything drawn: colours as a camera takes them, not as paint. Less
// colour, a little more contrast, and bright things that run up to white instead of stopping there.
vec3 film(vec3 c) {
    c = max(mix(vec3(dot(c, vec3(0.30, 0.59, 0.11))), c, 0.82), 0.0);
    vec3 over = max(c - 0.65, 0.0);
    c = min(c, vec3(0.65)) + over / (1.0 + over / 0.35);
    return mix(c, c * c * (3.0 - 2.0 * c), 0.35);
}
"""

    /**
     * Shadows of the clouds on the ground: uClouds is a map of one cloud tile (32 km; see
     * Meshes.cloudShadows), read where the line from [en] (east, north) to the sun crosses
     * the clouds' height. 1 in full sun.
     */
    const val CLOUD_SHADE_GLSL = """
uniform sampler2D uClouds;
uniform vec3 uCloudsAt; // how far the wind has taken them, east and north, and how far they are above 2,000 m
float sunThroughClouds(vec2 en, float height) {
    en -= uCloudsAt.xy;
    height -= uCloudsAt.z;
    float up = max(2100.0 - height, 0.0) / max(uSunDir.y, 0.12);
    float shade = texture(uClouds, (en + vec2(uSunDir.x, -uSunDir.z) * up) / 32000.0).r;
    return 1.0 - 0.8 * shade * (1.0 - smoothstep(1500.0, 2100.0, height));
}
"""

    /**
     * Light from lamps: the aircraft's own landing lights, and the floodlights on the apron. Added
     * to the sun's and the sky's, on the ground and on everything standing on it.
     */
    const val LAMPS_GLSL = """
uniform vec4 uBeam; // the landing lights, from the camera, and how strong they are; 0 is off
uniform vec3 uBeamWay;
uniform vec4 uField; // the runway's start, from the camera, and how strong its floodlights are
uniform vec2 uFieldWay; // east and north, for a metre along the runway
uniform vec3 uMasts; // how far along it the three masts stand: Field.masts
vec3 lampLight(vec3 rel, vec3 n) {
    vec3 sum = vec3(0.0);
    if (uBeam.w > 0.0) {
        vec3 d = rel - uBeam.xyz;
        float r = length(d);
        d /= max(r, 0.1);
        float spot = smoothstep(0.950, 0.995, dot(d, uBeamWay));
        sum += vec3(1.0, 0.95, 0.84) * (uBeam.w * spot * (0.30 + 0.70 * max(-dot(n, d), 0.0)) / (1.0 + r * r / 14400.0));
    }
    if (uField.w > 0.0) {
        vec3 d = rel - uField.xyz;
        vec2 en = vec2(d.x, -d.z);
        // Metres along the runway and to the right of it.
        vec2 q = vec2(dot(en, uFieldWay), en.x * uFieldWay.y - en.y * uFieldWay.x);
        float east = q.y - 116.0;
        vec3 along = q.x - uMasts;
        vec3 pools = exp(-(along * along + east * east * 1.6) / 4200.0);
        sum += vec3(1.0, 0.86, 0.62) * (uField.w * (pools.x + pools.y + pools.z) * (1.0 - smoothstep(9.0, 24.0, d.y)));
    }
    return sum;
}
"""

    /** Smooth noise from a table, for everything drawn per pixel that needs it. */
    const val TNOISE_GLSL = """
uniform sampler2D uNoise;
// Four smooth noises at once, in patches one unit across, from a 240 x 240 table of random
// numbers (Meshes.noiseTable): one texture read, where working it out took four hashes each.
vec4 tnoise(vec2 q) {
    vec2 i = floor(q);
    vec2 f = q - i;
    f = f * f * (3.0 - 2.0 * f);
    return textureLod(uNoise, (i + f + 0.5) / 240.0, 0.0);
}
"""

    /** At the back of everything: drawn after the ground, so only where the sky shows. */
    const val SKY_VS = HEAD + """
layout(location = 0) in vec2 aPos;
out vec2 vNdc;
void main() {
    vNdc = aPos;
    gl_Position = vec4(aPos, 1.0, 1.0);
}
"""

    const val SKY_FS = HEAD + ATMOS_GLSL + TNOISE_GLSL + """
in vec2 vNdc;
uniform mat4 uInvViewProj;
uniform vec2 uCamEn; // the camera's place, metres east and north
uniform vec2 uHigh; // how much ice cloud there is, and how much of the sun's disc shows
uniform float uMoon; // 1 when that disc is the moon
out vec4 frag;
void main() {
    vec4 far = uInvViewProj * vec4(vNdc, 1.0, 1.0);
    vec3 dir = normalize(far.xyz / far.w);
    vec3 col = dir.y + uDip < 0.0 ? fogColor(dir) : skyColor(dir);
    float toSun = max(dot(dir, uSunDir), 0.0);
    float sun = smoothstep(0.99975, 0.99990, toSun);
    if (dir.y > 0.03 && uCamY < 8800.0 && uHigh.x > 0.01) {
        // Cirrus: ice cloud 9.5 km up, combed out into streaks by the wind. Gone by the time
        // you climb to it.
        vec2 at = uCamEn + vec2(dir.x, -dir.z) * ((9500.0 - uCamY) / dir.y);
        vec2 c = vec2(at.x * 0.8 + at.y * 0.6, at.y * 0.8 - at.x * 0.6) / vec2(9000.0, 3800.0) + 60.0;
        vec4 broad = tnoise(c * 0.45);
        c += (broad.zw - 0.5) * vec2(0.8, 2.2);
        float wisps = 0.5 * tnoise(c).x + 0.3 * tnoise(c * vec2(2.0, 3.1)).y + 0.2 * tnoise(c * vec2(3.0, 8.3)).z;
        float ice = smoothstep(0.40, 0.86, wisps) * smoothstep(0.35, 0.72, broad.x);
        ice *= smoothstep(0.03, 0.22, dir.y) * (1.0 - smoothstep(6000.0, 8800.0, uCamY));
        vec3 white = mix(vec3(uBright), uSunCol, 0.55) * (0.92 + 0.35 * pow(toSun, 8.0));
        ice *= uHigh.x;
        col = mix(col, white, 0.42 * ice);
        sun *= 1.0 - 0.5 * ice;
    }
    // A milky band just above the horizon, thinning out as you climb.
    float above = max(dir.y + uDip, 0.0);
    col = mix(col, fogColor(dir) * 1.03, exp(-above * 40.0) * 0.5);
    if (uMoon > 0.0 && sun > 0.0) {
        // Grey seas on it, fixed to the disc.
        vec3 across = normalize(cross(uSunDir, vec3(0.0, 1.0, 0.0)));
        vec2 face = vec2(dot(dir, across), dot(dir, cross(across, uSunDir))) * 95.0;
        float seas = smoothstep(0.42, 0.66, 0.65 * tnoise(face + 21.3).x + 0.35 * tnoise(face * 2.7 + 5.0).y);
        col = mix(col, vec3(0.93, 0.92, 0.86) * (1.0 - 0.36 * seas), sun * uHigh.y * uMoon);
        sun *= 1.0 - uMoon;
    }
    col += mix(vec3(1.0), uSunCol, 0.6) * sun * uHigh.y * 4.0 * uBright;
    frag = vec4(film(col) + dither(), 1.0);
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
out vec2 vBend;
out float vMountain;
vec2 bend(vec2 p) {
    vec2 q = p / 2400.0;
    return vec2(vnoise(q + 311.0), vnoise(q + 157.0)) - 0.5;
}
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
    // Both change so slowly that the corners of the grid are enough.
    vBend = bend(vec2(en.x, -en.y)) * 460.0;
    vMountain = mountainRegion(en, distanceToRunway(en));
    gl_Position = uViewProj * vec4(vRel, 1.0);
}
"""

    /**
     * Ground colour. vWrap is GL x (east) and z (south) in metres, wrapped at 48 km to keep
     * it exact, for patterns too fine for vWorld (whose steps reach 6 cm at 1,000 km).
     * What is drawn from it must look the same 48 km on: fields 400 m and roads 2400 m
     * (field numbers taken mod 120), crop rows 5 m, and noise in patches of 25, 20, 12.5
     * and 5 m, whose 240-patch table then repeats a whole number of times, and the 240 m
     * square of treetops (uTrees: which way each crown faces, its height, its tone). Everything
     * broader, and lakes, mountains and cloud shadows, uses the unwrapped vWorld.
     */
    const val TERRAIN_FS = HEAD + NOISE_GLSL + TERRAIN_GLSL + ATMOS_GLSL + CLOUD_SHADE_GLSL + TNOISE_GLSL + LAMPS_GLSL + """
in vec3 vRel;
in vec3 vNormal;
in vec2 vWrap;
in vec2 vWorld;
in float vHeight;
in vec2 vBend;
in float vMountain;
out vec4 frag;
uniform sampler2D uTrees;
uniform float uLamps; // how much of the villages' lamps shows: 0 by day
vec3 fieldColour(float k) {
    if (k < 0.22) return vec3(0.33, 0.42, 0.22);
    if (k < 0.40) return vec3(0.29, 0.38, 0.20);
    if (k < 0.55) return vec3(0.38, 0.45, 0.25);
    if (k < 0.70) return vec3(0.53, 0.50, 0.34);
    if (k < 0.80) return vec3(0.47, 0.44, 0.32);
    if (k < 0.90) return vec3(0.40, 0.345, 0.265);
    if (k < 0.96) return vec3(0.43, 0.44, 0.29);
    return vec3(0.57, 0.54, 0.29);
}
// Noise laid on a steep slope: along it one way and up it the other. across is 1 where the slope faces east or west.
vec4 onFace(vec2 h, float up, float across, vec2 size) {
    return mix(tnoise(vec2(h.x, up) / size), tnoise(vec2(h.y, up) / size), across);
}
void main() {
    vec2 p = vWrap;
    float px = max(length(dFdx(p)), length(dFdy(p)));
    vec3 n = normalize(vNormal);
    float slope = 1.0 - n.y;
    float dRun = distanceToRunway(vWorld);
    float dAir = clearing(vWorld);
    float mreg = vMountain;
    vec2 land = vWorld;
    float lake = lakeMask(vWorld) * (1.0 - mreg) * smoothstep(5000.0, 6500.0, dRun);

    // Fields. Where a pixel covers a good part of one, only their average colour: single
    // samples of such small squares sparkle as the camera moves (and cost time).
    vec3 col = vec3(0.398, 0.430, 0.260);
    vec4 trees = texture(uTrees, p / 240.0);
    float treeK = 0.0; // how much of this pixel is trees, lit as crowns below
    float fieldWood = 0.0;
    float road = 0.0;
    float street = 0.0; // light from a village's street lamps
    float fieldVis = 1.0 - smoothstep(70.0, 320.0, px);
    if (fieldVis > 0.0) {
        // The land's own shape: boundaries bend with it, and each 400 m strip of fields
        // starts at a different place, so no line runs on for miles.
        vec2 w = p + vBend;
        float strip = mod(floor(w.y / 400.0), 120.0);
        vec2 cellF = vec2(w.x / 400.0 + fhash(vec2(strip, 3.0)), w.y / 400.0);
        vec2 f = fract(cellF);
        vec2 cell = mod(floor(cellF), 120.0);
        // Each cell is split in two, and most halves in two again the other way.
        bool alongX = fhash(cell + 17.0) > 0.5;
        float split = 0.3 + 0.4 * fhash(cell + 31.0);
        float a = alongX ? f.x : f.y;
        float b = alongX ? f.y : f.x;
        float side = step(split, a);
        float h = fhash(cell + 43.0 + side * 7.0);
        float split2 = 0.32 + 0.5 * h;
        bool again = h < 0.72;
        float side2 = again ? step(split2, b) : 0.0;
        float kind = fhash(cell * 1.37 + side * 13.1 + side2 * 5.7 + 5.0);
        vec3 field = fieldColour(kind) * (0.90 + 0.20 * tnoise(land / 120.0 + floor(kind * 40.0)).x);

        // Crop rows 5 m apart, only where a pixel is small enough to show them.
        if (px < 1.5 && kind > 0.40 && kind < 0.90) {
            float rows = sin((fract(kind * 17.0) > 0.5 ? w.y : w.x) * 1.2566371);
            field *= 1.0 + rows * 0.07 * (1.0 - smoothstep(0.5, 1.5, px));
        }

        // Hedgerows along the edges, with trees standing in some; far away, a slight darkening.
        float e = min(min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y)), abs(a - split)) * 400.0;
        if (again) e = min(e, abs(b - split2) * 400.0);
        float hedge = (1.0 - smoothstep(2.0 - px, 2.0 + px, e)) * (1.0 - smoothstep(12.0, 50.0, px));
        field = mix(field, vec3(0.15, 0.21, 0.11), hedge * 0.75);
        if (px < 9.0 && e < 13.0) {
            float crown = tnoise(p / 20.0).x + 0.5 * tnoise(land / 60.0).y;
            crown = smoothstep(0.82, 0.90, crown - 0.03 * max(e - 3.0, 0.0)) * (1.0 - smoothstep(4.0, 9.0, px));
            field = mix(field, vec3(0.13, 0.20, 0.10) * mix(0.35, 1.65, trees.b), crown);
            treeK = crown;
        }
        field *= 1.0 - 0.05 * smoothstep(12.0, 50.0, px);
        col = mix(col, field, fieldVis);
        fieldWood = step(0.965, fhash(cell + 7.7)) * fieldVis;

        // Country roads every 2.4 km, winding with the fields.
        vec2 rr = abs(fract((w + 1200.0) / 2400.0) - 0.5) * 2400.0;
        road = (1.0 - smoothstep(3.0, 3.0 + max(px * 1.5, 0.5), min(rr.x, rr.y))) * (1.0 - smoothstep(25.0, 80.0, px));
    }

    // Woods: ragged patches, more of them on slopes, and the odd whole field.
    float wn = 0.5 * tnoise(land / 1600.0).x + 0.25 * tnoise(land / 800.0).y + 0.125 * tnoise(land / 400.0).z;
    // Up close the edge of a wood is the edge of its outermost crowns.
    float close = 1.0 - smoothstep(2.0, 8.0, px);
    wn += slope * 0.8 + 0.022 * (trees.b - 0.5) * close;
    float woodK = smoothstep(mix(0.55, 0.563, close), mix(0.59, 0.577, close), wn);
    woodK = max(woodK, fieldWood);
    // The treetops' height averages 0.5, so the wood is as bright up close as where they are
    // too small to draw; any difference shows as hard-edged triangles on far slopes.
    vec3 wood = vec3(0.13, 0.21, 0.10) * mix(0.25, 1.75, trees.b);
    wood *= mix(vec3(0.86, 0.92, 0.98), vec3(1.14, 1.08, 1.02), trees.a);
    col = mix(col, wood, woodK);
    treeK = max(treeK, woodK);

    // The airfield itself is mown grass: no crops, hedges or trees by the runway.
    if (dAir < 1000.0) {
        vec3 grass = vec3(0.32, 0.41, 0.21) * (0.90 + 0.20 * tnoise(land / 60.0).x);
        // Mown up and down the runway in strips, each lying the other way from the last.
        vec2 right = dRun < 20000.0 ? vec2(1.0, 0.0) : vWorld.y < 0.0 ? vec2(0.17364818, -0.98480775) : vec2(-0.98480775, -0.17364818);
        float strip = smoothstep(-0.25, 0.25, sin(dot(vWorld, right) * 0.2243995));
        grass *= 1.0 + 0.075 * (strip - 0.5) * (1.0 - smoothstep(4.0, 12.0, px));
        // Drier in places, and worn along the edges of the tarmac.
        float dry = smoothstep(0.55, 0.85, 0.6 * tnoise(land / 140.0).y + 0.4 * tnoise(land / 33.0).z);
        grass = mix(grass, vec3(0.45, 0.44, 0.27), 0.45 * dry);
        float away = smoothstep(550.0, 1000.0, dAir);
        col = mix(grass, col, away);
        treeK *= away;
    }

    // No road crosses the airfield (which repeats with the pattern).
    vec2 q = mod(p + 24000.0, 48000.0) - 24000.0;
    bool airfield = (abs(q.x) < 900.0 && q.y > -3400.0 && q.y < 400.0) || (dRun > 20000.0 && dAir < 700.0);
    if (!airfield) {
        road *= (1.0 - mreg) * (1.0 - smoothstep(0.3, 0.5, lake));
        col = mix(col, vec3(0.40, 0.39, 0.36), road);
        treeK *= 1.0 - road;

        // Villages round four in ten of the places where two roads cross. Villages.kt stands
        // houses on the ones near the airfield: change both together.
        vec2 w = p + vBend;
        vec2 cross2 = floor(w / 2400.0 + 0.5);
        vec2 out2 = w - cross2 * 2400.0;
        float pick = fhash(mod(cross2, 20.0) + 61.0);
        if (pick < 0.4 && mreg < 0.15 && lake < 0.1 && dAir > 1500.0 && px < 160.0 && dot(out2, out2) < 193600.0) {
            float size = 150.0 + 170.0 * fract(pick * 25.0);
            float town = 1.0 - smoothstep(size - 6.0 - px, size + px, length(out2) + 200.0 * (tnoise(land / 150.0).x - 0.5));
            // A plot every 32 m, with a house on most and trees on the rest, and a lane every third.
            vec2 plot = fract(w / 32.0) * 32.0 - 16.0;
            vec2 id = mod(floor(w / 32.0), 1500.0);
            float h1 = fhash(id + 5.0);
            float h2 = fhash(id + 91.0);
            vec2 lane = abs(fract(w / 96.0 + 0.5) - 0.5) * 96.0;
            vec3 ground = mix(vec3(0.33, 0.38, 0.23), vec3(0.40, 0.40, 0.30), tnoise(p / 12.5).y);
            ground = mix(ground, vec3(0.41, 0.40, 0.375), 1.0 - smoothstep(2.2, 2.2 + max(px, 0.4), min(lane.x, lane.y)));
            bool wide = h2 < 0.5;
            vec2 halfSize = (wide ? vec2(7.0, 4.4) : vec2(4.4, 7.0)) * (0.8 + 0.45 * fract(h1 * 7.0));
            vec2 at = plot - (vec2(fract(h1 * 13.0), fract(h2 * 13.0)) - 0.5) * 9.0;
            float house = step(h1, 0.74);
            // Its shadow, from walls and roof 6 m high, then the two sides of its roof.
            vec2 cast2 = uSunDir.xz * min(6.0 / max(uSunDir.y, 0.1), 16.0);
            vec2 s2 = abs(at + cast2 * 0.5) - halfSize - abs(cast2) * 0.35;
            float shade = house * (1.0 - smoothstep(-0.5 * px, 0.5 * px + 0.3, max(s2.x, s2.y)));
            ground *= 1.0 - 0.45 * shade;
            vec2 d2 = abs(at) - halfSize;
            float roof = house * (1.0 - smoothstep(-0.5 * px, 0.5 * px + 0.1, max(d2.x, d2.y)));
            float kind = fract(h2 * 31.0);
            vec3 tiles = kind < 0.5 ? vec3(0.47, 0.30, 0.23) : kind < 0.8 ? vec3(0.34, 0.345, 0.36) : vec3(0.55, 0.52, 0.47);
            ground = mix(ground, tiles, roof);
            vec3 pitch = wide ? vec3(0.0, 1.0, 0.65 * sign(at.y)) : vec3(0.65 * sign(at.x), 1.0, 0.0);
            // Past the size of a house only their average colour.
            float seen = 1.0 - smoothstep(5.0, 14.0, px);
            ground = mix(vec3(0.385, 0.365, 0.295), ground, seen);
            col = mix(col, ground, town);
            n = normalize(mix(n, normalize(pitch), roof * seen * town));
            treeK = mix(treeK, (1.0 - house) * smoothstep(0.35, 0.55, trees.b) * seen, town);
            col = mix(col, vec3(0.13, 0.20, 0.10) * mix(0.35, 1.65, trees.b), town * treeK);
            if (uLamps > 0.0) {
                // A pool of light under every lamp: NightLights.towns puts the lamps there. Far off, their average.
                vec2 post = abs(fract(w / 48.0 + 0.5) - 0.5) * 48.0;
                float pool = exp(-(lane.x * lane.x + post.y * post.y) / 150.0) + exp(-(lane.y * lane.y + post.x * post.x) / 150.0);
                street = town * uLamps * mix(0.36 * (1.0 - smoothstep(60.0, 160.0, px)), 1.25 * pool, 1.0 - smoothstep(8.0, 30.0, px));
            }
        }
    }

    // Mountain country: forest low down, alpine meadow higher, rock on steep slopes, snow
    // on top. Each only where it can appear, to keep the cost per pixel down.
    if (mreg > 0.15) {
        float m6 = tnoise(land / 600.0).w;
        vec3 meadow = vec3(0.42, 0.44, 0.28) * (0.9 + 0.2 * m6);
        vec3 wild = mix(wood, meadow, smoothstep(1400.0, 1900.0, vHeight + 250.0 * m6));
        // Not on the grass round the strip.
        float high = smoothstep(0.15, 0.45, mreg) * smoothstep(450.0, 850.0, dAir);
        col = mix(col, wild, high);
        treeK = mix(treeK, 1.0 - smoothstep(1400.0, 1900.0, vHeight + 250.0 * m6), high);
        // Gullies and spurs too small for the grid, as slopes for the light to fall on. Each
        // size goes where a pixel is too big for it.
        vec2 g = (tnoise(land / 330.0).xy - 0.5) * 0.9 * (1.0 - smoothstep(60.0, 160.0, px));
        g += (tnoise(land / 110.0).yz - 0.5) * 0.8 * (1.0 - smoothstep(20.0, 55.0, px));
        if (px < 18.0) g += (tnoise(land / 37.0).zw - 0.5) * 0.6 * (1.0 - smoothstep(7.0, 18.0, px));
        if (px < 5.0) g += (tnoise(p / 12.5).xw - 0.5) * 0.45 * (1.0 - smoothstep(2.0, 5.0, px));
        // More on steep ground than on meadow.
        n = normalize(n + vec3(g.x, 0.0, g.y) * high * (0.35 + 1.5 * smoothstep(0.05, 0.35, slope)));
        slope = mix(slope, 1.0 - n.y, 0.6);
    }
    if (slope > 0.2) {
        // Rock is patterned across the face of the slope (along it and by height, in bands),
        // not from above, which stretched it into streaks on steep ground.
        float r2 = tnoise(land / 200.0).x;
        float across = smoothstep(0.40, 0.60, abs(vNormal.x) / max(abs(vNormal.x) + abs(vNormal.z), 0.001));
        float strata = onFace(land, vHeight * 2.2, across, vec2(160.0, 60.0)).y * 0.6 + onFace(land, vHeight * 2.2, across, vec2(40.0, 24.0)).z * 0.4;
        vec3 rock = mix(vec3(0.50, 0.46, 0.40), vec3(0.42, 0.42, 0.43), smoothstep(0.35, 0.65, tnoise(land / 900.0).z));
        rock *= 0.74 + 0.42 * strata + 0.1 * r2;
        // Up close, broken faces, finer ones as a pixel gets smaller. All average 1,
        // so rock is as bright from afar.
        if (px < 14.0) {
            float k = 1.0 - smoothstep(5.0, 14.0, px);
            float a = onFace(p, vHeight * 1.5, across, vec2(25.0, 15.0)).x - 0.5;
            float b = onFace(p, vHeight * 1.5, across, vec2(12.5, 6.0)).y - 0.5;
            rock *= 1.0 + k * (0.60 * a + 0.60 * b);
            if (px < 5.0) {
                float k2 = 1.0 - smoothstep(1.5, 5.0, px);
                float c = onFace(p, vHeight * 1.5, across, vec2(5.0, 2.6)).z - 0.5;
                float grit = tnoise(p / 2.5).y - 0.5;
                rock *= 1.0 + k2 * (0.55 * c + 0.30 * grit);
                n = normalize(n + vec3(c + grit, 0.0, b - c) * 0.5 * k2);
            }
        }
        float bare = smoothstep(0.27, 0.37, slope + 0.12 * (r2 - 0.5) + 0.16 * (strata - 0.5));
        col = mix(col, rock, bare);
        treeK *= 1.0 - bare;
    }
    if (vHeight > 1900.0) {
        float snowLine = 2250.0 + 300.0 * tnoise(land / 1200.0).y;
        float snow = smoothstep(snowLine, snowLine + 260.0, vHeight + 260.0 * (tnoise(land / 90.0).x - 0.5)) * (1.0 - smoothstep(0.34, 0.50, slope));
        col = mix(col, vec3(0.93, 0.95, 0.98), snow);
        treeK *= 1.0 - snow;
    }

    // Broad variation in light and colour, then fine grain up close.
    col *= 0.88 + 0.22 * tnoise(land / 6000.0).x + 0.10 * (tnoise(land / 960.0).y - 0.5);
    if (px < 3.0) col *= 1.0 + (tnoise(p / 25.0).z - 0.5) * 0.16 * (1.0 - smoothstep(0.5, 3.0, px));

    // From the air, crops and grass are duller and browner than they are underfoot.
    col = mix(vec3(dot(col, vec3(0.30, 0.59, 0.11))), col, 0.84) * vec3(1.03, 1.0, 0.98);

    // Sunlight on the slopes, scaled so flat ground at midday keeps its colour.
    n = normalize(n + vec3(trees.r - 0.5, 0.0, trees.g - 0.5) * 1.9 * treeK);
    float diff = max(dot(n, uSunDir), 0.0);
    float sunlit = sunThroughClouds(vWorld, vHeight);
    vec3 lamps = vec3(1.0, 0.72, 0.40) * street;
    if (uBeam.w + uField.w > 0.0) lamps += lampLight(vRel, n);
    col *= 0.48 * uSkyLight + 0.72 * uSunCol * diff * sunlit + lamps;

    // Lakes: the sky reflected, more so at a glancing angle, and the sun's glint.
    if (lake > 0.12) {
        // A strip of sand, wet and darker at the water's edge.
        vec3 sand = vec3(0.56, 0.51, 0.39) * (0.92 + 0.16 * tnoise(land / 45.0).x) * mix(1.0, 0.72, smoothstep(0.36, 0.46, lake));
        float shore = lake + 0.10 * (tnoise(land / 160.0).y - 0.5);
        col = mix(col, sand * (0.48 * uSkyLight + 0.72 * uSunCol * uSunDir.y * sunlit), smoothstep(0.27, 0.33, shore));
    }
    if (lake > 0.42) {
        vec3 v = normalize(vRel);
        // Where a breeze ruffles the water it shows more of the sky overhead, and less of the
        // pale sky near the horizon that calm water mirrors.
        float wind = smoothstep(0.30, 0.70, 0.6 * tnoise(land / vec2(1100.0, 420.0)).x + 0.4 * tnoise(land / vec2(310.0, 150.0)).y);
        vec2 ripple = (tnoise(p / 5.0).xy - 0.5) * (1.0 - smoothstep(1.0, 5.0, px)) + (tnoise(p / 20.0).zw - 0.5) * 0.7 * (1.0 - smoothstep(4.0, 20.0, px));
        ripple *= 0.05 + 0.13 * wind;
        vec3 r = reflect(v, normalize(vec3(ripple.x, 1.0, ripple.y)));
        r = normalize(r + vec3(0.0, 0.16 * wind, 0.0));
        float fres = 0.03 + 0.97 * pow(1.0 - max(-v.y, 0.0), 5.0) * (1.0 - 0.45 * wind);
        // Pale green over the sand, then dark.
        vec3 deep = mix(vec3(0.17, 0.27, 0.24), vec3(0.035, 0.095, 0.125), smoothstep(0.45, 0.95, lake));
        vec3 water = mix(deep * uSkyLight * (0.6 + 0.4 * sunlit), skyColor(r), fres);
        water += uSunCol * sunlit * pow(max(dot(r, uSunDir), 0.0), mix(420.0, 70.0, wind)) * mix(4.0, 0.9, wind);
        col = mix(col, water, smoothstep(0.42, 0.50, lake));
    }

    frag = vec4(film(applyFog(col, vRel)) + dither(), 1.0);
}
"""

    /** Airfield surfaces (kind 0 runway, 1 taxiway, 2 apron), drawn just over the terrain. */
    const val FLAT_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aLocal;
layout(location = 2) in float aKind;
uniform mat4 uMvp;
uniform mat4 uModel;
uniform vec3 uEye; // the camera, east and north, and how high the field is
out vec2 vLocal;
out vec2 vWorld;
out vec3 vRel;
flat out float vKind;
void main() {
    vLocal = aLocal;
    vKind = aKind;
    vRel = (uModel * vec4(aPos, 1.0)).xyz;
    vWorld = uEye.xy + vec2(vRel.x, -vRel.z);
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    const val FLAT_FS = HEAD + NOISE_GLSL + ATMOS_GLSL + CLOUD_SHADE_GLSL + LAMPS_GLSL + """
in vec2 vLocal;
in vec2 vWorld;
in vec3 vRel;
flat in float vKind;
out vec4 frag;
uniform vec3 uEye;
uniform vec2 uRunway; // its length, and how far in the aiming points are
uniform ivec2 uNumbers; // painted at its start and at its far end
uniform vec4 uStands; // how far along the parking places are
bool bar(vec2 q, float x0, float x1, float y0, float y1) {
    return q.x > x0 && q.x < x1 && q.y > y0 && q.y < y1;
}
// The strokes of a figure, as on a pocket calculator: top, upper right, lower right, bottom,
// lower left, upper left, middle.
const int STROKES[10] = int[10](63, 0, 91, 79, 102, 109, 125, 7, 127, 111);
// The runway's number as a pilot landing on it reads it: q in metres from the middle of the
// two figures, right and up. Each is 5 m wide and 16 m tall, in strokes 1.2 m thick.
bool number(vec2 q, int n) {
    bool left = q.x < 0.0;
    vec2 f = vec2(q.x + (left ? 6.5 : -1.5), q.y + 8.0);
    int figure = left ? n / 10 : n % 10;
    if (figure == 1) return bar(f, 1.9, 3.1, 0.0, 16.0);
    int k = STROKES[figure];
    if ((k & 1) != 0 && bar(f, 0.0, 5.0, 14.4, 16.0)) return true;
    if ((k & 2) != 0 && bar(f, 3.8, 5.0, 7.2, 16.0)) return true;
    if ((k & 4) != 0 && bar(f, 3.8, 5.0, 0.0, 8.8)) return true;
    if ((k & 8) != 0 && bar(f, 0.0, 5.0, 0.0, 1.6)) return true;
    if ((k & 16) != 0 && bar(f, 0.0, 1.2, 0.0, 8.8)) return true;
    if ((k & 32) != 0 && bar(f, 0.0, 1.2, 7.2, 16.0)) return true;
    return (k & 64) != 0 && bar(f, 0.0, 5.0, 7.2, 8.8);
}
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
        // Lines to follow in to the parking places (Field.parked).
        vec4 to = abs(x - uStands);
        float d = min(min(to.x, to.y), min(to.z, to.w));
        if (d < 0.18 && y < 133.0) col = vec3(0.80, 0.64, 0.12);
        col *= 1.0 - 0.15 * smoothstep(0.6, 0.8, fnoise(vLocal / 14.0));
    } else {
        // From the far end, for whoever lands the other way: the same paint.
        float end = uRunway.x - x;
        float aim = uRunway.y;
        // Laid in lanes, some newer and darker than others.
        col = vec3(0.21, 0.21, 0.22) * grain * (0.90 + 0.20 * fhash(vec2(floor((y + 22.5) / 7.5), floor((x + 60.0) / 520.0))));
        if (dist < 900.0 && abs(fract((y + 22.5) / 7.5 + 0.5) - 0.5) * 7.5 < 0.06) col *= 0.75;
        // Rubber from touchdowns at both ends.
        float tyre = (smoothstep(250.0, 400.0, x) * (1.0 - smoothstep(700.0, 1000.0, x))
            + smoothstep(250.0, 400.0, end) * (1.0 - smoothstep(700.0, 1000.0, end)))
            * (1.0 - smoothstep(4.0, 9.0, ay));
        col *= 1.0 - 0.35 * tyre * (0.7 + 0.6 * fnoise(vLocal * vec2(0.05, 1.5)));
        bool white = false;
        if (ay < 0.45 && mod(x, 60.0) < 30.0 && x > 120.0 && end > 120.0) white = true;
        if (ay > 21.3 && ay < 22.2) white = true;
        if ((x > 6.0 && x < 54.0) || (end > 6.0 && end < 54.0)) {
            if (ay < 18.0 && mod(y + 18.0, 3.0) < 1.8) white = true;
        }
        if (((x > aim && x < aim + 60.0) || (end > aim && end < aim + 60.0)) && ay > 5.0 && ay < 9.5) white = true;
        if (((x > 150.0 && x < 172.0) || (end > 150.0 && end < 172.0)) && ay > 5.0 && ay < 8.0) white = true;
        if (abs(x - 78.0) < 9.0 && number(vec2(y, x - 78.0), uNumbers.x)) white = true;
        if (abs(end - 78.0) < 9.0 && number(vec2(-y, end - 78.0), uNumbers.y)) white = true;
        if (x < 0.0 || end < 0.0) col = vec3(0.33, 0.33, 0.32) * grain;
        if (white) col = vec3(0.86) * grain * (0.9 + 0.1 * fnoise(vLocal * 0.7));
    }
    col *= 0.48 * uSkyLight + 0.72 * uSunCol * uSunDir.y * sunThroughClouds(vWorld, uEye.z) + lampLight(vRel, vec3(0.0, 1.0, 0.0));
    frag = vec4(film(applyFog(col, vRel)), 1.0);
}
"""

    /**
     * Solid objects. The fourth colour channel is gloss, 0 (matt) to 1 (canopy glass).
     * Gloss below zero marks a light: drawn at full brightness, unlit; below -1.5, a window:
     * glass by day, and lit from inside at night. With uUnlit set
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

    const val LIT_FS = HEAD + NOISE_GLSL + ATMOS_GLSL + LAMPS_GLSL + """
in vec3 vNormal;
in vec4 vColor;
in vec3 vRel;
in vec3 vLocal;
in vec3 vLocalN;
uniform mat4 uModel;
uniform int uUnlit;
uniform int uDetail;
uniform vec4 uSkin; // panel size (m), wing sweep, gloss, wear
uniform float uTwoGreys;
uniform float uAlpha;
uniform vec3 uGround;
uniform highp sampler2DShadow uShadow; // see DEPTH_VS
uniform mat4 uLight;
uniform float uShadowTexel; // metres; 0 where nothing casts shadows on this
uniform float uLamps; // how much the lamps show: 0 by day
uniform vec4 uCabin; // light inside the cockpit, and how bright its instruments are
out vec4 frag;
// How much sun gets past the rest of the aircraft: 1 none in the way, 0 in its shadow.
float sunReaches(vec3 n) {
    if (uShadowTexel <= 0.0) return 1.0;
    // Looked up a little above the surface, or it would shade itself in stripes.
    vec3 q = (uLight * vec4(vRel + n * uShadowTexel * 2.5, 1.0)).xyz * 0.5 + 0.5;
    vec2 o = vec2(0.45, 1.1) / 1024.0;
    return 0.25 * (textureLod(uShadow, vec3(q.xy + vec2(o.x, o.y), q.z), 0.0)
        + textureLod(uShadow, vec3(q.xy + vec2(-o.y, o.x), q.z), 0.0)
        + textureLod(uShadow, vec3(q.xy + vec2(-o.x, -o.y), q.z), 0.0)
        + textureLod(uShadow, vec3(q.xy + vec2(o.y, -o.x), q.z), 0.0));
}
vec3 envColor(vec3 d) {
    if (d.y >= 0.0) return skyColor(d);
    return mix(fogColor(d), uGround, smoothstep(0.0, 0.3, -d.y));
}
// Panels of uneven size: lines about [size] apart, each moved by up to a third of that.
// Gives the panel's number (x), and how dark the line here is (y): never thinner than a
// pixel, but fainter instead, so far-off panels fade out and don't shimmer.
vec2 panel(float coord, float size, float seed, float px) {
    float c = coord / size;
    float i = floor(c);
    float a = i + 0.33 * lattice(ivec2(int(i), int(seed)));
    float b = i + 1.0 + 0.33 * lattice(ivec2(int(i) + 1, int(seed)));
    float n = c < a ? i - 1.0 : i;
    float d = min(abs(c - a), abs(b - c)) * size;
    return vec2(n, (1.0 - smoothstep(0.008, 0.008 + px, d)) * min(1.0, 0.016 / px));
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
        frag = vec4(film(albedo), uAlpha * gloss * facing * sqrt(facing));
        return;
    }
    float alpha = uAlpha;
    vec3 col;
    float window = 0.0;
    if (gloss < -1.5) {
        // Somebody is in behind two windows in three.
        window = uLamps * step(0.34, lattice(ivec2(floor(vLocal.xy / 3.7))));
        gloss = 0.9;
    }
    if (gloss < 0.0) {
        col = albedo * uCabin.w;
    } else {
        vec3 n = normalize(vNormal);
        if (!gl_FrontFacing) n = -n;
        vec3 v = normalize(-vRel);
        float dist = length(vRel);
        if (uDetail == 1 && gloss > 0.25 && gloss < 0.35) {
            // Aircraft skin. [back] runs aft along the surface, [out] across it: round a
            // body, or along a wing, where the lines lean back with its sweep.
            vec3 lp = vLocal;
            vec3 ln = abs(vLocalN);
            bool wing = gloss > 0.295;
            bool level = ln.z > ln.y;
            float across = level ? lp.y : lp.z;
            float back = lp.x + (wing ? uSkin.y * (level ? abs(lp.y) : -0.8 * lp.z) : 0.0);
            float size = uSkin.x * (wing ? 0.8 : 1.0);
            float px = max(length(fwidth(lp)), 0.001);
            vec2 p1 = wing ? panel(across, size * 1.2, 3.0, px) : panel(back, size, 5.0, px);
            vec2 p2 = wing ? panel(back, size * 1.4, 7.0 + p1.x, px) : panel(across, size * 0.8, 9.0 + p1.x, px);
            // A third of the cross joints are missing, so panels differ in length too.
            float keep = step(0.33, lattice(ivec2(int(p1.x), int(p2.x) * 7 + 3)));
            float lines = max(p1.y, p2.y * keep);
            float tone = lattice(ivec2(int(p1.x) * 3 + 11, keep > 0.5 ? int(p2.x) : 0)) - 0.5;
            if (uTwoGreys > 0.5) {
                vec2 q = (level ? lp.xy : lp.xz + vec2(3.0, 9.0)) * vec2(0.34, 0.42);
                float patches = vnoise(q + 40.0) + 0.35 * vnoise(q * 2.3 + 90.0);
                albedo *= mix(1.0, 0.70, smoothstep(0.62, 0.74, patches));
            }
            // Grime drawn out along the airflow, and stains that start at the joints.
            float streaks = vnoise(vec2(lp.x * 0.22 + 60.0, across * 3.1 + 60.0));
            float blotch = vnoise(lp.xy * 0.45 + lp.z * 0.3 + 80.0);
            float worn = (streaks - 0.5) * 0.13 + (blotch - 0.5) * 0.12 + tone * 0.07;
            albedo *= (1.0 + worn * uSkin.w) * (1.0 - 0.30 * lines);
            gloss = uSkin.z * (0.75 + 0.5 * blotch);
        }
        vec3 l = uSunDir;
        vec3 sunCol = uSunCol;
        float shade = sunReaches(n);
        float diff = max(dot(n, l), 0.0) * shade;
        vec3 hemi = mix(uGround * 2.5, uZenith * 0.6 + uHorizon * 0.5, 0.5 + 0.5 * n.y);
        // Light from the whole sky is paler than the sky overhead; unmixed, it turned grey paint blue.
        hemi = mix(vec3(dot(hemi, vec3(0.3, 0.5, 0.2))), hemi, 0.5);
        vec3 lamps = uCabin.rgb;
        if (uBeam.w + uField.w > 0.0) lamps += lampLight(vRel, n);
        col = albedo * (hemi * 0.75 + sunCol * diff * 0.85 + lamps);
        vec3 h = normalize(l + v);
        float spec = pow(max(dot(n, h), 0.0), mix(12.0, 160.0, gloss)) * gloss * 1.5;
        spec *= step(0.0, dot(n, l)) * shade;
        float fres = pow(1.0 - max(dot(n, v), 0.0), 5.0);
        vec3 env = envColor(reflect(-v, n));
        col += sunCol * spec + env * (0.04 + 0.96 * fres) * gloss * 0.85;
        if (gloss > 0.95) {
            // Glass: see-through face-on, a mirror at a glancing angle.
            col = albedo * 0.35 + env * (0.10 + 0.90 * fres) + sunCol * spec;
            alpha = uAlpha * mix(0.45, 1.0, fres);
        }
        col = mix(col, vec3(1.0, 0.78, 0.46), window);
    }
    frag = vec4(film(applyFog(col, vRel)), alpha);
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
     * The aircraft as the sun sees it, distances only, into a square map that LIT_FS reads
     * (uShadow), so that fins, wings and engines throw shadows on the rest of it. uLight is
     * the same matrix in both: from camera-relative metres to the map, -1 to 1.
     */
    const val DEPTH_VS = HEAD + """
layout(location = 0) in vec3 aPos;
uniform mat4 uModel;
uniform mat4 uLight;
void main() {
    gl_Position = uLight * (uModel * vec4(aPos, 1.0));
}
"""

    const val DEPTH_FS = HEAD + """
void main() {
}
"""

    /**
     * Cloud puffs: billboards that always face the camera, heaped into clouds by
     * Meshes.cloudTile. Each is lit partly as a ball and partly as the piece of its cloud's
     * outside that it is (aLump), so a cloud has one bright side and one dark, with a flat
     * grey base. Curvature lowers the distant ones.
     */
    const val CLOUD_VS = HEAD + """
layout(location = 0) in vec3 aCenter;
layout(location = 1) in vec2 aCorner;
layout(location = 2) in vec3 aSizeSeedRise; // radius, a number of its own, height over the base
layout(location = 3) in vec3 aLump;
uniform mat4 uView;
uniform mat4 uProj;
uniform mat4 uModel;
uniform vec3 uDeckAt;
out vec2 vCorner;
out vec3 vRel;
out vec3 vLump;
out float vRise;
flat out float vSeed;
void main() {
    vec4 rel = uModel * vec4(aCenter, 1.0);
    rel.y -= dot(rel.xz, rel.xz) / 12742000.0;
    vRel = rel.xyz;
    vec4 eye = uView * rel;
    vec2 off = aCorner * aSizeSeedRise.x;
    eye.xy += off;
    vCorner = aCorner;
    vSeed = aSizeSeedRise.y;
    vRise = aSizeSeedRise.z + off.x * uView[1][0] + off.y * uView[1][1];
    vLump = mat3(uView) * (mat3(uModel) * aLump);
    gl_Position = uProj * eye;
    // Behind a closed layer CLOUD_FS would throw every pixel of it away: don't draw it at all.
    if (uDeckAt.y >= 1.0 && (aCenter.y + uModel[3][1] - uDeckAt.x) * uDeckAt.z < -130.0) gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
}
"""

    const val CLOUD_FS = HEAD + ATMOS_GLSL + TNOISE_GLSL + """
in vec2 vCorner;
in vec3 vRel;
in vec3 vLump;
in float vRise;
flat in float vSeed;
uniform vec3 uSunView;
uniform vec3 uDeckAt; // the layer: its height from the camera, how closed it is, 1 seen from above or -1 from below
uniform float uDark; // how heavy the clouds are: storms
out vec4 frag;
void main() {
    float r2 = dot(vCorner, vCorner);
    if (r2 > 1.0) discard;
    vec2 q = vCorner * 1.7 + vec2(vSeed * 97.0, vSeed * 41.0) + 8.0;
    vec4 n1 = tnoise(q);
    vec4 n2 = tnoise(q * 2.6);
    vec4 n3 = tnoise(q * 6.1);
    float rag = 0.50 * n1.x + 0.30 * n2.x + 0.20 * n3.x - 0.5;
    float a = 1.0 - smoothstep(0.48, 0.86, sqrt(r2) + 0.95 * rag);
    a *= smoothstep(-20.0, 45.0, vRise + 160.0 * rag);
    // What is behind the layer of cloud can't be seen through it.
    a *= 1.0 - uDeckAt.y * (1.0 - smoothstep(-60.0, 160.0, (vRel.y + dot(vRel.xz, vRel.xz) / 12742000.0 - uDeckAt.x) * uDeckAt.z + 120.0 * rag));
    if (a < 0.004) discard;
    // Billows: the ball's own roundness, dented by the same noise that frays its edge.
    vec2 dents = (n2.yz - 0.5) * 1.1 + (n3.yz - 0.5) * 0.7;
    vec3 ball = vec3(vCorner + dents, sqrt(1.0 - r2) + 0.15);
    vec3 n = normalize(normalize(ball) * 0.75 + vLump);
    float lit = smoothstep(-0.55, 0.85, dot(n, uSunView));
    // Little light gets down to the base of a tall cloud.
    float depth = 0.45 + 0.55 * smoothstep(-40.0, 650.0, vRise);
    vec3 shadowSide = mix(vec3(0.61, 0.65, 0.73) * uSkyLight, uZenith * 0.5 + 0.35 * uSkyLight, 0.3);
    vec3 col = mix(mix(shadowSide, shadowSide * (0.4 + 0.6 * uSunCol), 0.6) * (0.80 + 0.25 * depth), mix(vec3(uBright), uSunCol, 0.5) * 1.02, lit * depth + 0.12 * (1.0 - depth));
    col *= 1.0 - uDark * (1.0 - 0.75 * smoothstep(300.0, 5000.0, vRise));
    // Sunlight coming through: clouds near the sun are brighter than the sky, their thin rims
    // most. The cloud's own rim, not each puff's, or it would look like froth.
    float rim = 1.0 - smoothstep(0.1, 0.75, abs(vLump.z));
    float toSun = max(dot(normalize(vRel), uSunDir), 0.0);
    col += uSunCol * (0.16 * pow(toSun, 3.0) + (0.10 + 0.25 * rim) * pow(toSun, 10.0));
    float fog = fogAmount(vRel);
    col = mix(col, fogColor(normalize(vRel)), fog);
    a *= 1.0 - 0.85 * fog;
    a *= smoothstep(40.0, 250.0, length(vRel));
    frag = vec4(film(col) + dither(), a * 0.96);
}
"""

    /**
     * The layer of cloud: a disc round the camera, bent with the Earth, holes in it where the noise is
     * low. From below it is grey, lighter where it is thin; from above it is lit by the sun.
     * [Overcast.thickness] works out the same noise, to know when the camera is in it.
     */
    const val DECK_VS = HEAD + """
layout(location = 0) in vec2 aAt; // east and south of the camera, in shares of uReach
uniform mat4 uViewProj;
uniform float uReach;
uniform float uHeight; // of the layer above the camera
out vec3 vRel;
void main() {
    vec2 at = aAt * uReach;
    vRel = vec3(at.x, uHeight - dot(at, at) / 12742000.0, at.y);
    gl_Position = uViewProj * vec4(vRel, 1.0);
}
"""
    const val DECK_FS = HEAD + ATMOS_GLSL + TNOISE_GLSL + """
in vec3 vRel;
uniform vec4 uDeck; // where the camera is in the noise, east and north; how closed the layer is; 1 from above
uniform float uDark;
out vec4 frag;
float thick(vec2 at) {
    return 0.50 * tnoise(at / 4800.0).x + 0.32 * tnoise(at / 1200.0).y + 0.18 * tnoise(at / 400.0).z;
}
void main() {
    vec2 at = vec2(vRel.x, -vRel.z) + uDeck.xy;
    float d = thick(at);
    float cut = 0.74 - 0.66 * uDeck.z;
    // Ragged edges close by; far off they would only flicker.
    float close = 1.0 - smoothstep(4000.0, 14000.0, length(vRel));
    float rough = close * (0.6 * tnoise(at / 150.0).x + 0.4 * tnoise(at / 60.0).y - 0.5);
    float a = smoothstep(cut - 0.05, cut + 0.09 - 0.03 * close, d + 0.12 * rough);
    a *= smoothstep(5.0, 140.0, abs(vRel.y) + 0.02 * length(vRel.xz));
    if (a < 0.004) discard;
    vec3 col;
    if (uDeck.w > 0.5) {
        vec2 sun = vec2(uSunDir.x, -uSunDir.z);
        // Lit where it rises towards the sun; the lower the sun, the longer the slopes' shadows.
        float slope = (d - thick(at + sun * 260.0)) * mix(5.0, 3.4, uSunDir.y);
        float lit = clamp(0.60 + slope + 1.5 * (d - 0.5) + 0.5 * rough, 0.0, 1.0);
        vec3 shade = mix(vec3(0.61, 0.65, 0.73) * uSkyLight, uZenith * 0.5 + 0.35 * uSkyLight, 0.3);
        col = mix(shade * 0.86, mix(vec3(uBright), uSunCol, 0.5), lit);
    } else {
        col = uZenith * (1.16 - 0.75 * (d - cut) * (1.0 - 0.45 * uDeck.z) + 0.25 * (tnoise(at / 1200.0).w - 0.5));
    }
    frag = vec4(film(applyFog(col, vRel)) + dither(), a);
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
uniform vec3 uColour; // of the trail: white for vapour, dark for smoke, amber for tracer
out vec4 frag;
void main() {
    float across = vAlphaAcross.y;
    float a = vAlphaAcross.x * (1.0 - across * across);
    float fog = fogAmount(vRel);
    vec3 col = mix(uColour, fogColor(normalize(vRel)), fog);
    frag = vec4(film(col), a * (1.0 - 0.7 * fog));
}
"""

    /**
     * Lamps as points that glow, in the frame of whatever they stand on: seen from much further off
     * than the lamp itself would be. They add to what is behind them. aHow is the way a lamp faces (both
     * 0 for all round) and, for the glide-slope lights, the angle above which one is white, not red.
     */
    const val LAMP_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec4 aColor; // and how strong it is
layout(location = 2) in vec3 aHow;
uniform mat4 uViewProj;
uniform mat4 uModel;
uniform vec4 uShow; // how much they show; the size of a dot of a 1080-line picture; and how far they reach, metres; magnification
flat out vec4 vColor;
flat out vec3 vRel;
void main() {
    vec3 rel = (uModel * vec4(aPos, 1.0)).xyz;
    rel.y -= dot(rel.xz, rel.xz) / 12742000.0;
    float d = max(length(rel), 1.0);
    vec3 to = -rel / d;
    float k = aColor.a * uShow.x * (1.0 - smoothstep(0.7, 1.0, d / uShow.z));
    if (dot(aHow.xy, aHow.xy) > 0.1) k *= smoothstep(0.0, 0.30, dot(mat3(uModel) * vec3(aHow.xy, 0.0), to));
    vec3 col = aColor.rgb;
    if (aHow.z > 0.0) col = mix(vec3(1.0, 0.10, 0.05), vec3(1.0, 0.95, 0.84), smoothstep(aHow.z - 0.0008, aHow.z + 0.0008, to.y));
    // Fainter with distance, though the eye makes less of that than a light meter does.
    float seen = k * pow(2600.0 * uShow.w / d, 0.9);
    vColor = vec4(col, min(seen, 1.0));
    vRel = rel;
    gl_PointSize = uShow.y * clamp(3.0 + 5.0 * sqrt(seen), 3.0, 26.0);
    gl_Position = k < 0.004 ? vec4(2.0, 2.0, 2.0, 1.0) : uViewProj * vec4(rel, 1.0);
    // A little nearer than it is, or far off it would sink into the ground it stands on.
    if (k >= 0.004) {
        vec4 n = uViewProj * vec4(rel * (1.0 - max(0.012, min(1.6 / d, 0.3))), 1.0);
        gl_Position.z = n.z / n.w * gl_Position.w;
    }
}
"""

    const val LAMP_FS = HEAD + ATMOS_GLSL + """
flat in vec4 vColor;
flat in vec3 vRel;
out vec4 frag;
void main() {
    vec2 q = gl_PointCoord * 2.0 - 1.0;
    float r2 = dot(q, q);
    if (r2 > 1.0) discard;
    float edge = 1.0 - r2;
    float glow = exp(-r2 * 14.0) + 0.16 * edge * edge;
    // The middle of a bright lamp is white, whatever its colour.
    vec3 col = mix(vColor.rgb, vec3(1.0), 0.45 * exp(-r2 * 26.0) * vColor.a);
    frag = vec4(film(col) * (glow * vColor.a * (1.0 - fogAmount(vRel))), 1.0);
}
"""

    /** Stars, as points on the sky: aPos is the way to one, GL axes, and aColor.a how bright it is. */
    const val STAR_VS = HEAD + """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec4 aColor;
uniform mat4 uViewProj;
uniform vec4 uShow; // how much they show; the size of a dot; how far the horizon is below level
flat out vec4 vColor;
void main() {
    // Few get through the haze low down.
    float k = aColor.a * uShow.x * smoothstep(0.01, 0.30, aPos.y + uShow.z);
    vColor = vec4(aColor.rgb, min(k * 3.0, 1.0));
    gl_PointSize = uShow.y * (3.0 + 3.4 * k);
    gl_Position = k < 0.01 ? vec4(2.0, 2.0, 2.0, 1.0) : (uViewProj * vec4(aPos * 1000.0, 1.0)).xyww;
}
"""

    const val STAR_FS = HEAD + """
flat in vec4 vColor;
out vec4 frag;
void main() {
    vec2 q = gl_PointCoord * 2.0 - 1.0;
    frag = vec4(vColor.rgb * (vColor.a * exp(-dot(q, q) * 3.0)), 1.0);
}
"""
}
