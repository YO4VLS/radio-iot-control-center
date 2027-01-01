package ro.radioiot.propagationlab

import android.app.Instrumentation
import ro.radioiot.propagation.core.HfOrder
import ro.radioiot.propagation.core.compareAt
import android.os.Bundle
import ro.radioiot.propagation.terrain.Hgt
import kotlin.math.abs
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.Grid
import ro.radioiot.propagation.terrain.Regions
import ro.radioiot.propagation.terrain.Dobrogea
import ro.radioiot.propagation.terrain.Muntenia
import ro.radioiot.propagation.terrain.Moldova
import ro.radioiot.propagation.terrain.Ardeal
import ro.radioiot.propagation.terrain.RomaniaExtension
import ro.radioiot.propagation.terrain.ReliefPack
import ro.radioiot.propagation.terrain.sourceLabel
import ro.radioiot.propagation.terrain.profile
import ro.radioiot.propagation.itm.Itm
import ro.radioiot.propagation.itm.TlsOptions

class LinkRunner : Instrumentation() {
    private var visual:String?=null
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); visual=arguments?.getString("visual"); start() }
    override fun onStart() {
        val out = Bundle()
        try {
            visual?.let { mode ->
                require(mode=="phone" || mode=="wide")
                checkVisualCapture(mode=="wide")
                out.putString("coverage",checkCoverage(mode))
                out.putString("visual","VISUAL_PASS")
                finish(-1,out)
                return
            }
            val bytes = ByteArray(1201*1201*2)
            fun tile() = Hgt.read("N00E000.hgt",bytes.inputStream())
            val link = mapOf("txLat" to "0.5","txLon" to "0.3","rxLat" to "0.5","rxLon" to "0.4",
                "txAglM" to "30","rxAglM" to "2","txGainDbi" to "0","rxGainDbi" to "0",
                "txLossDb" to "0","rxLossDb" to "0","additionalLossDb" to "0","fadeMarginDb" to "0",
                "rxSensitivityDbm" to "-110","frequencyHz" to "439000000","txPowerW" to "1")
            val params = mapOf("eps" to "15","sigma" to "0.008","n" to "301","pol" to "1",
                "climate" to "5","time" to "50","location" to "50","situation" to "50","mode" to "12")
            val result = terrainLink(tile(),link,params)
            val loss = result.substringAfter("bază ").substringBefore(" dB").toDouble()
            val rx = result.substringAfter("\nRX ").substringBefore(" dBm").toDouble()
            check(abs(30.0-loss-rx)<0.02)
            check(terrainLink(null,link,params).startsWith("Lipsește"))
            val grid = params+mapOf("radius" to "2000","step" to "1000")
            var completed = 0
            val map = simulate(tile(),link,grid,true) { n,_ -> completed = n }
            check(completed==8 && map.text.contains("8 estimări"))
            val pickCell = requireNotNull(map.cellPoint)
            check(pickCell(0f,0f)==null && pickCell(-0.1f,0.5f)==null)
            check(pickCell(Float.NaN,0.5f)==null && pickCell(0.5f,1.1f)==null)
            val reference = Grid(GeoPoint(0.5,0.3),2000,1000)
            check(pickCell(0.5f,0.5f)==reference.point(12))
            check(pickCell(0.5f,0f)==reference.point(2))
            check(pickCell(1f,0.5f)==reference.point(14))
            out.putString("placement","CELL_PASS")
            val bitmap = requireNotNull(map.image)
            check(bitmap.getPixel(bitmap.width/2,bitmap.height/2)==android.graphics.Color.WHITE)
            check(bitmap.getPixel(0,0)==0)
            check(requireNotNull(map.inspect).invoke(0.5f,0.1f).contains("2000 m"))
            check(simulate(tile(),link,params,false){ _,_-> }.image?.width==960)
            val source = context.assets.open("example.geojson").bufferedReader().use { it.readText() }
            val layer = LocalMap.read(source.byteInputStream())
            check(layer.description.startsWith("1 repere • 3 linii"))
            val layered = simulate(tile(),link,grid,true,layer){ _,_-> }
            check(bitmap.sameAs(layered.image))
            val overlay = requireNotNull(layered.overlay)
            check(overlay.width==bitmap.width)
            // 0.01 degree latitude is approximately 1112 m on this 5000 m viewport.
            check(overlay.getPixel(400,222)!=0)
            check(overlay.getPixel(400,578)!=0)
            check(overlay.getPixel(400,400)==0)
            for (bad in listOf(source.replace("0.51","101"),source.replace("Point","Polygon"),
                "[".repeat(20), "x".repeat(1048577))) {
                check(runCatching { LocalMap.read(bad.byteInputStream()) }.isFailure)
            }
            val neighbor = source.replace("Reper test","Sud").replace("0.51","0.49")
                .replace("Exemplu sintetic Radio Propagation Lab","Sursa B")
            val mosaic = LocalMap.readBatch(3) { if (it==1) neighbor.byteInputStream() else source.byteInputStream() }
            check(mosaic.search("").size==2 && mosaic.credit.contains("Sursa B"))
            val merged = simulate(tile(),link,grid,true,mosaic){ _,_-> }
            check(bitmap.sameAs(merged.image))
            val combinedOverlay = requireNotNull(merged.overlay)
            check(combinedOverlay.getPixel(400,222)!=0 && combinedOverlay.getPixel(400,578)!=0)
            check(runCatching { LocalMap.readBatch(2) { if (it==0) source.byteInputStream() else "{".byteInputStream() } }.isFailure)
            check(runCatching { LocalMap.readBatch(5) { source.byteInputStream() } }.isFailure)
            val gisFile=java.io.File(targetContext.cacheDir,"gis-test-"+System.nanoTime())
            val storedGis=GisStore(gisFile)
            val persistent=storedGis.replace(2) { if(it==0) source.byteInputStream() else neighbor.byteInputStream() }
            check(GisStore(gisFile).restore()?.description==persistent.description)
            check(runCatching { storedGis.replace(2) { if(it==0) source.byteInputStream() else "{".byteInputStream() } }.isFailure)
            check(storedGis.restore()?.description==persistent.description)
            java.io.RandomAccessFile(gisFile,"rw").use { file -> file.seek(file.length()-1);file.writeByte(0) }
            check(runCatching { storedGis.restore() }.isFailure)
            storedGis.clear();check(storedGis.restore()==null)
            out.putString("mosaic","MOSAIC_PASS")
            out.putString("geography","MAP_OVERLAY_PASS")
            val regionDir = java.io.File(targetContext.cacheDir,"test-regions-"+System.nanoTime())
            val db = Regions(regionDir)
            db.add(listOf("N00E000.hgt" to { bytes.inputStream() },
                "N00E001.hgt" to { bytes.inputStream() })){_,_->}
            val region = requireNotNull(Regions(regionDir).restore())
            val crossing = link+mapOf("txLon" to "0.95","rxLon" to "1.05")
            check(terrainLink(region,crossing,params).contains("Pierdere de bază"))
            val single = db.remove("N00E001.HGT")
            check(terrainLink(single,crossing,params).startsWith("Relief lipsă"))
            check(db.remove("N00E000.HGT")==null)
            val projectsDir = java.io.File(targetContext.cacheDir,"test-projects-"+System.nanoTime())
            val projects = Projects(projectsDir)
            val direction = grid+("direction" to "down")
            val plotA = simulate(region,link,direction,true){ _,_-> }
            val boosted = link+("txPowerW" to "10")
            val plotB = simulate(region,boosted,direction,true){ _,_-> }
            val a = ro.radioiot.propagation.ui.Scenario(link,direction,true,region.hashes,
                requireNotNull(plotA.measurements),plotA.text)
            val plannerRoofFixture=ro.radioiot.propagation.core.SiteHeight.Roof(0.0,28.0,2.0,0.0)
            val planner=checkNotNull(plannerProject(link,direction,plotA.copy(terrain=region.hashes),plannerRoofFixture))
            check(planner.link.keys==a.link.keys && planner.params["roofBuildingM"]=="28.0")
            val plannerId=projects.save("Rooftop test",planner)
            val plannerCopy=projects.importCopy(projects.export(plannerId).inputStream())
            check(projects.load(plannerCopy).scenario==planner)
            projects.delete(plannerId);projects.delete(plannerCopy)
            val exchange = FieldExchange(a)
            for (type in GridFile.values()) {
                val stream = java.io.ByteArrayOutputStream()
                exchange.export(type,stream)
                val data = stream.toByteArray()
                when(type) {
                    GridFile.CSV -> check(data.decodeToString().trim().lines().size==9)
                    GridFile.GEOJSON -> check(org.json.JSONObject(data.decodeToString()).getJSONArray("features").length()==8)
                    GridFile.PNG -> check(android.graphics.BitmapFactory.decodeByteArray(data,0,data.size).width==1024)
                    GridFile.KML -> check(data.decodeToString().split("<Placemark>").size==9)
                    GridFile.CONTOURS -> {
                        val features=org.json.JSONObject(data.decodeToString()).getJSONArray("features")
                        for(i in 0 until features.length()) {
                            val feature=features.getJSONObject(i)
                            check(feature.getJSONObject("geometry").getString("type")=="MultiLineString")
                            check(feature.getJSONObject("properties").getString("method")=="sampled_cell_edges")
                        }
                    }
                }
            }
            val fieldPoint = requireNotNull(plotA.cellPoint?.invoke(.3f,.3f))
            val fieldCsv = ro.radioiot.propagation.terrain.FieldSurvey.header+"\n1700000000000,SDR,DIRECT_RF,${fieldPoint.latitudeDeg},${fieldPoint.longitudeDeg},439000000,-98,8,true"
            check("1/1 comparabile" in exchange.validate(fieldCsv.byteInputStream()))
            out.putString("field","FIELD_PASS")
            // Synthetic calibrated RSSI fixtures; not real observations or a claimed physical validation.
            val calibrationGrid=Grid(GeoPoint(0.5,0.3),3000,500)
            val usable=(0 until calibrationGrid.side*calibrationGrid.side).filter {
                calibrationGrid.range(it) in 1250.0..2500.0
            }
            val calibrationValues=List<Double?>(calibrationGrid.side*calibrationGrid.side) { i -> if(i in usable) 10.0 else null }
            val calibrationScenario=a.copy(params=direction+mapOf("radius" to "3000","step" to "500"),
                measurements=ro.radioiot.propagation.ui.Measurements("dB",calibrationValues,List(calibrationValues.size){0L}))
            fun calibrationCsv(cells:List<Int>):java.io.InputStream =
                (ro.radioiot.propagation.terrain.FieldSurvey.header+"\n"+cells.mapIndexed { i,index ->
                    val p=calibrationGrid.point(index)
                    "170000000000${i},SDR,DIRECT_RF,${p.latitudeDeg},${p.longitudeDeg},439000000,-96,8,true"
                }.joinToString("\n")).byteInputStream()
            val preview=FieldExchange(calibrationScenario).calibrate(calibrationCsv(usable.take(5)),calibrationCsv(usable.drop(5).take(5)))
            check(preview.result.accepted && preview.result.offsetDb==4.0 && preview.result.after.mae==0.0)
            check(preview.corrected?.get(usable[0])==-96.0 && calibrationScenario.measurements.values[usable[0]]==10.0)
            out.putString("calibration","CALIBRATION_PASS")

            val b = a.copy(link=boosted,measurements=requireNotNull(plotB.measurements),summary=plotB.text)
            val catalogLink = link+("txGainDbi" to "7.2")
            val catalogParams = direction+("downTxCatalog" to "21")
            val catalogPlot = simulate(region,catalogLink,catalogParams,true){ _,_-> }
            check(catalogPlot.text.contains("X50"))
            val catalogData = requireNotNull(catalogPlot.measurements)
            val index = catalogData.values.indexOfFirst { it!=null }
            check(abs(catalogData.values[index]!!-a.measurements.values[index]!!-7.2)<0.001)
            val catalogProject = a.copy(link=catalogLink,params=catalogParams,measurements=catalogData,summary=catalogPlot.text)
            val savedModel = projects.save("Diamond",catalogProject)
            val copiedModel = projects.importCopy(projects.export(savedModel).inputStream())
            check(projects.load(copiedModel).scenario==catalogProject)
            projects.delete(savedModel)
            projects.delete(copiedModel)
            check(runCatching {
                simulate(region,catalogLink+("frequencyHz" to "145000000"),catalogParams,true){ _,_-> }
            }.isFailure)
            out.putString("catalog","CATALOG_PASS")
            val idA = projects.save("A",a)
            val idB = projects.save("B",b)
            val reopened = Projects(projectsDir)
            check(reopened.ids().toSet()==setOf(idA,idB))
            val restored = reopened.load(idA).scenario
            check(restored==a)
            val batchA=recalculateProject(reopened.load(idA),region,{ error("No bundled reads expected") }) { _,_-> }
            val batchB=recalculateProject(reopened.load(idB),region,{ error("No bundled reads expected") }) { _,_-> }
            check(batchA.scenario.measurements==a.measurements && batchB.scenario.measurements==b.measurements)
            check(runCatching { recalculateProject(reopened.load(idA),null,{ error("Unknown synthetic terrain") }) { _,_-> } }.isFailure)
            val overlapLayer = OverlapLayer(listOf(batchA,batchB))
            check(overlapLayer.result.count.count { it>=0 }==8)
            check(overlapLayer.inspect(.3f,.3f).contains("decalaj"))
            out.putString("overlap","OVERLAP_PASS")
            val delta = compareProjects(restored,reopened.load(idB).scenario)
            check("+10.00 dB" in delta && "8 celule valide" in delta)
            check("HGT" in compareProjects(a,b.copy(terrain=emptyMap())))
            check("Grile diferite" in compareProjects(a,b.copy(params=direction+("step" to "500"))))
            check("sens" in compareProjects(a,b.copy(params=direction+("direction" to "up"))))
            val backup=projects.export(idA)
            val copy=reopened.importCopy(backup.inputStream())
            val imported=projects.load(copy)
            check(imported.imported && imported.id!=idA && imported.scenario==a)
            val envelope=org.json.JSONObject(backup.decodeToString())
            val payload=org.json.JSONObject(envelope.getString("project"))
            val broken=envelope.put("sha256","wrong").toString().toByteArray()
            val future=encodeBackup(payload.put("schemaVersion",2).toString())
            val invalid=encodeBackup(payload.put("schemaVersion",1).put("unit","MHz").toString())
            for (bad in listOf(broken,future,invalid,backup.copyOf(100),"[[[[[[]]]]]]".toByteArray())) {
                check(runCatching { reopened.importCopy(bad.inputStream()) }.isFailure)
            }
            check(reopened.ids().size==3)
            reopened.delete(copy)
            var painted=false
            compareProjects(a,b) { deltas ->
                val diff=Difference(a,b,deltas)
                check(diff.image.getPixel(400,80)==0xff2bd4b2.toInt())
                check(diff.image.getPixel(400,400)==0)
                check("+10.00 dB" in diff.inspect(0.5f,0.1f))
                painted=true
            }
            check(painted)
            compareProjects(b,a) { deltas ->
                check(Difference(b,a,deltas).image.getPixel(400,80)==0xffde497a.toInt())
            }
            compareProjects(a,a) { deltas ->
                check(Difference(a,a,deltas).image.getPixel(400,80)==0xffedf2fa.toInt())
            }
            compareProjects(a,b.copy(terrain=emptyMap())) { error("Incompatible terrain") }
            out.putString("transfer","TRANSFER_DIFF_PASS")
            reopened.delete(idA)
            check(projects.ids()==listOf(idB))
            val real = context.assets.open("dobrogea-v1.zip").use { input ->
                Dobrogea.install(input,targetContext.cacheDir,db){ _,_-> }
            }
            check(real.hashes==Dobrogea.hashes && real.sourceLabel()==Dobrogea.LABEL)
            check(real.elevation(GeoPoint(44.5,28.5)).elevationM==66.0)
            check(real.elevation(GeoPoint(44.75,28.2)).elevationM?.let { abs(it-77.0)<0.001 }==true)
            check(real.elevation(GeoPoint(43.5,29.5)).elevationM==null)
            val sample = link+mapOf("txLat" to "44.5","txLon" to "27.95","rxLat" to "44.5","rxLon" to "28.05")
            check(terrainLink(real,sample,params).contains("EGM2008"))
            check(runCatching {
                Dobrogea.install(byteArrayOf(1,2).inputStream(),targetContext.cacheDir,db){ _,_-> }
            }.isFailure)
            check(db.restore()?.hashes==Dobrogea.hashes)
            val extended = context.assets.open("muntenia/muntenia-v1.zip").use { input ->
                Muntenia.install(input,targetContext.cacheDir,db){ _,_-> }
            }
            check(extended.hashes == Dobrogea.hashes + Muntenia.hashes)
            check(extended.elevation(GeoPoint(44.5,26.5)).elevationM == 69.0)
            check(extended.sourceLabel().contains("EGM2008"))
            check(db.restore()?.hashes == extended.hashes)
            out.putString("muntenia","MUNTENIA_PASS")
            val full = context.assets.open("moldova/moldova-v1.zip").use { input ->
                Moldova.install(input,targetContext.cacheDir,db){ _,_-> }
            }
            check(full.hashes == extended.hashes + Moldova.hashes)
            check(full.elevation(GeoPoint(47.5,27.5)).elevationM == 66.0)
            check(db.restore()?.hashes == full.hashes)
            out.putString("moldova","MOLDOVA_PASS")
            val central = context.assets.open("ardeal/ardeal-v1.zip").use { input ->
                Ardeal.install(input,targetContext.cacheDir,db){ _,_-> }
            }
            check(central.hashes == full.hashes + Ardeal.hashes)
            check(central.elevation(GeoPoint(46.5,23.5)).elevationM == 811.0)
            check(db.restore()?.hashes == central.hashes && central.capacity == 64)
            out.putString("ardeal","ARDEAL_PASS")
            val national = context.assets.open("extension/romania-ext-v1.zip").use { input ->
                RomaniaExtension.install(input,targetContext.cacheDir,db){ _,_-> }
            }
            check(national.hashes == central.hashes + RomaniaExtension.hashes)
            check(national.elevation(GeoPoint(45.5,21.5)).elevationM == 143.0)
            check(db.restore()?.hashes == national.hashes && national.hashes.size==49)
            out.putString("national","NATIONAL_PASS")
            val activated=ReliefPack.activate(setOf(ReliefPack.DOBROGEA),db,
                { name -> targetContext.assets.open("dem/$name") }) { _,_-> }
            check(activated.hashes==national.hashes && db.restore()?.hashes==national.hashes)
            check(runCatching { ReliefPack.activate(setOf(ReliefPack.MUNTENIA),db,
                { byteArrayOf(1,2).inputStream() }) { _,_-> } }.isFailure)
            check(db.restore()?.hashes==national.hashes)
            out.putString("embedded","EMBEDDED_RELIEF_PASS")

            val regional = targetContext.assets.open("dobrogea-osm.geojson").use { LocalMap.read(it) }
            check(regional.description.startsWith("607 repere • 2118 linii"))
            check(regional.search(" CONSTANTA ").first().second=="Constanța")
            check(regional.search("navodari").first().second=="Năvodari")
            check(regional.search("zzzzzz").isEmpty())
            out.putString("search","SEARCH_PASS")
            val town = sample + mapOf("txLat" to "44.17672","txLon" to "28.65076")
            val plain = simulate(real,town,grid,true){ _,_-> }
            val buildings = targetContext.assets.open("constanta-buildings.geojson").use { LocalMap.read(it) }
            check(buildings.polygonCount==1359)
            check(buildings.clutter.all { it.classified && !it.forest && it.top==null })
            val rooftopJson = """{"type":"FeatureCollection","attribution":"Date sintetice","features":[{"type":"Feature","properties":{"building":"apartments","base_m":36,"height":"32 m","top_m":68},"geometry":{"type":"Polygon","coordinates":[[[28.65,44.17],[28.651,44.17],[28.651,44.171],[28.65,44.171],[28.65,44.17]]]}}]}"""
            val rooftop = LocalMap.read(rooftopJson.byteInputStream())
            val detected = ro.radioiot.propagation.core.SiteHeight.buildings(GeoPoint(44.1705,28.6505),rooftop.clutter).single()
            check(detected.heightM==32.0 && detected.base==36.0 && detected.top==68.0)
            val roof = ro.radioiot.propagation.core.SiteHeight.Roof(36.0,32.0,3.0,68.0)
            check(roof.modelAglM==3.0 && roof.amslM==71.0)

            val woodJson = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"natural":"wood","base_m":10,"top_m":25},"geometry":{"type":"Polygon","coordinates":[[[0,0],[1,0],[1,1],[0,0]]]}}]}"""
            val wood = LocalMap.read(woodJson.byteInputStream()).clutter.single()
            check(wood.forest && wood.classified && wood.base==10.0 && wood.top==25.0)
            // Explicit GIS elevations; illustrative synthetic facade only.
            run {
                val reflection=ro.radioiot.propagation.core.Reflection
                val scale=180/(kotlin.math.PI*ro.radioiot.propagation.core.Radio.radius)
                fun rp(x:Double,y:Double)=GeoPoint(y*scale,x*scale)
                fun rpJson(x:Double,y:Double)="[${x*scale},${y*scale}]"
                val coords=listOf(rpJson(-20.0,-20.0),rpJson(100.0,-20.0),rpJson(100.0,0.0),rpJson(-20.0,0.0),rpJson(-20.0,-20.0)).joinToString(",")
                val json="""{"type":"FeatureCollection","attribution":"Date sintetice","features":[{"type":"Feature","properties":{"building":"yes","base_m":0,"top_m":40},"geometry":{"type":"Polygon","coordinates":[[$coords]]}}]}"""
                val walls=LocalMap.read(json.byteInputStream())
                val scene=reflection.scan(rp(0.0,30.0),rp(80.0,30.0),10.0,20.0,walls.clutter)
                val ray=scene.candidates.single { abs(it.bounce.latitudeDeg)<1e-10 }
                check(ray.obstruction==ro.radioiot.propagation.core.Reflection.Obstruction.NONE_REPORTED)
                val radio=ReflectionRadio(433000000,30.0,0.0,1,6.0,null,null)
                check(abs(requireNotNull(radio.level(ray))-(24-ro.radioiot.propagation.core.Radio.fspl(433000000,ray.geometry.pathM)))<1e-8)
                check(reflectionReport(ray,scene,radio).contains("dBm (condițional)"))
                check(radio.level(ray.copy(obstruction=ro.radioiot.propagation.core.Reflection.Obstruction.UNKNOWN_HEIGHT))==null)
                check(radio.level(ray.copy(geometry=ray.geometry.copy(edgeClearanceM=.01)))==null)
                val noTop=LocalMap.read(json.replace(",\"top_m\":40","").byteInputStream())
                check(reflection.scan(rp(0.0,30.0),rp(80.0,30.0),10.0,20.0,noTop.clutter).candidates.isEmpty())
            }
            out.putString("reflection","REFLECTION_PASS")
            run {
                val model=ro.radioiot.propagation.core.DoubleReflection
                val scale=180/(kotlin.math.PI*ro.radioiot.propagation.core.Radio.radius)
                fun pos(x:Double,y:Double)=GeoPoint(y*scale,x*scale)
                fun block(y:Double)=ro.radioiot.propagation.core.Obstacle(listOf(listOf(pos(-20.0,y),pos(140.0,y),
                    pos(140.0,y+20),pos(-20.0,y+20),pos(-20.0,y))),false,0.0,45.0)
                val scene=model.scan(pos(0.0,30.0),pos(120.0,30.0),10.0,22.0,listOf(block(-20.0),block(60.0)),300.0)
                val ray=scene.candidates.single { abs(it.bounce1.latitudeDeg)<1e-10 && abs(it.bounce2.latitudeDeg-60*scale)<1e-10 }
                check(abs(ray.geometry.pathM-170.1293625450939)<1e-6)
                check(ray.obstruction==ro.radioiot.propagation.core.Reflection.Obstruction.NONE_REPORTED)
                val radio=DoubleRadio(433000000,2,null,null,ro.radioiot.propagation.core.DoubleReflection.Material(4.0,0.0),
                    ro.radioiot.propagation.core.DoubleReflection.Material(5.0,.03),30.0,0.0)
                check(abs(radio.loss(ray)!!-12.708377564658715)<1e-6)
                check(radio.level(ray,null)==null)
                val probe=ro.radioiot.propagation.terrain.UrbanDtm.Screen(10.0,20,0)
                val clear=DoubleTerrain("Synthetic",listOf(probe,probe,probe))
                check(radio.level(ray,clear)!=null)
                check(radio.level(ray,clear.copy(legs=listOf(probe,probe.copy(minimumM=null,missing=1),probe)))==null)
                check(radio.level(ray.copy(legs=listOf(ro.radioiot.propagation.core.Reflection.Obstruction.VOLUME,
                    ro.radioiot.propagation.core.Reflection.Obstruction.NONE_REPORTED,ro.radioiot.propagation.core.Reflection.Obstruction.NONE_REPORTED)),clear)==null)
                check(doubleReport(ray,scene,radio,clear).contains("dBm (condițional)"))
                val axis=ro.radioiot.propagation.core.PolarizedReflection.Axis(0.0,90.0)
                val vr=radio.copy(mode=4,txAxis=axis,rxAxis=axis)
                check(modeledRays(scene,vr,emptyMap()).isEmpty())
                val eligible=modeledRays(scene,vr,scene.candidates.associateWith{clear})
                check(eligible.size>=2)
                check(modeledRays(scene,vr,scene.candidates.associateWith{clear.copy(legs=listOf(probe,probe.copy(missing=1),probe))}).isEmpty())
                check(ro.radioiot.propagation.core.CoherentRays.calculate(vr.hz,eligible)!=null)

            }
            out.putString("doubleReflection","DOUBLE_REFLECTION_PASS")
            run {
                val m=ro.radioiot.propagation.core.DoubleReflection
                fun xy(x:Double,y:Double)=ro.radioiot.propagation.core.Reflection.XY(x,y)
                val a=ro.radioiot.propagation.core.Reflection.Wall(xy(-20.0,0.0),xy(140.0,0.0),0.0,45.0)
                val b=ro.radioiot.propagation.core.Reflection.Wall(xy(100.0,-20.0),xy(100.0,100.0),0.0,45.0)
                val g=requireNotNull(m.geometry(xy(0.0,30.0),xy(20.0,60.0),10.0,22.0,a,b))
                val v=ro.radioiot.propagation.core.PolarizedReflection.Axis(0.0,90.0)
                val x=g.vectorTransfer(433000000,ro.radioiot.propagation.core.DoubleReflection.Material(4.0,0.0),
                    ro.radioiot.propagation.core.DoubleReflection.Material(5.0,.03),v,v)!!
                check(abs(x.transfer.re-.25650698060198257)<1e-9)
                check(abs(x.transfer.im+.03115177820363489)<1e-9)
                check(abs(x.lossDb!!-11.754429221538786)<1e-8)
            }
            out.putString("vectorReflection","VECTOR_REFLECTION_PASS")
            run {
                val model=ro.radioiot.propagation.core.CoherentRays
                val a=ro.radioiot.propagation.core.CoherentRays.Ray(170.1293625450939,ro.radioiot.propagation.core.PolarizedReflection.Complex(.25650698060198257,-.03115177820363489))
                val b=ro.radioiot.propagation.core.CoherentRays.Ray(171.0,ro.radioiot.propagation.core.PolarizedReflection.Complex(.13,.04))
                val r=model.calculate(433000000,listOf(a,b))!!
                check(abs(r.nominalGainDb!!+79.35887904055205)<1e-9)
                check(abs(r.incoherentGainDb+80.4949523041742)<1e-9)
                check(abs(r.rmsDelayNs-1.1935623184193387)<1e-9)
                check(r.nominalIfPrecise(null)==null && r.nominalIfPrecise(r.wavelengthM/8)==null)
            }
            out.putString("coherentRays","COHERENT_RAYS_PASS")
            // Cross-language fixture generated by the desktop GDAL crop tool.
            run {
                val encoded=context.assets.open("urban-dtm-synthetic.b64").use { it.readBytes() }
                val packet=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT)
                val file=java.io.File(targetContext.cacheDir,"dtm-test-"+System.nanoTime())
                val db=UrbanDtmStore(file)
                val dtm=db.replace(packet.inputStream())
                check(dtm.cols==15 && dtm.rows==22 && dtm.datum=="Synthetic vertical datum")
                check(abs(requireNotNull(dtm.elevation(GeoPoint(44.17,28.65)).elevationM)-20.0)<1e-8)
                val a=GeoPoint(44.17,28.6498);val b=GeoPoint(44.17,28.6502)
                val good=dtm.screen(a,b,30.0,30.0)
                val bad=dtm.screen(a,b,10.0,10.0)
                check(good.minimumM!=null && good.minimumM!!>9.9 && good.missing==0)
                check(bad.minimumM!=null && bad.minimumM!!<0)
                check(dtm.screen(a,GeoPoint(44.17,28.651),30.0,30.0).minimumM==null)
                val damaged=packet.clone().apply { this[size-33]=(this[size-33].toInt() xor 1).toByte() }
                check(runCatching { db.replace(damaged.inputStream()) }.isFailure)
                check(UrbanDtmStore(file).restore()?.sha==dtm.sha)
                check(DtmRayCheck(dtm.datum,good,good).clear)
                check(!DtmRayCheck(dtm.datum,good,bad).clear)
                val mosaic=ro.radioiot.propagation.terrain.UrbanDtmMosaic(listOf(dtm),dtm.datum)
                val ring=listOf(GeoPoint(44.16995,28.649999),GeoPoint(44.16995,28.650001),GeoPoint(44.17005,28.650001),
                    GeoPoint(44.17005,28.649999),GeoPoint(44.16995,28.649999))
                val obstacle=ro.radioiot.propagation.core.Obstacle(listOf(ring),false,20.0,30.0)
                val profile=ro.radioiot.propagation.terrain.UrbanProfile.calculate(a,b,30.0,30.0,433000000,mosaic,listOf(obstacle))
                check(profile.unknownSamples==0 && profile.buildingSpans==1 && abs(profile.knifeEdgeDb!!-6.03)<.02)
                val unknown=ro.radioiot.propagation.terrain.UrbanProfile.calculate(a,b,30.0,30.0,433000000,mosaic,listOf(obstacle.copy(top=null)))
                check(unknown.unknownSamples>0 && unknown.knifeEdgeDb==null && unknown.multiEdge.lossDb==null)
                check(profile.multiEdge.hits.size==1 && abs(profile.multiEdge.lossDb!!-profile.knifeEdgeDb!!)<.001)
                val multi=ro.radioiot.propagation.core.MultiEdge.calculate(1000.0,30.0,30.0,433000000,
                    listOf(ro.radioiot.propagation.core.MultiEdge.Edge(300.0,40.0),ro.radioiot.propagation.core.MultiEdge.Edge(700.0,39.0)))
                check(multi.hits.size==2 && abs(multi.lossDb!!-26.18295817846476)<1e-8)
                runOnMainSync {
                    val chart=UrbanProfileChart(targetContext)
                    chart.model=profile
                    chart.layout(0,0,1000,500)
                    val bitmap=android.graphics.Bitmap.createBitmap(1000,500,android.graphics.Bitmap.Config.ARGB_8888)
                    chart.draw(android.graphics.Canvas(bitmap))
                    check(bitmap.getPixel(0,0)==android.graphics.Color.rgb(17,25,34))
                    bitmap.recycle()
                }
                db.clear();check(db.restore()==null)
            }
            out.putString("urbanDtm","URBAN_DTM_PASS")
            out.putString("urbanProfile","URBAN_PROFILE_PASS")
            out.putString("urbanMultiEdge","URBAN_MULTIEDGE_PASS")
            run {
                val encoded=context.assets.open("urban-dtm-synthetic.b64").use { it.readBytes() }
                val original=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT)
                fun otherDatum(packet:ByteArray):ByteArray {
                    val payload=packet.copyOf(packet.size-32)
                    val at=8+8+5*8+2 // first byte of the datum text
                    check(payload[at]=='S'.code.toByte())
                    payload[at]='T'.code.toByte()
                    return payload+java.security.MessageDigest.getInstance("SHA-256").digest(payload)
                }
                fun variant(packet:ByteArray,value:Float):ByteArray {
                    val payload=packet.copyOf(packet.size-32)
                    // Final float is the last pixel in the cross-language fixture.
                    java.nio.ByteBuffer.wrap(payload).putFloat(payload.size-4,value)
                    return payload+java.security.MessageDigest.getInstance("SHA-256").digest(payload)
                }
                val base=java.io.File(targetContext.cacheDir,"dtm-library-"+System.nanoTime())
                check(base.mkdirs());val old=java.io.File(base,"old.bin");val dir=java.io.File(base,"library")
                try {
                    UrbanDtmStore(old).replace(original.inputStream())
                    val library=UrbanDtmLibrary(dir,old)
                    library.migrateLegacy();check(!old.exists())
                    val one=library.restore();check(one.tiles.size==1 && one.damaged.isEmpty())
                    val first=one.tiles.single();check(one.mosaic(null)?.datum==first.datum)
                    library.add(original.inputStream());check(library.restore().tiles.size==1)
                    val different=library.add(otherDatum(original).inputStream())
                    val two=library.restore();check(two.tiles.size==2 && two.mosaic(null)==null)
                    check(two.mosaic(first.datum)?.tiles?.single()?.sha==first.sha)
                    check(two.mosaic(different.datum)?.tiles?.single()?.sha==different.sha)
                    val bad=original.clone().apply { this[size-33]=(this[size-33].toInt() xor 1).toByte() }
                    check(runCatching { library.add(bad.inputStream()) }.isFailure)
                    check(library.restore().tiles.size==2)
                    for(i in 1..6) library.add(variant(original,(30+i).toFloat()).inputStream())
                    check(library.restore().tiles.size==8)
                    check(runCatching { library.add(variant(original,99f).inputStream()) }.exceptionOrNull()?.message=="DTM_LIBRARY_LIMIT")
                    val broken=java.io.File(dir,different.sha+".rpldtm");broken.writeBytes(bad)
                    val restored=UrbanDtmLibrary(dir).restore()
                    check(restored.tiles.size==7 && restored.damaged==listOf(broken.name))
                    library.delete(broken.name);check(library.restore().damaged.isEmpty())
                    library.delete(first.sha+".rpldtm");check(library.restore().tiles.size==6)
                    val p=GeoPoint((first.north+first.south)/2,(first.west+first.east)/2)
                    val v=ro.radioiot.propagation.terrain.OsmViewport(.5,.5,256.0*(1 shl 17),400,300).centered(p)
                    val rect=urbanFootprint(v,first)
                    check(rect.contains(200f,150f) && rect.width()>0f && rect.height()>0f)
                    val panned=urbanFootprint(v.translated(25.0,15.0),first)
                    check(abs(panned.centerX()-rect.centerX()+25)<.01 && abs(panned.centerY()-rect.centerY()+15)<.01)
                    val bitmap=android.graphics.Bitmap.createBitmap(400,300,android.graphics.Bitmap.Config.ARGB_8888)
                    drawUrbanFootprints(android.graphics.Canvas(bitmap),v,listOf(first),first.datum,1f)
                    check(bitmap.getPixel(200,150)!=android.graphics.Color.TRANSPARENT)
                    bitmap.recycle()
                } finally { base.deleteRecursively() }
            }
            out.putString("urbanLibrary","URBAN_LIBRARY_PASS")
            run {
                val encoded=context.assets.open("urban-dtm-synthetic.b64").use { it.readBytes() }
                val packet=android.util.Base64.decode(encoded,android.util.Base64.DEFAULT)
                fun ByteArray.hex()=joinToString("") { "%02x".format(it) }
                val payload=packet.takeLast(32).toByteArray().hex()
                val sha=java.security.MessageDigest.getInstance("SHA-256").digest(packet).hex()
                val manifest="RPLDTM-MANIFEST1\n$payload\t$sha\t${packet.size}\thttps://example.test/area.rpldtm\n"
                val entry=ro.radioiot.propagation.terrain.UrbanDtmTransfer.parse(manifest.byteInputStream()).single()
                val dir=java.io.File(targetContext.cacheDir,"dtm-manifest-"+System.nanoTime())
                try {
                    val library=UrbanDtmLibrary(dir)
                    check(!library.matches(entry))
                    check(runCatching { library.add(packet.inputStream(),"0".repeat(64)) }.isFailure)
                    check(library.restore().tiles.isEmpty())
                    val installed=library.add(packet.inputStream(),entry.packageSha)
                    check(installed.sha==entry.packageSha && library.matches(entry))
                    check(runCatching { library.matches(entry.copy(fileSha="a".repeat(64))) }.exceptionOrNull()?.message=="DTM_MANIFEST_HASH")
                    check(library.restore().tiles.single().sha==payload)
                } finally { dir.deleteRecursively() }
            }
            out.putString("urbanManifest","URBAN_MANIFEST_PASS")
            run {
                val base=java.io.File(targetContext.cacheDir,"workspace-backup-"+System.nanoTime()).apply{check(mkdir())}
                try {
                    val original=java.io.File(base,"original").apply{check(mkdir())}
                    val fresh=java.io.File(base,"fresh").apply{check(mkdir())}
                    val sourceProjects=Projects(java.io.File(original,WorkspaceBackup.PROJECTS))
                    val id=sourceProjects.save("Backup test",a)
                    val sourceRegion=Regions(java.io.File(original,WorkspaceBackup.HGT)).add(
                        listOf("N00E000.hgt" to { bytes.inputStream() },"N00E001.hgt" to { bytes.inputStream() })){_,_->}
                    check(sourceRegion.hashes==a.terrain)
                    val sourceGis=GisStore(java.io.File(original,WorkspaceBackup.GIS))
                    val layer=sourceGis.replace(1){source.byteInputStream()}
                    val packet=android.util.Base64.decode(context.assets.open("urban-dtm-synthetic.b64").use{it.readBytes()},android.util.Base64.DEFAULT)
                    val tile=UrbanDtmLibrary(java.io.File(original,WorkspaceBackup.DTM)).add(packet.inputStream())
                    val buffer=java.io.ByteArrayOutputStream()
                    val exported=WorkspaceBackup(original).write(buffer)
                    check(exported==WorkspaceBackup.Summary(1,2,true,1))
                    val backup=buffer.toByteArray()
                    check(WorkspaceBackup(fresh).restore(backup.inputStream())==exported)
                    val restoredProjects=Projects(java.io.File(fresh,WorkspaceBackup.PROJECTS))
                    val copiedId=restoredProjects.ids().single()
                    val copied=restoredProjects.load(copiedId)
                    check(copied.imported && copied.name=="Backup test" && copied.scenario==a)
                    val restoredRegion=Regions(java.io.File(fresh,WorkspaceBackup.HGT)).restore()
                    check(restoredRegion?.hashes==sourceRegion.hashes)
                    check(GisStore(java.io.File(fresh,WorkspaceBackup.GIS)).restore()?.description==layer.description)
                    check(UrbanDtmLibrary(java.io.File(fresh,WorkspaceBackup.DTM)).restore().tiles.single().sha==tile.sha)
                    check(recalculateProject(copied,restoredRegion,{error("No substitute terrain")}){_,_->}.scenario.measurements==a.measurements)
                    // Conflict cannot overwrite even an identical archive.
                    check(runCatching { WorkspaceBackup(fresh).restore(backup.inputStream()) }.exceptionOrNull()?.message=="BACKUP_EXISTS")
                    check(restoredProjects.ids()==listOf(copiedId) && restoredProjects.load(copiedId).scenario==a)
                    val empty=java.io.File(base,"empty").apply{check(mkdir())}
                    val corrupt=backup.clone().apply{this[size-1]=(this[size-1].toInt() xor 1).toByte()}
                    check(runCatching{WorkspaceBackup(empty).restore(corrupt.inputStream())}.isFailure)
                    check(empty.listFiles()!!.isEmpty())
                    // Valid outer checksum cannot make a corrupt inner GIS record valid.
                    val projectBytes=sourceProjects.export(id)
                    val badGis="not a GIS store".toByteArray()
                    val raw=java.io.ByteArrayOutputStream()
                    ro.radioiot.propagation.terrain.WorkspaceArchive.write(listOf(
                        ro.radioiot.propagation.terrain.WorkspaceArchive.Source("project/$id.json",projectBytes.size.toLong()){projectBytes.inputStream()},
                        ro.radioiot.propagation.terrain.WorkspaceArchive.Source("gis/layers.bin",badGis.size.toLong()){badGis.inputStream()}
                    ),raw)
                    check(runCatching{WorkspaceBackup(empty).restore(raw.toByteArray().inputStream())}.isFailure)
                    check(empty.listFiles()!!.isEmpty())
                } finally { base.deleteRecursively() }
            }
            out.putString("workspaceBackup","WORKSPACE_BACKUP_PASS")

            val plannerSite = GeoPoint(44.17672,28.65076)
            val before = plannerMap(targetContext.assets,plannerSite,2000,1000,null,null,null,emptyMap()){ _,_-> }
            val after = plannerMap(targetContext.assets,plannerSite,2000,1000,null,null,town,grid){ _,_-> }
            check(before.height!=null && before.plot==null)
            val sector = balconySector(before.reliefImage,ro.radioiot.propagation.core.Balcony(0.0,1.0,1.0,1.0,1.5,1.0,2.5,100.0))
            check(sector.getPixel(500,500)==android.graphics.Color.BLACK)
            check(sector.getPixel(500,800)==before.reliefImage.getPixel(500,800))
            check(sector.getPixel(500,200)!=before.reliefImage.getPixel(500,200))
            check(after.plot?.measurements==plain.measurements && after.reliefImage.sameAs(before.reliefImage))
            check(before.credit.contains("OpenStreetMap"))
            // The identical APRS offline data and RF bitmap are distinct layers sharing one camera.
            val mapData=targetContext.assets.open("basemap.dat").use(MapFile::read)
            check(mapData.shapes.isNotEmpty() && mapData.labels.any { it.name=="Constanța" || it.name=="Constanta" })
            val camera=ro.radioiot.propagation.terrain.OsmViewport.fit(after.grid,640,640,1.0)
            val projected=android.graphics.Bitmap.createBitmap(640,640,android.graphics.Bitmap.Config.ARGB_8888)
            drawGridLayer(android.graphics.Canvas(projected),requireNotNull(after.plot?.image),after.grid,camera,android.graphics.Paint())
            val (px,py)=camera.screen(after.grid.origin)
            check(projected.getPixel(px.toInt(),py.toInt())==android.graphics.Color.WHITE)
            projected.recycle()
            val invalidRing = """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[0,0],[1,0],[1,1],[0,1]]]}}]}"""
            check(runCatching { LocalMap.read(invalidRing.byteInputStream()) }.isFailure)
            out.putString("planner","PLANNER_PASS")
            val streets = simulate(real,town,grid,true,regional){ _,_-> }
            check(streets.text.contains("OpenStreetMap") && streets.measurements==plain.measurements)
            check(requireNotNull(plain.image).sameAs(streets.image))
            check(requireNotNull(streets.overlay).getPixel(400,400)==android.graphics.Color.WHITE)
            val atlas = LocalMap.atlas(targetContext.assets,44.17672,28.65076,2000)
            check(atlas.second.contains("N44E028"))
            check(requireNotNull(atlas.first).search("Constanta").isNotEmpty())
            val automatic = simulate(real,town,grid,true,atlas.first){ _,_-> }
            check(automatic.measurements==plain.measurements && automatic.overlay!=null)
            check(LocalMap.atlas(targetContext.assets,0.0,0.0,2000).first==null)
            check(LocalMap.atlas(targetContext.assets,45.0,26.5,50000).second.contains("N45E027"))
            out.putString("atlas","ATLAS_PASS")
            out.putString("regional","OSM_PASS")
            out.putString("dobrogea","DOBROGEA_PASS")
            out.putString("regions","REGIONS_PASS")
            // Off-centre ridge on the northern radial.
            for (row in 593..596) {
                val k = 2*(row*1201+360)
                bytes[k] = 1
                bytes[k+1] = 44
            }
            val hill = tile()
            val reverse = grid + link.mapKeys { "up"+it.key } + mapOf(
                "upfrequencyHz" to "431400000","uptxAglM" to "2","uprxAglM" to "30",
                "uptxPowerW" to "0.01","uprxSensitivityDbm" to "-90","uppol" to "0")
            val pairFrame = plannerMap(targetContext.assets,plannerSite,2000,1000,null,null,town,reverse+("direction" to "both")){ _,_-> }
            val pairPoint = requireNotNull(pairFrame.plot?.cellPoint?.invoke(.5f,.1f))
            val pairProfiles = requireNotNull(pairFrame.profiles).invoke(pairPoint)
            check(pairProfiles.size==2 && pairProfiles.all { it.image!=null && "Minim F1" in it.text && "EIRP" in it.text })
            val pairMargins = pairProfiles.map { it.text.substringAfter("marjă ").substringBefore(" dB").toDouble() }
            val gridMin = requireNotNull(pairFrame.plot?.inspect?.invoke(.5f,.1f)).substringAfter("Minim ").substringBefore(" dB").toDouble()
            check(abs(pairMargins.minOrNull()!!-gridMin)<.02)
            out.putString("inspector","INSPECT_PASS")
            fun view(direction: String, data: Map<String,String> = reverse) =
                simulate(hill,link,data+("direction" to direction),true){ _,_-> }
            fun inspect(direction: String, data: Map<String,String> = reverse) =
                requireNotNull(view(direction,data).inspect).invoke(0.5f,0.1f).lines()
            val up = inspect("up")[1].substringAfter("marjă ").substringBefore(" dB").toDouble()
            val down = inspect("down")[1].substringAfter("marjă ").substringBefore(" dB").toDouble()
            val both = inspect("both")
            check(
                both[1].split(" ")[1].toDouble()==minOf(up,down))
            check(both[2].split(" ")[1].toDouble()==down && both[3].split(" ")[1].toDouble()==up)
            val site = GeoPoint(0.5,0.3)
            val north = Grid(site,2000,1000).point(2)
            val samples = profile(hill,north,site,23){false}
            val heights = DoubleArray(24) { requireNotNull(samples[it].elevationM) }
            val opt = TlsOptions(2.0,30.0,15.0,0.008,301.0,431.4,0,5,50.0,50.0,50.0,12)
            val expected = 10.0-requireNotNull(Itm.predict(opt,2000.0/23,heights).basicLossDb)+90.0
            check(abs(up-expected)<0.01)
            check(view("both",reverse+("uprxSensitivityDbm" to "")).image==null)
            val stronger = inspect("both",reverse+("uptxPowerW" to "1"))
            check(stronger[2]==both[2])
            check(abs(stronger[3].split(" ")[1].toDouble()-up-20.0)<0.01)
            out.putString("repeater","TWO_WAY_PASS")
            val csv = context.assets.open("azimuth.csv").bufferedReader().use { it.readText() }
            fun cut(key: String,hz: Long,angle: Int) = mapOf(
                key+"Csv" to csv,key+"Hz" to hz.toString(),key+"Angle" to angle.toString())
            val txBack = reverse+cut("downTx",439000000,180)
            val bothEnds = txBack+cut("downRx",439000000,0)+cut("returnRx",431400000,180)
            val turned = inspect("both",bothEnds)
            check(abs(turned[2].split(" ")[1].toDouble()-(down-40))<0.01)
            check(abs(turned[3].split(" ")[1].toDouble()-(up-20))<0.01)
            check(inspect("up",txBack)==inspect("up"))
            check(runCatching { view("down",txBack+("downTxHz" to "145000000")) }.exceptionOrNull()?.message=="PATTERN_BAND")
            val point = terrainLink(tile(),link,params+cut("downTx",439000000,270))
            val behind = point.substringAfter("\nRX ").substringBefore(" dBm").toDouble()
            check(abs(behind-rx+20)<0.02)
            val complete = bothEnds+("direction" to "both")
            val combined = simulate(region,link,complete,true){ _,_-> }
            val directional = a.copy(params=complete,measurements=requireNotNull(combined.measurements),summary=combined.text)
            val stored = reopened.load(projects.save("Repetor",directional)).scenario
            val exported=reopened.export(projects.save("CSV",directional))
            check(projects.load(projects.importCopy(exported.inputStream())).scenario==directional)
            check(stored.params.getValue("downTxCsv")==csv && stored.params.getValue("returnRxAngle")=="180")
            check(simulate(region,stored.link,stored.params,true){ _,_-> }.measurements==combined.measurements)
            out.putString("projects","PROJECTS_PASS")
            out.putString("pattern","PATTERN_PASS")
            bytes[2*(600*1201+360)] = (-128).toByte()
            check(terrainLink(tile(),link,params).startsWith("Relief lipsă"))
            check(simulate(tile(),link,grid,true){ _,_-> }.text.contains("0 estimări"))
            out.putString("link","LINK_PASS")
            val hf = context.assets.open("synthetic-hf.out").use { ro.radioiot.propagation.core.HfReader.read(it) }
            check(hf.bands.single().hours.size==24 && hf.bands.single().hours.last().snr==12)
            val secondBand = hf.bands.single().copy(mhz=21.0,hours=hf.bands.single().hours.map {
                it.copy(snr=-5,reliability=if (it.utc==24) 0.95 else 0.0)
            })
            val chartResult = run {
                var passed = false
                runOnMainSync {
                    var label = ""
                    var selectedHour = 0
                    val chart = HfChart(targetContext,hf.bands.single()) { hour,text ->
                        selectedHour = hour
                        label = text
                    }
                    chart.layout(0,0,1000,500)
                    val surface = android.graphics.Bitmap.createBitmap(1000,500,android.graphics.Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(surface)
                    val colors = IntArray(1000*500)
                    val key = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    repeat(25) { chart.onKeyDown(key,android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,key)) }
                    val modes = (0..2).map { mode ->
                        chart.show(hf.bands.single(),mode)
                        chart.draw(canvas)
                        surface.getPixels(colors,0,1000,0,0,1000,500)
                        colors.contentHashCode()
                    }
                    passed = selectedHour==24 && modes.distinct().size==3 && label.startsWith("24 UTC") && label.contains("12 dB")
                    fun renderComparison(mode: Int, other: ro.radioiot.propagation.core.HfBand): Int {
                        chart.show(hf.bands.single(),mode,other)
                        chart.draw(canvas)
                        surface.getPixels(colors,0,1000,0,0,1000,500)
                        return colors.contentHashCode()
                    }
                    passed = passed && renderComparison(0,secondBand)!=modes[0] &&
                        label.contains("+70 pp") && label.contains("-17 dB") &&
                        renderComparison(1,secondBand)!=modes[1] &&
                        renderComparison(2,secondBand)==modes[2] &&
                        renderComparison(0,hf.bands.single())==modes[0]
                    surface.recycle()
                }
                passed
            }
            check(chartResult)
            val comparison = hf.copy(bands=hf.bands+secondBand)
            check(comparison.compareAt(1,HfOrder.REL).first().bandIndex==0)
            check(comparison.compareAt(24,HfOrder.REL).first().bandIndex==1)
            check(comparison.compareAt(24,HfOrder.SNR).first().bandIndex==0)
            out.putString("hfcompare","HF_COMPARE_PASS")
            out.putString("chart","HF_CHART_PASS")
            out.putString("hf","HF_IMPORT_PASS")
            val localTrace=ro.radioiot.propagation.core.IonoTraceReader.read(
                "RPLIONO1\nSOURCE\tSynthetic test only\nUTC\t2026-01-01T12:00:00Z\nfrequency_mhz,virtual_height_km\n5,300\n".byteInputStream())
            val localModes=ro.radioiot.propagation.core.HfLocal.modes(1000.0,localTrace.samples,2)
            check(abs(localModes[0].maximum!!.obliqueMHz-9.2767811013423)<1e-9)
            check(abs(localModes[0].maximum!!.elevationDeg-28.11763199784485)<1e-9)
            check(ro.radioiot.propagation.core.HfLocal.modes(1000.0,localTrace.samples,2,30.0)[0].maximum==null)
            check(runCatching { ro.radioiot.propagation.core.IonoTraceReader.read("invalid".byteInputStream()) }.isFailure)
            out.putString("hflocal","HF_LOCAL_PASS")
            val timeSeries=ro.radioiot.propagation.core.IonoSeriesReader.read(
                "RPLIONOTIME1\nSOURCE\tSynthetic station\nLICENCE\tSynthetic test only\nDAY\t2026-01-01\nutc,frequency_mhz,virtual_height_km\n2026-01-01T00:00:00Z,5,300\n2026-01-01T12:15:00Z,6,350\n".byteInputStream())
            val evolution=ro.radioiot.propagation.core.HfSeries.calculate(timeSeries,1000.0,0.0)
            check(evolution.epochs.size==2 && evolution.sha256.length==64)
            check(kotlin.math.abs(evolution.epochs.first().modes.first().maximum!!.obliqueMHz-9.2767811013423)<1e-10)
            runOnMainSync {
                val chart=HfSeriesChart(targetContext)
                chart.layout(0,0,800,400)
                val bmp=android.graphics.Bitmap.createBitmap(800,400,android.graphics.Bitmap.Config.ARGB_8888)
                chart.show(evolution,1);chart.draw(android.graphics.Canvas(bmp))
                bmp.recycle()
            }
            out.putString("hfseries","HF_SERIES_PASS")
            val located=ro.radioiot.propagation.core.IonoSeriesReader.read(
                "RPLIONOTIME2\nSOURCE\tSynthetic station\nLICENCE\tSynthetic test only\nDAY\t2026-01-01\nSTATION\t0,2\nutc,frequency_mhz,virtual_height_km\n2026-01-01T00:00:00Z,5,300\n".byteInputStream())
            val geographical=ro.radioiot.propagation.core.HfSeries.calculateForPath(located,GeoPoint(0.0,0.0),GeoPoint(0.0,4.0),100.0,0.0)
            check(abs(geographical.distanceKm-444.7803209341316)<1e-8)
            check(geographical.assessment!!.modes[0].withinRadius && !geographical.assessment!!.modes[1].withinRadius)
            check(geographical.epochs.first().modes[0].maximum!=null && geographical.epochs.first().modes[1].maximum==null)
            out.putString("hfPath","HF_PATH_PASS")
            val scaled=ro.radioiot.propagation.core.ScaledF2Reader.read(
                "RPLHFSCALED1\nSOURCE\tSynthetic station\nLICENCE\tSynthetic only\nDAY\t2026-01-01\nSTATION\t44,28\nutc,fof2_mhz,m3000f2,quality\n2026-01-01T00:00:00Z,5.2,2.85,manual\n2026-01-01T06:00:00Z,4.1,,auto\n".byteInputStream())
            check(scaled.rows.size==2 && abs(scaled.rows[0].muf3000MHz!!-14.82)<1e-10 && scaled.rows[1].muf3000MHz==null)
            out.putString("hfScaled","HF_SCALED_PASS")
            checkRecreation()
            out.putString("state","RECREATE_PASS")
            checkHost();out.putString("host","HOST_PASS")
            out.putString("coverage",checkCoverage())
            checkCalculationErrors();out.putString("failure","FAILURE_PASS")
            finish(-1,out)
        } catch (e: Throwable) {
            out.putString("error",e.stackTraceToString())
            finish(0,out)
        }
    }
}
