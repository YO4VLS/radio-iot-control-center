package ro.radioiot.control

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.lang.reflect.InvocationTargetException

/** Execute all existing standalone JVM test suites, without changing their assertions. */
@RunWith(Parameterized::class)
class HostSuitesTest(private val suite: String) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun suites(): List<Array<String>> {
            val files = File("tests").listFiles { f -> f.isFile && f.name.endsWith("Test.kt") }
                ?: error("Run host tests from the repository root")
            require(files.isNotEmpty()) { "No standalone JVM suites found" }
            return files.sortedBy { it.name }.map { arrayOf(it.nameWithoutExtension) }
        }
    }

    @Test
    fun runSuite() {
        val prefix = "ro.radioiot.control." + suite
        val cls = try {
            Class.forName(prefix + "Kt") // Kotlin top-level main()
        } catch (_: ClassNotFoundException) {
            Class.forName(prefix) // object with @JvmStatic main(args)
        }
        try {
            val noArgs = cls.methods.firstOrNull {
                it.name == "main" && it.parameterCount == 0 &&
                    java.lang.reflect.Modifier.isStatic(it.modifiers)
            }
            if (noArgs != null) {
                noArgs.invoke(null)
            } else {
                cls.getMethod("main", Array<String>::class.java).invoke(null, emptyArray<String>() as Any)
            }
        } catch (e: InvocationTargetException) {
            throw (e.cause ?: e)
        }
    }
}
