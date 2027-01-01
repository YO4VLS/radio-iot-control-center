package ro.radioiot.control
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.*

/** KISS data frames have no HDLC flags or FCS; arbitrary input chunks are supported. */
class KissDecoder(private val emit:(Int,ByteArray)->Unit){
    private val buf=ByteArrayOutputStream();private var started=false;private var escaped=false;private var bad=false
    fun feed(b:ByteArray){
        for(x in b){val v=x.toInt() and 255
            if(v==0xc0){if(started&&!bad&&!escaped&&buf.size()>0){val raw=buf.toByteArray();emit(raw[0].toInt() and 255,raw.copyOfRange(1,raw.size))};buf.reset();started=true;escaped=false;bad=false;continue}
            if(!started||bad)continue
            if(escaped){when(v){0xdc->buf.write(0xc0);0xdd->buf.write(0xdb);else->bad=true};escaped=false}
            else if(v==0xdb)escaped=true else buf.write(v)
            if(buf.size()>4096){bad=true;buf.reset()}
        }
    }
    companion object{
        fun encode(frame:ByteArray,command:Int=0):ByteArray{
            require(command in 0..255&&frame.size<=4095)
            val out=ByteArrayOutputStream();out.write(0xc0)
            for(b in byteArrayOf(command.toByte())+frame)when(b.toInt() and 255){0xc0->{out.write(0xdb);out.write(0xdc)};0xdb->{out.write(0xdb);out.write(0xdd)};else->out.write(b.toInt() and 255)}
            out.write(0xc0);return out.toByteArray()
        }
    }
}
data class AprsPacket(val source:String,val destination:String,val path:List<String>,val info:String){
    fun line()=source+">"+destination+path.joinToString(",",prefix=if(path.isEmpty())"" else ",")+":"+info
}
data class AprsPosition(val lat:Double,val lon:Double,val table:Char,val symbol:Char,val comment:String="",val course:Int?=null,val speedKnots:Int?=null,val at:Long=0,/** First place after a long silence: no line leads here. */ val start:Boolean=false)
data class AprsMessage(val to:String,val text:String,val id:String?=null,val ack:String?=null,val rejection:Boolean=false,val also:String?=null)
object AprsProtocol{
    private val call=Regex("[A-Z0-9]{1,6}(-([1-9]|1[0-5]|0))?")
    fun normalize(s:String)=s.trim().uppercase(Locale.US).removeSuffix("-0")
    fun validCall(s:String)=call.matches(normalize(s))
    private fun addr(s:String,last:Boolean,command:Boolean=false):ByteArray{
        val value=normalize(s.removeSuffix("*"));require(validCall(value)){"Indicativ/SSID invalid: $s"}
        val out=value.substringBefore("-").padEnd(6).map{(it.code shl 1).toByte()}.toByteArray()
        val ssid=value.substringAfter("-","0").toInt()
        return out+byteArrayOf((0x60 or (ssid shl 1) or (if(last)1 else 0) or (if(command||s.endsWith("*"))128 else 0)).toByte())
    }
    fun encode(p:AprsPacket):ByteArray{
        require(p.path.size<=8);require(p.info.length<=256&&p.info.all{it.code in 0..255&&it!='\r'&&it!='\n'})
        val a=listOf(p.destination,p.source)+p.path
        return a.mapIndexed{i,s->addr(s,i==a.lastIndex,i==0)}.fold(byteArrayOf()){x,y->x+y}+byteArrayOf(3,0xf0.toByte())+p.info.toByteArray(Charsets.ISO_8859_1)
    }
    fun decode(frame:ByteArray):AprsPacket?{
        if(frame.size !in 16..330)return null
        val calls=mutableListOf<String>();var i=0;var ended=false
        while(i+7<=frame.size-2&&calls.size<10){
            val name=(0..5).map{((frame[i+it].toInt() and 255) shr 1).toChar()}.joinToString("").trimEnd()
            if(name.isBlank()||name.any{it.code !in 33..126})return null
            val v=frame[i+6].toInt() and 255;val ssid=(v shr 1) and 15
            calls.add(name+(if(ssid>0)"-$ssid" else "")+(if(calls.size>=2&&v and 128!=0)"*" else ""))
            i+=7;if(v and 1!=0){ended=true;break}
        }
        if(!ended||calls.size<2||i+2>frame.size||frame[i].toInt() and 0xef!=3||frame[i+1].toInt() and 255!=0xf0)return null
        if(!validCall(calls[1]))return null
        return AprsPacket(calls[1],calls[0],calls.drop(2),frame.copyOfRange(i+2,frame.size).toString(Charsets.ISO_8859_1))
    }
    fun parse(line:String):AprsPacket?{
        val gt=line.indexOf('>');val colon=line.indexOf(':',gt+1)
        if(gt<1||colon<=gt+1||line.length>1024)return null
        val src=normalize(line.substring(0,gt));if(!validCall(src))return null
        val h=line.substring(gt+1,colon).split(',');if(h.isEmpty()||h[0].isBlank())return null
        return AprsPacket(src,h[0],h.drop(1),line.substring(colon+1))
    }
    fun beacon(lat:Double,lon:Double,table:Char='/',symbol:Char='>',comment:String=""):String{
        require(lat.isFinite()&&lat in -90.0..90.0&&lon.isFinite()&&lon in -180.0..180.0)
        require(table=='/'||table=='\\'||table in '0'..'9'||table in 'A'..'Z');require(symbol.code in 33..126)
        fun fmt(v:Double,degDigits:Int,pos:Char,neg:Char):String{
            val total=(abs(v)*6000).roundToInt();val deg=total/6000;val min=(total%6000)/100.0
            return String.format(Locale.US,"%0${degDigits}d%05.2f%c",deg,min,if(v<0)neg else pos)
        }
        require(comment.length<=43&&comment.all{it.code in 32..126})
        return "!"+fmt(lat,2,'N','S')+table+fmt(lon,3,'E','W')+symbol+comment
    }
    fun position(p:AprsPacket):AprsPosition?{
        val original=p.info;if(original.isEmpty())return null
        if(original[0]=='\''||original[0]=='`')return mice(p)
        val s=when(original[0]){'!','='->original.drop(1);'/','@'->original.drop(8);';'->if(original.length>18&&original[10]=='*')original.drop(18)else return null;')'->{val k=original.indexOf('!');if(k !in 2..10)return null;original.drop(k+1)};else->return null}
        if(s.length>=19&&s[7] in "NS"&&s[17] in "EW"){
            fun degrees(v:String,d:Int,neg:Boolean):Double?{
                val d0=v.take(d).toIntOrNull()?:return null;val m=v.drop(d).replace(' ','5').toDoubleOrNull()?:return null
                if(m !in 0.0..<60.0)return null;return (d0+m/60)*(if(neg)-1 else 1)
            }
            val lat=degrees(s.substring(0,7),2,s[7]=='S')?:return null;val lon=degrees(s.substring(9,17),3,s[17]=='W')?:return null
            if(lat in -90.0..90.0&&lon in -180.0..180.0){
                // Course and speed in knots right after the symbol; a weather station keeps its wind there instead.
                val move=if(s[18]=='_')null else Regex("^([0-9]{3})/([0-9]{3})").find(s.drop(19))
                return AprsPosition(lat,lon,s[8],s[18],s.drop(19),move?.groupValues?.get(1)?.toInt()?.takeIf{it in 1..360},move?.groupValues?.get(2)?.toInt())
            }
        }
        if(s.length>=13&&(s[0]=='/'||s[0]=='\\'||s[0] in 'A'..'Z'||s[0] in 'a'..'j')){
            fun b91(v:String):Int?{var n=0;for(c in v){if(c.code !in 33..123)return null;n=n*91+c.code-33};return n}
            val y=b91(s.substring(1,5))?:return null;val x=b91(s.substring(5,9))?:return null
            val lat=90-y/380926.0;val lon=-180+x/190463.0
            if(lat in -90.0..90.0&&lon in -180.0..180.0)return AprsPosition(lat,lon,s[0],s[9],s.drop(13),if(s[10].code in 33..122)(s[10].code-33)*4 else null,if(s[11].code in 33..123)(1.08.pow(s[11].code-33)-1).roundToInt()else null)
        };return null
    }
    private fun mice(p:AprsPacket):AprsPosition?{
        val d=p.destination.substringBefore("-");val s=p.info
        if(d.length!=6||s.length<9)return null
        fun digit(c:Char):Int?=when(c){in '0'..'9'->c-'0';in 'A'..'J'->c-'A';in 'P'..'Y'->c-'P';else->null}
        val n=d.map{digit(it)?:return null}
        val min=n[2]*10+n[3]+n[4]/10.0+n[5]/100.0;if(min>=60)return null
        val lat=(n[0]*10+n[1]+min/60)*(if(d[3]>='P')1 else -1)
        var lonD=s[1].code-28;if(d[4]>='P')lonD+=100;if(lonD in 180..189)lonD-=80 else if(lonD in 190..199)lonD-=190
        var lonM=s[2].code-28;if(lonM>=60)lonM-=60;val lonH=s[3].code-28
        if(lonD !in 0..180||lonM !in 0..59||lonH !in 0..99)return null
        val lon=(lonD+(lonM+lonH/100.0)/60)*(if(d[5]>='P')-1 else 1)
        var speed=(s[4].code-28)*10+(s[5].code-28)/10;var course=((s[5].code-28)%10)*100+s[6].code-28
        if(speed>=800)speed-=800;if(course>=400)course-=400
        if(lat !in -90.0..90.0||lon !in -180.0..180.0)return null
        return AprsPosition(lat,lon,s[8],s[7],s.drop(9),course.takeIf{it in 0..360},speed.takeIf{it>=0})
    }
    fun message(to:String,text:String,id:String):String{
        require(validCall(to)&&text.length in 1..67&&text.all{it.code in 32..126&&it!='{'&&it!='|'&&it!='~'}&&id.matches(Regex("[A-Za-z0-9]{1,5}")))
        return ":"+normalize(to).padEnd(9)+":"+text+"{"+id
    }
    fun ack(to:String,id:String):String{require(validCall(to)&&id.matches(Regex("[A-Za-z0-9]{1,5}")));return ":"+normalize(to).padEnd(9)+":ack"+id}
    fun readMessage(s:String):AprsMessage?{
        if(s.length<11||s[0]!=':'||s[10]!=':')return null
        val to=s.substring(1,10).trim();val content=s.drop(11).trimEnd()
        val ack=Regex("^(ack|rej)([A-Za-z0-9]{1,5})(?:\\}.*)?$",RegexOption.IGNORE_CASE).matchEntire(content)
        if(ack!=null)return AprsMessage(to,content,ack=ack.groupValues[2],rejection=ack.groupValues[1].equals("rej",true))
        // Reply-ack of APRS 1.1: "text{MM}AA" also confirms our message AA.
        val id=Regex("\\{([A-Za-z0-9]{1,5})(?:\\}([A-Za-z0-9]{0,5}).*)?$").find(content)
        return AprsMessage(to,AprsText.show(if(id==null)content else content.substring(0,id.range.first)),id?.groupValues?.get(1),also=id?.groupValues?.get(2)?.ifEmpty{null})
    }
    fun gate(p:AprsPacket,igate:String):String?{
        if(!validCall(igate)||p.source==normalize(igate)||p.info.isEmpty()||p.info[0] in "?}"||p.info.any{it=='\r'||it=='\n'})return null
        if(p.path.any{it.trimEnd('*').uppercase(Locale.US) in setOf("TCPIP","TCPXX","NOGATE","RFONLY")||it.startsWith("q",true)})return null
        return p.copy(path=p.path+listOf("qAO",normalize(igate))).line()
    }
    fun distance(a:Double,b:Double,x:Double,y:Double):Double{
        val dlat=Math.toRadians(x-a);val dl=Math.toRadians(y-b)
        val h=sin(dlat/2).pow(2)+cos(Math.toRadians(a))*cos(Math.toRadians(x))*sin(dl/2).pow(2)
        return 6371*2*asin(sqrt(h.coerceIn(0.0,1.0)))
    }
}
