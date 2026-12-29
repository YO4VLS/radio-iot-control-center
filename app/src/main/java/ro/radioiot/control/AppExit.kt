package ro.radioiot.control

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager

/** Closes the application completely: receiver, tracker, connections, screens and finally the process. */
object AppExit {
    private const val GRACE = 1_200L
    private const val LIMIT = 4_000L

    /** What the user should know before closing. */
    fun message(sdr: Boolean, tracker: Boolean, busy: Boolean, alerts: Boolean, mesh: Boolean = false): String {
        val stops = listOfNotNull("recepția SDR".takeIf { sdr }, "trackerul APRS".takeIf { tracker }, "legătura cu nodul MeshCore".takeIf { mesh })
        return listOfNotNull(
            "Atenție: este în curs o emisie sau o scriere. Dacă scrii firmware, așteaptă să se termine; întreruperea poate lăsa dispozitivul nefuncțional.".takeIf { busy },
            (if (stops.isEmpty()) "Se opresc toate conexiunile." else "Se opresc ${stops.dropLast(1).joinToString(", ").let { if (it.isEmpty()) stops.last() else it + " și " + stops.last() }}, împreună cu toate conexiunile.") + " Setările se păstrează.",
            "Alertele meteo și de sateliți și actualizarea prognozei din fundal rămân active: Android pornește aplicația scurt pentru ele. Le poți opri din Meteo, din Setări și din Sateliți.".takeIf { alerts }
        ).joinToString("\n\n")
    }

    /** True when Android's exit record belongs to the last use of the button. */
    fun byButton(pressed: Long, ended: Long) = pressed > 0 && ended - pressed in 0..LIMIT + 6_000

    fun ask(a: Activity, writing: () -> Boolean, transmitting: () -> Boolean) {
        val ui = PanelUi(a)
        val options = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(12)) }
        val alerts = WeatherAlerts.enabled(a) || WeatherUpdates.on(a) || SatAlerts.rules(a).ids.isNotEmpty()
        val busy = writing() || DiskJob.running || transmitting() ||
            a.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        val dialog = TrDialog(a).setTitle("Închizi aplicația complet?")
            .setView(android.widget.ScrollView(a).apply { addView(options) })
            .setNegativeButton("Renunță", null).create()

        // A disk task with its own service goes on in the background; only a complete stop has to wait for it.
        fun blocked(leave: Boolean): Boolean {
            if (!writing() && (DiskJob.operation?.blocksExit != true || leave && DiskJob.background)) return false
            Notice.makeText(a, "Așteaptă terminarea operației de stocare sau firmware.", Notice.LENGTH_LONG).show()
            return true
        }

        ui.put(options, ui.text("Fereastra trece în fundal. Serviciile active pot continua, inclusiv recepția SDR și trackerul APRS cu publicarea deja autorizată.", 14f))
        ui.put(options, ui.button("Închide interfața") {
            if (blocked(true)) return@button
            if (transmitting()) {
                Notice.makeText(a, "Oprește mai întâi emisia.", Notice.LENGTH_LONG).show()
                return@button
            }
            if (a.moveTaskToBack(true)) {
                dialog.dismiss()
                AppLog.event(a, "APP", "interfață trecută în fundal")
            } else Notice.makeText(a, "Android nu a putut muta fereastra în fundal.", Notice.LENGTH_LONG).show()
        }.apply { tag = "exit:background" })
        ui.put(options, ui.text(message(SdrPlayback.snapshot.active, AprsTrackerState.active, busy, alerts,
            MeshHub.slots.any { it.busy } || MeshtasticHub.slots.any { it.busy }), 14f))
        ui.put(options, ui.button("Oprește toate activitățile", ButtonKind.DANGER) {
            if (!blocked(false)) {
                dialog.dismiss()
                close(a)
            }
        }.apply { tag = "exit:stop" })
        dialog.show()
    }

    private fun close(a: Activity) {
        // Recheck at confirmation and prevent new disk jobs during the delayed process exit.
        if (!DiskJob.beginExit()) {
            android.widget.Toast.makeText(a, "Așteaptă terminarea operației pe disc înainte de închidere.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val app = a.applicationContext; AppLog.event(app, "APP", "închidere completă cerută din aplicație")
        app.getSharedPreferences("beta_log", Context.MODE_PRIVATE).edit().putLong("userExit", System.currentTimeMillis()).commit()
        runCatching { SdrPlayback.stop(app) }; runCatching { AprsTrackerState.stop(app) }; runCatching { MeshHub.closeAll() }; runCatching { MeshtasticHub.closeAll() }; AprsStore.flush()
        runCatching { app.getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() } }; a.finishAndRemoveTask()
        val main = Handler(Looper.getMainLooper()); val start = SystemClock.uptimeMillis()
        // Services and USB receivers release their devices first; the process ends even if one does not answer.
        main.postDelayed(object : Runnable { override fun run() {
            if ((SdrPlayback.instance != null || AprsTrackerState.active || MeshHub.service != null) && SystemClock.uptimeMillis() - start < LIMIT) main.postDelayed(this, 200)
            else android.os.Process.killProcess(android.os.Process.myPid())
        } }, GRACE)
    }
}
