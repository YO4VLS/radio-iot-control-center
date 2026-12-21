package ro.radioiot.control

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToLong

/** Framed radio serial transport with bounded reads. Never sends PTT. */
interface RadioWire{
    fun write(data:ByteArray)
    fun read(timeout:Int):ByteArray
}
class SerialFrames(private val wire:RadioWire){
    private val pending=java.util.ArrayDeque<Byte>()
    fun write(b:ByteArray)=wire.write(b)
    fun exact(n:Int,timeoutMillis:Int=2000):ByteArray{
        require(n in 1..4096)
        val out=ByteArray(n);var at=0;val until=System.nanoTime()+timeoutMillis*1000000L
        while(at<n){check(System.nanoTime()<until){"Radio: răspuns incomplet / timeout"}
            if(pending.isEmpty())wire.read(150).forEach{pending.addLast(it)}
            while(pending.isNotEmpty()&&at<n)out[at++]=pending.removeFirst()
        }
        return out
    }
    fun drain(){pending.clear();repeat(3){if(wire.read(60).isEmpty())return}}
}
data class CatStatus(val hz:Long,val mode:String)
object YaesuCat{
    val modes=linkedMapOf("LSB" to 0x00,"USB" to 0x01,"CW" to 0x02,"CWR" to 0x03,"AM" to 0x04,"FM" to 0x08,"NFM" to 0x88,"DIG" to 0x0a,"PKT" to 0x0c)
    fun tune(hz:Long):ByteArray{
        require(hz in 100000L..470000000L&&hz%10L==0L){"Frecvență CAT 0.1–470 MHz, pas de 10 Hz"}
        val digits=(hz/10).toString().padStart(8,'0')
        return ByteArray(5){i->if(i==4)1 else ((digits[2*i]-'0')*16+(digits[2*i+1]-'0')).toByte()}
    }
    fun mode(name:String)=byteArrayOf((modes[name]?:error("Mod CAT invalid")).toByte(),0,0,0,7)
    fun readCommand()=byteArrayOf(0,0,0,0,3)
    fun parse(b:ByteArray):CatStatus{
        require(b.size==5);var n=0L
        for(i in 0..3){val v=b[i].toInt() and 255;require((v ushr 4)<=9&&(v and 15)<=9){"Răspuns BCD invalid"};n=n*100+(v ushr 4)*10+(v and 15)}
        require(n in 10000..47000000){"Frecvență CAT invalidă"}
        val m=modes.entries.firstOrNull{it.value==(b[4].toInt() and 255)}?.key?:error("Mod CAT necunoscut")
        return CatStatus(n*10,m)
    }
    fun status(s:SerialFrames):CatStatus{s.drain();s.write(readCommand());return parse(s.exact(5))}
    fun apply(s:SerialFrames,hz:Long,name:String):CatStatus{
        s.drain();s.write(tune(hz));check(s.exact(1)[0].toInt()==0){"Stația a refuzat frecvența"}
        s.write(mode(name));check(s.exact(1)[0].toInt()==0){"Stația a refuzat modul"}
        val result=status(s);check(result.hz==hz&&result.mode==name){"Setarea nu a fost confirmată de stație"};return result
    }
}
data class RadioChannel(val number:Int,val name:String,val hz:Long,val mode:String,val duplex:String="",val offset:Long=0,val comment:String="",val fields:Map<String,String> = emptyMap()){
    fun check(){require(number in 1..9999&&name.length<=32&&hz in 100000..1766000000&&mode in listOf("FM","NFM","WFM","AM","NAM","USB","LSB","CW","CWR","DIG","PKT","DV","DMR")&&duplex in listOf("","+","-","off","split")&&offset in 0..1766000000&&comment.length<=512){"Canal invalid"}}
}
/** CHIRP-compatible CSV, keeps additional source columns (tones, step etc.) intact. */
object ChannelCsv{
    private val columns=listOf("Location","Name","Frequency","Duplex","Offset","Tone","rToneFreq","cToneFreq","DtcsCode","DtcsPolarity","RxDtcsCode","CrossMode","Mode","TStep","Skip","Power","Comment")
    private fun quote(s:String)=if(s.any{it in ",\r\n\""})"\""+s.replace("\"","\"\"")+"\"" else s
    private fun mhz(hz:Long)=String.format(Locale.US,"%.6f",hz/1e6)
    private fun parseRows(s:String):List<List<String>>{
        require(s.length<=1024*1024);val rows=mutableListOf<List<String>>();val row=mutableListOf<String>();val field=StringBuilder()
        var i=0;var quoted=false;var closed=false
        fun endField(){row.add(field.toString());field.setLength(0);closed=false}
        fun endRow(){endField();if(row.any{it.isNotBlank()})rows.add(row.toList());row.clear();require(rows.size<=2001)}
        while(i<s.length){val c=s[i++]
            if(quoted){if(c=='"'){if(i<s.length&&s[i]=='"'){field.append('"');i++}else{quoted=false;closed=true}}else field.append(c)}
            else when(c){'"'->{require(field.isEmpty()&&!closed){"Ghilimele CSV invalide"};quoted=true}
                ','->endField()
                '\r'->{if(i<s.length&&s[i]=='\n')i++;endRow()}
                '\n'->endRow()
                else->{require(!closed){"Text după ghilimele CSV"};field.append(c)}
            }
            require(field.length<=4096)
        }
        require(!quoted){"CSV incomplet"};if(field.isNotEmpty()||row.isNotEmpty())endRow()
        return rows
    }
    fun import(s:String):List<RadioChannel>{
        val rows=parseRows(s.removePrefix("\uFEFF"));require(rows.isNotEmpty()){"CSV gol"};val h=rows.first()
        require(h.distinct().size==h.size&&h.containsAll(listOf("Location","Name","Frequency","Mode"))){"Cap CSV CHIRP necesar"}
        val data=rows.drop(1).map{row->
            require(row.size==h.size){"Număr coloane CSV invalid"};val m=h.zip(row).toMap()
            fun hz(k:String,default:String)=((m[k].orEmpty().ifBlank{default}).toDouble()*1e6).roundToLong()
            RadioChannel(m.getValue("Location").toInt(),m.getValue("Name"),hz("Frequency","0"),m.getValue("Mode").uppercase(),m["Duplex"].orEmpty(),hz("Offset","0"),m["Comment"].orEmpty(),m).also{it.check()}
        }
        require(data.map{it.number}.distinct().size==data.size){"Locații duplicate"}
        return data
    }
    fun export(channels:List<RadioChannel>):String{
        val h=(columns+channels.flatMap{it.fields.keys}).distinct()
        return (listOf(h.joinToString(","){quote(it)})+channels.sortedBy{it.number}.map{c->
            c.check();val m=c.fields+mapOf("Location" to c.number.toString(),"Name" to c.name,"Frequency" to mhz(c.hz),"Mode" to c.mode,"Duplex" to c.duplex,"Offset" to mhz(c.offset),"Comment" to c.comment)
            h.joinToString(","){quote(m[it].orEmpty())}
        }).joinToString("\r\n",postfix="\r\n")
    }
}
/** Original implementation of documented UV-K5 UART framing / commands.
 * Source protocol: https://github.com/sq5bpf/k5prog and CHIRP UV-K5 driver.
 * The radio replies with CRC FFFF on stock firmware, not integrity protection.
 */
object K5Protocol{
    private val key=intArrayOf(0x16,0x6c,0x14,0xe6,0x2e,0x91,0x0d,0x40,0x21,0x35,0xd5,0x40,0x13,0x03,0xe9,0x80)
    private val token=byteArrayOf(0x6a,0x39,0x57,0x64)
    fun crc(b:ByteArray):Int{var crc=0;for(x in b){crc=crc xor ((x.toInt() and 255) shl 8);repeat(8){crc=((crc shl 1) xor if(crc and 0x8000!=0)0x1021 else 0) and 0xffff}};return crc}
    fun frame(body:ByteArray):ByteArray{
        require(body.size in 4..512);val c=crc(body)
        val secured=body+byteArrayOf(c.toByte(),(c ushr 8).toByte());for(i in secured.indices)secured[i]=(secured[i].toInt() xor key[i and 15]).toByte()
        return byteArrayOf(0xab.toByte(),0xcd.toByte(),body.size.toByte(),(body.size ushr 8).toByte())+secured+byteArrayOf(0xdc.toByte(),0xba.toByte())
    }
    fun read(s:SerialFrames,timeout:Int=2500):ByteArray{
        val h=s.exact(4,timeout);require(h[0]==0xab.toByte()&&h[1]==0xcd.toByte()){"UV-K5: antet invalid"}
        val n=(h[2].toInt() and 255)+(h[3].toInt() and 255)*256;require(n in 4..512)
        val data=s.exact(n+4,timeout);require(data[n+2]==0xdc.toByte()&&data[n+3]==0xba.toByte()){"UV-K5: final invalid"}
        for(i in 0 until n+2)data[i]=(data[i].toInt() xor key[i and 15]).toByte()
        val b=data.copyOf(n);val c=(data[n].toInt() and 255)+(data[n+1].toInt() and 255)*256
        require(c==0xffff||c==crc(b)){"UV-K5: CRC incorect"}
        require(((b[2].toInt() and 255)+256*(b[3].toInt() and 255))==n-4){"UV-K5: lungime internă invalidă"}
        return b
    }
    fun request(s:SerialFrames,b:ByteArray):ByteArray{s.write(frame(b));return read(s)}
    fun isCommand(b:ByteArray,code:Int)=b.size>=4&&(b[0].toInt() and 255)==code&&b[1].toInt()==5
    fun hello(s:SerialFrames):String{
        s.drain();val b=request(s,byteArrayOf(0x14,5,4,0)+token)
        require(isCommand(b,0x15)){"UV-K5: răspuns model invalid, pornește normal (nu bootloader)"}
        val fw=b.drop(4).take(16).takeWhile{(it.toInt() and 255) in 32..126}.toByteArray().toString(Charsets.US_ASCII)
        require(fw.isNotBlank()){"Versiune firmware necunoscută"};return fw
    }
    fun readBlock(s:SerialFrames,offset:Int,count:Int):ByteArray{
        require(offset in 0..8191&&count in 1..128&&offset+count<=8192)
        val b=request(s,byteArrayOf(0x1b,5,8,0,offset.toByte(),(offset ushr 8).toByte(),count.toByte(),0)+token)
        require(isCommand(b,0x1c)&&b.size==count+8&&b[4]==offset.toByte()&&b[5]==(offset ushr 8).toByte()&&b[6]==count.toByte()){"UV-K5: bloc EEPROM greșit"}
        return b.copyOfRange(8,b.size)
    }
    fun backup(s:SerialFrames,active:()->Boolean,progress:(Int)->Unit):ByteArray{
        val b=ByteArray(8192);for(at in b.indices step 128){check(active()){"Anulat"};readBlock(s,at,128).copyInto(b,at);progress(at+128)};return b
    }
    // Only the three known channel regions are writable; settings, locks and calibration stay untouched.
    fun channelRegion(offset:Int,n:Int)=n in 1..128&&listOf(0 until 0xc80,0xd60 until 0xe28,0xf50 until 0x1bd0).any{offset in it&&offset+n-1 in it}
    fun writeChannelBlock(s:SerialFrames,offset:Int,data:ByteArray){
        require(channelRegion(offset,data.size)){"Adresă interzisă (setări/calibrare)"}
        val n=data.size;val b=request(s,byteArrayOf(0x1d,5,(n+8).toByte(),0,offset.toByte(),(offset ushr 8).toByte(),n.toByte(),1)+token+data)
        require(isCommand(b,0x1e)&&b.size>=6&&b[4]==offset.toByte()&&b[5]==(offset ushr 8).toByte()){"UV-K5: scriere neconfirmată"}
        check(readBlock(s,offset,n).contentEquals(data)){"UV-K5: verificare readback eșuată"}
    }
    fun channels(b:ByteArray):List<RadioChannel>{
        require(b.size==8192);val x=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return (0 until 200).mapNotNull{n->
            val at=n*16;val hz=(x.getInt(at).toLong() and 0xffffffffL)*10
            if(hz !in 100000L..1300000000L)return@mapNotNull null
            val offset=(x.getInt(at+4).toLong() and 0xffffffffL)*10
            val flags=b[at+11].toInt() and 255;val narrow=b[at+12].toInt() and 2!=0
            val mode=if(flags and 0x10!=0){if(narrow)"NAM" else "AM"}else if(narrow)"NFM" else "FM"
            val name=b.copyOfRange(0xf50+n*16,0xf50+n*16+16).takeWhile{(it.toInt() and 255) in 32..126}.toByteArray().toString(Charsets.US_ASCII).trim()
            val duplex=if(offset==0L)"" else if(flags and 3==1)"+" else if(flags and 3==2){if(offset==hz)"off" else "-"} else ""
            RadioChannel(n+1,name,hz,mode,duplex,if(duplex=="off")0 else offset,"UV-K5 • export de bază; tonurile nu sunt interpretate").takeIf{runCatching{it.check()}.isSuccess}
        }
    }
    fun sha(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it.toInt() and 255)}
}

/** UV-K5 original bootloader raw firmware (DP32G030 family).
 * No wildcard version, no bootloader area, ACK verification only. Cannot verify flash by readback.
 */
object K5Firmware{
    const val LIMIT=0xf000
    data class Image(val bytes:ByteArray,val version:String,val sha:String)
    fun inspect(data:ByteArray):Image{
        require(data.size in 50000..LIMIT&&data.size%256==0){"RAW firmware aliniat la 256 octeți, 50.000–61.440 octeți"}
        val b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val stack=b.getInt(0).toLong() and 0xffffffffL;val reset=b.getInt(4).toLong() and 0xffffffffL
        require(stack in 0x20000000L..0x20010000L&&reset and 1L==1L&&(reset and 0xfffffffeL)<LIMIT){"Vector MCU invalid; firmware criptat sau incompatibil"}
        val version=data.copyOfRange(0x2000,0x2010).takeWhile{(it.toInt() and 255) in 32..126}.toByteArray().toString(Charsets.US_ASCII)
        require(version.matches(Regex("2\\.01\\.[0-9]{2}"))){"Numai RAW UV-K5 original cu versiune 2.01.xx identificabilă"}
        return Image(data.copyOf(),version,K5Protocol.sha(data))
    }
    fun bootloader(s:SerialFrames):String{
        val end=System.nanoTime()+12_000_000_000L
        while(System.nanoTime()<end){
            val p=runCatching{K5Protocol.read(s,1800)}.getOrNull()?:continue
            if(K5Protocol.isCommand(p,0x18)&&p.size==36&&p[4].toInt()==1&&p[5].toInt()==2&&p[6].toInt()==2){
                val v=p.copyOfRange(20,36).takeWhile{(it.toInt() and 255) in 32..126}.toByteArray().toString(Charsets.US_ASCII)
                require(v.matches(Regex("2\\.[0-9]{2}\\.[0-9]{2}"))){"Bootloader UV-K5 nevalidat: $v"};return v
            }
        }
        error("Bootloader UV-K5 original nu răspunde")
    }
    private val cookie=byteArrayOf(0x8a.toByte(),0x8d.toByte(),0x9f.toByte(),0x1d)
    fun page(image:Image,at:Int):ByteArray{
        require(at>=0&&at%256==0&&at+256<=image.bytes.size&&image.bytes.size<=LIMIT)
        return byteArrayOf(0x19,5,0x0c,1)+cookie+byteArrayOf((at ushr 8).toByte(),at.toByte(),(image.bytes.size ushr 8).toByte(),0,0,1,0,0)+image.bytes.copyOfRange(at,at+256)
    }
    fun flash(s:SerialFrames,image:Image,active:()->Boolean,progress:(Int)->Unit){
        require(inspect(image.bytes).sha==image.sha){"Imagine schimbată"}
        bootloader(s)
        val v=ByteArray(16);image.version.toByteArray(Charsets.US_ASCII).copyInto(v)
        val reply=K5Protocol.request(s,byteArrayOf(0x30,5,16,0)+v)
        require(K5Protocol.isCommand(reply,0x18)&&reply.size==36){"Bootloaderul nu a acceptat versiunea"}
        for(at in image.bytes.indices step 256){
            check(active()){"Oprit; firmware incomplet"}
            s.write(K5Protocol.frame(page(image,at)))
            var ack=false
            repeat(5){
                if(!ack){val p=K5Protocol.read(s,3000)
                    if(K5Protocol.isCommand(p,0x1a)&&p.size==12&&p.copyOfRange(4,8).contentEquals(cookie)&&p[8]==(at ushr 8).toByte()&&p[9]==at.toByte()&&p[10].toInt()==0&&p[11].toInt()==0)ack=true
                    else require(K5Protocol.isCommand(p,0x18)){"Bootloader: ACK neașteptat"}
                }
            }
            check(ack){"Firmware: bloc $at neconfirmat"}
            progress(at+256)
        }
    }
}
