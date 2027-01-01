package ro.radioiot.propagationlab

import android.util.AtomicFile
import ro.radioiot.propagation.terrain.Regions
import ro.radioiot.propagation.terrain.WorkspaceArchive
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.concurrent.CancellationException

/**
 * Back up saved ITM projects, active HGT collection, imported GIS batch and the
 * offline urban DTM library. No preferences, credentials, cache or network.
 * Existing store parsers revalidate every record before a restore publishes it.
 */
internal class WorkspaceBackup(private val root:File) {
    companion object {
        const val PROJECTS="rpl_projects_v1"
        const val HGT="rpl_regions_v1"
        const val GIS="rpl_gis_v1.bin"
        const val DTM="rpl_urban_dtm_v2"
        const val LEGACY_DTM="rpl_urban_dtm_v1.bin"
    }
    data class Summary(val projects:Int,val hgt:Int,val gis:Boolean,val dtm:Int) {
        override fun toString()="$projects proiecte • $hgt dale HGT • ${if(gis) "1 lot GIS" else "0 loturi GIS"} • $dtm zone DTM"
    }
    private fun summary(keys:List<String>):Summary {
        val kinds=keys.map(WorkspaceArchive::kindOf)
        return Summary(kinds.count{it==WorkspaceArchive.Kind.PROJECT},kinds.count{it==WorkspaceArchive.Kind.HGT},
            WorkspaceArchive.Kind.GIS in kinds,kinds.count{it==WorkspaceArchive.Kind.DTM})
    }
    private fun checkCancel(cancel:()->Boolean) { if(cancel() || Thread.currentThread().isInterrupted) throw CancellationException() }
    private fun space():File {
        check(root.isDirectory || root.mkdirs())
        return Files.createTempDirectory(root.toPath(),"rpl-backup-").toFile()
    }
    private fun atomicExists(file:File)=file.exists() || File(file.path+".bak").exists() || File(file.path+".new").exists()

    fun write(output:OutputStream,cancel:()->Boolean={false},progress:(String)->Unit={}):Summary {
        val temp=space()
        try {
            val sources=mutableListOf<WorkspaceArchive.Source>()
            fun source(key:String,file:File,open:()->InputStream={file.inputStream()}) {
                require(file.isFile && !Files.isSymbolicLink(file.toPath()))
                sources+=WorkspaceArchive.Source(key,file.length(),open)
            }
            val projects=Projects(File(root,PROJECTS))
            progress("Se verifică proiectele salvate…")
            for(id in projects.ids()) {
                checkCancel(cancel)
                validateTransfer(projects.load(id))
                val snapshot=File(temp,"$id.json").apply { writeBytes(projects.export(id)) }
                source("project/$id.json",snapshot)
            }
            progress("Se verifică dalele HGT…")
            val terrain=File(root,HGT)
            Regions(terrain).restore()?.hashes?.forEach { (name,sha) ->
                checkCancel(cancel)
                source("hgt/$name",File(terrain,"$sha.bin"))
            }
            progress("Se verifică datele GIS și DTM…")
            val gis=File(root,GIS)
            if(GisStore(gis).restore()!=null) source("gis/layers.bin",gis){AtomicFile(gis).openRead()}
            else require(!atomicExists(gis)) { "BACKUP_DAMAGED" }
            val dtm=File(root,DTM)
            val library=UrbanDtmLibrary(dtm,File(root,LEGACY_DTM))
            require(!atomicExists(File(root,LEGACY_DTM))) { "BACKUP_LEGACY" }
            val state=library.restore()
            require(state.damaged.isEmpty()) { "BACKUP_DAMAGED" }
            for(tile in state.tiles) {
                checkCancel(cancel)
                val file=File(dtm,tile.sha+".rpldtm")
                source("dtm/${file.name}",file){AtomicFile(file).openRead()}
            }
            progress("Se scrie copia verificabilă…")
            WorkspaceArchive.write(sources,output,cancel)
            return summary(sources.map{it.key})
        } finally { temp.deleteRecursively() }
    }

    private fun emptyDestination(target:File,dir:Boolean):Boolean =
        !Files.isSymbolicLink(target.toPath()) && if(dir) !target.exists() ||
            target.isDirectory && target.listFiles()?.isEmpty()==true
        else !atomicExists(target)

    /** Restore only into empty destinations. No existing collection is replaced.
     * Each category publishes via same-filesystem atomic rename after all parsing
     * succeeds. On an ordinary publication failure move published categories back.
     * A process/power loss during the short multi-category publication may leave
     * a valid subset; the source archive remains unchanged for recovery.
     */
    fun restore(input:InputStream,cancel:()->Boolean={false},progress:(String)->Unit={}):Summary {
        val stage=space()
        try {
            progress("Se verifică structura și SHA-256 ale copiei…")
            val raw=File(stage,"records").apply{check(mkdir())}
            val records=WorkspaceArchive.read(input,raw,cancel)
            val prepared=File(stage,"prepared").apply{check(mkdir())}
            val byKind=records.groupBy{it.kind}
            data class Publication(val from:File,val to:File,val directory:Boolean)
            val publish=mutableListOf<Publication>()
            fun plan(name:String,dir:Boolean):File {
                val dest=File(root,name)
                require(emptyDestination(dest,dir)) { "BACKUP_EXISTS" }
                val from=File(prepared,name)
                publish+=Publication(from,dest,dir)
                return from
            }
            val projectRecords=byKind[WorkspaceArchive.Kind.PROJECT].orEmpty()
            val hgtRecords=byKind[WorkspaceArchive.Kind.HGT].orEmpty()
            val gisRecords=byKind[WorkspaceArchive.Kind.GIS].orEmpty()
            val dtmRecords=byKind[WorkspaceArchive.Kind.DTM].orEmpty()
            // Preflight every affected destination before writing staged stores.
            val projectPath=if(projectRecords.isNotEmpty()) plan(PROJECTS,true) else null
            val hgtPath=if(hgtRecords.isNotEmpty()) plan(HGT,true) else null
            val gisPath=if(gisRecords.isNotEmpty()) plan(GIS,false) else null
            val dtmPath=if(dtmRecords.isNotEmpty()) plan(DTM,true).also {
                require(!atomicExists(File(root,LEGACY_DTM))) { "BACKUP_EXISTS" }
            } else null
            if(projectPath!=null) {
                progress("Se validează proiectele ITM…")
                val projects=Projects(projectPath)
                for(record in projectRecords) {
                    checkCancel(cancel)
                    record.file.inputStream().use { projects.importCopy(it) }
                    check(record.file.delete())
                }
                check(projects.ids().size==projectRecords.size)
            }
            if(hgtPath!=null) {
                progress("Se revalidează colecția HGT…")
                val region=Regions(hgtPath).add(hgtRecords.map { record ->
                    record.name to { record.file.inputStream() }
                }) { _,_->checkCancel(cancel) }
                require(region.hashes.keys==hgtRecords.map{it.name}.toSet())
                hgtRecords.forEach { check(it.file.delete()) }
            }
            if(gisPath!=null) {
                progress("Se validează lotul GIS…")
                checkCancel(cancel)
                Files.move(gisRecords.single().file.toPath(),gisPath.toPath(),ATOMIC_MOVE)
                require(GisStore(gisPath).restore()!=null)
            }
            if(dtmPath!=null) {
                progress("Se validează toate zonele DTM…")
                val library=UrbanDtmLibrary(dtmPath)
                for(record in dtmRecords) {
                    checkCancel(cancel)
                    record.file.inputStream().use { library.add(it,record.name.removeSuffix(".rpldtm")) }
                    check(record.file.delete())
                }
                val loaded=library.restore()
                require(loaded.damaged.isEmpty() && loaded.tiles.size==dtmRecords.size)
            }
            checkCancel(cancel)
            // Serialized storage executor is the only writer in the application.
            // Still recheck all destinations before publishing (no replace).
            require(publish.all { emptyDestination(it.to,it.directory) }) { "BACKUP_EXISTS" }
            progress("Se instalează categoriile validate…")
            val done=mutableListOf<Publication>()
            try {
                for(p in publish) {
                    require(emptyDestination(p.to,p.directory)) { "BACKUP_EXISTS" }
                    if(p.directory && p.to.exists()) check(p.to.delete())
                    Files.move(p.from.toPath(),p.to.toPath(),ATOMIC_MOVE)
                    done+=p
                }
            } catch(e:Exception) {
                var rollbackOk=true
                for(p in done.asReversed()) {
                    try { Files.move(p.to.toPath(),p.from.toPath(),ATOMIC_MOVE) }
                    catch(_:Exception) { rollbackOk=false }
                }
                if(!rollbackOk) throw IOException("BACKUP_PARTIAL",e)
                throw e
            }
            return summary(records.map{it.key})
        } finally { stage.deleteRecursively() }
    }
}
