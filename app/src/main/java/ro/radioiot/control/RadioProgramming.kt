package ro.radioiot.control

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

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
    fun check(){
        require(number in 0..ChannelCsv.LAST){"Număr de canal 0–${ChannelCsv.LAST}"};require(name.length<=64&&comment.length<=512){"Nume sau comentariu prea lung"}
        require(hz in 100000..10_000_000_000){"Frecvență în afara intervalului 0.1–10000 MHz"};require(mode in MemoryPlan.modes){"Mod necunoscut: $mode"}
        require(duplex in MemoryPlan.duplexes){"Decalaj necunoscut: $duplex"};require(offset in 0..10_000_000_000){"Decalaj invalid"}
    }
}
/** CSV as CHIRP writes and reads it. Columns it does not know are kept. One bad line does not lose the others. */
object ChannelCsv{
    const val LAST=9999
    private val columns=listOf("Location","Name","Frequency","Duplex","Offset","Tone","rToneFreq","cToneFreq","DtcsCode","DtcsPolarity","RxDtcsCode","CrossMode","Mode","TStep","Skip","Power","Comment","URCALL","RPT1CALL","RPT2CALL","DVCODE")
    /** CHIRP refuses a line with these left empty; the values are its own defaults. */
    private val defaults=mapOf("rToneFreq" to "88.5","cToneFreq" to "88.5","DtcsCode" to "023","DtcsPolarity" to "NN","RxDtcsCode" to "023","CrossMode" to "Tone->Tone","TStep" to "5.00","Power" to "50W")
    private val numbers=listOf("rToneFreq","cToneFreq","TStep","Power")
    class Read(val channels:List<RadioChannel>,val problems:List<String>,val comments:Int)
    private class Row(val line:Int,val cells:List<String>)
    private fun quote(s:String)=if(s.any{it in ",\r\n\""})"\""+s.replace("\"","\"\"")+"\"" else s
    private fun mhz(hz:Long)="%d.%06d".format(Locale.US,hz/1000000,hz%1000000)
    /** Exact, unlike a floating point number. */
    private fun hz(text:String):Long{
        val s=text.trim().replace(',','.');if(s.isEmpty())return 0
        val (n,scale)=when{s.endsWith("kHz",true)->s.dropLast(3) to 3;s.endsWith("MHz",true)->s.dropLast(3) to 6;else->s to 6}
        val v=n.trim();require(v.length<=20&&v.matches(Regex("[0-9]*\\.?[0-9]*"))&&v.any(Char::isDigit)){"frecvență invalidă „${text.take(20)}”"}
        return try{java.math.BigDecimal(v).movePointRight(scale).longValueExact()}catch(e:ArithmeticException){throw IllegalArgumentException("frecvență invalidă „${text.take(20)}”")}
    }
    private fun parseRows(s:String,separator:Char,comment:()->Unit):List<Row>{
        val rows=mutableListOf<Row>();val row=mutableListOf<String>();val field=StringBuilder()
        var i=0;var quoted=false;var closed=false;var line=1;var start=1
        fun endField(){row.add(field.toString());field.setLength(0);closed=false}
        fun endRow(){endField();if(row.any{it.isNotBlank()})rows.add(Row(start,row.toList()));row.clear();line++;start=line;require(rows.size<=2001){"Cel mult 2000 de canale"}}
        while(i<s.length){val c=s[i++]
            if(c=='#'&&!quoted&&row.isEmpty()&&field.isEmpty()&&!closed){comment();while(i<s.length&&s[i]!='\n')i++;i++;line++;start=line;continue}
            if(quoted){if(c=='"'){if(i<s.length&&s[i]=='"'){field.append('"');i++}else{quoted=false;closed=true}}else{if(c=='\n')line++;field.append(c)}}
            else when(c){'"'->{require(field.isEmpty()&&!closed){"Ghilimele CSV invalide, linia $line"};quoted=true}
                separator->endField()
                '\r'->{if(i<s.length&&s[i]=='\n')i++;endRow()}
                '\n'->endRow()
                else->{require(!closed){"Text după ghilimele CSV, linia $line"};field.append(c)}
            }
            require(field.length<=4096){"Câmp prea lung, linia $line"}
        }
        require(!quoted){"CSV incomplet"};if(field.isNotEmpty()||row.isNotEmpty())endRow()
        return rows
    }
    /** Spreadsheets set to Romanian save with semicolons and decimal commas; both are understood. */
    fun read(text:String):Read{
        require(text.length<=1024*1024){"Fișier prea mare"};val s=text.removePrefix("\uFEFF");var comments=0
        val head=s.lineSequence().firstOrNull{it.isNotBlank()&&!it.startsWith("#")}?:error("CSV gol")
        val separator=listOf(',',';','\t').maxByOrNull{c->head.count{it==c}}!!
        val rows=parseRows(s,separator){comments++};require(rows.isNotEmpty()){"CSV gol"};val h=rows.first().cells.map{it.trim()}
        require(h.filter{it.isNotEmpty()}.let{it.distinct().size==it.size}&&h.containsAll(listOf("Location","Frequency"))){"Cap CSV CHIRP necesar"}
        val out=LinkedHashMap<Int,RadioChannel>();val problems=mutableListOf<String>()
        for(r in rows.drop(1))try{
            require(r.cells.size>=h.size){"are ${r.cells.size} coloane, nu ${h.size}"};require(r.cells.drop(h.size).all{it.isBlank()}){"are coloane în plus"}
            val m=LinkedHashMap<String,String>();h.zip(r.cells).forEach{(k,v)->if(k.isNotEmpty())m[k]=v};numbers.forEach{k->m[k]?.let{m[k]=it.trim().replace(',','.')}}
            val f=hz(m.getValue("Frequency"));if(f==0L)continue
            // CHIRP uses the only tone column for both directions.
            if("cToneFreq" !in h)m["rToneFreq"]?.let{m["cToneFreq"]=it}else if("rToneFreq" !in h)m["cToneFreq"]?.let{m["rToneFreq"]=it}
            val mode=m["Mode"].orEmpty().trim().ifEmpty{"FM"}
            val c=RadioChannel(m.getValue("Location").trim().toIntOrNull()?:throw IllegalArgumentException("număr de canal invalid"),m["Name"].orEmpty().trimEnd(),f,MemoryPlan.modes.firstOrNull{it.equals(mode,true)}?:mode,m["Duplex"].orEmpty().trim(),hz(m["Offset"].orEmpty()),m["Comment"].orEmpty(),m);c.check()
            require(c.number !in out){"canalul ${c.number} apare de două ori; am păstrat primul"};out[c.number]=c
        }catch(e:IllegalArgumentException){problems+="Linia ${r.line}: ${e.message}"}
        return Read(out.values.toList(),problems,comments)
    }
    /** For text that has to be whole. */
    fun import(s:String):List<RadioChannel> = read(s).also{require(it.problems.isEmpty()){it.problems.first()}}.channels
    /** All columns of [c] as they are written. */
    fun row(c:RadioChannel):Map<String,String>{
        val m=LinkedHashMap<String,String>();columns.forEach{k->m[k]=c.fields[k].orEmpty().ifBlank{defaults[k].orEmpty()}};c.fields.forEach{(k,v)->if(k !in m)m[k]=v}
        for(k in listOf("rToneFreq","cToneFreq"))m.getValue(k).toDoubleOrNull()?.let{m[k]="%.1f".format(Locale.US,it)};m.getValue("TStep").toDoubleOrNull()?.let{m["TStep"]="%.2f".format(Locale.US,it)};for(k in listOf("DtcsCode","RxDtcsCode"))m[k]=m.getValue(k).trim().padStart(3,'0')
        m["Location"]=c.number.toString();m["Name"]=c.name;m["Frequency"]=mhz(c.hz);m["Mode"]=c.mode;m["Duplex"]=c.duplex;m["Offset"]=mhz(c.offset);m["Comment"]=c.comment;return m
    }
    fun export(channels:List<RadioChannel>):String{
        val rows=channels.sortedBy{it.number}.map{it.check();row(it)};val h=(columns+rows.flatMap{it.keys}).distinct()
        return (listOf(h.joinToString(","){quote(it)})+rows.map{m->h.joinToString(","){quote(m[it].orEmpty())}}).joinToString("\r\n",postfix="\r\n")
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
            RadioChannel(n+1,name,hz,mode,duplex,if(duplex=="off")0 else offset,if(b[at+12].toInt() and 1!=0&&b[at+12].toInt()!=-1)"Frecvențe inversate în stație" else "",extras(b,at)).takeIf{runCatching{it.check()}.isSuccess}
        }
    }
    private val steps=listOf("2.50","5.00","6.25","10.00","12.50","25.00")
    /** Tones, step and power. The places are the same in the CHIRP driver and in the open firmware of DualTachyon. */
    private fun extras(b:ByteArray,at:Int):Map<String,String>{
        fun u(i:Int)=b[at+i].toInt() and 255
        fun side(type:Int,code:Int):Pair<String,String>?=when(type){1->MemoryPlan.tones.getOrNull(code)?.let{"Tone" to it};2,3->MemoryPlan.codes.getOrNull(code)?.let{"DTCS" to it};else->null}
        val rt=u(10) and 15;val tt=u(10) shr 4;val rx=side(rt,u(8));val tx=side(tt,u(9));val m=LinkedHashMap<String,String>()
        when{tx==null&&rx==null->m["Tone"]=""
            tx!=null&&tx.first=="Tone"&&rx==null->{m["Tone"]="Tone";m["rToneFreq"]=tx.second}
            tx!=null&&tx==rx&&tx.first=="Tone"->{m["Tone"]="TSQL";m["cToneFreq"]=tx.second}
            tx!=null&&tx==rx->{m["Tone"]="DTCS";m["DtcsCode"]=tx.second}
            else->{m["Tone"]="Cross";m["CrossMode"]="${tx?.first.orEmpty()}->${rx?.first.orEmpty()}";tx?.let{m[if(it.first=="Tone")"rToneFreq" else "DtcsCode"]=it.second};rx?.let{m[if(it.first=="Tone")"cToneFreq" else "RxDtcsCode"]=it.second}}
        }
        m["DtcsPolarity"]=(if(tt==3)"R" else "N")+(if(rt==3)"R" else "N");steps.getOrNull(u(14))?.let{m["TStep"]=it}
        // An empty byte means the values of a new channel, high power among them.
        m["Power"]=if(u(12)==255)"5.0W" else listOf("1.5W","3.0W","5.0W").getOrElse(u(12) shr 2 and 3){"5.0W"};return m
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
