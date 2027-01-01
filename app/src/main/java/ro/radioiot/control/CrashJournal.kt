package ro.radioiot.control

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local-only diagnostics. Never store exception messages, user inputs or network payloads. */
object CrashJournal {
    private const val NAME = "diagnostics.txt"
    @Synchronized fun record(context: Context, area: String, error: Throwable) {
        try {
            val file = File(context.filesDir, NAME)
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
            val trace = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
                .take(4).joinToString("\n") { cause ->
                    cause.javaClass.name + "\n" + cause.stackTrace.take(32).joinToString("\n") { "  at $it" }
                }
            val entry = "$stamp  |  $area  |  Android SDK ${Build.VERSION.SDK_INT}\n$trace\n\n"
            AppLog.error(context, area, error)
            val old = if (file.exists() && file.length() <= 65536) file.readText() else ""
            file.writeText((old + entry).takeLast(48000))
        } catch (_: Exception) { /* avoid masking the original exception */ }
    }
    @Synchronized fun read(context: Context): String =
        runCatching { File(context.filesDir, NAME).readText().takeLast(48000) }.getOrDefault("")
    @Synchronized fun clear(context: Context) {
        runCatching { File(context.filesDir, NAME).delete() }
    }
}

class RadioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Tr.apply(this); runCatching { BetaWatch.start(this); registerComponentCallbacks(BetaMemory()) }
        // Registered here, so that the simulator finds its host also after Android restarted the process.
        runCatching { AppTheme.restore(this) }; ro.radioiot.propagation.runtime.PropagationRuntime.host = CoverageHost(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            CrashJournal.record(this, "Închidere neașteptată", error)
            // Do not continue a corrupted process. Android handles genuine fatal errors.
            if (previous != null) previous.uncaughtException(thread, error)
            else android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}
