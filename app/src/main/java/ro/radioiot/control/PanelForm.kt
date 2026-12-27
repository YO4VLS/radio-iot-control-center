package ro.radioiot.control

import android.app.Activity
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL

/** Form helpers shared by the radio panels. */
class PanelForm(private val a: Activity, private val ui: PanelUi) {
    fun toast(s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()
    fun field(value: String = "", number: Boolean = false, lines: Int = 1, caps: Boolean = false, changed: ((String) -> Unit)? = null) = EditText(a).apply {
        setText(value)
        if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        else if (caps) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        if (lines > 1) { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; minLines = lines; gravity = android.view.Gravity.TOP } else setSingleLine(true)
        if (changed != null) addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) = changed(s?.toString().orEmpty())
        })
    }
    fun pair(p: LinearLayout, a1: String, v1: View, a2: String, v2: View) {
        val row = LinearLayout(a)
        listOf(a1 to v1, a2 to v2).forEach { (n, v) -> val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.labeled(box, n, v); row.addView(box, LinearLayout.LayoutParams(0, -2, 1f)) }
        ui.put(p, row, 0)
    }
    fun spinner(items: List<String>, selected: Int = 0, changed: ((Int) -> Unit)? = null) = Spinner(a).apply {
        adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, items); setSelection(selected.coerceIn(0, maxOf(0, items.size - 1)))
        if (changed != null) onItemSelectedListener = object : AdapterView.OnItemSelectedListener { override fun onNothingSelected(p: AdapterView<*>?) {}; override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = changed(i) }
    }
    companion object {
        fun mhz(s: String): Long? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in .001..100000.0 }?.let { Math.round(it * 1e6) }
        /** Plain download started by the user; no identification beyond the application name. */
        fun download(url: String, limit: Int): String {
            val c = URL(url).openConnection() as HttpURLConnection; val start = System.nanoTime()
            try { c.connectTimeout = 12000; c.readTimeout = 20000; c.setRequestProperty("User-Agent", "RadioIoTControlCenter"); val code = c.responseCode; require(code == 200) { "Serverul a răspuns cu $code" }
                c.inputStream.use { i -> val out = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); require(out.size() <= limit) { "Răspuns prea mare" } }; return out.toString("UTF-8") }
            } catch (e: Exception) { AppLog.problem("INTERNET", "${c.url.host}: ${e.javaClass.simpleName} ${e.message.orEmpty().take(120)} după ${(System.nanoTime() - start) / 1_000_000} ms"); throw e
            } finally { c.disconnect() }
        }
    }
}

/** What another module asks the transmitter to prepare. It never starts a transmission. */
data class TxDraft(val hz: Long, val kind: TxKind? = null, val modulation: TxModulation? = null, val text: String? = null, val tone: Double? = null, val sat: SatTrack? = null, val packet: AprsPacket? = null)
