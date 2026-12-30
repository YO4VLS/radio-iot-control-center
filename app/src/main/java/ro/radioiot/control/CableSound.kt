package ro.radioiot.control

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.os.Build

/**
 * What the station receives, from its USB sound card to the loudspeaker or headphones of the phone. Android would rather play into the USB card itself,
 * where a station with VOX could start transmitting, so the way out is chosen here, checked before the first sound and all the time after it.
 */
class CableSound(c: Context, private val ready: () -> Unit, private val failed: (String) -> Unit) {
    private val am = c.getSystemService(AudioManager::class.java); private val allowed = RigVoice.allowed(c); @Volatile private var open = true
    private val thread = Thread(::run, "RadioIoT-cable").apply { start() }
    fun close() { open = false }
    @SuppressLint("MissingPermission") private fun run() {
        var rec: AudioRecord? = null; var out: AudioTrack? = null
        try {
            val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in USB }; check(inputs.distinctBy { if (Build.VERSION.SDK_INT >= 28) it.address else "${it.productName}" }.size <= 1) { "Sunt mai multe plăci de sunet USB. Lasă legată numai stația." }
            val from = inputs.firstOrNull() ?: error("Telefonul nu vede placa de sunet a stației. Leagă stația sau interfața ei prin USB."); check(allowed) { "Android cere permisiunea pentru microfon ca să asculte placa de sunet a stației" }
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS); val to = way(outs.map { it.type })?.let { outs[it] } ?: error("Telefonul nu are difuzor sau căști pentru sunetul stației")
            val n = RATE / 50; val r = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), n * 16)); rec = r
            check(r.state == AudioRecord.STATE_INITIALIZED && r.setPreferredDevice(from)) { "Placa de sunet a stației nu poate fi deschisă" }
            val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), n * 8)).build(); out = t
            check(t.setPreferredDevice(to)) { WRONG }; r.startRecording(); t.play(); val b = ShortArray(n); val silence = ShortArray(n); var k = 0
            while (open) { val got = r.read(b, 0, n); check(got > 0) { "Placa de sunet a stației s-a oprit" }; k++
                // The phone's own microphone on its loudspeaker would howl, so both ends are checked.
                if (k >= QUIET && k % 5 == 0) { check(t.routedDevice?.id == to.id) { WRONG }; check(r.routedDevice?.id == from.id) { "Android folosește alt microfon decât placa stației" } }
                check(t.write(if (k <= QUIET) silence else b, 0, got) >= 0) { "Redarea s-a oprit" }; if (k == QUIET && open) ready() }
        } catch (e: Exception) { if (open) failed(e.message ?: "Sunetul stației nu poate fi redat") }
        finally { rec?.let { runCatching { it.stop() }; it.release() }; out?.let { runCatching { it.pause(); it.flush() }; it.release() } }
    }
    companion object {
        private const val RATE = 48000
        /** Blocks of silence, 20 ms each, before the ways are known; a multiple of the checking step. */
        private const val QUIET = 15
        private const val WRONG = "Android nu trimite sunetul spre difuzor sau căști; l-am oprit ca să nu ajungă în stație"
        private val USB = listOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_USB_HEADSET)
        /** Headphones on a wire, then Bluetooth, then the loudspeaker; never USB. The index is that of the list received. */
        fun way(types: List<Int>): Int? = listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26, 27, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).firstNotNullOfOrNull { w -> types.indexOf(w).takeIf { it >= 0 } }
    }
}
