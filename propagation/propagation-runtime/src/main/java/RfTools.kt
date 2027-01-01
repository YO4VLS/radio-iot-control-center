package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.*
import ro.radioiot.propagation.core.*
import kotlin.math.*

internal fun Activity.rfTools(en:Boolean=false) {
    fun t(ro:String,english:String) = if (en) english else ro
    val options = arrayOf(t("Pierderi și modele terestre","Terrestrial path loss"),
        t("Putere ERP și EIRP","ERP and EIRP"),t("Pierdere coaxială","Coax attenuation"),
        t("Zgomot și prag RX","Noise and RX threshold"),t("Orizont radio","Radio horizon"),
        t("Rază Fresnel F1","First Fresnel radius"))
    AlertDialog.Builder(this).setTitle(t("Instrumente RF","RF tools")).setItems(options) { _,mode ->
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun label(s:String) = TextView(this).apply { text=s; form.addView(this) }
        val fields = mutableListOf<EditText>()
        fun field(title:String) {
            label(title)
            fields.add(EditText(this).apply {
                hint=title
                inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
                form.addView(this)
            })
        }
        val dbd = CheckBox(this).apply { text=t("Câștig în dBd","Gain in dBd") }
        when(mode) {
            0 -> {
                label(t("Traseu terestru idealizat. Hata pentru oraș mic/mediu, bază 30–200 m, mobil 1–10 m, 1–20 km. Utilizează înălțimea efectivă a bazei. Two-Ray presupune sol plan și câmp îndepărtat.",
                    "Ideal terrestrial path. Small/medium city Hata, effective base 30–200 m, mobile 1–10 m, 1–20 km. Two-Ray assumes flat ground and far field."))
                field("MHz • 20–2000")
                field(t("Distanță • m","Distance • m"))
                field(t("Bază • m","Base • m"))
                field(t("Mobil • m","Mobile • m"))
            }
            1 -> {
                field("TX • W")
                field(t("Câștig • dBi implicit","Gain • default dBi"))
                form.addView(dbd)
                field(t("Pierderi TX • dB","TX losses • dB"))
            }
            2 -> {
                field(t("Lungime • m","Length • m"))
                field(t("Fișa cablului la frecvența utilizată • dB/100 m","Datasheet at operating frequency • dB/100 m"))
            }
            3 -> {
                field(t("Lățime de bandă • Hz","Bandwidth • Hz"))
                field("NF • dB")
                field(t("SNR necesar • dB","Required SNR • dB"))
            }
            4 -> { field("TX AGL • m"); field("RX AGL • m") }
            5 -> { field("MHz"); field("TX → P • m"); field("P → RX • m") }
        }
        val result = label("")
        fun n(i:Int) = fields[i].text.toString().trim().replace(',','.').toDouble().also { require(it.isFinite()) }
        fun hz() = fields[0].text.toString().trim().replace(',','.').toBigDecimal().movePointRight(6).longValueExact()
        fun fmt(x:Double) = "%.2f".format(x.also { require(it.isFinite()) })
        val box = AlertDialog.Builder(this).setTitle(options[mode]).setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(t("Calculează","Calculate"),null).setNegativeButton(t("Închide","Close"),null).show()
        box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            result.text = try {
                when(mode) {
                    0 -> {
                        val f=n(0); val d=n(1); val a=n(2); val b=n(3)
                        require(f in 20.0..2000.0 && d>0 && a>0 && b>0)
                        val h=hz()
                        val outside=t("în afara domeniului","outside range")
                        fun estimate(fn:()->Double) = try { fmt(fn())+" dB" } catch (_:IllegalArgumentException) { outside }
                        val ground = runCatching { Planning.twoRay(h,d,a,b) }.getOrNull()
                        buildString {
                            append("FSPL • ${fmt(Radio.fspl(h,d))} dB")
                            append("\nTwo-Ray • ")
                            if (ground==null) append(outside)
                            else append("${fmt(ground.lossDb)} dB • ${if (ground.friis) "Friis" else "d⁻⁴"} • d₀ ${fmt(ground.crossoverM)} m")
                            append("\nHata 150–1500 MHz • "+estimate { Hata.medianLoss(f,d/1000,a,b,Hata.Area.CITY) })
                            append("\nCOST-231 Hata 1500–2000 MHz • "+estimate { Planning.cost231(f,d/1000,a,b) })
                        }
                    }
                    1 -> {
                        require(n(2)>=0)
                        val e=Radio.dbm(n(0))+(if (dbd.isChecked) Radio.dbi(n(1)) else n(1))-n(2)
                        "EIRP ${fmt(e)} dBm\nERP ${fmt(e-2.15)} dBm"
                    }
                    2 -> fmt(Planning.coax(n(0),n(1)))+" dB"
                    3 -> "N (290 K) ${fmt(noiseThresholdDbm(n(0),0.0,0.0))} dBm\nRX (NF + SNR) ${fmt(noiseThresholdDbm(n(0),n(1),n(2)))} dBm"
                    4 -> fmt(Planning.horizonM(n(0),n(1))/1000)+" km • k=4/3"
                    else -> "F1 ${fmt(Radio.fresnel(hz(),n(1),n(2)))} m"
                }
            } catch (_:Exception) { t("Verifică valorile și unitățile.","Check values and units.") }
        }
    }.setNeutralButton(if (en) "Română" else "English") { _,_-> rfTools(!en) }.show()
}
