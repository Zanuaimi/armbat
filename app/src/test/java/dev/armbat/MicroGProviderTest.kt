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
    fun onlyPrivateLoginBrokerUsesArchiveCallerResolution() {
        val gms = "com.google.android.gms"
        val broker = "org.microg.gms.droidguard.core.DroidGuardService"
        assertTrue(usesPrivateLoginContext(true, gms, gms, broker))
        assertFalse(usesPrivateLoginContext(false, gms, gms, broker))
        assertFalse(usesPrivateLoginContext(true, gms, null, broker))
        assertFalse(usesPrivateLoginContext(true, gms, "other", broker))
        assertFalse(usesPrivateLoginContext(true, "other", "other", broker))
        assertFalse(usesPrivateLoginContext(true, gms, gms, "org.microg.gms.games.GamesService"))
    }

    @Test
    fun onlyTheSelectedDeviceAuthenticatorCanManageAccounts() {
        assertTrue(device.ownsAccounts("org.microg.gms"))
        assertFalse(device.ownsAccounts(null))
        assertFalse(device.ownsAccounts("com.google.android.gms"))
        val hosted = device.copy(source = MicroGComponents.Source.PRIVATE)
        assertFalse(hosted.ownsAccounts(hosted.gmsPackageName))
    }

    @Test
    fun privateSettingsCanShowASeparateDeviceProviderWithoutSwitchingDeviceVariants() {
        val hosted = device.copy(source = MicroGComponents.Source.PRIVATE)
        assertTrue(hosted.acceptsAccountProvider(device))
        assertFalse(hosted.acceptsAccountProvider(hosted))
        assertTrue(device.acceptsAccountProvider(device.copy()))
        assertFalse(device.acceptsAccountProvider(device.copy(gmsPackageName = "com.google.android.gms")))
    }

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
