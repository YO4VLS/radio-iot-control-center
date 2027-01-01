package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.InputType
import android.widget.*
import ro.radioiot.propagation.core.Balcony
import ro.radioiot.propagation.core.BalconyScan
import ro.radioiot.propagation.core.Trial

internal fun Trial.description():String {
    val result = when(hit) {
        Balcony.Hit.CLEAR -> "Liber • %.1f cm până la marginea cea mai apropiată".format(margin!!*100)
        Balcony.Hit.LEFT -> "Peretele stâng"
        Balcony.Hit.RIGHT -> "Peretele drept"
        Balcony.Hit.CEILING -> "Plafon"
        Balcony.Hit.SILL -> "Parapet"
        Balcony.Hit.BACK -> "În spatele fațadei"
        Balcony.Hit.BEFORE -> "TX înainte de deschidere"
    }
    return "%.2f m de la stânga • %.2f m de la podea • retragere %.2f m\n%s".format(
        mount.left,mount.height,mount.depth,result)
}

internal fun Activity.compareMounts(scan:BalconyScan) {
    val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun label(value:String) = TextView(this).apply {
        text = value
        setPadding(12,8,12,8)
        form.addView(this)
    }
    fun number(title:String) = EditText(this).apply {
        hint = title
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        form.addView(this)
    }
    fun EditText.readValue() = text.toString().trim().replace(',','.').toDoubleOrNull()?.takeIf { it.isFinite() }
    fun action(title:String,run:()->Unit) = Button(this).apply {
        text = title
        setAllCaps(false)
        setOnClickListener { run() }
        form.addView(this)
    }
    val current = scan.evaluate(scan.current)
    label("A • Poziția actuală\n"+current.description())
    label("Alege o retragere disponibilă în balcon, în metri.")
    val depth = number("Retragere • m").apply { setText(scan.current.depth.toString()) }
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val recommended = TextView(this).apply { setPadding(12,8,12,8) }
    val selected = TextView(this).apply { setPadding(12,8,12,8) }
    val measured = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val rows = mutableListOf<Button>()
    var trials = scan.grid(scan.current.depth)
    fun redraw() {
        val d = depth.readValue()
        if (d==null || d !in .01..50.0) {
            depth.error = "Retragere între 0,01 și 50 m"
            return
        }
        trials = scan.grid(d)
        val best = scan.best(d)
        recommended.text = "Grilă la %.2f m • ".format(d)+when {
            best==null -> "Nicio poziție liberă între cele evaluate."
            best==current -> "Păstrează poziția A pentru degajare."
            else -> "Degajare maximă la ★\n"+best.description()
        }
        for ((i,trial) in trials.withIndex()) {
            val free = trial.hit==Balcony.Hit.CLEAR
            val cell = rows[i]
            cell.setBackgroundColor(if (free) 0xff096655.toInt() else 0xff863b30.toInt())
            cell.text = if (best!=current && trial==best) "★" else if (free) "+" else "×"
            cell.contentDescription = trial.description()
        }
        selected.text = "Atinge o celulă pentru poziția B."
        measured.removeAllViews()
    }
    action("Recalculează grila") { redraw() }
    form.addView(recommended)
    label("Privire spre exterior • plafon sus, podea jos\n+ liber   × blocat   ★ recomandare geometrică")
    form.addView(grid)
    form.addView(selected)
    form.addView(measured)
    fun choose(i:Int) {
        selected.text = "B • "+trials[i].description()
        measured.removeAllViews()
        fun reading(title:String) = EditText(this).apply {
            hint = title
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            measured.addView(this)
        }
        val a = reading("Nivel măsurat A • dBm")
        val b = reading("Nivel măsurat B • dBm")
        val result = TextView(this)
        measured.addView(Button(this).apply {
            text = "Compară măsurătorile"
            setOnClickListener {
                val x = a.readValue()
                val y = b.readValue()
                result.text = if (x==null || y==null || !(y-x).isFinite()) "Completează ambele niveluri."
                    else "B minus A • %+.2f dB".format(y-x)
            }
        })
        measured.addView(result)
    }
    repeat(7) {
        val row = LinearLayout(this)
        grid.addView(row)
        repeat(7) {
            val i = rows.size
            val cell = Button(this).apply {
                setTextColor(Color.WHITE)
                setPadding(0,0,0,0)
                setOnClickListener { choose(i) }
            }
            rows.add(cell)
            row.addView(cell,LinearLayout.LayoutParams(0,(48*resources.displayMetrics.density).toInt(),1f))
        }
    }
    redraw()
    label("Criteriu • distanța minimă dintre rază și marginile deschiderii, în planul fațadei. Verifică montajul și compară cu același TX, aceeași frecvență, antenă și polarizare. Reflexiile pot schimba rezultatul. Datele nu se salvează.")
    AlertDialog.Builder(this).setTitle("Poziții antenă • TX fix")
        .setView(ScrollView(this).apply { addView(form) }).setPositiveButton("Înapoi",null).show()
}
