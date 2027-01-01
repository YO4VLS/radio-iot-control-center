package ro.radioiot.propagation.terrain

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile

object Dobrogea {
    const val SHA256 = "7c8abbdab85bf4a3327701713bd9f14745ab2e7ee3d63b65af1ea68f7926df68"
    const val LABEL = "Dobrogea v1 • Copernicus GLO-90 • DSM • EGM2008"
    const val NOTICE = "produced using Copernicus WorldDEM™-90 © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved.\nThe organisations in charge of the Copernicus programme by law or by delegation do not incur any liability for any use of the Copernicus WorldDEM™-90."
    val hashes = mapOf(
        "N43E027.HGT" to "42c0011da54b2d3e453051b3663efa801b1d4ad91f6f9e18331a27c511eaaf1e",
        "N43E028.HGT" to "1fefb3052efa2a287a229583ee7d40f70d71e4ee8e8eeefb7b762d4637ac8a27",
        "N44E027.HGT" to "8f6c7a487da00221ea814b8dbc748d9c56caf6a69641b8ef6af6cf9f99a5c3d4",
        "N44E028.HGT" to "4a0df7ec5ad3af38421ee6b02ce4518395a344ea71e3b07c7eef3c6663552dcd",
        "N44E029.HGT" to "74735cf381dee09225dec88fb671bf400417a1d74bd5d4f8c4ccc163703f27d4",
        "N45E027.HGT" to "df27cb87d64e14940e279d9ce229a4939d7f85c2bf85c593a3926a21403baf4b",
        "N45E028.HGT" to "272a94387200c7e694c47963b58dec118181951ca99d0364f76f5663be2fe5e9",
        "N45E029.HGT" to "505daa7b32ef8f5f63022363406188fd9c683f7aee3998e32632b387d4d18382",
    )

    fun install(input: InputStream, cache: File, store: Regions, progress: (Int,Int)->Unit): Region =
        installVerified(SHA256,hashes,input,cache,store,progress)
}

object Muntenia {
    const val SHA256 = "aa7fe5875d7e63b1e6e0b1dae36243d785dfed8177ee0dff8a4876730465e68b"
    const val LABEL = "Muntenia centrală v1 • Copernicus GLO-90 • DSM • EGM2008"
    val hashes = mapOf(
        "N44E025.HGT" to "f28d576a9aa40317831a22493d924aa792a4615e0c97f62e337bb4d53a06ddb0",
        "N44E026.HGT" to "0d32cedbf1a1c0c54e91336da9cb8b6be13214c5980d497c6f9f27bebc7cb040",
        "N45E025.HGT" to "1428abcb63989df9d3a96738beada94fb498ebe7329388c95f76a7a587c6f149",
        "N45E026.HGT" to "4d2ff9949f93bb62adc5f71958c94c55f9afb6b3e2795bc6c43bf3e73eecd1ba",
    )
    fun install(input: InputStream, cache: File, store: Regions, progress: (Int,Int)->Unit): Region =
        installVerified(SHA256,hashes,input,cache,store,progress)
}

// Check the whole archive before parsing any ZIP metadata. Only exact, pinned bytes qualify.
object Moldova {
    const val SHA256 = "223d8def89ab9b6d4be705d676e1ff4fc0d9d72d59c9da72dc8b5dd7fe3f814b"
    const val LABEL = "Moldova v1 • Copernicus GLO-90 • DSM • EGM2008"
    val hashes = mapOf(
        "N46E026.HGT" to "1c6fcaba477d7043269523380aff5ae4ac11b1a57446f219912ee855cce6f549",
        "N46E027.HGT" to "3d8ab6cab9dac25a423b1adf3e1c1e97afe099d1bc850a2ca6994432888a216a",
        "N47E026.HGT" to "0a314d03bf072eab725810bde240781119daf54524b8b673fa41e8ed488d6ee0",
        "N47E027.HGT" to "13dbbea06f27332c60a73dc78bf4569a0fe28b93ba241d8f793341d4e675f61c",
    )
    fun install(input: InputStream, cache: File, store: Regions, progress: (Int,Int)->Unit): Region =
        installVerified(SHA256,hashes,input,cache,store,progress)
}

object Ardeal {
    const val SHA256 = "038ea027e2c68b937579715461f4901a40b6e880cfd960fed404c0d8ad5bea06"
    const val LABEL = "Ardeal v1 • Copernicus GLO-90 • DSM • EGM2008"
    val hashes = mapOf(
        "N45E023.HGT" to "d5dbea7f38db1e78e7e80293f0c82bb149a5a0d5dd1f351f64dcbc8bcf5cd80c",
        "N45E024.HGT" to "9f2a7d2001e37a671df2d187676a9aa0ee7cb46025f103acee5ac2bd40c31b33",
        "N46E023.HGT" to "08e30415a9d51cb444e437cc3bcd9539faba12d2032a84c24958bdb0ca8917e9",
        "N46E024.HGT" to "2285a528ac54a9f922d01d29478434df67a37840aa97aae643632c32a5ddc31c",
    )
    fun install(input: InputStream, cache: File, store: Regions, progress: (Int,Int)->Unit): Region =
        installVerified(SHA256,hashes,input,cache,store,progress)
}

object RomaniaExtension {
    const val SHA256 = "0f69fb63e779bcd64a0f0c40186cc7ca18ddc7b0afe132de85df2d80b25810f1"
    const val SIZE = 35155272
    val hashes = mapOf(
        "N43E022.HGT" to "a5b01975255fb670a4adc63a6328781a98277f67af34993b94874fb0b8f1805a",
        "N43E023.HGT" to "8e24a719bc77be1f8c945f401a3ebbd03049a270667e0e62ea2a54f535b7dc98",
        "N43E024.HGT" to "8ed28c5ef02a8224404a760184029b102668b33a6c364c706f69e060113a895b",
        "N43E025.HGT" to "a6580086a4358984399e8d9e84c3060b50a5f34850b4940fae155e3c08a1417b",
        "N43E026.HGT" to "2c61582aaf4113a19f287a6262e7ba3bf207d67515107bcb0fd992148f70fa90",
        "N44E021.HGT" to "0db25c89728b6741a7ab6b554ccb9c704aa99122efde7808d9d8b3e4ca6c9871",
        "N44E022.HGT" to "bdb3e861c5c7320fbd51787d4190cc62bb574e3d17df19e104dbf21080419f9c",
        "N44E023.HGT" to "7b05b6b5eca148da9a810ca1f72fa02b1ac7e79d06a1e7c56256f5e10e3989dc",
        "N44E024.HGT" to "977909876031ce6956e7c0bfcd04b4e431b655e765e0de1077450772dbac4713",
        "N45E020.HGT" to "a3861e1cbd2825a57a221593713997fb1b3545c921f1f04a513e431b005cfb01",
        "N45E021.HGT" to "1006a4c9a4772980e108b8ae019acb5e65eb904a50d61b71f48da6c1db865844",
        "N45E022.HGT" to "4311a7871005f4ca88cbc677b442bfe5f483586abfbabc65e42a7a50054fc9d2",
        "N46E020.HGT" to "0aa74fd82bc4d1974fd3ea19ca4e10cbecd2253104d343ddccbbca90aad56ee5",
        "N46E021.HGT" to "d3a45183e2a835f37e3522585414a5b034391d8f7c186a9d2d57ce4269333b22",
        "N46E022.HGT" to "9d0d575f27fc48999431df12eea0f27f21873236703f2f3d6f6415c424ea26d7",
        "N46E025.HGT" to "08631fdfa09857111a4f51dc56d6abcb101dd78edbe74f95b6b187f2b24670e0",
        "N46E028.HGT" to "b6f54b01e5b87cc41a372578c438cd5c9eb3fcbe252b8165e6654dff1c81d91f",
        "N47E020.HGT" to "789557d0b8040d06cf9fdc52aafa89498aa7203548819383b015ae57a3b2d810",
        "N47E021.HGT" to "ced9e02773ca53367eed6e597e019ca2cdb49bf7b4d90f3a916c70babd9adaf1",
        "N47E022.HGT" to "0cbabf98eea353b8432bd7a7418e8d3b38e94b1eeae74818b1613c41b1314491",
        "N47E023.HGT" to "db196edbdd040c004db987366d8341a2a1897a496f19c98bfac2c39684396947",
        "N47E024.HGT" to "20d811e35f5fadca7e36244d53edc164798b79bff4715fafb880b5775cbe69b3",
        "N47E025.HGT" to "d9e709983b26a1ac18990f08b28914bf921d6e3748cef8052a323d41bb65299e",
        "N47E028.HGT" to "21edfdd325a1ba1e3e5525fddac205e3b9d1ee78e10dcccd146b8866b66e1487",
        "N48E022.HGT" to "f7a1da007412db8f7529128ced157dc4ec75367c8494e8f04436d723ba5b7251",
        "N48E023.HGT" to "06c863b7f2309080020bcf4b8f5cebe9d9690a5a37a10277551617814ef8b0f6",
        "N48E025.HGT" to "63d45535776297d25b5488d2e8381396c8d96082ab651623cb170bb1b332b40e",
        "N48E026.HGT" to "5b27dffdd115bf15b11e6c2bb0ae252f522c67c19645574f78391bb3dcb55f8d",
        "N48E027.HGT" to "2b41d3d72d5f33a2868cf4d29369d967e25e198b678998944c2026bfbb90f0fc",
    )
    fun install(input: InputStream, cache: File, store: Regions, progress: (Int,Int)->Unit): Region =
        installVerified(SHA256,hashes,input,cache,store,progress)
}

private fun installVerified(expected: String, hashes: Map<String,String>, input: InputStream, cache: File, store: Regions, progress: (Int,Int)->Unit): Region {
    val limit = when (expected) {
        RomaniaExtension.SHA256 -> RomaniaExtension.SIZE
        Ardeal.SHA256 -> 6638738
        else -> 6*1024*1024
    }
    val temp = File.createTempFile("rpl-pack-", ".zip", cache)
    try {
        val sha = MessageDigest.getInstance("SHA-256")
        temp.outputStream().use { out ->
            val buffer=ByteArray(65536)
            var total=0
            while (true) {
                if (Thread.currentThread().isInterrupted) throw CancellationException()
                val count=input.read(buffer)
                if (count<0) break
                total+=count
                require(count>0 && total<=limit) { "PACK" }
                sha.update(buffer,0,count)
                out.write(buffer,0,count)
            }
        }
        require(sha.digest().joinToString("") { "%02x".format(it) }==expected) { "PACK" }
        return ZipFile(temp).use { archive ->
            val files = hashes.keys.map { name ->
                val entry = requireNotNull(archive.getEntry(name))
                require(entry.size==1201*1201*2L)
                name to { archive.getInputStream(entry) }
            }
            store.add(files,progress)
        }
    } finally { temp.delete() }
}

fun Relief.sourceLabel(): String {
    if (this !is Region || hashes.isEmpty()) return "Datum neconfirmat"
    val east = hashes.count { (key,value) -> Dobrogea.hashes[key]==value }
    val west = hashes.count { (key,value) -> Muntenia.hashes[key]==value }
    val north = hashes.count { (key,value) -> Moldova.hashes[key]==value }
    val central = hashes.count { (key,value) -> Ardeal.hashes[key]==value }
    val extra = hashes.count { (key,value) -> RomaniaExtension.hashes[key]==value }
    return when {
        extra+central+north+east+west==0 -> "Datum neconfirmat"
        extra+central+north+east+west!=hashes.size -> "Surse mixte • verifică datum-ul și compatibilitatea"
        north==hashes.size -> Moldova.LABEL
        central==hashes.size -> Ardeal.LABEL
        extra==hashes.size -> "Extensie România v1 • Copernicus GLO-90 • DSM • EGM2008"
        extra+north+central>0 -> "Regiuni verificate • Copernicus GLO-90 • DSM • EGM2008"
        east==0 -> Muntenia.LABEL
        west==0 -> Dobrogea.LABEL
        else -> "Dobrogea și Muntenia centrală v1 • Copernicus GLO-90 • DSM • EGM2008"
    }
}

// Read only the intersecting, hash-pinned cells. Never modify the user's Regions store.
object BundledRelief {
    private val known = Dobrogea.hashes + Muntenia.hashes + Moldova.hashes + Ardeal.hashes + RomaniaExtension.hashes

    /** Black Sea cells absent from the Copernicus GLO-90 tile list. Its readme: "ocean areas do not have tiles, there one
     * can assume height values equal to zero" (https://copernicus-dem-90m.s3.amazonaws.com/readme.html). */
    val SEA = setOf(43 to 29,43 to 30,44 to 30)

    /** Four rows by six columns at 150 km in the north. */
    const val MAX = 24
    // Verified tiles are kept while memory allows, so that a second calculation does not read them again.
    private val cache = java.util.concurrent.ConcurrentHashMap<String,java.lang.ref.SoftReference<Hgt>>()

    fun load(requested: List<String>, open: (String)->InputStream): Region? {
        require(requested.size<=MAX)
        val selected = known.filterKeys { it in requested }
        if (selected.isEmpty()) return null
        val tiles = selected.map { (name,expected) ->
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            cache[expected]?.get()?.let { return@map it }
            val sha = MessageDigest.getInstance("SHA-256")
            val tile = java.security.DigestInputStream(open(name),sha).use { Hgt.read(name,it) }
            require(sha.digest().joinToString("") { "%02x".format(it) }==expected)
            cache[expected] = java.lang.ref.SoftReference(tile)
            tile
        }
        return Region(tiles,selected,SEA)
    }
}
