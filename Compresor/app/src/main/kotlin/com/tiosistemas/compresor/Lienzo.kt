// Pinta cada fotograma con la gráfica, ya reducido, en la entrada del codificador.
package com.tiosistemas.compresor

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Lienzo(salida: Surface, private val w: Int, private val h: Int) {
    private val dis = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private var ctx = EGL14.EGL_NO_CONTEXT; private var sup = EGL14.EGL_NO_SURFACE; private val prog: Int; private val tex: SurfaceTexture; private val hilo = HandlerThread("fotogramas").apply { start() }
    val entrada: Surface; private val cerrojo = Object(); private var hay = false; private val mat = FloatArray(16)
    private val cuadro = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)) }
    init {
        val v = IntArray(2); if (!EGL14.eglInitialize(dis, v, 0, v, 1)) throw IOException("La gráfica no responde")
        val cs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1); EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE), 0, cs, 0, 1, n, 0); if (n[0] == 0) throw IOException("La gráfica no puede con esto")
        ctx = EGL14.eglCreateContext(dis, cs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); sup = EGL14.eglCreateWindowSurface(dis, cs[0], salida, intArrayOf(EGL14.EGL_NONE), 0); if (!EGL14.eglMakeCurrent(dis, sup, sup, ctx)) throw IOException("La gráfica no responde")
        fun pieza(t: Int, s: String) = GLES20.glCreateShader(t).also { GLES20.glShaderSource(it, s); GLES20.glCompileShader(it); val ok = IntArray(1); GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0); if (ok[0] == 0) throw IOException("La gráfica no acepta el dibujo") }
        prog = GLES20.glCreateProgram(); GLES20.glAttachShader(prog, pieza(GLES20.GL_VERTEX_SHADER, "attribute vec4 p; uniform mat4 m; varying vec2 t; void main() { gl_Position = vec4(p.xy, 0.0, 1.0); t = (m * vec4(p.zw, 0.0, 1.0)).xy; }"))
        // Cuatro muestras por punto: al reducir mucho no salen dientes de sierra
        GLES20.glAttachShader(prog, pieza(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision highp float; varying vec2 t; uniform samplerExternalOES s; uniform vec2 d; void main() { gl_FragColor = 0.25 * (texture2D(s, t + d) + texture2D(s, t - d) + texture2D(s, t + vec2(d.x, -d.y)) + texture2D(s, t + vec2(-d.x, d.y))); }")); GLES20.glLinkProgram(prog)
        val id = IntArray(1); GLES20.glGenTextures(1, id, 0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0]); for ((k, x) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, x)
        tex = SurfaceTexture(id[0]); tex.setOnFrameAvailableListener({ synchronized(cerrojo) { hay = true; cerrojo.notifyAll() } }, Handler(hilo.looper)); entrada = Surface(tex)
    }
    /** Espera el fotograma que acaba de soltar el descodificador, y lo coge. */
    fun coge() { synchronized(cerrojo) { val fin = System.nanoTime() + 5_000_000_000; while (!hay) { val q = (fin - System.nanoTime()) / 1_000_000; if (q <= 0) throw IOException("El vídeo dejó de dar imágenes"); cerrojo.wait(q) }; hay = false }; tex.updateTexImage(); tex.getTransformMatrix(mat) }
    fun pinta(us: Long) { GLES20.glViewport(0, 0, w, h); GLES20.glUseProgram(prog); val p = GLES20.glGetAttribLocation(prog, "p"); cuadro.position(0); GLES20.glVertexAttribPointer(p, 4, GLES20.GL_FLOAT, false, 16, cuadro); GLES20.glEnableVertexAttribArray(p); GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "m"), 1, false, mat, 0); GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "d"), .25f / w, .25f / h)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4); EGLExt.eglPresentationTimeANDROID(dis, sup, us * 1000); if (!EGL14.eglSwapBuffers(dis, sup)) throw IOException("La gráfica se paró") }
    fun cierra() { entrada.release(); tex.release(); EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, sup); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread(); hilo.quitSafely() }
}
