package ro.radioiot.propagation.terrain

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.math.floor
import ro.radioiot.propagation.api.*

class Region internal constructor(val tiles: List<Hgt>, val hashes: Map<String,String>,
                                  internal val sea: Set<Pair<Int,Int>> = emptySet()) : Relief {
    private val byCell = tiles.associateBy { it.south to it.west }
    override val side = tiles.map { it.side }.distinct().single()
    override val name = tiles.joinToString { it.name }
    val capacity get() = Regions.capacity(side)
    val bytes get() = tiles.size*side*side*2L

    private class Cell(val tile: Hgt?, val eastSea: Boolean, val southSea: Boolean, val cornerSea: Boolean)
    private val cells = arrayOfNulls<Cell>(180*360).also { all ->
        for ((y,x) in byCell.keys+sea) all[(y+90)*360+x+180] =
            Cell(byCell[y to x],(y to x+1) in sea,(y-1 to x) in sea,(y-1 to x+1) in sea)
    }
    override fun height(latitudeDeg: Double, longitudeDeg: Double): Double {
        val lat = floor(latitudeDeg)
        val lon = floor(longitudeDeg)
        // Exactly on a border another tile may answer.
        if (lat!=latitudeDeg && lon!=longitudeDeg && lat>=-90 && lat<90 && lon>=-180 && lon<180) {
            val cell = cells[(lat.toInt()+90)*360+lon.toInt()+180] ?: return Double.NaN
            return if (cell.tile==null) 0.0 else cell.tile.height(latitudeDeg,longitudeDeg,cell.eastSea,cell.southSea,cell.cornerSea)
        }
        return elevation(GeoPoint(latitudeDeg,longitudeDeg)).elevationM ?: Double.NaN
    }

    override fun elevation(point: GeoPoint): ElevationSample {
        val lat = floor(point.latitudeDeg).toInt()
        val lon = floor(point.longitudeDeg).toInt()
        fun at(y: Int,x: Int) = byCell[y to if (x==180) -180 else if (x == -181) 179 else x]
        val onLat = point.latitudeDeg==lat.toDouble()
        val onLon = point.longitudeDeg==lon.toDouble()
        val tile = at(lat,lon)
            ?: (if (onLon) at(lat,lon-1) else null)
            ?: (if (onLat) at(lat-1,lon) else null)
            ?: (if (onLat && onLon) at(lat-1,lon-1) else null)
        return tile?.elevation(point,(tile.south to tile.west+1) in sea,(tile.south-1 to tile.west) in sea,
            (tile.south-1 to tile.west+1) in sea) ?: if ((lat to lon) in sea) ElevationSample(0.0,"unknown","SEA") else ElevationSample(null,"unknown","NO_DATA")
    }
}

class Regions(private val root: File) {
    companion object {
        const val MAX_TILES = 64
        fun capacity(side: Int): Int {
            require(side==1201 || side==3601)
            return minOf(MAX_TILES,(LIMIT/(side.toLong()*side*2)).toInt())
        }
        const val LIMIT = 256L*1024*1024
        private val hashPattern = Regex("[0-9a-f]{64}")
    }
    private val index = File(root,"active.txt")
    private fun blob(hash: String) = File(root,"$hash.bin")
    private fun entries(): Map<String,String> {
        if (!index.exists()) return emptyMap()
        require(index.length()<=MAX_TILES*78L)
        val lines = index.readLines()
        require(lines.size<=MAX_TILES)
        return lines.associate { line ->
            val (name,hash) = line.split(' ')
            Hgt.bounds(name)
            require(hashPattern.matches(hash))
            name to hash
        }.also { require(it.size==lines.size) }
    }

    private fun digest(input: InputStream, output: OutputStream? = null): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        var size = 0
        while (true) {
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            val n = input.read(buf)
            if (n<0) break
            size+=n
            require(n>0 && size<=3601*3601*2)
            sha.update(buf,0,n)
            output?.write(buf,0,n)
        }
        require(size==1201*1201*2 || size==3601*3601*2)
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verified(hash: String): Boolean {
        return try {
            blob(hash).inputStream().use { digest(it) }==hash
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun snapshot(items: Map<String,String>): Region? {
        if (items.isEmpty()) return null
        val damaged = items.values.distinct().filterNot { verified(it) }
        if (damaged.isNotEmpty()) throw DamagedTiles(items.filterValues { it in damaged }.keys)
        require(items.size<=MAX_TILES && items.values.sumOf { blob(it).length() }<=LIMIT)
        return Region(items.map { (name,hash) -> Hgt.mapped(name,blob(hash)) },items.toSortedMap())
    }

    private fun cleanup(items: Map<String,String>) {
        val keep = items.values.map { blob(it) }.toSet()
        root.listFiles()?.filter { it !in keep && (it.extension=="tmp" ||
            (it.extension=="bin" && hashPattern.matches(it.nameWithoutExtension))) }?.forEach { it.delete() }
    }

    @Synchronized fun restore(): Region? {
        val items = entries()
        cleanup(items)
        return snapshot(items)
    }

    private fun commit(items: Map<String,String>): Region? {
        val region = snapshot(items)
        val tmp = File.createTempFile("index",".tmp",root)
        tmp.outputStream().use { out ->
            out.write(items.entries.joinToString("\n") { "${it.key} ${it.value}" }.toByteArray())
            out.fd.sync()
        }
        if (Thread.currentThread().isInterrupted) throw CancellationException()
        Files.move(tmp.toPath(),index.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
        cleanup(items)
        return region
    }

    @Synchronized fun remove(name: String): Region? {
        val items = entries()
        require(name in items)
        return commit(items-name)
    }

    @Synchronized fun add(files: List<Pair<String,()->InputStream>>, progress: (Int,Int)->Unit): Region {
        require(files.size in 1..MAX_TILES)
        check(root.isDirectory || root.mkdirs()) { "Private terrain directory unavailable" }
        val old = entries()
        val next = old.toMutableMap()
        val names = files.map { it.first.uppercase().also { name -> Hgt.bounds(name) } }
        val projected = (old.keys + names).size
        require(projected<=MAX_TILES) { "CAPACITY" }
        var expectedSize = old.filterKeys { it !in names }.values.asSequence().map { blob(it).length() }
            .firstOrNull { it==1201L*1201*2 || it==3601L*3601*2 }
        try {
            files.forEachIndexed { i,(_,open) ->
                val name = names[i]
                progress(i,files.size)
                val temp = File.createTempFile("tile",".tmp",root)
                val hash = temp.outputStream().use { out ->
                    val value = open().use { digest(it,out) }
                    out.fd.sync()
                    value
                }
                require(name !in next || next[name]==hash) { "CONFLICT" }
                val size = temp.length()
                require(expectedSize==null || expectedSize==size) { "RESOLUTION" }
                expectedSize = size
                require(projected*size<=LIMIT) { "CAPACITY" }
                if (!verified(hash)) {
                    require(next.values.filterNot { it==hash }.sumOf { blob(it).length() }+temp.length()<=LIMIT)
                    Files.move(temp.toPath(),blob(hash).toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
                } else {
                    temp.delete()
                }
                next[name]=hash
            }
            return requireNotNull(commit(next))
        } catch (e: Exception) {
            cleanup(old)
            throw e
        }
    }
}

class DamagedTiles(val names: Set<String>): IOException("HGT verification failed")
