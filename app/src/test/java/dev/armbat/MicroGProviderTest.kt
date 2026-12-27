package dev.armbat

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicroGProviderTest {
    private val device = MicroGComponents.Installed(
        version = "1",
        gms = File("device/base.apk"),
        vending = null,
        installedAt = 1L,
        source = MicroGComponents.Source.DEVICE,
        gmsPackageName = "org.microg.gms",
    )

    @Test
    fun acceptsTheSameProvider() {
        assertTrue(device.sameProvider(device.copy()))
    }

    @Test
    fun rejectsRemovedOrReplacedProviders() {
        assertFalse(device.sameProvider(null))
        assertFalse(device.sameProvider(device.copy(gmsPackageName = "com.google.android.gms")))
        assertFalse(device.sameProvider(device.copy(source = MicroGComponents.Source.PRIVATE)))
        assertFalse(device.sameProvider(device.copy(gms = File("new/base.apk"))))
        assertFalse(device.sameProvider(device.copy(installedAt = 2L)))
        assertFalse(device.sameProvider(device.copy(gmsVersion = "2")))
    }
}
