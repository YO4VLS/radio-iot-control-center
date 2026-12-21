package ro.radioiot.control
fun main(){
    val one=NetworkHistory.Device("192.168.1.10","C0:4B:24:11:22:33","PC","Windows")
    val phone=NetworkHistory.Device("192.168.1.11","4E:21:92:69:4D:06","Phone","Telefon")
    val two=one.copy(ip="192.168.1.12")
    val phoneMove=phone.copy(ip="192.168.1.13")
    val replacement=one.copy(mac="00:11:22:33:44:55")
    val diff=NetworkHistory.diff(listOf(one,phone),listOf(two,phoneMove,replacement))
    check(diff.moved.size==1&&diff.moved.single().second.ip==two.ip)
    check(diff.changed.size==1&&diff.added.size==2&&diff.missing.size==1)
    val a=NetworkHistory.Snapshot(100,listOf(one,phone))
    val b=NetworkHistory.decode(NetworkHistory.encode(listOf(a))).single()
    check(b.time==100L&&b.devices.size==2&&b.devices[0].name=="PC")
    check(NetworkHistory.diff(listOf(one,one.copy(ip="192.168.1.6")),listOf(two)).moved.isEmpty())
    println("Network snapshot: history serialization, changed MAC, unique public MAC moves, random MAC exclusion: OK")
}
