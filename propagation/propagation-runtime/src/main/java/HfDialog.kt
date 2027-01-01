package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import java.util.Locale
import ro.radioiot.propagation.core.HfReport
import ro.radioiot.propagation.core.HfOrder
import ro.radioiot.propagation.core.compareAt

internal fun Activity.showHf(report: HfReport) {
    val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val header = TextView(this).apply {
        text = "Predicție externă • VOACAP ${report.version} • metoda 30\n" +
            "${report.month}/${report.year} • SSN ${report.ssn}\n" +
            "SNR median în dB • REL estimată pentru cerințele din raport • MUF în MHz\n" +
            "Ora 24 UTC încheie ziua. Datele nu confirmă recepția RF."
        setPadding(24,16,24,16)
    }
    val picker = Spinner(this).apply {
        adapter = ArrayAdapter(this@showHf,android.R.layout.simple_spinner_dropdown_item,
            report.bands.map { String.format(Locale.ROOT,"%.2f MHz",it.mhz) })
        contentDescription = "Frecvență din raport"
    }
    val detail = TextView(this).apply {
        setPadding(24,12,24,12)
        accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    var utc = 1
    val order = Spinner(this).apply {
        adapter = ArrayAdapter(this@showHf,android.R.layout.simple_spinner_dropdown_item,
            listOf("Compară după REL (%)","Compară după SNR (dB)"))
        contentDescription = "Ordonare descrescătoare la ora selectată"
    }
    val comparison = TextView(this).apply {
        typeface = android.graphics.Typeface.MONOSPACE
        setPadding(24,12,24,16)
        setTextIsSelectable(true)
    }
    fun refresh() {
        val sort = if (order.selectedItemPosition==1) HfOrder.SNR else HfOrder.REL
        comparison.text = buildString {
            append(String.format(Locale.ROOT,"%02d UTC • toate frecvențele\n",utc))
            append("     MHz   REL   SNR dB\n")
            for (item in report.compareAt(utc,sort)) {
                val marker = if (item.bandIndex==picker.selectedItemPosition) "▶" else " "
                append(String.format(Locale.ROOT,"%s  %5.2f  %3.0f%%  %+5d\n",
                    marker,item.mhz,item.hour.reliability*100,item.hour.snr))
            }
        }
    }
    order.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>, view: android.view.View?, position: Int, id: Long) = refresh()
        override fun onNothingSelected(parent: AdapterView<*>) {}
    }
    val chart = HfChart(this,report.bands.first()) { hour,label ->
        utc = hour
        detail.text = label
        refresh()
    }
    val metric = Spinner(this).apply {
        adapter = ArrayAdapter(this@showHf,android.R.layout.simple_spinner_dropdown_item,
            listOf("REL (%) • UTC","SNR median (dB) • UTC","MUF (MHz) • UTC"))
        contentDescription = "Indicator orar"
    }
    val secondary = Spinner(this).apply {
        adapter = ArrayAdapter(this@showHf,android.R.layout.simple_spinner_dropdown_item,
            listOf("Fără suprapunere")+report.bands.map { String.format(Locale.ROOT,"□ %.2f MHz",it.mhz) })
        contentDescription = "A doua frecvență pe grafic"
    }
    fun redraw(index: Int, mode: Int) {
        val primary = report.bands[index]
        val other = report.bands.getOrNull(secondary.selectedItemPosition-1)
        if (other==primary) secondary.setSelection(0)
        secondary.isEnabled = mode!=2
        chart.show(primary,mode,other)
    }
    val body = TextView(this).apply {
        typeface = android.graphics.Typeface.MONOSPACE
        setPadding(24,16,24,16)
        setTextIsSelectable(true)
    }
    fun display(index: Int) {
        redraw(index,metric.selectedItemPosition.coerceAtLeast(0))
        body.text = buildString {
            append("UTC   SNR   REL   MUF\n")
            for (row in report.bands[index].hours) {
                append(String.format(Locale.ROOT,"%02d   %4d  %3.0f%%  %4.1f\n",
                    row.utc,row.snr,row.reliability*100,row.mufMHz))
            }
        }
    }
    display(0)
    picker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>, view: android.view.View?, position: Int, id: Long) = display(position)
        override fun onNothingSelected(parent: AdapterView<*>) {}
    }
    metric.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>, view: android.view.View?, position: Int, id: Long) {
            redraw(picker.selectedItemPosition.coerceAtLeast(0),position)
        }
        override fun onNothingSelected(parent: AdapterView<*>) {}
    }
    secondary.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>, view: android.view.View?, position: Int, id: Long) {
            redraw(picker.selectedItemPosition.coerceAtLeast(0),metric.selectedItemPosition.coerceAtLeast(0))
        }
        override fun onNothingSelected(parent: AdapterView<*>) {}
    }
    panel.addView(header)
    panel.addView(picker)
    panel.addView(metric)
    if (report.bands.size>1) panel.addView(secondary)
    panel.addView(chart,LinearLayout.LayoutParams(-1,(180*resources.displayMetrics.density).toInt()))
    panel.addView(detail)
    if (report.bands.size>1) {
        panel.addView(order)
        panel.addView(HorizontalScrollView(this).apply { addView(comparison) })
        panel.addView(TextView(this).apply {
            text = "▶ Frecvența selectată • Atinge graficul pentru altă oră. Mai jos sunt toate orele pentru frecvența selectată."
            setPadding(24,0,24,8)
        })
    }
    panel.addView(HorizontalScrollView(this).apply { addView(body) })
    panel.addView(TextView(this).apply {
        text = "SHA-256 fișier\n"+report.sha256
        setTextIsSelectable(true)
        setPadding(24,8,24,16)
    })
    AlertDialog.Builder(this).setTitle("HF • raport importat").setView(ScrollView(this).apply { addView(panel) })
        .setPositiveButton("Închide",null).show()
}
