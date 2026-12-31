package ro.radioiot.control

import android.app.*
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.*
import java.io.File

/** When a lost node is looked for again. Connecting only reads, so it may be repeated without the owner. */
object MeshRetry {
    private val seconds = intArrayOf(5, 15, 30, 60, 120, 300, 300, 600, 600, 600)
    /** Milliseconds until the attempt with this number, from 0; null when the search ends. */
    fun after(attempt: Int): Long? = seconds.getOrNull(attempt)?.times(1000L)
}

/** Text of the permanent notification; names and messages stay out of it. */
object MeshNotice {
    fun text(names: List<String>, searching: Int, unread: Int) = listOfNotNull(
        if (names.isEmpty()) null else "Conectat la " + names.joinToString(" și "),
        when (searching) { 0 -> null; 1 -> "caut din nou nodul pierdut"; else -> "caut din nou $searching noduri" },
        when (unread) { 0 -> null; 1 -> "un mesaj necitit"; else -> "$unread mesaje necitite" }).joinToString(" • ").ifBlank { "Mă conectez…" }.replaceFirstChar { it.uppercase() }
}

/** One of the two node connections. It belongs to the process, so it outlives the screen. */
class MeshSlot(val index: Int) {
    var link: MeshLink? = null; private set
    private var kind = ""; private val label get() = "nodul ${index + 1}, $kind: "
    /** Every change of state is logged; the address of the node is not. */
    var status = "Neconectat"; set(v) { if (v != field) { field = v; report(v) } }
    private var began = 0L; private var make: ((MeshEvents) -> MeshLink)? = null; private var retries = false; private var attempt = 0
    /** Lost after it worked, and looked for again. */
    var searching = false; private set
    val busy get() = link != null || searching
    fun report(s: String) { if (AppLog.soundsLikeFailure(s) || s.startsWith("Fără răspuns") || s.startsWith("Asociere") || s.startsWith("Dispozitivul nu")) AppLog.problem("MESHCORE", label + s) else AppLog.note("MESHCORE", label + s) }
    fun took() = if (began == 0L) "" else " în ${(SystemClock.elapsedRealtime() - began) / 100 / 10.0} s"
    var where = ""; private set
    var consent = false; var loaded = false; var generation = 0; private set
    var every = 0; var lastSent: Location? = null
    var node = fresh(); private set
    private fun fresh(): MeshNode { val g = ++generation; return MeshNode(System::currentTimeMillis, { b -> if (g == generation) link?.send(b) }) { if (g == generation) MeshHub.changed(this) }
        .also { it.trace = { s -> if (g == generation) report(s) }; it.notice = { s -> if (g == generation) MeshHub.notice?.invoke(this, s) }; it.arrived = { chat, m -> if (g == generation) MeshHub.arrived(this, chat, m) } } }
    private fun release() { MeshHub.store(this); link?.close(); link = null; node.closed(); node = fresh(); loaded = false; consent = false; every = 0; lastSent = null }
    /** The owner disconnects: the node is not looked for again by itself. */
    fun leave() { node.self?.let { MeshBook.hold(MeshKind.CORE, it.key) }; drop() }
    internal fun known(at: Long) = node.self?.let { MeshKnown(MeshKind.CORE, it.key, kind, where, it.name, MeshBand.of(node), at) }
    fun drop(why: String = "Neconectat") { release(); make = null; searching = false; attempt = 0; where = ""; status = why; MeshHub.refreshService() }
    /** [again] is true for links that can be opened later without the owner: Bluetooth and network, not USB. */
    fun connect(place: String, by: String, again: Boolean, open: (MeshEvents) -> MeshLink) { drop(); kind = by; where = place; make = open; retries = again; start(); MeshHub.redraw() }
    /** Opens the present connection again, later; never over another node. */
    fun same(): (() -> Unit)? { val m = make ?: return null; val p = where; val k = kind; val r = retries; return { check(!busy) { "Poziția este folosită de alt nod" }; connect(p, k, r, m) } }
    private fun start() {
        began = SystemClock.elapsedRealtime(); status = if (searching) "Caut din nou nodul…" else "Mă conectez…"; val g = generation; MeshHub.awake()
        try { link = make!!(MeshEvents({ status = "Verific nodul…"; node.begin(); MeshHub.redraw() }, { MeshHub.awake(); node.frame(it) }, { status = it; MeshHub.changed(this) }, { if (g == generation) down(it) })) }
        catch (e: Exception) { down(e.message ?: "Legătura nu poate fi deschisă"); return }
        MeshHub.main.postDelayed({ if (g == generation && link != null && !node.ready) down(if (kind == "USB") MeshConnect.SILENT_USB else "Nodul nu a răspuns. Poate nu este MeshCore Companion sau PIN-ul nu a fost confirmat.") }, if (kind == "USB") 20_000 else 60_000)
        MeshHub.tick()
    }
    private fun down(why: String) {
        val worked = loaded || searching; val left = every > 0; release()
        val wait = if (worked && retries && (MeshHub.background || MeshHub.visible)) MeshRetry.after(attempt) else null
        if (wait == null) drop(why + if (searching) " Căutarea s-a încheiat." else "") else {
            searching = true; attempt++; status = "$why Caut din nou peste ${wait / 1000} s." + if (left) " Poziția automată s-a oprit." else ""; val g = generation
            MeshHub.main.postDelayed({ if (g == generation && searching) start() }, wait); MeshHub.refreshService() }
        MeshHub.lost(this)
    }
    fun opened() { loaded = true; searching = false; attempt = 0; status = "Conectat" }
}

/** Keeps the node connections, their history and the message alerts, with or without the MeshCore screen. */
object MeshHub {
    interface Screen { fun changed(s: MeshSlot); fun opened(s: MeshSlot); fun lost(s: MeshSlot); fun redraw() }
    internal val main = Handler(Looper.getMainLooper())
    val slots = listOf(MeshSlot(0), MeshSlot(1))
    /** Position in [slots] and conversation to be opened when the page appears. */
    var goto: Pair<Int, String?>? = null
    var notice: ((MeshSlot, String) -> Unit)? = null
    /** The common page follows every node. */
    var watcher: (() -> Unit)? = null
    var screen: Screen? = null; private set
    /** The conversation screen is in front of the owner, so a message needs no notification. */
    val visible get() = viewers.isNotEmpty()
    /** Pages and side panels that show the nodes; closing one does not hide the others. */
    private val viewers = HashSet<Any>()
    fun see(who: Any, on: Boolean) { if (on) viewers += who else viewers -= who }
    private var app: Context? = null; private var wake: PowerManager.WakeLock? = null; internal var service: MeshService? = null
    private val prefs get() = app!!.getSharedPreferences("meshcore", Context.MODE_PRIVATE)
    var background: Boolean get() = app != null && prefs.getBoolean("background", false)
        set(v) { prefs.edit().putBoolean("background", v).apply(); refreshService() }
    private val ticker = object : Runnable { override fun run() { if (slots.none { it.link != null }) return; slots.forEach { s -> s.node.tick(); if (s.node.ready && !s.loaded) opened(s) }; main.postDelayed(this, 1000) } }
    private val saver = Runnable { slots.forEach(::store) }

    fun open(c: Context) { if (app == null) app = c.applicationContext }
    fun attach(s: Screen) { screen = s; see(s, true) }
    /** The page closes. The connections stay while the application lives, so the owner can go between the nodes; the automatic position stops. */
    fun detach(s: Screen) { see(s, false); if (screen !== s) return; screen = null
        slots.forEach { it.node.open = null; it.every = 0; store(it) }; refreshService() }
    fun closeAll() { slots.forEach { if (it.busy) it.drop() }; refreshService() }
    internal fun tick() { main.removeCallbacks(ticker); main.post(ticker) }
    /** Keeps the processor awake long enough to read what the node has just announced. */
    internal fun awake() { val c = app ?: return; val w = wake ?: c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadioIoT:mesh").apply { setReferenceCounted(false) }.also { wake = it }; w.acquire(15_000) }
    internal fun changed(s: MeshSlot) { if (s.node.chats.isNotEmpty()) { main.removeCallbacks(saver); main.postDelayed(saver, 3000) }; screen?.changed(s); watcher?.invoke(); service?.update() }
    internal fun redraw() { screen?.redraw(); watcher?.invoke() }
    internal fun lost(s: MeshSlot) { screen?.lost(s); watcher?.invoke() }
    private fun opened(s: MeshSlot) {
        if (slots.any { it !== s && it.loaded && it.node.self?.key == s.node.self?.key }) { s.drop("Nodul este deja conectat în cealaltă poziție"); lost(s); return }
        s.known(System.currentTimeMillis())?.let { MeshBook.learn(app!!, it) }
        s.node.device?.let { d -> s.report("răspuns${s.took()}: ${d.model}, firmware ${d.version}, protocol ${d.protocol}") }; s.opened()
        val f = file(s); if (f != null && f.exists()) runCatching { s.node.restore(f.readText()) }.onFailure { s.node.note("Istoricul nu a putut fi citit") }
        prefs.edit().putString("last", s.where).apply(); refreshService(); screen?.opened(s); watcher?.invoke()
    }
    private fun file(s: MeshSlot) = s.node.self?.let { File(app!!.filesDir, "meshcore-${it.key.take(12)}.json") }
    internal fun store(s: MeshSlot) { if (!s.loaded || app == null) return; val f = file(s) ?: return; runCatching { if (s.node.chats.isEmpty()) f.delete() else { val t = File(f.path + ".new"); t.writeText(s.node.save()); check(t.renameTo(f)) } } }
    fun storeAll() = slots.forEach(::store)
    internal fun arrived(s: MeshSlot, chat: String, m: MeshMsg) {
        val c = app ?: return; if (visible) return; val title = s.node.title(chat)
        val name = if (chat.startsWith("h:")) "MeshCore ${MeshBand.of(s.node)} • canalul $title" else "MeshCore ${MeshBand.of(s.node)} • $title"
        AlertCenter.post(c, AlertKind.MESH, "mesh", ("${s.index}$chat".hashCode() and 0xffff), name, (if (m.who.isBlank()) "" else m.who + ": ") + m.text)
    }
    internal val holds get() = slots.any { it.loaded || it.searching } || MeshtasticHub.slots.any { it.loaded || it.searching }
    /** The permanent notification exists exactly while a node is connected or looked for again. */
    fun refreshService() {
        val c = app ?: return; val need = background && holds
        if (!need) { service?.finish(); return }; if (service != null) { service?.update(); return }
        // Android refuses to start it when the application is not in front; the screen tries again when it returns.
        runCatching { c.startForegroundService(Intent(c, MeshService::class.java)) }.onFailure { AppLog.note("MESHCORE", "serviciul de fundal nu a pornit acum: ${it.javaClass.simpleName}") }
    }
}

/** Shows that a node is connected and keeps the process alive with the screen off. It never transmits by itself. */
class MeshService : Service() {
    companion object { private const val STOP = "ro.radioiot.control.MESH_STOP"; private const val CHANNEL = "meshcore_link"; private const val NOTE = 7953 }
    private var shown = ""; private var wake: PowerManager.WakeLock? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) { AppLog.note("MESHCORE", "oprit din notificare"); MeshHub.closeAll(); MeshtasticHub.closeAll(); stopSelf(); return START_NOT_STICKY }
        MeshHub.open(this); MeshHub.service = this; DiagMonitor.wake(this)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Noduri mesh conectate", NotificationManager.IMPORTANCE_LOW))
        try { shown = text(); val n = notification(shown)
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(NOTE, n)
            power()
            if (!MeshHub.holds) finish()
        } catch (e: Exception) { AppLog.problem("MESHCORE", "serviciu de fundal: ${e.message}"); finish() }
        return START_NOT_STICKY
    }
    private fun text() = MeshNotice.text(MeshHub.slots.filter { it.loaded }.map { it.node.self?.name.orEmpty().ifBlank { "nodul ${it.index + 1}" } } + MeshtasticHub.slots.filter { it.loaded }.mapNotNull { it.node.peers[it.node.me]?.title }, MeshHub.slots.count { it.searching } + MeshtasticHub.slots.count { it.searching }, MeshHub.slots.sumOf { it.node.unread.values.sum() } + MeshtasticHub.slots.sumOf { it.node.unread.values.sum() })
    private fun notification(s: String): Notification {
        val open = PendingIntent.getActivity(this, NOTE, Intent(this, MainActivity::class.java).putExtra("open_module", "Mesh").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, NOTE + 1, Intent(this, MeshService::class.java).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(applicationInfo.icon).setContentTitle(Tr.of("Radio & IoT • Mesh")).setContentText(Tr.of(s)).setContentIntent(open)
            .addAction(Notification.Action.Builder(applicationInfo.icon, "Deconectează", stop).build()).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    }
    /** Bluetooth wakes the processor by itself; a cable or a network connection does not. */
    @android.annotation.SuppressLint("WakelockTimeout") private fun power() { val need = MeshHub.slots.any { it.link is MeshWireLink } || MeshtasticHub.slots.any { it.wired }
        if (need && wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadioIoT:meshwire").apply { setReferenceCounted(false); acquire() }
        if (!need) { wake?.let { runCatching { it.release() } }; wake = null } }
    fun update() { power(); val s = text(); if (s != shown) { shown = s; manager.notify(NOTE, notification(s)) } }
    fun finish() { if (MeshHub.service === this) MeshHub.service = null; wake?.let { runCatching { it.release() } }; wake = null; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { if (MeshHub.service === this) MeshHub.service = null; wake?.let { runCatching { it.release() } }; wake = null; super.onDestroy() }
}
