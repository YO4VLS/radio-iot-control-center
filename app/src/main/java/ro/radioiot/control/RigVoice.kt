package ro.radioiot.control

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.os.Build
import kotlin.math.abs

/** Carries the voice from a headset or from the phone to the USB sound card of the station. The station is keyed only after the sound flows. */
class RigVoice(c: Context, private val source: Source, private val ready: () -> Unit, private val failed: (String) -> Unit) {
    enum class Source(val title: String) { STATION("Microfonul stației"), HEADSET("Microfonul căștii Bluetooth"), PHONE("Microfonul telefonului") }
    private val am = c.getSystemService(AudioManager::class.java); @Volatile private var open = true
    /** Loudest sample of the last tenth of a second, 0..32767. */
    @Volatile var peak = 0; private set
    private val thread = Thread(::run, "RadioIoT-voice").apply { start() }
    /** Ends the sound; the station must have been released before. */
    fun close() { open = false }
    @Suppress("DEPRECATION") @SuppressLint("MissingPermission") private fun run() {
        var rec: AudioRecord? = null; var out: AudioTrack? = null; var shut: () -> Unit = {}
        try {
            val usb = card(am) ?: error("Telefonul nu vede placa de sunet a stației. Merge la stațiile cu sunet prin USB.")
            if (source == Source.HEADSET) shut = headset()
            val rate = if (source == Source.HEADSET) 16000 else 48000; val n = rate / 50
            val r = AudioRecord(if (source == Source.HEADSET) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), n * 8)); rec = r
            check(r.state == AudioRecord.STATE_INITIALIZED) { "Microfonul nu poate fi deschis" }; if (source == Source.PHONE) am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let { r.setPreferredDevice(it) }
            val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), n * 8)).build(); out = t
            check(t.setPreferredDevice(usb)) { "Android nu trimite sunetul spre stație" }; r.startRecording(); t.play(); val b = ShortArray(n); var k = 0; var top = 0
            while (open) { val got = r.read(b, 0, n); check(got > 0) { "Microfonul s-a oprit" }; check(t.write(b, 0, got) >= 0) { "Placa de sunet a stației s-a oprit" }
                for (i in 0 until got) top = maxOf(top, abs(b[i].toInt())); if (++k % 5 == 0) { peak = top; top = 0 }
                // Voice on the loudspeaker instead of the station would be useless and may howl.
                if (k == 10 || k > 10 && k % 25 == 0) { val d = t.routedDevice; check(d != null && d.id == usb.id) { "Android nu trimite sunetul spre stație" }; if (source == Source.HEADSET) check(r.routedDevice?.type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)) { "Android folosește alt microfon decât casca" }; if (k == 10 && open) ready() } }
        } catch (e: Exception) { if (open) failed(e.message ?: "Vocea nu poate fi trimisă") }
        finally { rec?.let { runCatching { it.stop() }; it.release() }; out?.let { runCatching { it.pause(); it.flush() }; it.release() }; runCatching(shut) }
    }
    @Suppress("DEPRECATION") private fun headset(): () -> Unit {
        if (Build.VERSION.SDK_INT >= 31) { val d = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET } ?: error("Nicio cască Bluetooth cu microfon conectată"); check(am.setCommunicationDevice(d)) { "Android nu deschide microfonul căștii" }
            for (i in 0 until 40) { if (!open || am.communicationDevice?.id == d.id) break; Thread.sleep(100) }; return { am.clearCommunicationDevice() } }
        am.startBluetoothSco(); val shut = { am.isBluetoothScoOn = false; am.stopBluetoothSco() }; for (i in 0 until 40) { if (!open || am.isBluetoothScoOn) break; Thread.sleep(100) }; am.isBluetoothScoOn = true; return shut
    }
    companion object {
        /** Sound output of a station. With several USB sound devices nothing is guessed. */
        fun card(m: AudioManager): AudioDeviceInfo? = m.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }.let { l -> if (l.distinctBy { it.address }.size > 1) error("Sunt mai multe plăci de sunet USB. Lasă legată numai stația.") else l.firstOrNull() }
        fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        fun level(p: Int) = if (p >= 32000) "prea tare" else if (p >= 3000) "bun" else if (p >= 300) "încet" else "aproape nimic"
    }
}
