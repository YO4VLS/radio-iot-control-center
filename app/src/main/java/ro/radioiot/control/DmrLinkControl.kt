package ro.radioiot.control

/** ETSI TS 102 361-1 Annex B: product code (196,96) and masked RS(12,9).
 * Only full ordinary group/private voice link control headers and terminators.
 * All other FLCO/FIDs are left undecoded. */
object DmrLinkControl{
    data class Call(val sourceId:Int,val destinationId:Int,val group:Boolean,val privacy:Boolean)
    private fun syndrome(word:Int,n:Int):Int{
        var v=word
        for(i in n-1 downTo 4)if(v and (1 shl i)!=0)v=v xor (0x13 shl (i-4))
        return v
    }
    private fun readWord(bits:BooleanArray,idx:IntArray):Int=idx.fold(0){acc,i->(acc shl 1) or if(bits[i])1 else 0}
    private fun repair(bits:BooleanArray,idx:IntArray):Boolean{
        val s=syndrome(readWord(bits,idx),idx.size);if(s==0)return false
        val k=idx.indices.firstOrNull{syndrome(1 shl (idx.size-1-it),idx.size)==s}?:return false
        bits[idx[k]]=!bits[idx[k]];return true
    }
    private val rows=Array(9){r->IntArray(15){c->1+15*r+c}}
    private val cols=Array(15){c->IntArray(13){r->1+15*r+c}}
    fun bptc(raw:BooleanArray):ByteArray?{
        if(raw.size!=196)return null
        val b=BooleanArray(196){raw[(it*181)%196]}
        repeat(5){cols.forEach{repair(b,it)};rows.forEach{repair(b,it)}}
        if(rows.any{syndrome(readWord(b,it),15)!=0}||cols.any{syndrome(readWord(b,it),13)!=0}||b[1]||b[2]||b[3])return null
        val result=ByteArray(12);var n=0
        for(r in 0..8)for(c in (if(r==0)3 else 0)..10){if(b[1+r*15+c])result[n/8]=(result[n/8].toInt() or (1 shl (7-n%8))).toByte();n++}
        return result
    }
    private fun mul(a:Int,b:Int):Int{
        var x=a;var y=b;var p=0
        while(y>0){if(y and 1!=0)p=p xor x;y=y ushr 1;x=x shl 1;if(x and 256!=0)x=x xor 0x11d}
        return p
    }
    fun parse(encoded:ByteArray,type:Int):Call?{
        if(encoded.size!=12||type !in 1..2)return null
        val mask=if(type==1)0x96 else 0x99
        val bytes=IntArray(12){i->(encoded[i].toInt() and 255) xor if(i>=9)mask else 0}
        for(root in intArrayOf(2,4,8)){
            var r=0;for(v in bytes)r=mul(r,root) xor v
            if(r!=0)return null
        }
        return call(bytes)
    }
    /** The nine bytes of a link control that has passed the checks of its own burst type. */
    fun call(bytes:IntArray):Call?{
        val op=bytes[0] and 63
        if(bytes[0] and 0x80!=0||bytes[1]!=0||op !in listOf(0,3))return null
        fun id(i:Int)=(bytes[i] shl 16) or (bytes[i+1] shl 8) or bytes[i+2]
        return Call(id(6),id(3),op==0,bytes[2] and 0x40!=0)
    }
}
