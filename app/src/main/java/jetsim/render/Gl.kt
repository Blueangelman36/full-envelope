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

    private fun vertexArray(layout: IntArray, bytes: Int, data: FloatBuffer?, usage: Int): Pair<Int, Int> {
        val stride = layout.sum()
        val ids = IntArray(1)
        GLES30.glGenVertexArrays(1, ids, 0)
        val vao = ids[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glGenBuffers(1, ids, 0)
        val vbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, bytes, data, usage)
        var offset = 0
        for ((i, n) in layout.withIndex()) {
            GLES30.glEnableVertexAttribArray(i)
            GLES30.glVertexAttribPointer(i, n, GLES30.GL_FLOAT, false, stride * 4, offset * 4)
            offset += n
        }
        GLES30.glBindVertexArray(0)
        return Pair(vao, vbo)
    }

    /** A VAO over one interleaved, unchanging VBO. [layout] lists the float count of attributes 0, 1, 2... [mode] is what the vertices are: triangles, or single points. */
    class Mesh(data: FloatArray, layout: IntArray, private val mode: Int = GLES30.GL_TRIANGLES) {
        private val vao: Int
        private val vertexCount = data.size / layout.sum()

        init {
            vao = vertexArray(layout, data.size * 4, floatBuffer(data), GLES30.GL_STATIC_DRAW).first
        }

        fun draw() {
            if (vertexCount == 0) return
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawArrays(mode, 0, vertexCount)
        }
    }

    /**
     * A picture, [size] square, values 0 to 1, that repeats in both directions: one channel,
     * or four ([rgba]). It is smoothed when shrunk, unless it is only read at full size ([shrinks] false).
     */
    fun repeatingMap(values: FloatArray, size: Int, rgba: Boolean = false, shrinks: Boolean = true): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        val bytes = ByteBuffer.allocateDirect(values.size)
        for (v in values) bytes.put((v * 255).toInt().coerceIn(0, 255).toByte())
        bytes.position(0)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, if (rgba) GLES30.GL_RGBA8 else GLES30.GL_R8, size, size, 0,
            if (rgba) GLES30.GL_RGBA else GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, bytes,
        )
        if (shrinks) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, if (shrinks) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        return ids[0]
    }

    /**
     * A square picture of distances from the sun, to find what lies in shadow: the texture and
     * the framebuffer that draws into it, or null where the phone can't. Reading it compares,
     * giving 1 in the sun and 0 in shadow, smoothed between neighbours.
     */
    fun shadowMap(size: Int): Pair<Int, Int>? {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, size, size, 0, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_FUNC, GLES30.GL_LEQUAL)
        val fbo = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, tex[0], 0)
        val ok = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        return if (ok) Pair(tex[0], fbo[0]) else null
    }

    /** Like [Mesh], but with an index buffer, so shared vertices run the vertex shader once (terrain). */
    class IndexedMesh(data: FloatArray, layout: IntArray, indices: ShortArray) {
        private val vao: Int
        private val count = indices.size
        private val buffers = IntArray(2)

        init {
            val (a, b) = vertexArray(layout, data.size * 4, floatBuffer(data), GLES30.GL_STATIC_DRAW)
            vao = a
            buffers[0] = b
            GLES30.glBindVertexArray(vao)
            val ids = IntArray(1)
            GLES30.glGenBuffers(1, ids, 0)
            buffers[1] = ids[0]
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[0])
            val buf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            buf.put(indices).position(0)
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, buf, GLES30.GL_STATIC_DRAW)
            GLES30.glBindVertexArray(0)
        }

        /** Gives its memory back; it can't be drawn after this. */
        fun delete() {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            GLES30.glDeleteBuffers(2, buffers, 0)
        }

        /** Draws all of it, or one of [parts] equal runs of its indices. */
        fun draw(part: Int = 0, parts: Int = 1) {
            if (count == 0) return
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, count / parts, GLES30.GL_UNSIGNED_SHORT, count / parts * part * 2)
        }
    }

    /** Like [Mesh], but refilled every frame (trails). Holds at most [maxFloats] floats. */
    class DynamicMesh(private val maxFloats: Int, private val layout: IntArray, private val mode: Int = GLES30.GL_TRIANGLES) {
        private val vao: Int
        private val vbo: Int
        private val buffer = ByteBuffer.allocateDirect(maxFloats * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private var vertexCount = 0

        init {
            val (a, b) = vertexArray(layout, maxFloats * 4, null, GLES30.GL_DYNAMIC_DRAW)
            vao = a; vbo = b
        }

        fun update(data: FloatArray, floats: Int) {
            val n = minOf(floats, maxFloats)
            buffer.position(0)
            buffer.put(data, 0, n)
            buffer.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, n * 4, buffer)
            vertexCount = n / layout.sum()
        }

        fun draw() {
            if (vertexCount == 0) return
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawArrays(mode, 0, vertexCount)
        }
    }
}
