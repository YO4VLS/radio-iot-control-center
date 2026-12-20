package ro.radioiot.control
import java.io.*
import java.net.*
import java.util.concurrent.Executors

class AprsIsLink(private val packet:(AprsPacket)->Unit,private val status:(String)->Unit){
    private val pool=Executors.newSingleThreadExecutor();private val writer=Executors.newSingleThreadExecutor()
    @Volatile private var socket:Socket?=null;@Volatile private var output:BufferedWriter?=null
    @Volatile var verified=false;private set
    @Volatile private var closed=false
    fun connect(host:String,port:Int,call:String,pass:String,filter:String){
        require(AprsProtocol.validCall(call)&&pass.matches(Regex("-1|[0-9]{1,6}"))&&filter.length<=200&&!filter.any{it=='\r'||it=='\n'})
        pool.execute{
            try{val s=Socket();socket=s;check(!closed);s.connect(InetSocketAddress(host,port),5000);s.soTimeout=15000
                val input=s.getInputStream().bufferedReader(Charsets.ISO_8859_1);val out=s.getOutputStream().bufferedWriter(Charsets.ISO_8859_1);output=out
                val banner=input.readLine()?:error("Server fără răspuns")
                out.write("user $call pass $pass vers RadioIoT 0.6"+if(filter.isBlank())"" else " filter $filter");out.write("\r\n");out.flush()
                status("APRS-IS: autentificare…");s.soTimeout=0
                while(!closed){val line=input.readLine()?:break;if(line.length>1024)continue
                    if(line.startsWith("#")){if(line.contains("logresp",true)){verified=Regex("\\bverified\\b",RegexOption.IGNORE_CASE).containsMatchIn(line)&&pass!="-1";status(if(verified)"APRS-IS verificat" else "APRS-IS RX-only")}}
                    else AprsProtocol.parse(line)?.let(packet)
                };if(!closed)status("APRS-IS închis")
            }catch(e:Exception){if(!closed)status("APRS-IS: ${e.message}")}finally{close()}
        }
    }
    fun send(line:String):Boolean{
        if(!verified||closed||line.length>512||line.any{it=='\r'||it=='\n'})return false;val out=output?:return false
        return runCatching{writer.execute{try{out.write(line);out.write("\r\n");out.flush()}catch(e:Exception){status("APRS-IS scriere eșuată");close()}};true}.getOrDefault(false)
    }
    fun close(){closed=true;verified=false;output=null;runCatching{socket?.close()};pool.shutdownNow();writer.shutdownNow()}
}
