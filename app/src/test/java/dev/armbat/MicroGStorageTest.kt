package dev.armbat

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MicroGStorageTest {
    private val files = File("files")
    private val service = "com.google.android.gms"
    private val game = MicroGStorage(files, "com.example.one", service)

    @Test
    fun sameGuestReopensItsOwnStorage() {
        val reopened = MicroGStorage(files, "com.example.one", service)
        assertEquals(game.root, reopened.root)
        assertEquals(game.preference("settings"), reopened.preference("settings"))
    }

    @Test
    fun separatesGuestsAndServices() {
        for (other in listOf(
            MicroGStorage(files, "com.example.two", service),
            MicroGStorage(files, "com.example.one", "com.android.vending"),
        )) {
            assertNotEquals(game.root, other.root)
            assertNotEquals(game.preference("settings"), other.preference("settings"))
        }
    }

    @Test
    fun acceptsNestedFilesButRejectsAnotherGamesDirectory() {
        val data = game.child(game.root, "databases")
        assertEquals(File(data, "state.db"), game.child(data, "state.db"))
        val other = MicroGStorage(files, "com.example.two", service)
        assertThrows(IllegalArgumentException::class.java) {
            game.child(other.root, "state.db")
        }
        assertThrows(IllegalArgumentException::class.java) {
            game.child(File(game.root.path + ".other"), "state.db")
        }
    }

    @Test
    fun rejectsEscapingPaths() {
        assertThrows(IllegalArgumentException::class.java) {
            MicroGStorage(files, "../other", service)
        }
        assertThrows(IllegalArgumentException::class.java) {
            game.child(game.root, "../other")
        }
    }
}
