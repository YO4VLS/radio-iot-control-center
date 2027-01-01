package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import java.io.File
import java.util.concurrent.Executor
import ro.radioiot.propagation.ui.Scenario

internal class ProjectDialogs(private val activity: LabActivity,private val io: Executor,
    private val terrain: ()->Map<String,String>,private val restore: (Scenario)->Unit) {
    private val store=Projects(File(activity.filesDir,"rpl_projects_v1"))
    private fun dialog(title: String)=AlertDialog.Builder(activity).setTitle(title)
    private fun message(text: String) { dialog("Proiecte ITM").setMessage(text).setPositiveButton("OK",null).show() }
    private fun <T> task(block: ()->T, done: (T)->Unit) {
        io.execute {
            val result=runCatching(block)
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    try { done(result.getOrThrow()) }
                    catch (_: Exception) { message("Operația a eșuat. Verifică spațiul, formatul și limita de 24 proiecte.") }
                }
            }
        }
    }
    fun menu(current: Scenario?) {
        val items=mutableListOf("Deschide un proiect","Compară două proiecte","Șterge un proiect")
        items.add("Exportă proiect ITM")
        items.add("Importă proiect ITM")
        items.add("Compară măsurători CSV cu o grilă")
        items.add("Exportă grilă • CSV, GeoJSON, KML, PNG, contururi")
        items.add("Suprapune 2–4 grile de marjă")
        items.add("Recalculează în lot 2–4 stații")
        items.add("Calibrare RF • verificare independentă")
        items.add("Backup portabil • exportă datele salvate")
        items.add("Backup portabil • restaurează datele")
        if (current!=null) items.add("Salvează rezultatul curent")
        dialog(if (current==null) "Proiecte • calculează ITM pentru salvare" else "Proiecte ITM")
            .setItems(items.toTypedArray()) { _,index ->
                when(index) {
                    0 -> choose("Deschide") { open(it) }
                    1 -> choose("A • referință") { a -> choose("B • variantă") { b ->
                        compare(a,b)
                    } }
                    2 -> choose("Șterge") { project ->
                        dialog("Ștergi „${project.name}”?").setMessage("Dalele HGT rămân disponibile.")
                            .setNegativeButton("Renunță",null).setPositiveButton("Șterge") { _,_ ->
                                task({store.delete(project.id)}) { message("Proiect șters.") }
                            }.show()
                    }
                    3 -> choose("Exportă") { project ->
                        dialog("Exportă „${project.name}”?").setMessage("Fișierul conține poziții, diagrame și rezultate în clar. Nu include dalele HGT sau GeoJSON.")
                            .setNegativeButton("Renunță",null).setPositiveButton("Alege destinația") { _,_ ->
                                activity.transfer(project.id)
                            }.show()
                    }
                    4 -> activity.transfer(null)
                    5,6 -> choose("Alege o grilă ITM") { project ->
                        if (!project.scenario.map || project.imported) {
                            message("Alege un calcul local de acoperire salvat. Recalculează proiectele externe.")
                        } else if (index==5) {
                            if (project.scenario.params["direction"]!="down") message("Selectează doar sensul TX → RX.")
                            else dialog("Validare • ${project.name}").setMessage(
                                "Folosește un singur emițător, aceeași configurație și aceeași frecvență ca în proiect. CSV UTF-8, max. 1 MiB și 10 000 rânduri. Calibrarea este declarată de utilizator.\n\n"+ro.radioiot.propagation.terrain.FieldSurvey.header)
                                .setPositiveButton("Confirm și aleg CSV") { _,_-> activity.fieldFile(project.id,null) }
                                .setNegativeButton("Renunță",null).show()
                        } else dialog("Export cu poziții în clar").setItems(GridFile.values().map { if(it==GridFile.CONTOURS) "Contururi GeoJSON (≥0 dB / ≥−100 dBm)" else it.name }.toTypedArray()) { _,which ->
                            activity.fieldFile(project.id,GridFile.values()[which])
                        }.show()
                    }
                    7 -> overlap()
                    8 -> overlap(recalculate=true)
                    9 -> choose("Alege proiect pentru calibrare") { project ->
                        if(project.imported || !project.scenario.map || project.scenario.params["direction"]!="down")
                            message("Alege o grilă locală TX → RX calculată și salvată.")
                        else dialog("Calibrare • ${project.name}").setMessage(
                            "Selectează două CSV-uri din campanii distincte, același emițător, configurație, frecvență și receptor calibrat. " +
                            "Minimum 5 celule distincte în fiecare set, fără celule comune; sunt excluse avertismentele ITM. " +
                            "Se estimează doar un offset local și se verifică separat. Originalul nu se modifică.\n\n"+
                            ro.radioiot.propagation.terrain.FieldSurvey.header)
                            .setPositiveButton("Confirm • aleg calibrare A") { _,_->activity.calibrationFile(project.id) }
                            .setNegativeButton("Renunță",null).show()
                    }
                    10 -> activity.workspaceBackup(false)
                    11 -> activity.workspaceBackup(true)
                    12 -> save(requireNotNull(current))
                }
            }.show()
    }

    private fun overlap(recalculate:Boolean=false) {
        task({ store.ids().map { it to store.label(it) } }) { list ->
            if (list.size<2) {
                message("Salvează cel puțin două hărți locale cu sensibilitate RX.")
                return@task
            }
            val selected = linkedSetOf<Int>()
            dialog("Alege întâi grila de referință")
                .setMultiChoiceItems(list.map { it.second }.toTypedArray(),null as BooleanArray?) { _,i,on ->
                    if (on) selected.add(i) else selected.remove(i)
                }.setNegativeButton("Renunță",null).setPositiveButton(if(recalculate) "Recalculează" else "Suprapune") { _,_->
                    if (selected.size !in 2..4) message("Selectează între două și patru grile.")
                    else task({ selected.map { store.load(list[it].first) } }) { sites ->
                        if(sites.any { (!recalculate && it.imported) || !it.scenario.map || it.scenario.measurements.unit!="dB" ||
                            it.scenario.params["direction"]!=sites.first().scenario.params["direction"] })
                            message("Alege grile cu sensibilitate și același sens de calcul. Proiectele importate cer recalculare.")
                        else if(recalculate) batch(sites)
                        else task({OverlapLayer(sites)}) { activity.showOverlap(it) }
                    }
                }.show()
        }
    }

    private fun batch(sites:List<Project>) {
        val text=TextView(activity).apply { setPadding(32,24,32,24);this.text="Se verifică hashurile reliefului original…" }
        val cancel=java.util.concurrent.atomic.AtomicBoolean(false)
        val worker=java.util.concurrent.Executors.newSingleThreadExecutor()
        val progress=dialog("Calcul ITM în lot").setView(text).setNegativeButton("Anulează",null).create()
        progress.setCanceledOnTouchOutside(false)
        progress.show()
        val work=worker.submit {
            val result=runCatching {
                val calculated=sites.mapIndexed { i,site ->
                    if(cancel.get() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                    activity.recalculate(site) { done,total ->
                        activity.runOnUiThread {
                            if(!cancel.get() && progress.isShowing) text.text="Stația ${i+1}/${sites.size} • celule $done/$total"
                        }
                    }
                }
                check(!cancel.get())
                OverlapLayer(calculated)
            }
            activity.runOnUiThread {
                if(!cancel.get() && progress.isShowing && !activity.isDestroyed && !activity.isFinishing) {
                    progress.setOnDismissListener(null);progress.dismiss()
                    result.onSuccess { activity.showOverlap(it) }
                        .onFailure { message("Calculul nu a fost finalizat. Verifică hashurile tuturor dalelor și parametrii proiectelor; nu s-au modificat originalele.") }
                }
            }
            worker.shutdown()
        }
        progress.setOnDismissListener { cancel.set(true);work.cancel(true);worker.shutdownNow() }
    }

    private fun compare(a: Project,b: Project) {
        task({
            var layer: Difference?=null
            val summary=compareProjects(a.scenario,b.scenario) { layer=Difference(a.scenario,b.scenario,it) }
            summary to layer
        }) { (summary,layer) ->
            val warning=if (a.imported || b.imported) "Rezultate importate • nerecalculate\n" else ""
            val text=warning+"A • ${a.name}\nB • ${b.name}\n\n$summary"
            if (layer==null) message(text) else {
                val detail=TextView(activity).apply { this.text="Atinge o celulă pentru valori." }
                val panel=LinearLayout(activity).apply {
                    orientation=LinearLayout.VERTICAL
                    setPadding(32,16,32,16)
                    addView(TextView(activity).apply { this.text=text })
                    addView(ResultMapPanel(activity,layer.grid,layer.image) { x,y ->
                        detail.text=layer.inspect(x,y)
                    },LinearLayout.LayoutParams(-1,-2))
                    addView(TextView(activity).apply { this.text=layer.legend })
                }
                dialog("Diferență ITM").setView(ScrollView(activity).apply { addView(panel) })
                    .setPositiveButton("Închide",null).show()
            }
        }
    }

    private fun choose(title: String,action: (Project)->Unit) {
        task({ store.ids().map { it to store.label(it) } }) { list ->
            if (list.isEmpty()) message("Nu există proiecte salvate.")
            else dialog(title).setItems(list.map { it.second }.toTypedArray()) { _,i ->
                task({store.load(list[i].first)},action)
            }.show()
        }
    }
    fun save(s: Scenario) {
        val name=EditText(activity).apply { hint="Nume proiect"; setSingleLine(); filters=arrayOf(android.text.InputFilter.LengthFilter(60)) }
        dialog("Salvare locală").setMessage("Include coordonate, parametri, diagrame și rezultate. Fișierele HGT și GeoJSON nu sunt copiate.")
            .setView(name).setNegativeButton("Renunță",null).setPositiveButton("Salvează") { _,_ ->
                val title=name.text.toString().trim()
                if (title.isBlank()) message("Introdu un nume de proiect.")
                else task({store.save(title,s)}) { message("Proiect salvat • $title") }
            }.show()
    }
    private fun open(p: Project) {
        val warning=(if (terrain()!=p.scenario.terrain) "Atenție • colecția HGT curentă diferă.\n" else "")+
            (if("roofSurfaceM" in p.scenario.params) "Cotele rooftop salvate sunt metadate istorice. Înainte de recalcul confirmă AGL față de rasterul activ.\n" else "")
        dialog(if(p.imported) "Import nerecalculat • "+p.name else p.name).setMessage(warning+"Rezultat salvat\n"+p.scenario.summary+
            "\n\nRestaurarea înlocuiește câmpurile și diagramele curente. Recalcularea va folosi relieful activ.")
            .setNegativeButton("Înapoi",null).setPositiveButton("Restaurează") { _,_ ->
                try { restore(p.scenario) } catch (_: Exception) { message("Proiect incompatibil.") }
            }.show()
    }
}
