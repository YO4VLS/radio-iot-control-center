package ro.radioiot.control

import android.content.Context
import android.media.*
import android.net.Uri
import android.os.Build
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Android input codes in plain words. */
data class AudioInput(val name: String, val note: String, val useful: Boolean, val external: Boolean, val bluetooth: Boolean = false)
object AudioInputs {
    /** [address] is what the maker declares for a built-in microphone, usually "bottom" or "back"; [second] says that another one was listed before. */
    fun describe(type: Int, product: String, address: String, second: Boolean): AudioInput { val p = product.trim().takeIf { it.isNotBlank() && !it.equals("null", true) }
        fun named(s: String) = if (p == null) s else "$s: $p"
        return when (type) {
            15 -> AudioInput(when { "bottom" in address -> "Microfonul telefonului, jos"; "top" in address -> "Microfonul telefonului, sus"; "back" in address -> "Microfonul telefonului, sus/spate"; second -> "Al doilea microfon al telefonului"; else -> "Microfonul telefonului" },
                if ("back" in address) "Telefonul îl declară „back”: de obicei este lângă cameră sau pe muchia de sus." else if ("bottom" in address) "Lângă mufa de încărcare. Ține-l spre difuzorul stației." else "Telefonul nu declară unde se află.", true, false)
            3 -> AudioInput("Cablu în mufa audio", "Căști cu microfon sau cablu audio de la stație.", true, true)
            11, 12, 22 -> AudioInput(named("USB"), "Placă de sunet, interfață radio sau stație prin cablu USB. Cea mai curată sursă.", true, true)
            7 -> AudioInput(named("Bluetooth"), "Sunet de calitate telefonică: bun pentru APRS, DTMF și CW; imaginile SSTV pot avea defecte.", true, true, true)
            26 -> AudioInput(named("Bluetooth LE Audio"), "Sunet Bluetooth nou, mai clar decât cel clasic.", true, true, true)
            5, 6, 19 -> AudioInput(named("Intrare de linie"), "Semnal audio prin cablu.", true, true)
            13, 31 -> AudioInput(named("Stație de andocare"), "Intrarea audio a docului.", true, true)
            9, 10, 29 -> AudioInput(named("HDMI"), "Sunet primit prin HDMI.", true, true)
            16 -> AudioInput("Radio FM din telefon", "", false, false); 17 -> AudioInput("Tuner TV", "", false, false)
            18 -> AudioInput("Convorbiri telefonice", "Rezervat sistemului.", false, false); 25 -> AudioInput("Sunet intern redirecționat", "Rezervat sistemului.", false, false)
            28 -> AudioInput("Referință pentru ecou", "Folosită intern de Android.", false, false)
            else -> AudioInput(named("Altă intrare"), "Cod Android $type.", true, false)
        } }
    fun describe(l: List<AudioDeviceInfo>) = l.map { d -> val address = if (Build.VERSION.SDK_INT >= 28) d.address.orEmpty().lowercase() else ""
        d to describe(d.type, d.productName?.toString().orEmpty(), if (d.type == 15) address else "", d.type == 15 && l.takeWhile { it.id != d.id }.any { it.type == 15 }) }
    /** Cable first, then Bluetooth, then the phone's microphones; the index is that of the list received. */
    fun recommended(l: List<AudioInput>): Int? = l.indices.filter { l[it].external }.minByOrNull { if (l[it].bluetooth) 1 else 0 }
}

/** How long to record for each decoder, in seconds, with a margin before the start. */
object CaptureTime {
    /** [kind] is the position in the decoder list; [mode] the chosen SSTV mode, null when automatic. */
    fun seconds(kind: Int, mode: SstvRx.Mode?): Int = when (kind) { 0 -> mode?.let { (transmission(it) * 1.05 + 20).toInt() }?.coerceAtMost(320) ?: 150; 1, 2 -> 60; 3 -> 45; 4 -> 30; 5, 6, 9 -> 60; 7, 12, 13 -> 20; 8 -> 120; 10 -> 320; else -> 130 }
    /** Picture plus about one second of start tones. */
    fun transmission(m: SstvRx.Mode) = m.lineMs * (if (m.pair) m.height / 2 else m.height) / 1000 + 1
    fun note(kind: Int, mode: SstvRx.Mode?): String = when (kind) {
        0 -> if (mode == null) "Ajunge pentru cele mai folosite imagini, inclusiv PD120 de pe ISS. Pentru PD180, PD240, PD290 sau Scottie DX alege modul imaginii." else "O imagine ${mode.label} durează ${transmission(mode).toInt()} s. Pornește înainte să înceapă."
        1 -> "Cuprinde mai multe pachete APRS."; 3 -> "Un interval FT8 are 15 secunde."; 4 -> "Un interval FT4 are 7,5 secunde."; 10 -> "Limita aplicației. O hartă completă durează de obicei mai mult, deci vei vedea o parte."
        11 -> "Pornește chiar înainte de un minut par; o transmisie durează 111 s."; else -> "" }
    fun words(s: Int) = if (s < 60) "$s s" else if (s % 60 == 0) "${s / 60} min" else "${s / 60} min ${s % 60} s"
}

/** Any audio Android can read (MP3, M4A, OGG, FLAC, WAV…), as mono 48 kHz. */
object AudioImport {
    const val MAX = 320
    fun read(c: Context, uri: Uri): ShortArray {
        // The WAV reader keeps every sample as recorded; the system decoder covers the other formats.
        val wav = runCatching { c.contentResolver.openInputStream(uri)?.use(AudioWav::read) }.getOrNull(); if (wav != null) return AudioWav.resample(wav.first, wav.second)
        val x = MediaExtractor(); try { x.setDataSource(c, uri, null); return decode(x, MAX) { true } } finally { x.release() }
    }
    /** [seconds] limits the result; longer files give their first part. */
    fun decode(x: MediaExtractor, seconds: Int, progress: (Int) -> Boolean): ShortArray {
        val track = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: error("Fișierul nu conține sunet")
        x.selectTrack(track); val format = x.getTrackFormat(track); val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        val out = PcmMono(seconds); var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE); var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var encoding = AudioFormat.ENCODING_PCM_16BIT
        try {
            codec.configure(format, null, null, 0); codec.start(); val info = MediaCodec.BufferInfo(); var fed = false; var idle = 0; var told = 0
            while (true) {
                if (!fed) { val i = codec.dequeueInputBuffer(5000); if (i >= 0) { val n = x.readSampleData(codec.getInputBuffer(i)!!, 0); if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { codec.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() } } }
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o >= 0) { idle = 0; if (info.size > 0) out.add(codec.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }, rate, channels, encoding); codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || out.full) break
                    if (out.seconds != told) { told = out.seconds; if (!progress(told)) break }
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) codec.outputFormat.let { rate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT); encoding = if (it.containsKey(MediaFormat.KEY_PCM_ENCODING)) it.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT }
                else if (fed && ++idle > 400) break
            }
        } finally { runCatching { codec.stop() }; codec.release() }
        return out.finish().also { require(it.isNotEmpty()) { "Niciun sunet decodat" } }
    }
}
/** Collects decoded blocks, mixes them to mono and brings them to 48 kHz. */
class PcmMono(private val limit: Int) {
    private var data = ShortArray(48000 * 10); private var size = 0; private var rate = 48000
    val seconds get() = size / rate; val full get() = size >= limit * rate
    fun add(b: ByteBuffer, rate: Int, channels: Int, encoding: Int) {
        require(rate in 8000..96000 && channels in 1..8) { "Format audio neacceptat: $rate Hz, $channels canale" }; if (size == 0) this.rate = rate else require(rate == this.rate) { "Rata de eșantionare s-a schimbat" }
        b.order(ByteOrder.LITTLE_ENDIAN); val width = when (encoding) { AudioFormat.ENCODING_PCM_FLOAT -> 4; 2 -> 2; 3 -> 1; 21 -> 3; 22 -> 4; else -> error("Format PCM $encoding neacceptat") }
        val frames = minOf(b.remaining() / (width * channels), limit * rate - size); if (size + frames > data.size) data = data.copyOf(minOf(limit * rate, maxOf(data.size * 2, size + frames)))
        repeat(frames) { var s = 0.0; repeat(channels) { s += when (width) { 1 -> ((b.get().toInt() and 255) - 128) * 256.0; 2 -> b.short.toDouble(); 3 -> { val l = b.get(); b.short.toDouble().also { _ -> l.toInt() } }; else -> if (encoding == AudioFormat.ENCODING_PCM_FLOAT) b.float * 32767.0 else b.int / 65536.0 } }
            data[size++] = (s / channels).coerceIn(-32768.0, 32767.0).toInt().toShort() }
    }
    fun finish(): ShortArray = if (size == 0) ShortArray(0) else AudioWav.resample(data.copyOf(size), rate)
}

/** Sound sent by a PC program such as GQRX or SDR++: raw 48 kHz, 16 bit, over UDP. Only listens. */
object UdpAudio {
    const val PORT = 7355
    fun capture(port: Int, seconds: Int, stereo: Boolean, going: () -> Boolean, progress: (Int, String) -> Unit): ShortArray {
        require(port in 1024..65535) { "Port între 1024 și 65535" }; val out = PcmMono(seconds)
        DatagramSocket(port).use { s -> s.soTimeout = 500; val buf = ByteArray(65535); var from: InetAddress? = null; var told = -1; var quiet = 0
            while (going() && !out.full) { val p = DatagramPacket(buf, buf.size); try { s.receive(p) } catch (_: SocketTimeoutException) { if (from == null) progress(0, "") else if (++quiet >= 6) break; continue }
                // One sender per recording, from the local network only.
                if (!(p.address.isSiteLocalAddress || p.address.isLoopbackAddress || p.address.isLinkLocalAddress) || (from != null && p.address != from)) continue
                from = p.address; quiet = 0; out.add(ByteBuffer.wrap(buf, 0, p.length), 48000, if (stereo) 2 else 1, 2); if (out.seconds != told) { told = out.seconds; progress(told, from.hostAddress.orEmpty()) } } }
        return out.finish()
    }
}
