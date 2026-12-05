package jetsim.render

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

object Gl {
    private const val TAG = "JetSimGL"

    fun program(vertex: String, fragment: String): Int {
        val vs = shader(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = shader(GLES30.GL_FRAGMENT_SHADER, fragment)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            Log.e(TAG, "link failed: $log")
            throw IllegalStateException("Shader link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return p
    }

    private fun shader(type: Int, source: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, source)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            Log.e(TAG, "compile failed: $log\n$source")
            throw IllegalStateException("Shader compile failed: $log")
        }
        return s
    }

    fun floatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(data); position(0)
        }

    /** A VAO over one interleaved VBO. [layout] lists the float count of attributes 0, 1, 2... */
    class Mesh(data: FloatArray, layout: IntArray) {
        val vao: Int
        val vertexCount: Int

        init {
            val stride = layout.sum()
            vertexCount = data.size / stride
            val ids = IntArray(1)
            GLES30.glGenVertexArrays(1, ids, 0)
            vao = ids[0]
            GLES30.glBindVertexArray(vao)
            GLES30.glGenBuffers(1, ids, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, floatBuffer(data), GLES30.GL_STATIC_DRAW)
            var offset = 0
            for ((i, n) in layout.withIndex()) {
                GLES30.glEnableVertexAttribArray(i)
                GLES30.glVertexAttribPointer(i, n, GLES30.GL_FLOAT, false, stride * 4, offset * 4)
                offset += n
            }
            GLES30.glBindVertexArray(0)
        }

        fun draw(mode: Int = GLES30.GL_TRIANGLES) {
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawArrays(mode, 0, vertexCount)
        }
    }
}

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
    vec3 zenith = mix(vec3(0.22, 0.42, 0.82), vec3(0.01, 0.02, 0.08), high);
    vec3 horizon = mix(vec3(0.72, 0.82, 0.93), vec3(0.42, 0.58, 0.82), high);
    float up = max(dir.y, 0.0);
    vec3 col = mix(horizon, zenith, pow(up, 0.45));
    if (dir.y < 0.0) col = horizon * 0.92;
    float sun = max(dot(dir, uSunDir), 0.0);
    col += vec3(1.0, 0.9, 0.7) * pow(sun, 400.0) * 2.0 + vec3(0.25, 0.2, 0.1) * pow(sun, 12.0);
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
    float a = hash(i), b = hash(i + vec2(1.0, 0.0)), c = hash(i + vec2(0.0, 1.0)), d = hash(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}
void main() {
    float field = hash(floor(vWorld / 400.0));
    float big = noise(vWorld / 6000.0);
    float fine = noise(vWorld / 25.0);
    vec3 green = vec3(0.30, 0.42, 0.22);
    vec3 dry = vec3(0.52, 0.48, 0.31);
    vec3 dark = vec3(0.19, 0.31, 0.17);
    float fieldFade = 1.0 - smoothstep(20000.0, 60000.0, vDist);
    vec3 col = green;
    col = mix(col, dry, step(0.72, field) * fieldFade);
    col = mix(col, dark, step(field, 0.22) * fieldFade);
    col *= 0.8 + 0.35 * big;
    col *= 1.0 + (fine - 0.5) * 0.16 * (1.0 - smoothstep(400.0, 3000.0, vDist));
    float fog = 1.0 - exp(-vDist * uFogDensity);
    frag = vec4(mix(col, uFogColor, fog), 1.0);
}
"""

    /** Runway markings and the aircraft's shadow, both flat on the ground. */
    const val FLAT_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aLocal;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec2 vLocal;
out float vDist;
void main() {
    vLocal = aLocal;
    vDist = length((uModel * vec4(aPos, 1.0)).xyz);
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    const val FLAT_FS = """#version 300 es
precision highp float;
in vec2 vLocal;
in float vDist;
uniform int uMode;
uniform float uAlpha;
uniform vec3 uFogColor;
uniform float uFogDensity;
out vec4 frag;
void main() {
    if (uMode == 1) {
        float r = length(vLocal);
        frag = vec4(0.0, 0.0, 0.0, uAlpha * (1.0 - smoothstep(0.6, 1.0, r)));
        return;
    }
    float x = vLocal.x;
    float y = vLocal.y;
    float ay = abs(y);
    vec3 col = vec3(0.20, 0.20, 0.21);
    bool white = false;
    if (ay < 0.45 && mod(x, 60.0) < 30.0 && x > 120.0 && x < 2880.0) white = true;
    if (ay > 21.3 && ay < 22.2) white = true;
    if ((x > 6.0 && x < 54.0) || (x > 2946.0 && x < 2994.0)) {
        if (ay < 18.0 && mod(y + 18.0, 3.0) < 1.8) white = true;
    }
    if (((x > 400.0 && x < 460.0) || (x > 2540.0 && x < 2600.0)) && ay > 5.0 && ay < 9.5) white = true;
    if (x < 0.0 || x > 3000.0) col = vec3(0.30, 0.30, 0.29);
    if (white) col = vec3(0.85);
    float fog = 1.0 - exp(-vDist * uFogDensity);
    frag = vec4(mix(col, uFogColor, fog), 1.0);
}
"""

    const val LIT_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec3 aColor;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec3 vNormal;
out vec3 vColor;
out float vDist;
void main() {
    vNormal = mat3(uModel) * aNormal;
    vColor = aColor;
    vDist = length((uModel * vec4(aPos, 1.0)).xyz);
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    const val LIT_FS = """#version 300 es
precision highp float;
in vec3 vNormal;
in vec3 vColor;
in float vDist;
uniform vec3 uSunDir;
uniform int uUnlit;
uniform float uAlpha;
uniform vec3 uFogColor;
uniform float uFogDensity;
out vec4 frag;
void main() {
    vec3 col;
    if (uUnlit == 1) {
        col = vColor;
    } else {
        vec3 n = normalize(vNormal);
        if (!gl_FrontFacing) n = -n;
        float diff = max(dot(n, uSunDir), 0.0);
        float sky = 0.5 + 0.5 * n.y;
        col = vColor * (0.28 + 0.22 * sky + 0.75 * diff);
    }
    float fog = 1.0 - exp(-vDist * uFogDensity);
    frag = vec4(mix(col, uFogColor, fog), uAlpha);
}
"""
}
