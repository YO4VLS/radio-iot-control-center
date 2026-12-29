package ro.radioiot.control

/**
 * Size of one disk transfer. It halves after every disturbance and grows back only after a long quiet stretch; when the larger
 * size disturbs the disk again, the next try waits four times longer.
 */
internal class DiskPieces(private val most: Int = 65536, private val least: Int = 4096) {
    var size = most
        private set
    private var calm = 0L
    private var need = 256L
    private var trying = false
    fun failed() { size = maxOf(least, size / 2); calm = 0; if (trying) need = minOf(need * 4, 1L shl 20); trying = false }
    /** Small transfers say nothing about the large ones, so they are not counted. */
    fun passed(bytes: Int): Boolean {
        if (size >= most || bytes < size || ++calm < need) return false
        size *= 2; calm = 0; trying = true; return true
    }
}
