package ro.radioiot.control

/** Main-thread ownership of the DeX hint only. The system grants USB access independently. */
internal class UsbPrompt<T : Any>(val owner: T, private val action: String, private val device: String) {
    fun matches(from: T, result: String?, name: String?) =
        owner === from && result == action && name == device
}
