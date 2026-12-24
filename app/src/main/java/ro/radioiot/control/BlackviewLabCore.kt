package ro.radioiot.control

import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** No Android or radio calls: conservative component classification and export of installed APK bytes. */
object BlackviewLabCore {
    fun access(appEnabled: Boolean, componentEnabled: Boolean, exported: Boolean, permissionGranted: Boolean): String = when {
        !appEnabled || !componentEnabled -> "Dezactivat"
        !exported -> "Neexportat"
        !permissionGranted -> "Permisiune lipsă"
        else -> "Acces declarat; protocolul și accesul efectiv nu sunt verificate"
    }

    /** Controlled names, independent of vendor filesystem names, prevent ZIP entry collisions/traversal. */
    fun exportNames(splitCount: Int): List<String> {
        require(splitCount in 0..256)
        return listOf("base.apk") + (1..splitCount).map { "split-$it.apk" }
    }

    fun copyApk(file: File, out: OutputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val expected = file.length()
        require(file.isFile && expected > 0) { "APK indisponibil" }
        var count = 0L
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                digest.update(buffer, 0, n)
                count += n
            }
        }
        check(count == expected && file.length() == expected) { "APK modificat în timpul exportului" }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun writeBundle(files: List<File>, out: OutputStream) {
        require(files.isNotEmpty())
        val names = exportNames(files.size - 1)
        ZipOutputStream(out).use { zip ->
            val hashes = names.zip(files).map { (name, file) ->
                zip.putNextEntry(ZipEntry(name))
                val hash = copyApk(file, zip)
                zip.closeEntry()
                "$hash  $name"
            }
            zip.putNextEntry(ZipEntry("SHA256SUMS"))
            zip.write(hashes.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }
}
