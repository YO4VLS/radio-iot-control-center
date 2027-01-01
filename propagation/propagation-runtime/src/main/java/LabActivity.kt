package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import ro.radioiot.propagation.terrain.*
import java.io.File
import java.util.concurrent.Executors
import android.os.Bundle
import android.content.Intent
import ro.radioiot.propagation.runtime.PropagationRuntime

class LabActivity : Activity() {
    private lateinit var lab: ro.radioiot.propagation.ui.LabView
    companion object {
        private val storage = Executors.newSingleThreadExecutor()
    }
    private val regions by lazy { Regions(File(filesDir,"rpl_regions_v1")) }
    private val gis by lazy { GisStore(File(filesDir,"rpl_gis_v1.bin")) }
    private val urbanStore by lazy { UrbanDtmLibrary(File(filesDir,"rpl_urban_dtm_v2"),File(filesDir,"rpl_urban_dtm_v1.bin")) }
    private val urbanPrefs by lazy { getSharedPreferences("rpl_urban_dtm_v2",MODE_PRIVATE) }
    @Volatile private var urbanLibrary=UrbanLibraryState()
    private val urbanDtm get()=urbanLibrary.mosaic(urbanPrefs.getString("datum",null))
    private var urbanNote=""
    private var urbanBusy=false
    private var urbanDownloadCancel:java.util.concurrent.atomic.AtomicBoolean?=null
    private var workspaceBackupCancel:java.util.concurrent.atomic.AtomicBoolean?=null
    @Volatile private var currentTile: Region? = null
    private var busy = false
    private var importing: java.util.concurrent.Future<*>? = null
    private var generation = 0
    private var pendingPlanner:Bundle?=null
    private var reliefProgress:AlertDialog?=null
    private var reliefProgressText:android.widget.TextView?=null
    @Volatile private var autoAtlas = false
    @Volatile private var localMap: LocalMap? = null
    private data class Selection(val layer: LocalMap, val bundled: Boolean)
    private var bundled = false
    private var loadingBundled = false
    override fun onRetainNonConfigurationInstance(): Any? =
        localMap?.let { Selection(it, bundled) }

    private var activePlanner:Planner?=null
    private var plannerDialog:android.app.Dialog?=null
    private var mapRevision = 0
    private var exportId: String? = null
    private var pending: String? = null
    private var calibrationId:String?=null
    private var calibrationTraining:Uri?=null
    override fun onCreate(state: Bundle?) {
        setTheme(labTheme())
        super.onCreate(state)
        exportId=state?.getString("exportId")
        pending = state?.getString("pending")
        pendingPlanner=state?.getBundle("pendingPlanner")
        calibrationId=state?.getString("calibrationId")
        calibrationTraining=state?.getString("calibrationTraining")?.let { Uri.parse(it) }
        lab = hostLabView(this).apply {
            fitsSystemWindows = true
            open = { pick(Intent.ACTION_OPEN_DOCUMENT,1) }
            terrain = { if (!busy) pick(Intent.ACTION_OPEN_DOCUMENT,3) }
            chooseDobrogea = { choosePack("Dobrogea",8,"dobrogea-v1.zip",30) }
            chooseExtension = { choosePack("Extensie România",29,"romania-ext-v1.zip",34) }
            planner = { returnToPlanner() }
            reliefPacks = { chooseReliefPacks() }
            geographicPlot = { scenario,plot,select ->
                val link=scenario.link
                val params=scenario.params
                val site=ro.radioiot.propagation.api.GeoPoint(link.getValue("txLat").toDouble(),link.getValue("txLon").toDouble())
                val g=ro.radioiot.propagation.terrain.Grid(site,params.getValue("radius").toInt(),params.getValue("step").toInt())
                ResultMapPanel(this@LabActivity,g,requireNotNull(plot.image),plot.overlay,
                    CoverageContours.edges(g,scenario.measurements.values,if(scenario.measurements.unit=="dB") 0.0 else -100.0),selectCell=select)
            }
            chooseArdeal = { choosePack("Ardeal",4,"ardeal-v1.zip",33) }
            chooseMoldova = { choosePack("Moldova",4,"moldova-v1.zip",32) }
            chooseMuntenia = { choosePack("Muntenia centrală",4,"muntenia-v1.zip",31) }
            manage = { if (!busy) manageRegions() }
            cancelImport = { cancelRegionImport() }
            pickPattern = { pick(Intent.ACTION_OPEN_DOCUMENT,10+it) }
            chooseDobrogeaMap = { loadMap(true) { assets.open("dobrogea-osm.geojson") } }
            searchPlaces = { showPlaces() }
            atlasChanged = { autoAtlas = it }
            chooseHf = { showHfMenu() }
            chooseMap = { pick(Intent.ACTION_OPEN_DOCUMENT,4) }
            removeMap = {
                mapRevision++
                loadingBundled = false
                bundled = false
                localMap = null
                storage.execute { runCatching { gis.clear() } }
                mapNote.text = "Fără strat geografic."
                invalidateTerrain()
            }
            projects = { scenario ->
                ProjectDialogs(this@LabActivity,storage, { currentTile?.hashes.orEmpty() },
                    { fillScenario(it) }).menu(scenario)
            }
            simulate = { link, params, map, progress ->
                val active = currentTile
                try {
                    val atlas = if (map && active!=null && autoAtlas) {
                        val lat = link.getValue("txLat").toDouble()
                        val lon = link.getValue("txLon").toDouble()
                        val radius = params.getValue("radius").toInt()
                        try { LocalMap.atlas(assets,lat,lon,radius) }
                        catch (_: java.io.IOException) { null to "Atlas indisponibil • eroare de citire" }
                    } else null
                    val overlay = if (atlas==null) localMap else atlas.first
                    val result = ro.radioiot.propagationlab.simulate(active,link,params,map,overlay,progress)
                    result.copy(terrain=active?.hashes.orEmpty(),
                        text=if (atlas==null || result.image==null) result.text else result.text+"\n"+atlas.second)
                }
                catch (e: ModelFailure) { ro.radioiot.propagation.ui.Plot("ITM indisponibil • cod ${e.code}") }
            }
            save = { pending = it; pick(Intent.ACTION_CREATE_DOCUMENT,2) }
        }
        setContentView(lab)
        val retained = lastNonConfigurationInstance as? Selection
        if (retained != null) {
            localMap = retained.layer
            bundled = retained.bundled
            lab.mapNote.text = retained.layer.description+" • Recalculează harta ITM."
        }
        val loadBundled=state?.getBoolean("loadingBundled")==true ||
            (retained==null && state?.getBoolean("bundledMap")==true)
        if(loadBundled) lab.chooseDobrogeaMap()
        else if(retained==null) restoreGis()
        storage.execute {
            val migration=runCatching { urbanStore.migrateLegacy() }
            val result=runCatching { urbanStore.restore() }
            runOnUiThread {
                if(!isDestroyed) {
                    result.onSuccess { urbanLibrary=it }
                        .onFailure { urbanNote="Biblioteca DTM nu poate fi citită." }
                    if(migration.isFailure) urbanNote="Vechea copie DTM nu a putut fi migrată și a fost păstrată. Reimportă originalul dacă este necesar."
                }
            }
        }
        regionTask("Se verifică dalele salvate…") { regions.restore() }
        // The serialized storage queue posts any GIS/relief restoration before launch.
        val restoredPlanner=state?.getBundle("planner")
        if(restoredPlanner!=null || state==null && (intent.action==Intent.ACTION_MAIN || embedded)) storage.execute {
            runOnUiThread { if(!isFinishing && !isDestroyed) openPlanner(restoredPlanner ?: startState()) }
        }
    }
    private val embedded get()=intent.getBooleanExtra(PropagationRuntime.EMBEDDED,false)
    /** The site asked by the host, else the place chosen there; without either the planner opens at its usual place. */
    private val requested by lazy { intent.getBundleExtra(PropagationRuntime.SITE)?.let(PropagationRuntime::unpack) }
    private fun startState():Bundle? {
        if(!embedded) return null
        val state=requested?.let(::siteState) ?: PropagationRuntime.host?.selectedPoint()?.let(::pointState) ?: return null
        return state.apply { putBoolean("overlay",localMap!=null) }
    }
    private fun openPlanner(resume:Bundle?=null) {
        val licence = assets.open("dem-info/dobrogea-v1/LICENCE-GLO90.txt").bufferedReader().use { it.readText() }
        val record=java.security.MessageDigest.getInstance("SHA-256")
            .digest((Dobrogea.NOTICE+licence).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        val prefs=getSharedPreferences("rpl_licence_v1",MODE_PRIVATE)
        fun launch() {
            if(plannerDialog?.isShowing==true) return
            val planner=Planner(this,currentTile,localMap,openHf={ showHfMenu() },
                useHeight={ lab.setTransmitterHeight(it) },
                projects={ scenario -> ProjectDialogs(this,storage,{ currentTile?.hashes.orEmpty() },
                    { lab.fillScenario(it) }).let { if(scenario==null) it.menu(null) else it.save(scenario) } },resume=resume,
                urbanDtm=urbanDtm,urbanTiles=urbanLibrary.tiles,
                urbanPacks={ draft -> pendingPlanner=draft;chooseUrbanDtm() },
                reliefPacks={ draft -> pendingPlanner=draft;chooseReliefPacks() },
                site=requested,sites=PropagationRuntime.host?.let { h -> h::sites },onClose=if(embedded) ({ finish() }) else null) { lab.setLocation(it,true) }
            activePlanner=planner
            plannerDialog=planner.open()
        }
        if(prefs.getBoolean(record,false)) { launch(); return }
        AlertDialog.Builder(this).setTitle("Hartă offline • Copernicus GLO-90")
            .setMessage("Relief inclus pentru România. Poți alege și dalele HGT importate.\n\n"+Dobrogea.NOTICE+"\n\n"+licence)
            .setPositiveButton("Accept și deschid") { _,_ -> prefs.edit().putBoolean(record,true).apply(); launch() }
            .setNegativeButton("Renunță") { _,_ -> if(embedded) finish() }
            .setOnCancelListener { if(embedded) finish() }.show()
    }

    private fun returnToPlanner() {
        if(busy) {
            lab.storageStatus.text="Așteaptă finalizarea operației cu relief sau anuleaz-o."
            return
        }
        val state=pendingPlanner
        pendingPlanner=null
        openPlanner(state ?: startState())
    }

    private fun chooseUrbanDtm() {
        if(urbanBusy) return
        val state=urbanLibrary
        val active=urbanDtm
        val items=mutableListOf<String>()
        val actions=mutableListOf<()->Unit>()
        fun item(label:String,action:()->Unit) { items+=label;actions+=action }
        item("Importă zonă DTM (.rpldtm)") {
            AlertDialog.Builder(this).setTitle("Confirmă drepturile și proveniența")
                .setMessage("Confirmă dreptul de utilizare și sursa, referința verticală, unitățile în metri. Adăugăm o copie privată; nu înlocuim alte zone. Crop-urile identice sunt deduplicate.")
                .setPositiveButton("Confirm • selectează fișierul") { _,_ -> pick(Intent.ACTION_OPEN_DOCUMENT,70) }
                .setNegativeButton("Înapoi") { _,_ -> chooseUrbanDtm() }
                .setOnCancelListener { chooseUrbanDtm() }.show()
        }
        item("Descarcă DTM din manifest HTTPS") { pick(Intent.ACTION_OPEN_DOCUMENT,71) }
        if(state.datums.size>1) item("Datum activ: "+(active?.datum ?: "neales")) {
            val options=state.datums
            AlertDialog.Builder(this).setTitle("Selectează datum-ul vertical")
                .setSingleChoiceItems(options.toTypedArray(),options.indexOf(active?.datum)) { dialog,i ->
                    urbanPrefs.edit().putString("datum",options[i]).apply();dialog.dismiss();chooseUrbanDtm()
                }.setNegativeButton("Înapoi") { _,_ -> chooseUrbanDtm() }.setOnCancelListener { chooseUrbanDtm() }.show()
        }
        state.tiles.forEach { tile ->
            item("${if(tile.datum==active?.datum) "●" else "○"} ${tile.cols}×${tile.rows} • %.1f m • ".format(java.util.Locale.ROOT,tile.nativeCellM)+tile.datum+" • "+tile.sha.take(8)) {
                urbanDetail(tile)
            }
        }
        state.damaged.forEach { filename -> item("Copie invalidă / peste limită • "+filename.take(8)) { removeUrban(filename) } }
        val header="${state.tiles.size}/${UrbanDtmLibrary.MAX_TILES} zone valide • %.1f / %.0f MiB".format(java.util.Locale.ROOT,state.bytes/1048576.0,UrbanDtmLibrary.MAX_BYTES/1048576.0)+
            "\nDatum activ: "+(active?.datum ?: "neales / indisponibil")+"\n"+urbanNote
        AlertDialog.Builder(this).setTitle("Bibliotecă DTM urban offline")
            .setItems((listOf(header)+items).toTypedArray()) { _,i -> if(i==0) chooseUrbanDtm() else actions[i-1]() }
            .setNegativeButton("Înapoi la hartă") { _,_ -> returnToPlanner() }
            .setOnCancelListener { returnToPlanner() }.show()
    }

    private fun urbanDetail(tile:UrbanDtm) {
        val detail=tile.description+"\nDatum vertical declarat: "+tile.datum+"\nSursă: "+tile.source+
            "\nLicență: "+tile.licence+"\nSHA sursă: "+tile.sourceSha+"\nSHA pachet: "+tile.sha+
            "\nExtindere WGS84 (V, S, E, N): %.6f, %.6f, %.6f, %.6f".format(java.util.Locale.ROOT,tile.west,tile.south,tile.east,tile.north)+
            "\nConturul nu garantează date valide în fiecare pixel. DTM independent de ITM/DSM; nu convertim cote."
        AlertDialog.Builder(this).setTitle("Detalii zonă DTM").setMessage(detail)
            .setPositiveButton("Arată pe hartă") { _,_ ->
                val p=ro.radioiot.propagation.api.GeoPoint((tile.south+tile.north)/2,(tile.west+tile.east)/2)
                val (x,y)=WebTileGrid.xy(0,p)
                val top=WebTileGrid.xy(0,ro.radioiot.propagation.api.GeoPoint(tile.north,p.longitudeDeg)).second
                val bottom=WebTileGrid.xy(0,ro.radioiot.propagation.api.GeoPoint(tile.south,p.longitudeDeg)).second
                val extent=maxOf((tile.east-tile.west)/360.0,bottom-top)
                pendingPlanner?.apply {
                    putDoubleArray("camera",doubleArrayOf(x,y,(.8/extent).coerceIn(4.0,(1 shl 19).toDouble())))
                    putInt("panel",0);putBoolean("dtmOverlay",true)
                }
                returnToPlanner()
            }.setNegativeButton("Înapoi") { _,_ -> chooseUrbanDtm() }
            .setNeutralButton("Elimină") { _,_ -> removeUrban(tile.sha+".rpldtm") }
            .setOnCancelListener { chooseUrbanDtm() }.show()
    }
    private fun removeUrban(filename:String) {
        AlertDialog.Builder(this).setTitle("Elimină doar copia locală?")
            .setMessage("Celelalte zone și fișierul original nu sunt modificate.")
            .setPositiveButton("Elimină") { _,_ -> urbanTask { urbanStore.delete(filename);"Copia locală a fost eliminată." } }
            .setNegativeButton("Înapoi") { _,_ -> chooseUrbanDtm() }.setOnCancelListener { chooseUrbanDtm() }.show()
    }
    private fun urbanTask(action:()->String) {
        if(urbanBusy) return
        urbanBusy=true
        val progress=AlertDialog.Builder(this).setTitle("DTM local").setMessage("Se verifică pachetul și integritatea…")
            .setCancelable(false).show()
        storage.execute {
            val result=runCatching { action() }
            val refreshed=runCatching { urbanStore.restore() }
            runOnUiThread {
                if(!isDestroyed && !isFinishing) {
                    urbanBusy=false;progress.dismiss()
                    refreshed.onSuccess { urbanLibrary=it }
                    urbanNote=result.getOrElse { e -> if(e.message=="DTM_LIBRARY_LIMIT") "Limita bibliotecii a fost atinsă. Elimină o zonă locală." else "Operația DTM nu a reușit. Verifică pachetul și spațiul." }
                    if(refreshed.isFailure) urbanNote+=" Biblioteca nu a putut fi recitită."
                    chooseUrbanDtm()
                }
            }
        }
    }

    private fun readUrbanManifest(uri:Uri) {
        if(urbanBusy) return
        urbanBusy=true
        storage.execute {
            val plan=runCatching {
                require(uri.scheme=="content")
                val entries=requireNotNull(contentResolver.openInputStream(uri)).use { UrbanDtmTransfer.parse(it) }
                val existing=urbanStore.restore()
                val needed=entries.filterNot { urbanStore.matches(it) }
                require(existing.tiles.size+existing.damaged.size+needed.size<=UrbanDtmLibrary.MAX_TILES &&
                    existing.bytes+needed.sumOf { it.bytes }<=UrbanDtmLibrary.MAX_BYTES) { "DTM_LIBRARY_LIMIT" }
                needed to (entries.size-needed.size)
            }
            runOnUiThread {
                if(isDestroyed || isFinishing) return@runOnUiThread
                urbanBusy=false
                plan.onSuccess { (needed,skip) ->
                    if(needed.isEmpty()) { urbanNote="Toate pachetele sunt deja verificate local ($skip).";chooseUrbanDtm() }
                    else confirmUrbanManifest(needed,skip)
                }.onFailure { error ->
                    urbanNote=when(error.message) {
                        "DTM_LIBRARY_LIMIT" -> "Manifestul depășește spațiul disponibil; elimină zone sau copii invalide înainte de descărcare."
                        "DTM_MANIFEST_HASH" -> "Amprenta manifestului contrazice copia locală verificată. Nicio descărcare."
                        else -> "Manifest invalid sau inaccesibil. Nicio descărcare."
                    }
                    chooseUrbanDtm()
                }
            }
        }
    }
    private fun confirmUrbanManifest(entries:List<UrbanDtmTransfer.Entry>,skip:Int) {
        val total=entries.sumOf { it.bytes }
        val detail=entries.joinToString("\n\n") { e -> e.url.toExternalForm()+"\n${e.bytes} octeți • SHA fișier "+e.fileSha }
        AlertDialog.Builder(this).setTitle("Confirmă descărcarea DTM")
            .setMessage("${entries.size} pachete noi • %.2f MiB • $skip deja verificate local.\n".format(java.util.Locale.ROOT,total/1048576.0)+
                "Numai serverele HTTPS de mai jos vor fi contactate; văd adresa IP și calea solicitată. Nu trimitem coordonate, nu urmăm redirecturi și nu cerem credențiale. Confirmă că manifestul provine dintr-o sursă de încredere și ai dreptul de acces/folosire a rasterelor. Hashul verifică integritatea, nu licența.\n\n"+detail)
            .setPositiveButton("Accept și descarcă") { _,_ -> downloadUrban(entries,skip) }
            .setNegativeButton("Renunță") { _,_ -> chooseUrbanDtm() }.setOnCancelListener { chooseUrbanDtm() }.show()
    }
    private fun downloadUrban(entries:List<UrbanDtmTransfer.Entry>,already:Int) {
        if(urbanBusy) return
        urbanBusy=true
        val cancel=java.util.concurrent.atomic.AtomicBoolean(false);urbanDownloadCancel=cancel
        val progress=AlertDialog.Builder(this).setTitle("Descărcare DTM verificată")
            .setMessage("Se pregătește transferul…").setNegativeButton("Anulează",null).setCancelable(false).show()
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cancel.set(true);progress.setMessage("Se oprește după operația atomică sau citirea curentă…")
            progress.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=false
        }
        storage.execute {
            var installed=0;var skipped=already
            val result=runCatching {
                for((index,entry) in entries.withIndex()) {
                    if(cancel.get()) throw java.util.concurrent.CancellationException()
                    if(urbanStore.matches(entry)) { skipped++;continue }
                    fun report(n:Long) { runOnUiThread {
                        if(!isDestroyed && !cancel.get() && progress.isShowing) progress.setMessage("Pachet ${index+1}/${entries.size} • ${n/1024} / ${entry.bytes/1024} KiB\n${entry.url.host}")
                    } }
                    report(0)
                    UrbanDtmTransfer.download(entry,cacheDir,{ cancel.get() },::report) { file ->
                        file.inputStream().use { urbanStore.add(it,entry.packageSha) }
                    }
                    installed++
                }
            }
            val refreshed=runCatching { urbanStore.restore() }
            runOnUiThread {
                if(isDestroyed || isFinishing) return@runOnUiThread
                urbanBusy=false;urbanDownloadCancel=null;progress.dismiss()
                refreshed.onSuccess { urbanLibrary=it }
                val prefix=when {
                    result.isSuccess -> "Transfer încheiat."
                    result.exceptionOrNull() is java.util.concurrent.CancellationException -> "Transfer anulat."
                    else -> "Transfer oprit la primul pachet invalid sau inaccesibil."
                }
                urbanNote="$prefix $installed instalate, $skipped deja existente. Pachetele verificate anterior rămân salvate."
                if(refreshed.isFailure) urbanNote+=" Biblioteca nu a putut fi recitită."
                chooseUrbanDtm()
            }
        }
    }

    private fun chooseReliefPacks() {
        if(busy) return
        val packs=ReliefPack.values()
        val active=currentTile?.hashes.orEmpty()
        val labels=packs.map { pack ->
            val count=pack.hashes.count { (tile,sha) -> active[tile]==sha }
            "${pack.label} • ${pack.hashes.size} dale • $count salvate"
        } + "România • toate cele 49 de dale incluse"
        AlertDialog.Builder(this).setTitle("Regiuni relief offline • GLO-90")
            .setItems(labels.toTypedArray()) { _,index ->
                if(index==packs.size) consentAndActivate(packs.toSet())
                else chooseReliefSource(packs[index])
            }
            .setNegativeButton(if(pendingPlanner!=null) "Înapoi la hartă" else "Închide") { _,_ ->
                if(pendingPlanner!=null) returnToPlanner()
            }.setOnCancelListener { if(pendingPlanner!=null) returnToPlanner() }.show()
    }

    private fun chooseReliefSource(pack:ReliefPack) {
        AlertDialog.Builder(this).setTitle(pack.label)
            .setItems(arrayOf("Activează copia din APK • fără internet","Importă ZIP din fișiere",
                "Descarcă ZIP verificat prin HTTPS")) { _,index ->
                when(index) {
                    0 -> consentAndActivate(setOf(pack))
                    1 -> choosePack(pack.label,pack.hashes.size,pack.archive,30+pack.ordinal)
                    2 -> askPackUrl(pack)
                }
            }.setNegativeButton("Înapoi") { _,_ -> chooseReliefPacks() }.show()
    }

    private fun acceptRelief(title:String,detail:String,action:()->Unit) {
        val licence=assets.open("dem-info/dobrogea-v1/LICENCE-GLO90.txt").bufferedReader().use { it.readText() }
        AlertDialog.Builder(this).setTitle(title).setMessage(detail+"\n\n"+Dobrogea.NOTICE+"\n\n"+licence)
            .setPositiveButton("Accept și continui") { _,_ -> action() }
            .setNegativeButton("Renunță",null).show()
    }

    private fun consentAndActivate(packs:Set<ReliefPack>) {
        val tiles=packs.sumOf { it.hashes.size }
        acceptRelief("Activează $tiles dale", "Copia inclusă în APK este verificată înainte de instalare. " +
            "DSM GLO-90, EGM2008, 3 secunde de arc; maximum ${tiles*ReliefPack.TILE_BYTES/1048576} MiB + spațiu temporar. " +
            "Nu se descarcă nimic. Dale diferite cu același nume nu sunt înlocuite.") {
            val token=generation+1
            regionTask("Se verifică dalele incluse…",packs.first().preview,true,true) {
                ReliefPack.activate(packs,regions,{ assets.open("dem/$it") }) { i,total ->
                    postRegionProgress(token,"Relief inclus • ${i+1}/$total")
                }
            }
        }
    }

    private fun askPackUrl(pack:ReliefPack) {
        val entry=android.widget.EditText(this).apply {
            hint="https://server.example/${pack.archive}"
            inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            filters=arrayOf(android.text.InputFilter.LengthFilter(2048))
        }
        val dialog=AlertDialog.Builder(this).setTitle("Descarcă ${pack.label}")
            .setMessage("Introdu adresa HTTPS completă a ZIP-ului original ${pack.archive}, găzduit de tine sau de o sursă autorizată. " +
                "Nu există server public implicit. Nu se trimit coordonate; serverul vede conexiunea. Fără redirecționări, token-uri sau autentificare în URL.")
            .setView(entry).setPositiveButton("Continuă",null).setNegativeButton("Înapoi") { _,_ -> chooseReliefSource(pack) }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val raw=entry.text.toString().trim()
            val address=runCatching { ReliefDownload.url(raw) }.getOrNull()
            if(address==null) { entry.error="Adresă HTTPS ZIP validă, fără query, fragment sau credențiale";return@setOnClickListener }
            dialog.dismiss()
            acceptRelief("Descărcare verificată", "Server: ${address.host} • ${pack.archive} • maximum ${pack.maxBytes/1048576.0} MiB. " +
                "Arhiva trebuie să corespundă exact amprentei fixate în aplicație. Nu se înlocuiesc dale diferite.") {
                val token=generation+1
                regionTask("Se descarcă și verifică arhiva…",pack.preview,true,true) {
                    ReliefDownload.install(raw,pack,cacheDir,regions,
                        { i,total -> postRegionProgress(token,"Instalare • ${i+1}/$total dale") },
                        { n,total ->
                            val received=String.format(java.util.Locale.ROOT,"%.1f MiB",n/1048576.0)
                            postRegionProgress(token,"Descărcat $received"+(total?.let { String.format(java.util.Locale.ROOT," / %.1f MiB",it/1048576.0) } ?: ""))
                        })
                }
            }
        }
    }

    private fun postRegionProgress(token:Int,message:String) {
        runOnUiThread { if(!isDestroyed && token==generation) {
            lab.storageStatus.text=message
            reliefProgressText?.text=message
        } }
    }

    private fun closeRegionProgress() {
        reliefProgress?.dismiss();reliefProgress=null;reliefProgressText=null
    }

    private fun cancelRegionImport() {
        if(importing?.cancel(true)==true) {
            generation++
            importing=null
            closeRegionProgress()
            regionTask("Se verifică starea importului…") { regions.restore() }
        }
    }

    private fun choosePack(name: String, count: Int, file: String, code: Int) {
        if (busy) return
        AlertDialog.Builder(this).setTitle("$name v1 • $count dale")
            .setMessage("Selectează arhiva originală $file. Rezervă ${if (code==34) 128 else 32} MiB liberi. Suprafață DSM, 3 secunde de arc, EGM2008. Verifică dacă dalele existente au aceeași referință.\n\n"+Dobrogea.NOTICE+
                "\n\nConsultă LICENCE-GLO90.txt din arhivă înainte de utilizare. Prin continuare accepți condițiile de utilizare.")
            .setNegativeButton("Renunță",null)
            .setPositiveButton("Accept și aleg ZIP") { _,_ -> pick(Intent.ACTION_OPEN_DOCUMENT,code) }.show()
    }

    private fun showPlaces() {
        val layer = localMap
        if (layer == null) {
            lab.mapNote.text = "Alege mai întâi Dobrogea offline sau importă un strat GeoJSON."
            return
        }
        val query = android.widget.SearchView(this).apply {
            isIconified = false
            queryHint = "Nume cu sau fără diacritice"
        }
        val dialog = AlertDialog.Builder(this).setCustomTitle(query)
            .setItems(emptyArray<CharSequence>(),null).setNegativeButton("Închide",null).show()
        val list = dialog.listView
        fun update(value: String) {
            val matches = layer.search(value)
            val labels = matches.map { (point,name) ->
                String.format(java.util.Locale.ROOT,"%s\n%.5f°, %.5f°",name,point.latitudeDeg,point.longitudeDeg)
            }
            list.adapter = android.widget.ArrayAdapter(this,android.R.layout.simple_list_item_1,
                labels.ifEmpty { listOf("Niciun rezultat") })
            list.setOnItemClickListener { _,_,index,_ ->
                val (point,name) = matches.getOrNull(index) ?: return@setOnItemClickListener
                dialog.dismiss()
                fun applyPoint(tx: Boolean) {
                    if (layer === localMap) {
                        lab.setLocation(point,tx)
                        lab.mapNote.text = name+" • "+(if (tx) "TX" else "RX")+" • "+layer.description
                    }
                }
                AlertDialog.Builder(this).setTitle(name).setMessage("Folosești coordonatele reperului pentru simulare?")
                    .setPositiveButton("TX / repetor") { _,_ -> applyPoint(true) }
                    .setNegativeButton("RX / utilizator") { _,_ -> applyPoint(false) }
                    .setNeutralButton("Renunță",null).show()
            }
        }
        query.setOnQueryTextListener(object : android.widget.SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(value: String) = false
            override fun onQueryTextChange(value: String): Boolean { update(value); return true }
        })
        update("")
    }

    internal fun recalculate(project:Project,progress:(Int,Int)->Unit):Project =
        recalculateProject(project,currentTile,{ assets.open("dem/$it") },progress)

    internal fun transfer(id: String?) {
        exportId=id
        if (id==null) pick(Intent.ACTION_OPEN_DOCUMENT,20) else pick(Intent.ACTION_CREATE_DOCUMENT,21)
    }

    internal fun workspaceBackup(restore:Boolean) {
        if(busy || urbanBusy || workspaceBackupCancel!=null) {
            AlertDialog.Builder(this).setMessage("Așteaptă finalizarea operației de stocare în curs.").setPositiveButton("OK",null).show()
            return
        }
        val title=if(restore) "Restaurează copia portabilă" else "Exportă copia portabilă"
        val detail=if(restore) "Importă numai o copie de încredere, într-o instalare nouă sau în categorii complet goale. Verifică drepturile de utilizare ale datelor. Nu se suprascrie nicio colecție; proiectele devin rezultate importate, care cer recalculare. Păstrează fișierul original; pentru dale mari este recomandat cel puțin 1 GiB liber."
        else "Include proiectele ITM salvate, dalele HGT active, lotul GeoJSON importat și biblioteca DTM. Fișierul conține poziții și date în clar, nu este criptat. Alege o destinație privată accesibilă după dezinstalarea APK-ului. Nu include setări, cache, favorite sau chei. Confirmă că ai dreptul să copiezi datele. Nu este necesară rețeaua."
        AlertDialog.Builder(this).setTitle(title).setMessage(detail)
            .setPositiveButton(if(restore) "Confirm și aleg copia" else "Confirm și aleg destinația") { _,_ ->
                val request=if(restore) 73 else 72
                startActivityForResult(Intent(if(restore) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType(if(restore) "*/*" else "application/octet-stream")
                    .apply { if(!restore) putExtra(Intent.EXTRA_TITLE,"propagation-lab.rplbackup") },request)
            }.setNegativeButton("Renunță",null).show()
    }

    private fun workspaceBackupResult(code:Int,uri:Uri) {
        if(workspaceBackupCancel!=null || busy || urbanBusy || uri.scheme!="content") {
            AlertDialog.Builder(this).setMessage("Stocarea este ocupată sau fișierul este inaccesibil. Încearcă din nou.").setPositiveButton("OK",null).show()
            return
        }
        val restore=code==73
        val cancel=java.util.concurrent.atomic.AtomicBoolean(false);workspaceBackupCancel=cancel
        val progress=AlertDialog.Builder(this).setTitle(if(restore) "Restaurare verificată" else "Backup portabil")
            .setMessage("Se pregătește copia…").setNegativeButton("Anulează",null).setCancelable(false).show()
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cancel.set(true);progress.setMessage("Se oprește după operația atomică sau citirea curentă…")
            progress.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=false
        }
        storage.execute {
            fun report(message:String) { runOnUiThread {
                if(!isDestroyed && !cancel.get() && progress.isShowing) progress.setMessage(message)
            } }
            val result=runCatching {
                val backup=WorkspaceBackup(filesDir)
                if(restore) requireNotNull(contentResolver.openInputStream(uri)).use { backup.restore(it,{cancel.get()},::report) }
                else requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { backup.write(it,{cancel.get()},::report) }
            }
            val refreshed=if(restore) runCatching { urbanStore.restore() } else null
            runOnUiThread {
                if(isDestroyed || isFinishing) return@runOnUiThread
                workspaceBackupCancel=null;progress.dismiss()
                val error=result.exceptionOrNull()
                // If publication was interrupted, refresh all current views rather
                // than continue using potentially stale in-memory terrain.
                if(restore && (result.isSuccess || error?.message=="BACKUP_PARTIAL")) {
                    plannerDialog?.dismiss();plannerDialog=null;activePlanner=null
                    refreshed?.onSuccess { urbanLibrary=it }
                    restoreGis();regionTask("Se verifică dalele restaurate…") { regions.restore() }
                }
                val text=result.fold({ info ->
                    if(restore) "Restaurare terminată. $info. Proiectele sunt importate; recalculează cu relieful exact și redeschide harta."
                    else "Copie scrisă integral, cu SHA-256. $info. Păstrează fișierul într-un loc privat înainte de dezinstalare."
                },{ e ->
                    when {
                        e.message=="BACKUP_EXISTS" -> "Restaurare refuzată: cel puțin o categorie conține deja date. Nicio colecție existentă nu a fost suprascrisă."
                        e.message=="BACKUP_PARTIAL" -> "Restaurarea s-a oprit în etapa de instalare. Unele categorii validate pot fi prezente. Păstrează arhiva; verifică datele înainte de a reîncerca."
                        e is java.util.concurrent.CancellationException -> if(restore) "Restaurare anulată înainte de instalare." else "Backup anulat. Fișierul incomplet nu este restaurabil."
                        e.message=="BACKUP_EMPTY" -> "Nu există date salvate pentru backup."
                        else -> if(restore) "Restaurare nereușită. Verifică integritatea, spațiul liber și formatul. Nu se suprascriu colecții existente."
                            else "Backup nereușit. Verifică proiectele, colecțiile locale și spațiul. Nu folosi fișierul incomplet."
                    }
                })
                AlertDialog.Builder(this).setTitle("Backup portabil").setMessage(text).setPositiveButton("OK",null).show()
            }
        }
    }

    internal fun fieldFile(id:String,type:GridFile?) {
        exportId=id
        if (type==null) pick(Intent.ACTION_OPEN_DOCUMENT,50)
        else startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(type.mime).putExtra(Intent.EXTRA_TITLE,if(type==GridFile.CONTOURS) "contur-itm.geojson" else "grid-itm.${type.ext}"),51+type.ordinal)
    }

    internal fun calibrationFile(id:String) {
        calibrationId=id;calibrationTraining=null
        pick(Intent.ACTION_OPEN_DOCUMENT,60)
    }

    private fun calibrationResult(code:Int,uri:Uri?) {
        fun clear() { calibrationId=null;calibrationTraining=null }
        if(uri==null || uri.scheme!="content" || calibrationId==null) { clear();return }
        if(code==60) {
            calibrationTraining=uri
            AlertDialog.Builder(this).setTitle("Verificare independentă B")
                .setMessage("Alege CSV-ul de verificare, din alte celule decât setul A. Nu folosi același fișier sau aceeași campanie.")
                .setPositiveButton("Alege CSV B") { _,_->pick(Intent.ACTION_OPEN_DOCUMENT,61) }
                .setNegativeButton("Renunță") { _,_->clear() }
                .setOnCancelListener { clear() }.show()
            return
        }
        val id=calibrationId
        val first=calibrationTraining
        clear()
        if(first==null || first==uri) {
            AlertDialog.Builder(this).setMessage("Selectează două fișiere diferite.").setPositiveButton("OK",null).show()
            return
        }
        storage.execute {
            val result=runCatching {
                val project=Projects(File(filesDir,"rpl_projects_v1")).load(requireNotNull(id))
                require(!project.imported && project.scenario.map)
                requireNotNull(contentResolver.openInputStream(first)).use { a ->
                    requireNotNull(contentResolver.openInputStream(uri)).use { b ->
                        FieldExchange(project.scenario).calibrate(a,b)
                    }
                }
            }
            runOnUiThread {
                if(!isDestroyed && !isFinishing) result.onSuccess { it.show(this) }.onFailure { error ->
                    val message=when(error) {
                        is FieldCalibration.Overlapping -> "${error.cells} celule apar în ambele seturi. Alege campanii fără celule comune."
                        is FieldCalibration.Insufficient -> "Necesare minimum ${FieldCalibration.MIN_CELLS} celule fără avertismente în fiecare set. A: ${error.train}; B: ${error.validation}."
                        else -> "Verifică fișierele CSV, proiectul local, accesul, calibrarea RSSI și frecvența."
                    }
                    AlertDialog.Builder(this).setTitle("Calibrare indisponibilă").setMessage(message).setPositiveButton("OK",null).show()
                }
            }
        }
    }

    private fun transferResult(code: Int,uri: Uri) {
        val id=exportId
        exportId=null
        storage.execute {
            val result=try {
                require(uri.scheme=="content")
                val projects=Projects(File(filesDir,"rpl_projects_v1"))
                if (code in 50..55) {
                    val project = projects.load(requireNotNull(id))
                    require(!project.imported)
                    val exchange = FieldExchange(project.scenario)
                    if (code==50) requireNotNull(contentResolver.openInputStream(uri)).use { exchange.validate(it) }
                    else {
                        val type = GridFile.values()[code-51]
                        requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { exchange.export(type,it) }
                        "Grilă exportată • ${type.name}"
                    }
                } else if (code==20) {
                    requireNotNull(contentResolver.openInputStream(uri)).use { projects.importCopy(it) }
                    "Copie importată. Rezultatele sunt externe. Recalculează proiectul cu dalele originale pentru verificare."
                } else {
                    val bytes=projects.export(requireNotNull(id))
                    requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { it.write(bytes) }
                    "Proiect exportat. Păstrează separat dalele HGT."
                }
            } catch (_: Exception) {
                if (code==50) "CSV invalid sau inaccesibil. Verifică antetul, unitățile, limitele și formatul din README."
                else if (code==20) "Import nereușit. Verifică formatul ITM, integritatea și limita de 24 proiecte."
                else "Export nereușit. Verifică destinația și spațiul disponibil."
            }
            runOnUiThread { if (!isDestroyed && !isFinishing) AlertDialog.Builder(this)
                .setMessage(result).setPositiveButton("OK",null).show() }
        }
    }
    private fun showHfMenu() {
        AlertDialog.Builder(this).setTitle("HF • propagare")
            .setItems(arrayOf("Calcul local • urmă ionosondă", "Importă urmă ionosondă RPLIONO1", "Evoluție HF • RPLIONOTIME1/2", "Importă raport VOACAP extern", "Parametri scalați F2 • RPLHFSCALED1")) { _, choice ->
                when(choice) {
                    0 -> showHfLocal()
                    1 -> pick(Intent.ACTION_OPEN_DOCUMENT,74)
                    2 -> pick(Intent.ACTION_OPEN_DOCUMENT,75)
                    3 -> pick(Intent.ACTION_OPEN_DOCUMENT,40)
                    4 -> pick(Intent.ACTION_OPEN_DOCUMENT,76)
                }
            }.setNegativeButton("Închide",null).show()
    }
    private fun pick(action: String, code: Int) {
        startActivityForResult(Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(if (code==50 || code in 60..61 || code in 70..71 || code==40 || code in 74..76 || code in 30..34 || code == 3 || code == 4 || code in 10..13) "*/*" else "application/json")
            .apply {
                if (code==3 || code==4) putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
                if (code==21) putExtra(Intent.EXTRA_TITLE,"proiect-itm.json")
                if (code==2) putExtra(Intent.EXTRA_TITLE,"link.json")
            },code)
    }
    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        lab.restorePanels(savedInstanceState)
        savedInstanceState.getIntArray("catalog")?.let { lab.restoreModels(it) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        lab.savePanels(outState)
        if(plannerDialog?.isShowing==true) activePlanner?.snapshot()?.let { outState.putBundle("planner",it) }
        outState.putBoolean("bundledMap",bundled)
        outState.putBoolean("loadingBundled",loadingBundled)
        outState.putBoolean("externalMap",localMap != null && !bundled)
        outState.putIntArray("catalog",lab.modelIds())
        outState.putString("exportId",exportId)
        outState.putString("pending",pending)
        pendingPlanner?.let { outState.putBundle("pendingPlanner",it) }
        outState.putString("calibrationId",calibrationId)
        outState.putString("calibrationTraining",calibrationTraining?.toString())
        super.onSaveInstanceState(outState)
    }
    private fun restoreGis() {
        val token=++mapRevision
        storage.execute {
            val result=runCatching { gis.restore() }
            runOnUiThread {
                if(!isDestroyed && token==mapRevision) {
                    result.onSuccess { layer ->
                        if(layer!=null) {
                            localMap=layer;bundled=false
                            lab.mapNote.text=layer.description+" • Copie locală restaurată."
                            lab.invalidateTerrain()
                        }
                    }.onFailure { lab.mapNote.text="Copia GIS este deteriorată. Reimportă fișierele originale." }
                }
            }
        }
    }
    private fun loadMap(builtIn: Boolean = false, count: Int = 1, open: (Int) -> java.io.InputStream) {
        loadingBundled = builtIn
        val token = ++mapRevision
        lab.mapNote.text = "Se citește GeoJSON…"
        storage.execute {
            val parsed = try {
                if(builtIn) LocalMap.readBatch(count,open).also { gis.clear() }
                else gis.replace(count,open)
            } catch (_: Exception) { null }
            runOnUiThread {
                if (!isDestroyed && token == mapRevision) {
                    loadingBundled = false
                    if (parsed == null) {
                        lab.mapNote.text = "GeoJSON invalid, prea mare sau nesuportat. " +
                            (localMap?.description ?: "Fără strat geografic.")
                    } else {
                        bundled = builtIn
                        localMap = parsed
                        lab.mapNote.text = parsed.description+(if(builtIn) "" else " • Copie privată persistentă.")+" • Recalculează harta ITM."
                        lab.invalidateTerrain()
                    }
                }
            }
        }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode in 72..73) {
            if(resultCode==RESULT_OK) data?.data?.let { workspaceBackupResult(requestCode,it) }
            return
        }
        if(requestCode==71) {
            val uri=if(resultCode==RESULT_OK) data?.data else null
            if(uri==null) chooseUrbanDtm() else readUrbanManifest(uri)
            return
        }
        if(requestCode==70) {
            val uri=if(resultCode==RESULT_OK) data?.data else null
            if(uri==null) { chooseUrbanDtm();return }
            urbanTask {
                require(uri.scheme=="content")
                requireNotNull(contentResolver.openInputStream(uri)).use { urbanStore.add(it) }
                "Zonă verificată și disponibilă offline."
            }
            return
        }
        if(requestCode in 60..61) {
            calibrationResult(requestCode,if(resultCode==RESULT_OK) data?.data else null)
            return
        }
        if (resultCode != RESULT_OK || data==null) return
        if (requestCode==76) {
            val uri=data.data ?: return
            storage.execute {
                val series=runCatching {
                    require(uri.scheme=="content")
                    requireNotNull(contentResolver.openInputStream(uri)).use { ro.radioiot.propagation.core.ScaledF2Reader.read(it) }
                }.getOrNull()
                runOnUiThread {
                    if(!isDestroyed && !isFinishing) {
                        if(series!=null)showHfScaled(series)
                        else AlertDialog.Builder(this).setMessage("Date scalate RPLHFSCALED1 invalide sau inaccesibile. Consultă docs/HF-SCALED.md.")
                            .setPositiveButton("Închide",null).show()
                    }
                }
            }
            return
        }
        if (requestCode==75) {
            val uri=data.data ?: return
            storage.execute {
                val series=runCatching {
                    require(uri.scheme=="content")
                    requireNotNull(contentResolver.openInputStream(uri)).use { ro.radioiot.propagation.core.IonoSeriesReader.read(it) }
                }.getOrNull()
                runOnUiThread {
                    if(!isDestroyed && !isFinishing) {
                        if(series!=null) showHfSeries(series)
                        else AlertDialog.Builder(this).setMessage("Serie RPLIONOTIME1/2 invalidă sau inaccesibilă. Consultă docs/HF-TIME-SERIES.md.")
                            .setPositiveButton("Închide",null).show()
                    }
                }
            }
            return
        }
        if (requestCode==74) {
            val uri=data.data ?: return
            storage.execute {
                val trace=runCatching {
                    require(uri.scheme=="content")
                    requireNotNull(contentResolver.openInputStream(uri)).use { ro.radioiot.propagation.core.IonoTraceReader.read(it) }
                }.getOrNull()
                runOnUiThread {
                    if(!isDestroyed && !isFinishing) {
                        if(trace!=null) showHfLocal(trace)
                        else AlertDialog.Builder(this).setMessage("Urmă RPLIONO1 invalidă sau inaccesibilă. Consultă docs/HF-LOCAL.md.")
                            .setPositiveButton("Închide",null).show()
                    }
                }
            }
            return
        }
        if (requestCode==40) {
            val uri = data.data ?: return
            storage.execute {
                val report = try {
                    require(uri.scheme=="content")
                    requireNotNull(contentResolver.openInputStream(uri)).use {
                        ro.radioiot.propagation.core.HfReader.read(it)
                    }
                } catch (_: Exception) { null }
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        if (report!=null) showHf(report)
                        else AlertDialog.Builder(this).setTitle("Raport HF indisponibil")
                            .setMessage("Verifică accesul și formatul VOACAP P2P text, metoda 30, un circuit, o lună, orele 1–24, maximum 512 KiB.")
                            .setPositiveButton("Închide",null).show()
                    }
                }
            }
            return
        }
        if (requestCode==4) {
            val clip = data.clipData
            val count = clip?.itemCount ?: 1
            if (count !in 1..LocalMap.MAX_FILES) {
                lab.mapNote.text = "Selectează între 1 și 4 fișiere. Stratul anterior rămâne activ."
                return
            }
            val uris = List(count) { if (clip==null) data.data else clip.getItemAt(it).uri }
            loadMap(count=count) { index ->
                val source = requireNotNull(uris[index])
                require(source.scheme=="content")
                requireNotNull(contentResolver.openInputStream(source))
            }
            return
        }
        if (requestCode==3) {
            val clip = data.clipData
            if (clip!=null && clip.itemCount>Regions.MAX_TILES) {
                lab.storageStatus.text="Selectează cel mult ${Regions.MAX_TILES} fișiere."
                return
            }
            val uris = if (clip==null) listOfNotNull(data.data)
                else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
            if (uris.isNotEmpty()) importTiles(uris)
            return
        }
        val uri = data.data ?: return
        if (requestCode in 30..34) {
            val pack=ReliefPack.values()[requestCode-30]
            val token=generation+1
            regionTask("Se verifică ${pack.label} v1…",pack.preview,true,true) {
                require(uri.scheme=="content")
                requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                    pack.install(input,cacheDir,regions) { i,total ->
                        postRegionProgress(token,"${pack.label} • ${i+1}/$total")
                    }
                }
            }
            return
        }
        if (requestCode in 50..55 || requestCode==20 || requestCode==21) { transferResult(requestCode,uri); return }
        if (requestCode in 10..13) {
            lab.receivePattern(requestCode-10) {
                require(uri.scheme=="content")
                requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                    val bytes = ByteArray(65537)
                    var n=0
                    while (n<bytes.size) {
                        val count=input.read(bytes,n,bytes.size-n)
                        if (count<0) break
                        require(count>0)
                        n+=count
                    }
                    require(n<bytes.size)
                    bytes.decodeToString(0,n,throwOnInvalidSequence=true)
                }
            }
            return
        }
        val snapshot = pending
        Thread {
            try {
                if (requestCode == 1) {
                    val bytes = ByteArray(65537)
                    val count = requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                        var n = 0
                        while (n < bytes.size) {
                            val size = input.read(bytes,n,bytes.size-n)
                            if (size <= 0) break
                            n += size
                        }
                        n
                    }
                    require(count < bytes.size)
                    runOnUiThread { if (!isDestroyed) runCatching { lab.restore(String(bytes,0,count,Charsets.UTF_8)) }.onFailure { lab.failure() } }
                } else if (requestCode == 2 && snapshot != null) {
                    requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { it.write(snapshot.toByteArray()) }
                }
            } catch (_: Exception) { runOnUiThread { if (!isDestroyed) lab.failure() } }
        }.start()
    }
    private fun manageRegions() {
        val active = currentTile ?: return
        val names = active.tiles.map { it.name }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Dale offline • alege o dală")
            .setItems(names) { _,i ->
                AlertDialog.Builder(this).setTitle(names[i])
                    .setMessage("Eliminarea afectează doar copia din aplicație. Fișierul original rămâne intact.")
                    .setPositiveButton("Previzualizare") { _,_ ->
                        regionTask("Se desenează…",names[i]) { active }
                    }.setNegativeButton("Elimină copia") { _,_ ->
                        regionTask("Se actualizează lista…") { regions.remove(names[i]) }
                    }.setNeutralButton("Înapoi",null).show()
            }.show()
    }

    private fun importTiles(uris: List<Uri>) {
        val resolver = contentResolver
        val key = android.provider.OpenableColumns.DISPLAY_NAME
        regionTask("Se verifică fișierele…",canCancel=true) {
            val files = uris.map { uri ->
                require(uri.scheme=="content")
                val name = requireNotNull(resolver.query(uri,arrayOf(key),null,null,null)).use {
                    require(it.moveToFirst())
                    it.getString(0)
                }
                name to { requireNotNull(resolver.openInputStream(uri)) }
            }
            regions.add(files) { i,total ->
                runOnUiThread { if (!isDestroyed && importing!=null) lab.storageStatus.text="Import HGT • ${i+1} / $total" }
            }
        }
    }

    private fun regionTask(message: String, preview: String?=null, canCancel: Boolean=false,
                           showProgress:Boolean=false, task: ()->Region?) {
        val token = ++generation
        busy=true
        lab.invalidateTerrain()
        lab.storageStatus.text=message
        if(showProgress) {
            val messageView=android.widget.TextView(this).apply { text=message;setPadding(24,16,24,16) }
            reliefProgressText=messageView
            reliefProgress=AlertDialog.Builder(this).setTitle("Relief offline").setView(messageView)
                .setCancelable(false).setNegativeButton("Anulează") { _,_ -> cancelRegionImport() }.show()
        }
        val job = storage.submit {
            try {
                val region=task()
                val tile=region?.tiles?.firstOrNull { it.name==preview } ?: region?.tiles?.lastOrNull()
                val image=tile?.let { render(it) }
                runOnUiThread {
                    if (!isDestroyed && token==generation) {
                        lab.invalidateTerrain()
                        currentTile=region
                        lab.terrainImage.setImageBitmap(image)
                        lab.terrainNote.text=if (tile==null || region==null) "Nicio dală salvată." else
                            "${region.tiles.size}/${region.capacity} dale • ${region.bytes/1048576.0f} MiB din 256 • ${tile.side} × ${tile.side}\nPrevizualizare ${tile.name} • nord sus\nViolet <0 m • verde 0–<100 m • galben 100–<500 m • portocaliu ≥500 m • gri fără date.\n${region.sourceLabel()}"
                        lab.terrainImage.contentDescription=lab.terrainNote.text
                        lab.storageStatus.text="Stocare privată • păstrează împreună doar dale de aceeași rezoluție și referință verticală."
                        busy=false
                        importing=null
                        closeRegionProgress()
                        if(showProgress && pendingPlanner!=null && region!=null && !isFinishing) {
                            pendingPlanner?.putBoolean("source",true)
                            returnToPlanner()
                        }
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    if (!isDestroyed && token==generation) {
                        busy=false
                        importing=null
                        closeRegionProgress()
                        lab.storageStatus.text=if (e is DamagedTiles) {
                            currentTile=null
                            lab.invalidateTerrain()
                            lab.terrainNote.text=""
                            lab.terrainImage.setImageDrawable(null)
                            "Copii lipsă sau deteriorate. Reimportă originalele identice: ${e.names.joinToString()}"
                        } else if (e.message=="PACK") "Arhivă sau dală incompatibilă/deteriorată. Verifică sursa originală a regiunii selectate."
                        else if (e.message=="NETWORK" || showProgress && e is java.io.IOException) "Transfer sau citire nereușită. Verifică HTTPS, conexiunea și spațiul local."
                        else if (e.message=="CAPACITY") "Colecția ar depăși limita de dale sau 256 MiB. Selecția anterioară a fost păstrată."
                        else if (e.message=="RESOLUTION") "Dalele au rezoluții diferite. Importă dale cu aceeași rezoluție."
                        else if (e.message=="CONFLICT") "Există deja o dală diferită cu acest nume. Verifică sursa."
                            else "Operație nereușită. Verifică formatul HGT, rezoluția, integritatea și spațiul disponibil."
                        if(showProgress && !isFinishing) AlertDialog.Builder(this).setTitle("Relief indisponibil")
                            .setMessage(lab.storageStatus.text).setPositiveButton("OK",null).show()
                    }
                }
            }
        }
        if (canCancel) importing=job
    }

    override fun onDestroy() {
        urbanDownloadCancel?.set(true)
        workspaceBackupCancel?.set(true)
        importing?.cancel(true)
        closeRegionProgress()
        plannerDialog?.dismiss()
        plannerDialog=null;activePlanner=null
        super.onDestroy()
    }

    private fun render(tile: Hgt): android.graphics.Bitmap {
        val image = android.graphics.Bitmap.createBitmap(401,401,android.graphics.Bitmap.Config.ARGB_8888)
        for (row in 0..400) {
            if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            for (col in 0..400) {
                val point = ro.radioiot.propagation.api.GeoPoint(tile.south+1-row/400.0,tile.west+col/400.0)
                val h = tile.elevation(point).elevationM
                val color = when {
                    h == null -> if ((row+col)%8 < 4) 0xff555555 else 0xff999999
                    h < 0 -> 0xff7584dd
                    h < 100 -> 0xff32ad9a
                    h < 500 -> 0xffe6bd63
                    else -> 0xffed825b
                }
                image.setPixel(col,row,color.toInt())
            }
        }
        return image
    }
}
