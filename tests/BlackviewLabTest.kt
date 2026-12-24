package ro.radioiot.control

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

object BlackviewLabTest {
    @JvmStatic fun main(args: Array<String>) {
        check(BlackviewLabCore.access(false, true, true, true) == "Dezactivat")
        check(BlackviewLabCore.access(true, false, true, true) == "Dezactivat")
        check(BlackviewLabCore.access(true, true, false, true) == "Neexportat")
        check(BlackviewLabCore.access(true, true, true, false) == "Permisiune lipsă")
        check("nu sunt verificate" in BlackviewLabCore.access(true, true, true, true))
        check(BlackviewLabCore.exportNames(2) == listOf("base.apk", "split-1.apk", "split-2.apk"))
        check(runCatching { BlackviewLabCore.exportNames(-1) }.isFailure)
        val tmp = Files.createTempDirectory("blackview-test").toFile()
        try {
            val base = File(tmp, "arbitrary.apk").apply { writeText("abc") }
            val split = File(tmp, "split.apk").apply { writeText("split") }
            val out = ByteArrayOutputStream()
            BlackviewLabCore.writeBundle(listOf(base, split), out)
            val entries = linkedMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes()
                }
            }
            check(entries.keys.toList() == listOf("base.apk", "split-1.apk", "SHA256SUMS"))
            check(entries.getValue("base.apk").contentEquals(base.readBytes()))
            check(entries.getValue("split-1.apk").contentEquals(split.readBytes()))
            check("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  base.apk" in entries.getValue("SHA256SUMS").decodeToString())
            check(runCatching { BlackviewLabCore.copyApk(File(tmp, "missing"), ByteArrayOutputStream()) }.isFailure)
        } finally { tmp.deleteRecursively() }
        println("PASS: component permissions and lossless APK bundle with checksums")
    }
}
