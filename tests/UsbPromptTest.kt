package ro.radioiot.control

object UsbPromptTest {
    @JvmStatic fun main(args: Array<String>) {
        val window = Any()
        val p = UsbPrompt(window, "usb.result", "device-a")
        check(p.matches(window, "usb.result", "device-a"))
        check(!p.matches(Any(), "usb.result", "device-a"))
        check(!p.matches(window, "other.result", "device-a"))
        check(!p.matches(window, "usb.result", "device-b"))
        check(!p.matches(window, "usb.result", null))
    }
}
