package dev.armbat

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestPresentTest {
    @Test
    fun egl14CreateContextKeepsTheOffsetArgument() {
        val target = GuestPresent::class.java.getMethod(
            "eglCreateContext",
            android.opengl.EGLDisplay::class.java,
            android.opengl.EGLConfig::class.java,
            android.opengl.EGLContext::class.java,
            IntArray::class.java,
            Integer.TYPE,
        )
        assertTrue(Modifier.isStatic(target.modifiers))
        assertEquals(android.opengl.EGLContext::class.java, target.returnType)
    }
}
