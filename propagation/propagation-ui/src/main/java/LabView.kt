package ro.radioiot.propagation.ui

import android.content.Context
import android.app.AlertDialog
import ro.radioiot.propagation.core.Catalog
import android.widget.*
import android.text.InputType
import android.view.View
import org.json.JSONObject
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio
import java.util.Locale
import java.util.concurrent.Executors

data class Measurements(val unit: String, val values: List<Double?>, val flags: List<Long>)
data class Scenario(val link: Map<String,String>, val params: Map<String,String>,
                    val map: Boolean, val terrain: Map<String,String>,
                    val measurements: Measurements, val summary: String)

data class Plot(val text: String, val image: android.graphics.Bitmap? = null,
                val overlay: android.graphics.Bitmap? = null,
                val measurements: Measurements? = null,
                val terrain: Map<String,String> = emptyMap(),
                val cellPoint: ((Float,Float)->GeoPoint?)? = null,
                val inspect: ((Float,Float)->String)? = null)

class LabView(context: Context, private val canvas: Int = 0xff102134.toInt(),
              private val accent: Int = 0xff68e4d1.toInt()) : LinearLayout(context) {
    private val worker = Executors.newSingleThreadExecutor()
    private val fields = linkedMapOf<String,EditText>()
    private val result = TextView(context)
    private var revision = 0
    var projects: (Scenario?) -> Unit = {}
    private var scenario: Scenario? = null
    private lateinit var itmPanel: LinearLayout
    private lateinit var reversePanel: LinearLayout

    private val gainKeys=listOf("txGainDbi","rxGainDbi","uptxGainDbi","uprxGainDbi")
    private val catalogNotes=mutableMapOf<Int,TextView>()
    private fun gainInput(i: Int) = (if (i<2) fields else options).getValue(gainKeys[i])
    private fun markModel(i: Int,id: Int?) {
        val key=slots[i]+"Catalog"
        if (id==null) cuts.remove(key) else cuts[key]=id.toString()
        catalogNotes[i]?.text=if (id==null) "Câștig manual" else "Diamond "+Catalog.byId(id).label
    }

    private fun chooseGain(i: Int,title: String) {
        val hz=frequency(i)
        val items=Catalog.entries.filter { hz!=null && it.matches(hz) }
        if (items.isEmpty()) {
            AlertDialog.Builder(context).setMessage("Introdu frecvența în Hz. Catalogul acoperă 50–53, 144–146 și 430–440 MHz. Pentru alte benzi folosește un câștig manual.")
                .setPositiveButton("Închide",null).show()
            return
        }
        AlertDialog.Builder(context).setTitle("Diamond • $title • $hz Hz")
            .setItems(items.map { it.label }.toTypedArray()) { _,pos ->
                val spec=items[pos]
                val info=buildString {
                    if (!spec.confirmedDbi) append("Referința dB nu este precizată. Doar consultare.\n")
                    if (spec.nominalBand) append("Valoare nominală de bandă. Filtrul de frecvență este orientativ.\n")
                    if (spec.beam) append("Pe axă pentru profil. Harta ITM cere CSV relativ.\n")
                    append("Verifică varianta, polarizarea și diagrama. Aplicarea înlocuiește câștigul din formular inclusiv pentru FSPL. CSV existent rămâne activ.\n\n")
                    append(spec.reference)
                }
                val dialog=AlertDialog.Builder(context).setTitle(spec.label).setMessage(info)
                    .setNegativeButton("Înapoi",null)
                if (spec.confirmedDbi) dialog.setPositiveButton("Aplică dBi") { _,_ ->
                    if (frequency(i)==hz) {
                        gainInput(i).setText(spec.gainDbi(requireNotNull(hz)).toString())
                        markModel(i,spec.id)
                    }
                }
                dialog.show()
            }.show()
    }

    private fun onGainEdit(key: String) {
        val i=gainKeys.indexOf(key)
        if (i>=0) markModel(i,null)
        val range=when(key) {
            "frequencyHz" -> 0..1
            "upfrequencyHz" -> 2..3
            else -> return
        }
        for (index in range) {
            val id=cuts[slots[index]+"Catalog"]?.toInt() ?: continue
            if (!Catalog.byId(id).matches(frequency(index) ?: 0L)) gainInput(index).text.clear()
        }
    }

    fun modelIds() = IntArray(4) { cuts[slots[it]+"Catalog"]?.toInt() ?: 0 }
    fun restoreModels(ids: IntArray) {
        for (i in slots.indices) {
            val spec=Catalog.entries.find { it.id==ids.getOrNull(i) } ?: continue
            if (spec.matches(frequency(i) ?: 0L) && spec.confirmedDbi &&
                gainInput(i).text.toString().toDoubleOrNull()==spec.gain) markModel(i,spec.id)
        }
    }

    fun fillScenario(saved: Scenario) {
        require(saved.link.keys == fields.keys && options.keys.all { it in saved.params })
        val restored = slots.map { key ->
            saved.params[key+"Csv"]?.let { csv ->
                require(saved.params.getValue(key+"Hz").toLong()>0)
                polar(ro.radioiot.propagation.core.Pattern.csv(csv))
            }
        }
        invalidateTerrain()
        fields.forEach { (key,input) -> input.setText(saved.link.getValue(key)) }
        options.forEach { (key,input) -> input.setText(saved.params.getValue(key)) }
        cuts.clear()
        slots.forEachIndexed { index,key ->
            imports[index]++
            previews.getValue(index).setImageBitmap(restored[index])
            feedback.getValue(index).text = if (restored[index]==null) "Câștig constant." else {
                cuts[key+"Csv"]=saved.params.getValue(key+"Csv")
                val hz=saved.params.getValue(key+"Hz")
                cuts[key+"Hz"]=hz
                "Diagramă restaurată • $hz Hz"
            }
        }
        restoreModels(IntArray(4) { saved.params[slots[it]+"Catalog"]?.toIntOrNull() ?: 0 })
        itmPanel.visibility=VISIBLE
        reversePanel.visibility=if (saved.params["direction"]=="down") GONE else VISIBLE
        result.text=""
        terrainResult.text="Parametri restaurați. Recalculează pentru rezultatele curente."
    }
    var open: () -> Unit = {}
    var simulate: ((Map<String,String>,Map<String,String>,Boolean,(Int,Int)->Unit) -> Plot)? = null
    var atlasChanged: (Boolean) -> Unit = {}
    private val atlasToggle = CheckBox(context).apply {
        text = "Atlas România automat • după TX și rază, în locul stratului manual"
        setOnCheckedChangeListener { _, checked ->
            atlasChanged(checked)
            invalidateTerrain()
        }
    }
    var chooseHf: (() -> Unit)? = null
    var planner: (() -> Unit)? = null
    var chooseMap: () -> Unit = {}
    var chooseDobrogeaMap: () -> Unit = {}
    var removeMap: () -> Unit = {}
    val mapNote = TextView(context)
    private val opacity = SeekBar(context).apply {
        max = 100
        progress = 100
        contentDescription = "Opacitate repere și drumuri"
        visibility = GONE
    }
    fun savePanels(state: android.os.Bundle) {
        state.putBoolean("lab.atlas",atlasToggle.isChecked)
        state.putBoolean("lab.itm", itmPanel.visibility == VISIBLE)
        state.putBoolean("lab.reverse", reversePanel.visibility == VISIBLE)
        state.putInt("lab.opacity", opacity.progress)
    }

    fun restorePanels(state: android.os.Bundle) {
        atlasToggle.isChecked = state.getBoolean("lab.atlas")
        if (state.containsKey("lab.itm")) {
            itmPanel.visibility = if (state.getBoolean("lab.itm")) VISIBLE else GONE
            reversePanel.visibility = if (state.getBoolean("lab.reverse")) VISIBLE else GONE
        }
        opacity.progress = state.getInt("lab.opacity", 100).coerceIn(0,100)
    }

    private val plot = MapImage(context)
    // The host can supply its geographic map; non-geographic profile plots stay in the standard view.
    var geographicPlot: ((Scenario,Plot,(Float,Float)->Unit)->View)? = null
    private val geographicContainer=LinearLayout(context).apply { orientation=VERTICAL; visibility=GONE }
    private val navigation = LinearLayout(context).apply {
        visibility = GONE
        action("−") { plot.zoomBy(.5f) }
        action("1×") { plot.zoomBy(0f) }
        action("+") { plot.zoomBy(2f) }
        for (i in 0..2) getChildAt(i).layoutParams = LinearLayout.LayoutParams(0,-2,1f)
        getChildAt(0).contentDescription = "Micșorează harta"
        getChildAt(1).contentDescription = "Revino la harta completă"
        getChildAt(2).contentDescription = "Mărește harta"
    }
    var searchPlaces: () -> Unit = {}
    private val detail = TextView(context)
    private var selectedCell: GeoPoint? = null
    private val placement = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
        action("Mută TX / repetorul în celulă") { placeStation("tx") }
        action("Mută RX / utilizatorul în celulă") { placeStation("rx") }
    }

    private fun placeStation(key: String) {
        val point = selectedCell ?: return
        setLocation(point,key=="tx")
    }

    fun setTransmitterHeight(heightM:Double) {
        require(heightM.isFinite() && heightM in .5..3000.0)
        fields.getValue("txAglM").setText(heightM.toString())
    }

    fun setLocation(point: GeoPoint, transmitter: Boolean) {
        val key = if (transmitter) "tx" else "rx"
        // Text watchers invalidate the old plot on the first edit.
        fields.getValue(key+"Lat").setText(String.format(Locale.ROOT,"%.7f",point.latitudeDeg))
        fields.getValue(key+"Lon").setText(String.format(Locale.ROOT,"%.7f",point.longitudeDeg))
        terrainResult.text = "Poziție "+key.uppercase(Locale.ROOT)+" actualizată. Recalculează harta ITM."
    }
    private val terrainResult = TextView(context)
    private val options = linkedMapOf<String,EditText>()
    var pickPattern: (Int) -> Unit = {}
    private val slots = listOf("downTx","downRx","returnTx","returnRx")
    private val cuts = mutableMapOf<String,String>()
    private val feedback = mutableMapOf<Int,TextView>()
    private val previews = mutableMapOf<Int,ImageView>()
    private val imports = IntArray(4)
    private fun frequency(index: Int) = (if (index<2) fields["frequencyHz"] else options["upfrequencyHz"])
        ?.text?.toString()?.trim()?.toLongOrNull()?.takeIf { it>0 }

    fun receivePattern(index: Int, read: ()->String) {
        val token = ++imports[index]
        val hz = frequency(index)
        val key = slots[index]
        val note = feedback.getValue(index)
        note.text = "Se verifică diagrama…"
        invalidateTerrain()
        worker.submit {
            val parsed = runCatching {
                val csv = read().removePrefix("\uFEFF")
                csv to polar(ro.radioiot.propagation.core.Pattern.csv(csv))
            }.getOrNull()
            post {
                if (token==imports[index]) {
                    invalidateTerrain()
                    if (parsed==null || hz==null || frequency(index)!=hz) {
                        note.text = "CSV invalid sau frecvență schimbată. " +
                            (cuts[key+"Hz"]?.let { "Rămâne diagrama la $it Hz." } ?: "Câștig constant.")
                    } else {
                        cuts[key+"Csv"]=parsed.first
                        cuts[key+"Hz"]=hz.toString()
                        previews.getValue(index).setImageBitmap(parsed.second)
                        note.text = "Activă la $hz Hz • unghi local, cercuri din 10 în 10 dB, exterior 0 dB. Afișare limitată la −40 dB."
                    }
                }
            }
        }
    }

    private fun LinearLayout.antenna(index: Int, title: String) {
        val key=slots[index]
        val note=TextView(context).apply { text="Câștig constant." }
        val preview=ImageView(context).apply { adjustViewBounds=true; contentDescription=title }
        feedback[index]=note
        previews[index]=preview
        action("Catalog antene • $title") { chooseGain(index,title) }
        val modelNote=TextView(context).apply { text="Câștig manual" }
        catalogNotes[index]=modelNote
        addView(modelNote)
        action("Importă CSV • $title") {
            if (frequency(index)==null) note.text="Introdu mai întâi frecvența în Hz. Configurația anterioară se păstrează."
            else pickPattern(index)
        }
        addView(note)
        addView(preview)
        field(key+"Angle","$title • orientare 0–360° față de nord",options)
        action("Elimină diagrama • $title") {
            imports[index]++
            cuts.remove(key+"Csv")
            cuts.remove(key+"Hz")
            note.text="Câștig constant."
            preview.setImageDrawable(null)
            invalidateTerrain()
        }
    }

    private fun LinearLayout.antennas(start: Int) {
        val group=LinearLayout(context).apply {
            orientation=VERTICAL
            visibility=GONE
            label("ITM • diagramă 2D relativă. Introdu câștigul maxim în dBi în formular. Verifică banda și polarizarea. Salvează proiectul pentru a păstra diagramele. Exportul FSPL nu le include.")
            antenna(start,if (start==0) "TX central" else "TX utilizator")
            antenna(start+1,if (start==0) "RX utilizator" else "RX repetor")
        }
        action("Antene și diagrame ITM • "+if (start==0) "ieșire" else "intrare") {
            group.visibility=if (group.visibility==GONE) VISIBLE else GONE
        }
        addView(group)
    }

    fun invalidateTerrain() {
        revision++
        terrainJob?.cancel(true)
        plot.select = null
        plot.navigable = false
        plot.zoomBy(0f)
        navigation.visibility = GONE
        scenario = null
        plot.foreground = null
        opacity.visibility = GONE
        plot.setImageDrawable(null)
        plot.visibility=VISIBLE
        geographicContainer.removeAllViews(); geographicContainer.visibility=GONE
        selectedCell = null
        placement.visibility = GONE
        detail.text = ""
        terrainResult.text = ""
    }
    var manage: () -> Unit = {}
    var reliefPacks: () -> Unit = {}
    var cancelImport: () -> Unit = {}
    val storageStatus = TextView(context)
    var chooseExtension: () -> Unit = {}
    var chooseArdeal: () -> Unit = {}
    var chooseMoldova: () -> Unit = {}
    var chooseMuntenia: () -> Unit = {}
    var chooseDobrogea: () -> Unit = {}
    var terrain: () -> Unit = {}
    val terrainImage = ImageView(context)
    val terrainNote = TextView(context)
    var save: (String) -> Unit = {}
    private val pad = (16*resources.displayMetrics.density).toInt()
    private fun LinearLayout.label(title: String, size: Float = 16f) {
        addView(TextView(context).apply {
            text = title
            textSize = size
            setTextColor(accent)
            setPadding(0,pad,0,pad/2)
        })
    }
    private fun LinearLayout.field(key: String, title: String, inputs: MutableMap<String,EditText> = fields) {
        val input = EditText(context).apply {
            id = 100+fields.size+options.size
            hint = title
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            addTextChangedListener(object: android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { onGainEdit(key); invalidateTerrain(); if (inputs === fields) result.text = "" }
            })
        }
        addView(TextView(context).apply { text = title; labelFor = input.id })
        inputs[key] = input
        addView(input)
    }
    private fun LinearLayout.action(title: String, block: () -> Unit) {
        addView(Button(context).apply { text = title; setOnClickListener { block() } })
    }
    init {
        val wide = resources.configuration.screenWidthDp >= 720
        orientation = if (wide) HORIZONTAL else VERTICAL
        setBackgroundColor(canvas)
        fun panel(): LinearLayout {
            val column = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(pad,pad,pad,pad)
            }
            addView(ScrollView(context).apply { addView(column) },
                if (wide) LayoutParams(0,-1,1f) else LayoutParams(-1,0,1f))
            return column
        }
        val left = panel()
        left.label("Radio Propagation Lab",24f)
        left.action("Deschide Propagation Lab • hartă și repetor") { planner?.invoke() }
        left.label("Legătură • spațiu liber")
        left.field("frequencyHz","Frecvență (Hz)")
        left.field("txPowerW","Putere TX (W)")
        for (p in listOf("tx","rx")) {
            left.label(if (p=="tx") "Emițător" else "Receptor")
            left.field(p+"Lat","Latitudine (°)")
            left.field(p+"Lon","Longitudine (°)")
            left.field(p+"AglM","Înălțime AGL (m)")
            left.field(p+"GainDbi","Câștig pe direcția legăturii (dBi)")
            left.field(p+"LossDb","Pierdere cablu (dB)")
        }
        val right = if (wide) panel() else left
        right.label("Buget de legătură",22f)
        right.field("additionalLossDb","Alte pierderi (dB)")
        right.field("fadeMarginDb","Rezervă fading (dB)")
        right.field("rxSensitivityDbm","Sensibilitate RX (dBm, opțional)")
        right.action("Calculează") { calculate(false) }
        right.addView(result.apply { textSize = 19f; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE })
        right.label("Estimare în câmp îndepărtat, fără relief sau obstacole. Distanță pe sferă. Înălțimile nu modifică FSPL.")
        right.label("HF • calcul local și VOACAP",20f)
        right.label("Calcul geometric local din urmă ionosondă; VOACAP integral rămâne import extern.")
        right.action("HF • calcul local / importă raport") {
            val handler = chooseHf
            if (handler!=null) handler() else Toast.makeText(context,"Import indisponibil",Toast.LENGTH_SHORT).show()
        }
        right.label("Relief offline",20f)
        right.label("Importul păstrează copii locale după închidere. HGT brut • maximum 64 dale de 1201 × 1201 sau 10 de 3601 × 3601, în limita a 256 MiB.")
        right.action("Regiuni incluse / descarcă ZIP verificat") { reliefPacks() }
        right.action("Importă Dobrogea v1 • ZIP") { chooseDobrogea() }
        right.action("Importă Muntenia centrală v1 • ZIP") { chooseMuntenia() }
        right.action("Importă Moldova v1 • ZIP") { chooseMoldova() }
        right.action("Importă Ardeal v1 • ZIP") { chooseArdeal() }
        right.action("Importă extensia România • 29 dale ZIP") { chooseExtension() }
        right.action("Adaugă fișiere HGT") { terrain() }
        right.action("Anulează importul") { cancelImport() }
        right.action("Administrează dalele salvate") { manage() }
        right.addView(storageStatus)
        right.addView(terrainNote)
        right.addView(terrainImage.apply { adjustViewBounds = true })
        right.action("Dobrogea offline • localități și drumuri principale") { chooseDobrogeaMap() }
        right.action("Importă repere și drumuri • GeoJSON") { chooseMap() }
        right.action("Caută localitate în stratul activ") { searchPlaces() }
        right.addView(mapNote.apply { text = "Opțional • selectează 1–4 GeoJSON simultan, max. 1 MiB fiecare" })
        right.action("Elimină copia locală GeoJSON") { removeMap() }
        right.action("Proiecte ITM • deschide / compară") { projects(scenario) }
        right.action("Import JSON • spațiu liber") { open() }
        right.action("Export JSON • spațiu liber cu poziții") { calculate(true) }
        val panel = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = GONE
            label("ITM • legătură terestră experimentală",20f)
            label("Folosește coordonatele, înălțimile și bugetul de mai sus. Deschide o dală HGT cu altitudini în metri față de nivelul mării. Setările ITM nu intră în JSON.")
            field("eps","Permitivitate relativă (≥1)",options)
            field("sigma","Conductivitate (S/m)",options)
            field("n","Refractivitate (250–400 N)",options)
            field("pol","Polarizare 0 orizontală / 1 verticală",options)
            field("climate","Climat NTIA (1–7)",options)
            field("time","Timp (%)",options)
            field("location","Locație (%)",options)
            field("situation","Situație (%)",options)
            field("mode","Variabilitate NTIA (mdvar)",options)
            antennas(0)
            action("Calculează ITM pe profil HGT") { runTerrain() }
            label("Acoperire 360° • TX central, poziția RX din formular este ignorată. Pas ≥ raza/100. Fără sensibilitate se afișează dBm.")
            addView(atlasToggle)
            field("radius","Rază (1500–150000 m)",options)
            field("step","Pas (100 m până la rază)",options)
            action("Hartă ITM • TX spre RX") { runTerrain(true) }
            val reverse = LinearLayout(context).apply {
                orientation = VERTICAL
                visibility = GONE
                label("Repetor • sens invers",20f)
                label("TX din formular este amplasamentul repetorului. Parametrii principali descriu ieșirea spre utilizator. Pentru intrare completează separat câmpurile de mai jos. Mediul și procentele TLS sunt comune.")
                field("upfrequencyHz","Intrare repetor (Hz)",options)
                field("uptxPowerW","Putere utilizator (W)",options)
                field("uptxAglM","Antena utilizator TX (m AGL)",options)
                field("uptxGainDbi","Câștig utilizator TX (dBi)",options)
                field("uptxLossDb","Pierdere utilizator TX (dB)",options)
                field("uprxAglM","Antena repetor RX (m AGL)",options)
                field("uprxGainDbi","Câștig repetor RX (dBi)",options)
                field("uprxLossDb","Pierdere repetor RX (dB)",options)
                field("upadditionalLossDb","Alte pierderi pe intrare (dB)",options)
                field("upfadeMarginDb","Rezervă pe intrare (dB)",options)
                field("uprxSensitivityDbm","Sensibilitate repetor (dBm)",options)
                field("uppol","Polarizare intrare 0 orizontală / 1 verticală",options)
                antennas(2)
                action("Hartă • utilizator spre repetor") { runTerrain(true,"up") }
                action("Hartă • marjă în ambele sensuri") { runTerrain(true,"both") }
                label("Pentru ambele sensuri sunt necesare ambele sensibilități. Estimarea RF nu confirmă accesul la repetor. Setările repetorului nu intră în JSON.")
            }
            action("Repetor • afișează / ascunde") {
                reverse.visibility = if (reverse.visibility==GONE) VISIBLE else GONE
            }
            reversePanel=reverse
            addView(reverse)
            action("Anulează calculul ITM") { terrainJob?.cancel(true); invalidateTerrain() }
            addView(terrainResult.apply { textSize = 18f; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE })
            addView(navigation)
            addView(plot.apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_XY
            },LayoutParams(-1,-2))
            addView(geographicContainer,LayoutParams(-1,-2))
            addView(detail)
            addView(placement)
            action("Salvează sau compară rezultatul ITM") { projects(scenario) }
            addView(opacity)
            opacity.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    plot.foreground?.alpha = value*255/100
                    bar.contentDescription = "Opacitate repere și drumuri $value%"
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        right.action("ITM • afișează / ascunde") {
            panel.visibility = if (panel.visibility == GONE) VISIBLE else GONE
        }
        itmPanel=panel
        right.addView(panel)
    }
    private var terrainJob: java.util.concurrent.Future<*>? = null
    private fun runTerrain(map: Boolean = false, direction: String = "down") {
        val engine = simulate ?: return
        invalidateTerrain()
        val token = revision
        fun snapshot(map: Map<String,EditText>) = map.mapValues { it.value.text.toString().trim().replace(',','.') }
        val link = snapshot(fields)
        val params = snapshot(options)+cuts+("direction" to direction)
        terrainJob?.cancel(true)
        terrainResult.text = "Se construiește profilul…"
        terrainJob = worker.submit {
            val text = try {
                engine(link,params,map) { done,total ->
                    post { if (revision==token) terrainResult.text = "ITM • $done / $total celule" }
                }
            } catch (e: IllegalArgumentException) {
                Plot(when (e.message) {
                    "BEAM_CSV" -> "Pentru o antenă directivă din catalog importă diagrama CSV înainte de calculul hărții."
                    "PATTERN_BAND" -> "Frecvență schimbată. Reimportă sau elimină diagrama pentru sensul ales."
                    "PATTERN_ANGLE" -> "Introdu orientarea 0–360° pentru fiecare diagramă activă."
                    else -> "Verifică parametrii legăturii, raza, pasul și setările ITM."
                })
            } catch (_: LinkageError) {
                Plot("Biblioteca ITM este indisponibilă.")
            } catch (_: OutOfMemoryError) {
                Plot("Memorie insuficientă pentru această hartă. Micșorează raza sau mărește pasul.")
            }
            post {
                if (revision == token) {
                    plot.navigable = text.cellPoint != null
                    navigation.visibility = if (plot.navigable) VISIBLE else GONE
                    val onCell:(Float,Float)->Unit = { x,y ->
                        selectedCell = text.cellPoint?.invoke(x,y)
                        placement.visibility = if (selectedCell == null) GONE else VISIBLE
                        detail.text = text.inspect?.invoke(x,y).orEmpty()
                    }
                    plot.select = if(text.inspect!=null) onCell else null
                    scenario = text.measurements?.let { Scenario(link,params,map,text.terrain,it,text.text) }
                    terrainResult.text = text.text
                    plot.contentDescription = text.text
                    plot.setImageBitmap(text.image)
                    plot.foreground = text.overlay?.let {
                        android.graphics.drawable.BitmapDrawable(resources,it).apply {
                            gravity = android.view.Gravity.FILL
                            alpha = this@LabView.opacity.progress*255/100
                        }
                    }
                    opacity.visibility = if (text.overlay==null) GONE else VISIBLE
                    val geographic=geographicPlot
                    val calculated=scenario
                    if(map && calculated!=null && text.image!=null && geographic!=null) {
                        val mapView=geographic(calculated,text,onCell)
                        plot.setImageDrawable(null);plot.foreground=null;plot.visibility=GONE
                        navigation.visibility=GONE;opacity.visibility=GONE
                        geographicContainer.removeAllViews()
                        geographicContainer.addView(mapView,LayoutParams(-1,-2))
                        geographicContainer.visibility=VISIBLE
                    }
                }
            }
        }
    }
    fun failure() { result.text = "Date invalide sau fișier inaccesibil. Verifică unitățile și coordonatele." }
    fun restore(json: String) {
        val obj = JSONObject(json)
        require(obj.get("schemaVersion") == 1 && obj.getString("model") == "FREE_SPACE" && obj.getString("kind") == "link")
        val values = fields.keys.associateWith { key ->
            val v = obj.get(key)
            if (v == JSONObject.NULL && key == "rxSensitivityDbm") ""
            else (v as Number).also { require(it.toDouble().isFinite()) }.toString()
        }
        values.forEach { (key,value) -> fields.getValue(key).setText(value) }
        calculate(false)
    }
    private fun calculate(export: Boolean) {
        invalidateTerrain()
        val token = revision
        val values = fields.mapValues { it.value.text.toString().trim().replace(',','.') }
        worker.execute {
            try {
                fun n(key: String) = values.getValue(key).toDouble()
                fun terminal(p: String) = Terminal(GeoPoint(n(p+"Lat"),n(p+"Lon")),n(p+"AglM"),n(p+"GainDbi"),n(p+"LossDb"))
                val s = RadioLinkSpec(terminal("tx"),terminal("rx"),values.getValue("frequencyHz").toLong(),
                    n("txPowerW"),values.getValue("rxSensitivityDbm").ifEmpty { null }?.toDouble(),n("additionalLossDb"),n("fadeMarginDb"))
                val r = Radio.calculate(s,ModelOptions.FreeSpace) { Thread.currentThread().isInterrupted }
                if (r.status != CellStatus.VALID) {
                    post { if (revision == token) result.text = if (r.status == CellStatus.OUTSIDE_MODEL) "Sub 10 lungimi de undă • model indisponibil" else "Parametri invalizi" }
                    return@execute
                }
                val d = Radio.distance(s.tx.point,s.rx.point)
                fun fmt(x: Double?) = x?.let { String.format(Locale.ROOT,"%.2f",it) } ?: "—"
                val summary = """
                    Estimare • ${fmt(d/1000)} km
                    EIRP   ${fmt(Radio.eirp(s))} dBm
                    FSPL   ${fmt(r.lossDb)} dB
                    RX   ${fmt(r.rxDbm)} dBm
                    Marjă   ${fmt(r.marginDb)} dB
                    F1 la mijloc   ${fmt(Radio.fresnel(s.frequencyHz,d/2,d/2))} m
                    Curbură (k=4/3)   ${fmt(Radio.bulge(d/2,d/2))} m
                """.trimIndent()
                val json = JSONObject().put("schemaVersion",1).put("kind","link").put("model","FREE_SPACE")
                    .put("engineVersion",r.provenance.engineVersion).put("paramsDigest",r.provenance.paramsDigest)
                    .put("lossDb",r.lossDb).put("rxDbm",r.rxDbm).put("marginDb",r.marginDb ?: JSONObject.NULL)
                    .put("warnings",org.json.JSONArray(r.warnings))
                values.forEach { (key,v) -> json.put(key,when {
                    key == "frequencyHz" -> s.frequencyHz
                    v.isEmpty() -> JSONObject.NULL
                    else -> v.toDouble()
                }) }
                post { if (revision == token) { result.text = summary; if (export) save(json.toString(2)) } }
            } catch (_: Exception) { post { if (revision == token) failure() } }
        }
    }
    override fun onDetachedFromWindow() {
        revision++
        worker.shutdownNow()
        super.onDetachedFromWindow()
    }
}
