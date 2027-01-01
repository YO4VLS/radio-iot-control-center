package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import org.json.JSONObject
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Maidenhead

internal fun Activity.places(point:GeoPoint,select:(GeoPoint)->Unit) {
    val store = getSharedPreferences("places-v1",Activity.MODE_PRIVATE)
    val names = store.all.keys.sorted()
    val code = runCatching { Maidenhead.locator(point) }.getOrDefault("—")
    val options = listOf("Introdu locator Maidenhead","Salvează centrul ca favorit")+names
    AlertDialog.Builder(this).setTitle("Centru • $code").setItems(options.toTypedArray()) { _,i ->
        when (i) {
            0,1 -> {
                val field = EditText(this).apply { hint = if(i==0) "FN44 sau FN44ig" else "Nume unic" }
                val dialog = AlertDialog.Builder(this).setTitle(options[i]).setView(field)
                    .setPositiveButton("OK",null).setNegativeButton("Renunță",null).show()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val key = field.text.toString().trim()
                    if (i==0) {
                        val p = runCatching { Maidenhead.center(key) }.getOrNull()
                        if (p==null) { field.error="Locator invalid"; return@setOnClickListener }
                        select(p)
                    } else {
                        if (key.length !in 1..60 || store.contains(key)) { field.error="Alege un nume unic de 1–60 caractere"; return@setOnClickListener }
                        store.edit().putString(key,"${point.latitudeDeg},${point.longitudeDeg}").apply()
                    }
                    dialog.dismiss()
                }
            }
            else -> {
                val name = options[i]
                val coords = store.getString(name,null)?.split(',') ?: return@setItems
                AlertDialog.Builder(this).setTitle(name).setMessage(coords.joinToString(", "))
                    .setPositiveButton("Centrează") { _,_-> select(GeoPoint(coords[0].toDouble(),coords[1].toDouble())) }
                    .setNegativeButton("Renunță",null).setNeutralButton("Șterge") { _,_->
                        AlertDialog.Builder(this).setMessage("Ștergi favoritul $name?").setNegativeButton("Nu",null)
                            .setPositiveButton("Da") { _,_-> store.edit().remove(name).apply() }.show()
                    }.show()
            }
        }
    }.show()
}

internal data class QuickSlot(val id:String,val name:String,val radius:Int,val step:Int,val duplex:Boolean=false)
internal val slots = listOf(
    QuickSlot("urban","Repetor urban",5000,100,true),
    QuickSlot("hill","Repetor de deal",20000,250,true),
    QuickSlot("mountain","Repetor de munte",50000,500,true),
    QuickSlot("hand","Stație portabilă",3000,100),
    QuickSlot("car","Stație mobilă",15000,200),
    QuickSlot("base","Stație fixă",30000,300),
    QuickSlot("igate","APRS iGate • centru TX, iGate la RX",20000,250),
    QuickSlot("digi","APRS digipeater • ieșire",25000,250),
    QuickSlot("core433","MeshCore 433 MHz",10000,100),
    QuickSlot("core868","MeshCore 868 MHz",10000,100),
    QuickSlot("mesh433","Meshtastic 433 MHz",10000,100),
    QuickSlot("mesh868","Meshtastic 868 MHz",10000,100)
)

internal fun Activity.setupSlots(form:LinearLayout,fields:Map<String,EditText>,antenna:Spinner,duplex:CheckBox,modelIds:List<Int>,workspace:ro.radioiot.propagation.ui.PlannerWorkspace) {
    val prefs = getSharedPreferences("setup-v1",Activity.MODE_PRIVATE)
    val picker = Spinner(this).apply {
        workspace.styleSpinner(this,slots.map { it.name })
    }
    val initial = fields.mapValues { (key,_) -> when(key) {
        "eps" -> "15"
        "sigma" -> "0.008"
        "n" -> "301"
        "pol" -> "1"
        "climate" -> "5"
        "txLossDb","rxLossDb","additionalLossDb","fadeMarginDb","uptxLossDb","uprxLossDb",
        "upadditionalLossDb","upfadeMarginDb" -> "0"
        else -> ""
    } }
    val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    controls.addView(workspace.sectionLabel("Profil local"))
    controls.addView(workspace.text("Încarcă pentru a înlocui formularul. Parametrii RF trebuie confirmați.",12f,muted=true))
    controls.addView(picker)
    val buttons = LinearLayout(this)
    fun action(title:String,fn:(QuickSlot)->Unit) {
        buttons.addView(workspace.button(title) { fn(slots[picker.selectedItemPosition]) },
            LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=workspace.px(4) })
    }
    action("Încarcă") { slot ->
        val data = prefs.getString(slot.id,null)?.let { JSONObject(it) }
        val defaults = initial+mapOf("radius" to slot.radius.toString(),"step" to slot.step.toString())
        val id = data?.optInt("modelId",0) ?: 0
        if (id!=0 && id !in modelIds) {
            Toast.makeText(this,"Antena salvată nu mai există în catalog.",Toast.LENGTH_LONG).show()
        } else {
            for ((k,v) in fields) v.setText(data?.optString(k,defaults.getValue(k)) ?: defaults.getValue(k))
            duplex.isChecked = data?.optBoolean("duplex",slot.duplex) ?: slot.duplex
            antenna.setSelection(modelIds.indexOf(id)+1)
        }
    }
    action("Salvează") { slot ->
        val data = JSONObject()
        fields.forEach { (k,v) -> data.put(k,v.text.toString().trim()) }
        data.put("modelId",modelIds.getOrNull(antenna.selectedItemPosition-1) ?: 0)
        data.put("duplex",duplex.isChecked)
        AlertDialog.Builder(this).setMessage("Salvezi formularul în „${slot.name}”? Înlocuiește versiunea anterioară. Validarea se face la calcul.")
            .setNegativeButton("Renunță",null).setPositiveButton("Salvează") { _,_->
                prefs.edit().putString(slot.id,data.toString()).apply()
                Toast.makeText(this,"Profil salvat local",Toast.LENGTH_SHORT).show()
            }.show()
    }
    controls.addView(buttons)
    controls.visibility=android.view.View.GONE
    form.addView(controls,0)
    val profile=workspace.button("Profiluri RF ▾") {}
    profile.setOnClickListener {
        val open=controls.visibility!=android.view.View.VISIBLE
        controls.visibility=if(open) android.view.View.VISIBLE else android.view.View.GONE
        profile.text=if(open) "Profiluri RF ▴" else "Profiluri RF ▾"
    }
    form.addView(profile,0)
}
