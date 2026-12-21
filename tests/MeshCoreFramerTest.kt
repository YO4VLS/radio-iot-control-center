package ro.radioiot.control
fun main(){
    val one=byteArrayOf(5,1,2,3);val two=ByteArray(300){it.toByte()};val f=MeshCoreFramer(setOf(0x3c,0x3e))
    val framed=byteArrayOf(0,4,0x3c,0,0)+MeshCoreFramer.frame(one)+MeshCoreFramer.frame(two)
    val result=arrayListOf<ByteArray>()
    for(i in framed.indices step 7)f.feed(framed.copyOfRange(i,minOf(i+7,framed.size))){result.add(it)}
    check(result.size==2&&result[0].contentEquals(one)&&result[1].contentEquals(two))
    val serial=MeshCoreFramer(setOf(0x3e));val bytes=MeshCoreFramer.frame(one).apply{this[0]=0x3e}
    serial.feed(bytes){check(it.contentEquals(one))}
    println("MeshCore TCP/USB framing: OK")
}
