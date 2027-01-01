package ro.radioiot.propagationlab

import android.app.Activity
import ro.radioiot.propagation.core.Hata
import ro.radioiot.propagation.core.DirectRay
import android.app.AlertDialog
import android.widget.*
import android.text.InputType
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.LocalPath
import ro.radioiot.propagation.core.Radio
import java.util.Locale

internal fun localScenario(host: Activity, tx: GeoPoint, rx: GeoPoint, saved: MutableMap<String,String>, layer: LocalMap?, balcony:String?=null,
                           showReflection:((ro.radioiot.propagation.core.Reflection.Candidate)->Unit)?=null,
                           urbanDtm:ro.radioiot.propagation.terrain.UrbanDtmMosaic?=null,
                           showDoubleReflection:((ro.radioiot.propagation.core.DoubleReflection.Candidate)->Unit)?=null) {
    val distance = Radio.distance(tx,rx)
    val form = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    fun label(value: String) = form.addView(TextView(host).apply { text = value })
    val fields = linkedMapOf<String,EditText>()
    fun field(key: String, title: String) {
        label(title)
        fields[key] = EditText(host).apply {
            hint = title
            if (balcony!=null && key in listOf("tx","rx")) isEnabled = false
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(saved[key].orEmpty())
            form.addView(this)
        }
    }
    if (balcony!=null) label("Balcon RX • $balcony. Introdu doar pierderi cunoscute. Cu 0 dB rezultatul ignoră ecranarea balconului.")
    label(String.format(Locale.ROOT,"TX → punct RX %.6f°, %.6f° • %.1f m pe sol",rx.latitudeDeg,rx.longitudeDeg,distance))
    if (balcony==null) label("Pentru recepție la balcon pune TX la emițător sau sub aeronavă. Folosește cote absolute în metri cu aceeași referință, inclusiv înălțimea antenei. Exemplu pentru balcon: teren + etaj + suport.")
    field("f","Frecvență MHz • aero, APRS, VHF/UHF, 433, 868")
    field("p","EIRP către RX • dBm (include antena și cablul TX)")
    field("g","Câștig RX spre TX minus cablu • dB față de izotrop")
    field("tx","Cota antenei TX • m")
    field("rx","Cota antenei RX • m")
    label("Opțional, o singură muchie izolată. Lasă ambele câmpuri goale pentru traseu liber.")
    field("x","Distanța pe sol de la TX la muchie • m")
    field("z","Cota acoperișului • m")
    label("Pierderi suplimentare măsurate la frecvența aleasă. Introdu 0 explicit pentru a le exclude. Evită dublarea pierderilor.")
    field("trees","Vegetație pe întregul traseu • dB")
    field("wall","Fațadă / balcon • dB")
    field("threshold","Prag receptor pentru modul ales • dBm (opțional)")
    field("observed","Nivel măsurat la RX • dBm (opțional)")
    label("Comparație opțională Okumura–Hata • legături terestre, 150–1500 MHz, 1–20 km. Completează ambele înălțimi pentru calcul.")
    field("base","Înălțime efectivă stație de bază • 30–200 m")
    field("mobile","Înălțime mobil deasupra solului • 1–10 m")
    val area = Spinner(host).apply {
        adapter = ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,
            listOf("Oraș mic / mediu","Suburban","Teren deschis"))
    }
    form.addView(area)
    val box = AlertDialog.Builder(host).setTitle("Profil local • 10 m – 75 km")
        .setView(ScrollView(host).apply { addView(form) }).setNegativeButton("Închide",null)
        .setPositiveButton("Estimează",null).show()
    if(layer!=null) form.addView(Button(host).apply {
        text="Reflexii pe fațade GIS"
        setOnClickListener {
            val initial=fields.mapValues { it.value.text.toString().trim() }
            val callback:((ro.radioiot.propagation.core.Reflection.Candidate)->Unit)?=showReflection?.let { show ->
                { candidate -> box.dismiss();show(candidate) }
            }
            reflectionDialog(host,tx,rx,layer,initial,callback,urbanDtm)
        }
    },1)
    form.addView(Button(host).apply {
        text="DTM + clădiri • profil Fresnel"
        setOnClickListener {
            if(urbanDtm==null) Toast.makeText(host,"Importă DTM urban și selectează datum-ul activ.",Toast.LENGTH_LONG).show()
            else urbanProfileDialog(host,tx,rx,fields.mapValues { it.value.text.toString().trim() },urbanDtm,layer?.clutter)
        }
    },1)
    if(layer!=null) form.addView(Button(host).apply {
        text="Reflexii duble pe fațade GIS"
        setOnClickListener {
            val initial=fields.mapValues { it.value.text.toString().trim() }
            val callback:((ro.radioiot.propagation.core.DoubleReflection.Candidate)->Unit)?=showDoubleReflection?.let { show ->
                { candidate -> box.dismiss();show(candidate) }
            }
            doubleReflectionDialog(host,tx,rx,layer,initial,callback,urbanDtm)
        }
    },2)
    box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        try {
            val values = fields.mapValues { it.value.text.toString().trim().replace(',','.') }
            fun n(k:String) = values.getValue(k).toDouble().also { require(it.isFinite()) }
            val edge = if (values["x"]=="" && values["z"]=="") null else LocalPath.Edge(n("x"),n("z"))
            require(n("f") in 20.0..2000.0)
            val hz = values.getValue("f").toBigDecimal().movePointRight(6).longValueExact()
            val r = LocalPath.estimate(hz,distance,n("tx"),n("rx"),n("p"),n("g"),edge,n("trees"),n("wall"))
            fun fmt(x:Double) = "%.2f".format(x)
            val report = buildString {
                if (balcony!=null) append("Balcon RX • $balcony. Doar pierderile introduse sunt incluse pentru balcon.\n")
                append("RX estimat ${fmt(r.levelDbm)} dBm la ${values["f"]} MHz")
                if (values["threshold"]!="") append("\nMarjă ${fmt(r.levelDbm-n("threshold"))} dB")
                if (values["observed"]!="") append("\nMăsurat minus estimat ${fmt(n("observed")-r.levelDbm)} dB")
                append("\nTraseu oblic ${fmt(r.rangeM)} m • elevație din TX ${fmt(r.angleDeg)}°")
                append("\nRază Fresnel F1 ${fmt(r.fresnelM)} m")
                val clear = r.clearanceM
                if (clear==null) append(" la mijloc • spațiu liber presupus")
                else append(" la muchie\nDegajare ${fmt(clear)} m • ${fmt(100*clear/r.fresnelM)}% F1\nDifracție P.526 ${fmt(r.diffractionDb)} dB")
                append("\nVegetație ${values["trees"]} dB • fațadă ${values["wall"]} dB")
                if (values["base"]!="" || values["mobile"]!="") {
                    val env = Hata.Area.values()[area.selectedItemPosition]
                    val loss = runCatching { Hata.medianLoss(n("f"),distance/1000,n("base"),n("mobile"),env) }.getOrNull()
                    append("\n\nOkumura–Hata • ${area.selectedItem}")
                    if (loss==null) append("\nÎn afara domeniului sau date incomplete")
                    else append("\nMediană ${fmt(n("p")+n("g")-loss)} dBm • pierdere ${fmt(loss)} dB. Fără corecții locale adăugate.")
                }
                append("\n\nRază directă • proiecție pe sol")
                if (layer==null || distance>20000 || kotlin.math.abs(tx.latitudeDeg)>=80)
                    append("\nStrat indisponibil sau în afara domeniului")
                else for (wood in listOf(false,true)) {
                    val items = layer.clutter.filter { it.classified && it.forest==wood }
                    append(if (wood) "\nVegetație" else "\nClădiri")
                    if (items.isEmpty()) append(" • lipsă date")
                    else {
                        val h = DirectRay.trace(tx,rx,n("tx"),n("rx"),items)
                        append(" • amprente ${fmt(h.footprintM)} m, prin volum ${fmt(h.intersectM)} m, fără cote ${fmt(h.unknownM)} m")
                    }
                }
                append("\nAcoperire GIS posibil parțială. Intersecțiile nu adaugă automat pierderi.")
                append("\n\nScenariu separat de ITM, k = 4/3. Fără verificarea reliefului, orizontului, altor blocuri sau reflexiilor. Nu garantează decodarea pachetelor.")
            }
            for (key in listOf("f","p","g","tx")) saved[key] = values.getValue(key)
            AlertDialog.Builder(host).setTitle("Estimare locală").setMessage(report).setPositiveButton("Înapoi",null).show()
        } catch (_: IllegalArgumentException) {
            Toast.makeText(host,"Verifică datele, frecvența 20–2000 MHz și muchia interioară cu unghi mic (<0,2 rad).",Toast.LENGTH_LONG).show()
        } catch (_: ArithmeticException) {
            Toast.makeText(host,"Frecvența trebuie să corespundă unui număr întreg de Hz.",Toast.LENGTH_LONG).show()
        }
    }
}
