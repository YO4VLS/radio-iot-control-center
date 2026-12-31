package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.InputDevice
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView

/** With a real keyboard connected, the one drawn on the screen does not cover the page. */
object TypeRule {
    const val PREF = "hideScreenKeys"
    /** [desk]: the window is on the monitor; [second]: there is another screen besides the phone. */
    fun hide(wanted: Boolean, keyboard: Boolean, desk: Boolean, second: Boolean) = wanted && keyboard && (desk || !second)
    fun wanted(c: Context) = c.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE).getBoolean(PREF, true)
    private fun activity(c: Context): Activity? { var x: Context? = c; while (x is ContextWrapper) { if (x is Activity) return x; x = x.baseContext }; return null }
    private fun keyboard() = InputDevice.getDeviceIds().any { id -> InputDevice.getDevice(id)?.let { !it.isVirtual && it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC && it.sources and InputDevice.SOURCE_KEYBOARD == InputDevice.SOURCE_KEYBOARD } == true }
    private fun now(v: View): Boolean { val c = v.context; val id = v.display?.displayId ?: Display.DEFAULT_DISPLAY
        val desk = id != Display.DEFAULT_DISPLAY || activity(c)?.let(AppTheme::isDesktop) == true
        return hide(wanted(c), keyboard(), desk, (c.getSystemService(DisplayManager::class.java)?.displays?.size ?: 1) > 1) }
    /** Every field of this window, at the moment it is chosen; the keyboard may be connected at any time. */
    fun watch(root: View) { root.viewTreeObserver.addOnGlobalFocusChangeListener(ViewTreeObserver.OnGlobalFocusChangeListener { _, v -> if (v is TextView && v.onCheckIsTextEditor()) v.showSoftInputOnFocus = !now(v) }) }
}
