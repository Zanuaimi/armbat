package dev.armbat

import android.opengl.EGL14
import java.lang.reflect.Modifier
import javax.microedition.khronos.egl.EGL10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestPresentTest {
    @Test
    fun rewrittenEglCallsMatchFrameworkSignatures() {
        val names = setOf("eglCreateContext", "eglDestroyContext", "eglTerminate", "eglSwapBuffers")
        for (api in listOf(EGL10::class.java, EGL14::class.java)) {
            val methods = api.methods.filter { it.name in names }
            assertEquals(names, methods.map { it.name }.toSet())
            for (method in methods) {
                // GuestDex makes the interface receiver the first static argument.
                val parameters = method.parameterTypes.toMutableList()
                if (!Modifier.isStatic(method.modifiers)) parameters.add(0, api)
                val target = GuestPresent::class.java.getMethod(method.name, *parameters.toTypedArray())
                assertTrue(Modifier.isStatic(target.modifiers))
                assertEquals(method.returnType, target.returnType)
            }
        }
    }
}
