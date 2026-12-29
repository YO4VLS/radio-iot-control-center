package ro.radioiot.control

/** Destructive means deliberate erasure, independent of in-place metadata writes. */
internal enum class DiskOperation(val writes: Boolean, val destructive: Boolean, val cancellable: Boolean) {
    READ(false, false, true),
    EJECT(false, false, false), // flush and stop must finish
    REPAIR(true, false, false),
    RESTORE(true, false, false),
    FORMAT(true, true, false),
    CAPACITY(true, true, true);

    val blocksExit get() = writes || !cancellable
}
