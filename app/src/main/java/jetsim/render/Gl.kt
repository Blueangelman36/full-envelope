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

    /** A VAO over one interleaved, unchanging VBO. [layout] lists the float count of attributes 0, 1, 2... */
    class Mesh(data: FloatArray, layout: IntArray) {
        private val vao: Int
        private val vertexCount = data.size / layout.sum()

        init {
            vao = vertexArray(layout, data.size * 4, floatBuffer(data), GLES30.GL_STATIC_DRAW).first
        }

        fun draw() {
            if (vertexCount == 0) return
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount)
        }
    }

    /**
     * A picture, [size] square, values 0 to 1, that repeats in both directions: one channel,
     * smoothed when shrunk, or four ([rgba]), read only at full size.
     */
    fun repeatingMap(values: FloatArray, size: Int, rgba: Boolean = false): Int {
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
        if (!rgba) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, if (rgba) GLES30.GL_LINEAR else GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        return ids[0]
    }

    /** Like [Mesh], but with an index buffer, so shared vertices run the vertex shader once (terrain). */
    class IndexedMesh(data: FloatArray, layout: IntArray, indices: ShortArray) {
        private val vao: Int
        private val count = indices.size

        init {
            vao = vertexArray(layout, data.size * 4, floatBuffer(data), GLES30.GL_STATIC_DRAW).first
            GLES30.glBindVertexArray(vao)
            val ids = IntArray(1)
            GLES30.glGenBuffers(1, ids, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[0])
            val buf = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            buf.put(indices).position(0)
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, buf, GLES30.GL_STATIC_DRAW)
            GLES30.glBindVertexArray(0)
        }

        fun draw() {
            if (count == 0) return
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_SHORT, 0)
        }
    }

    /** Like [Mesh], but refilled every frame (trails). Holds at most [maxFloats] floats. */
    class DynamicMesh(private val maxFloats: Int, private val layout: IntArray) {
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
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount)
        }
    }
}
