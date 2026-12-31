package ro.radioiot.control
import kotlin.math.*
object Ax25 {
    fun crc(data:ByteArray):Int{var crc=0xffff;for(b in data){crc=crc xor (b.toInt() and 255);repeat(8){crc=if(crc and 1!=0)(crc ushr 1) xor 0x8408 else crc ushr 1}};return crc}
    fun frame(raw:List<Int>):ByteArray?{
        val bits=mutableListOf<Int>();var ones=0
        for(b in raw){if(b==1){ones++;if(ones>5)return null;bits.add(1)}else{if(ones!=5)bits.add(0);ones=0}}
        if(bits.size%8!=0||bits.size<18*8||bits.size>330*8)return null
        val out=ByteArray(bits.size/8);for(i in bits.indices)out[i/8]=(out[i/8].toInt() or (bits[i] shl (i%8))).toByte()
        return if(crc(out)==0xf0b8)out else null
    }
    fun text(b:ByteArray):String?{
        if(b.size<18)return null;val calls=mutableListOf<String>();var i=0
        while(i+7<=b.size-4&&calls.size<10){val name=(0..5).map{((b[i+it].toInt() and 255) shr 1).toChar()}.joinToString("").trim();if(name.any{!it.isLetterOrDigit()}||name.isBlank())return null
            val ssid=(b[i+6].toInt() shr 1) and 15;calls.add(name+if(ssid>0)"-$ssid" else "");val last=b[i+6].toInt() and 1!=0;i+=7;if(last)break
        }
        if(calls.size<2||i+2>b.size-2||b[i].toInt()!=3||b[i+1].toInt() and 255!=0xf0)return null
        return calls[1]+">"+calls[0]+calls.drop(2).joinToString(separator=",",prefix=if(calls.size>2)"," else "")+":"+b.copyOfRange(i+2,b.size-2).toString(Charsets.UTF_8)
    }
}
/** [frame] receives the same packet as bytes, without the checksum. */
class AfskAprs(private val frame:(ByteArray)->Unit={},private val emit:(String)->Unit){
    private val ring=DoubleArray(40);private var pos=0;private var count=0L
    private val c1=DoubleArray(40){cos(2*PI*1200*it/48000)};private val s1=DoubleArray(40){sin(2*PI*1200*it/48000)}
    private val c2=DoubleArray(40){cos(2*PI*2200*it/48000)};private val s2=DoubleArray(40){sin(2*PI*2200*it/48000)}
    private var last="";private var lastTime=0L
    private inner class Phase{
        var prev=-1;var shift=0;var seen=false;val data=ArrayList<Int>()
        fun tone(t:Int){if(prev<0){prev=t;return};val b=if(t==prev)1 else 0;prev=t;shift=((shift shl 1) or b) and 255
            if(seen)data.add(b)
            if(shift==0x7e){
                if(seen&&data.size>8){val packet=Ax25.frame(data.subList(0,data.size-8));val text=packet?.let{Ax25.text(it)}
                    if(packet!=null&&text!=null&&(text!=last||count-lastTime>48000)){last=text;lastTime=count;frame(packet.copyOf(packet.size-2));emit(text)}}
                seen=true;data.clear()
            }else if(data.size>2800){seen=false;data.clear()}
        }
    }
    // FM receivers and transmitters often leave one of the two tones weaker; each comparison expects another balance.
    private val balance=doubleArrayOf(1.0,3.0,1/3.0)
    private val phases=Array(balance.size){Array(4){Phase()}}
    fun feed(pcm:ShortArray){
        for(sample in pcm){ring[pos]=sample.toDouble();pos=(pos+1)%40;count++
            if(count<40||count%10!=0L)continue
            var a=0.0;var b=0.0;var c=0.0;var d=0.0
            for(i in 0..39){val v=ring[(pos+i)%40];a+=v*c1[i];b+=v*s1[i];c+=v*c2[i];d+=v*s2[i]}
            val mark=a*a+b*b;val space=c*c+d*d;val at=((count/10)%4).toInt()
            for(k in balance.indices)phases[k][at].tone(if(mark>space*balance[k])1 else 0)
        }
    }
}
object ModeS {
    fun crc(data:ByteArray):Int{var r=0;for(b in data){for(bit in 7 downTo 0){val top=(r shr 23) and 1;r=((r shl 1) or ((b.toInt() shr bit) and 1)) and 0xffffff;if(top!=0)r=r xor 0xfff409}};return r}
    fun decode(b:ByteArray):String?{
        if(b.size!=14||crc(b)!=0)return null
        val df=(b[0].toInt() and 255) shr 3;if(df!=17&&df!=18)return null
        val id=b.copyOfRange(1,4).joinToString(""){"%02X".format(it.toInt() and 255)}
        val tc=(b[4].toInt() and 255) shr 3
        fun bits(start:Int,n:Int):Int{var v=0;for(i in start until start+n)v=(v shl 1) or ((b[i/8].toInt() shr (7-i%8)) and 1);return v}
        val extra=when(tc){
            in 1..4->{val charset="#ABCDEFGHIJKLMNOPQRSTUVWXYZ##### ###############0123456789######";"indicativ "+(0..7).map{charset[bits(40+6*it,6)]}.joinToString("").trim().replace("#","")}
            in 9..18->{val a=bits(40,12);if(a and 16!=0)"altitudine ${(((a and 0xfe0) shr 1) or (a and 15))*25-1000} ft" else "altitudine Gillham neinterpretată"}
            5,6,7,8,19,28,29->AdsbWords.read(b)?.let{n->(n.facts.map{"${it.first}: ${it.second}"}+listOfNotNull(n.alarm?.takeIf{it.isNotEmpty()})).joinToString(" • ")}?.takeIf{it.isNotEmpty()}?:"tip $tc"
            else->"tip $tc"
        }
        return "ICAO $id • $extra • DF$df / CRC valid"
    }
}
/** Experimental 2.4 MS/s preamble detector, without error correction. [news] gets every valid message, [emit] the text without repeats. */
class AdsbDecoder(private val news:(TrafficNews)->Unit={},private val emit:(String)->Unit){
    private var tail=FloatArray(0);private var last=mutableMapOf<String,Long>()
    private var mag=FloatArray(0);private val data=ByteArray(14)
    /** Mean power between two moments, with the samples at both ends counted by the covered part. */
    private fun power(start:Double,end:Double):Double{
        var p=0.0;var w=0.0;var j=start.toInt();val stop=ceil(end).toInt()
        while(j<stop){val f=min(end,j+1.0)-max(start,j.toDouble());if(f>0){p+=mag[j]*f;w+=f};j++}
        return p/w
    }
    private fun half(start:Double,at:Double)=power(start+at*2.4,start+(at+.5)*2.4)
    fun feed(iq:ByteArray){
        mag=FloatArray(tail.size+iq.size/2);tail.copyInto(mag)
        for(i in iq.indices step 2){val a=(iq[i].toInt() and 255)-127.5f;val b=(iq[i+1].toInt() and 255)-127.5f;mag[tail.size+i/2]=a*a+b*b}
        var i=0;val needed=290
        while(i+needed<mag.size){
            val a=mag[i].toDouble()+mag[i+2]+mag[i+8]+mag[i+11];val b=mag[i+4].toDouble()+mag[i+6]+mag[i+14]+mag[i+17]
            if(a>max(1200.0,b*2.7)){
                for(k in 0..2){
                    val start=i+k*.4
                    val hi=half(start,0.0)+half(start,1.0)+half(start,3.5)+half(start,4.5)
                    val lo=half(start,2.0)+half(start,2.5)+half(start,5.5)+half(start,6.5)
                    if(hi<lo*2.5)continue
                    data.fill(0)
                    for(bit in 0 until 112){
                        val t=start+(8+bit)*2.4
                        if(power(t,t+1.2)>power(t+1.2,t+2.4))data[bit/8]=(data[bit/8].toInt() or (1 shl (7-bit%8))).toByte()
                        // Only DF17 and DF18 are decoded; the first five bits already tell.
                        if(bit==4&&(data[0].toInt() and 255) shr 3 !in 17..18)break
                    }
                    if((data[0].toInt() and 255) shr 3 !in 17..18)continue
                    val text=ModeS.decode(data)?:continue;AdsbWords.read(data)?.let(news);val now=System.nanoTime();if(last.size>200)last.clear();if(now-(last[text]?:0)>2_000_000_000){last[text]=now;emit(text)};i+=270;break
                }
            };i++
        }
        tail=mag.copyOfRange(i,mag.size)
    }
}
