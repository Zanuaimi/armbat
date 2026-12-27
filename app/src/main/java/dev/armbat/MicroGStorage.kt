package dev.armbat

import java.io.File

/** Hosted microG state belongs to one guest and one service package.
 * Android account credentials stay with the device authenticator.
 */
internal class MicroGStorage(filesDir: File, guest: String, service: String) {
    init {
        require(validPackage(guest) && validPackage(service))
    }

    val root = File(filesDir, "microg-runtime/guests/$guest/$service")
    private val prefix = "microg.guest:$guest:$service:"

    fun preference(name: String): String = prefix + name

    fun child(parent: File, name: String): File {
        val file = File(parent, name).canonicalFile
        require(file.path.startsWith(parent.canonicalPath + File.separator))
        return file
    }

    companion object {
        private val packagePattern = Regex("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)*")
        fun validPackage(name: String) = packagePattern.matches(name)
    }
}
