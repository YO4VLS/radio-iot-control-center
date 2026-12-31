package ro.radioiot.control

/** Last piece of the received sound, for a picture of one channel: 0–3 kHz, as used by FT8, WSPR and telegraphy. Nothing is stored. */
object AudioScope {
    const val WIDTH = 3000
    private const val SIZE = 4096
    private val lock = Any(); private val ring = ShortArray(SIZE); private var at = 0; private var count = 0L; private var told = 0L
    /** Set while a page shows the picture; otherwise the sound is not copied. */
    @Volatile var on = false; set(v) { field = v; synchronized(lock) { count = 0; told = 0 } }
    private val fft = SdrFft(SIZE); private val piece = ShortArray(SIZE); private val bins = FloatArray(SIZE)
    fun feed(pcm: ShortArray) { if (!on) return; synchronized(lock) { for (s in pcm) { ring[at] = s; at = (at + 1) % SIZE }; count += pcm.size } }
    /** 256 levels in dB from 0 to 3 kHz; null while there is nothing new. Called from one thread only. */
    fun frame(): FloatArray? {
        synchronized(lock) { if (count < SIZE || count - told < 2400) return null; told = count; System.arraycopy(ring, at, piece, 0, SIZE - at); System.arraycopy(ring, 0, piece, SIZE - at, at) }
        fft.soundInto(piece, bins); return bins.copyOfRange(SIZE / 2, SIZE / 2 + WIDTH * SIZE / 48000)
    }
}
