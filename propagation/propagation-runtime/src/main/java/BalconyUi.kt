package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.graphics.*
import android.text.InputType
import android.widget.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Balcony
import ro.radioiot.propagation.core.Radio

internal fun balconySector(base:Bitmap,b:Balcony):Bitmap {
    val image = base.copy(Bitmap.Config.ARGB_8888,true)
    val canvas = Canvas(image)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val c = image.width/2f
    val rect = RectF(-c,-c,3*c,3*c)
    p.color = 0x5032e6ee
    canvas.drawArc(rect,b.start.toFloat()-90,b.sweep.toFloat(),true,p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 3f
    p.color = Color.CYAN
    canvas.drawArc(rect,b.start.toFloat()-90,b.sweep.toFloat(),true,p)
    p.style = Paint.Style.FILL
    canvas.drawCircle(c,c,17f,p)
    p.color = Color.BLACK
    canvas.drawCircle(c,c,8f,p)
    return image
}

private fun Activity.metres(value:Double?) = EditText(this).apply {
    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
    if (value!=null) setText(value.toString())
}
private fun EditText.number() = text.toString().trim().replace(',','.').toDouble()

internal fun Activity.configureBalcony(old:Balcony?,applyConfig:(Balcony?)->Unit) {
    val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun field(title:String,value:Double?):EditText {
        form.addView(TextView(this).apply { text = title })
        return metres(value).also { form.addView(it) }
    }
    val facing = field("Balcon retras • privire spre exterior, perpendicular pe fațadă. Azimut geografic ° (N 0, E 90, S 180, V 270)",old?.facing)
    val depth = field("Retragere antenă față de marginea frontală • m",old?.depth)
    val left = field("Distanță de la antenă la peretele stâng • m",old?.left)
    val right = field("Distanță la peretele drept • m",old?.right)
    val floor = field("Cota absolută a podelei balconului • m",old?.floorZ)
    val antenna = field("Centrul antenei deasupra podelei • m",old?.antenna)
    val sill = field("Parapet deasupra podelei • m",old?.sill)
    val ceiling = field("Plafon deasupra podelei • m",old?.ceiling)
    val box = AlertDialog.Builder(this).setTitle("Balcon RX • centrul hărții")
        .setView(ScrollView(this).apply { addView(form) }).setNegativeButton("Renunță",null)
        .setNeutralButton("Ieșire din mod") { _,_-> applyConfig(null) }
        .setPositiveButton("Arată sectorul",null).show()
    box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        try {
            val b = Balcony(facing.number(),depth.number(),left.number(),right.number(),antenna.number(),
                sill.number(),ceiling.number(),floor.number())
            box.dismiss()
            applyConfig(b)
        } catch (_:IllegalArgumentException) {
            Toast.makeText(this,"Completează toate dimensiunile. Antena și parapetul trebuie să fie sub plafon, iar retragerea pozitivă.",Toast.LENGTH_LONG).show()
        }
    }
}

internal fun Activity.balconyTarget(b:Balcony,rx:GeoPoint,tx:GeoPoint,layer:LocalMap?) {
    val distance = Radio.distance(rx,tx)
    if (distance !in 10.0..75000.0) {
        Toast.makeText(this,"Alege un emițător la 10 m – 75 km.",Toast.LENGTH_LONG).show()
        return
    }
    val altitude = metres(null)
    val box = AlertDialog.Builder(this).setTitle("Emițător la %.1f m".format(distance))
        .setMessage("TX %.6f°, %.6f°\nCota absolută a antenei TX în metri, în aceeași referință ca podeaua".format(tx.latitudeDeg,tx.longitudeDeg))
        .setView(altitude).setNegativeButton("Înapoi",null).setPositiveButton("Verifică",null).show()
    box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val z = altitude.text.toString().replace(',','.').toDoubleOrNull()
        if (z==null || z !in -500.0..20000.0) {
            altitude.error = "Cota trebuie să fie între −500 și 20000 m"
            return@setOnClickListener
        }
        val s = b.sight(rx,tx,z)
        val verdict = when(s.hit) {
            Balcony.Hit.CLEAR -> "Raza trece prin deschidere"
            Balcony.Hit.BACK -> "Direcție în spatele fațadei sau paralelă"
            Balcony.Hit.LEFT -> "Peretele stâng obturează raza"
            Balcony.Hit.RIGHT -> "Peretele drept obturează raza"
            Balcony.Hit.SILL -> "Raza trece prea jos pentru parapet"
            Balcony.Hit.CEILING -> "Plafonul obturează raza"
            Balcony.Hit.BEFORE -> "TX nu depășește planul deschiderii"
        }
        val detail = buildString {
            append("Din balcon spre TX • azimut %.2f° • elevație %.2f°".format(s.bearing,s.elevation))
            if (s.height!=null) append("\nÎn planul deschiderii • %.2f m față de podea\nFereastră verticală %.2f° … %.2f°".format(s.height,s.low,s.high))
            append("\n\nGeometrie locală, fără obstacole externe, reflexii sau atenuare automată. O rază blocată poate permite recepție indirectă.")
        }
        box.dismiss()
        AlertDialog.Builder(this).setTitle(verdict).setMessage(detail).setNegativeButton("Hartă",null)
            .setNeutralButton("Poziții") { _,_-> compareMounts(ro.radioiot.propagation.core.BalconyScan(b,rx,tx,z)) }
            .setPositiveButton("Profil radio") { _,_->
                localScenario(this,tx,rx,mutableMapOf("tx" to z.toString(),"rx" to b.rxZ.toString()),layer,verdict)
            }.show()
    }
}
