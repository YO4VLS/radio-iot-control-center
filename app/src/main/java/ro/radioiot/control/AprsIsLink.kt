package ro.radioiot.control
import java.io.*
import java.net.*
import java.util.concurrent.Executors

class AprsIsLink(private val packet:(AprsPacket)->Unit,private val status:(String)->Unit){
    private val pool=Executors.newSingleThreadExecutor();private val writer=Executors.newSingleThreadExecutor()
    @Volatile private var socket:Socket?=null;@Volatile private var output:BufferedWriter?=null
    @Volatile var verified=false;private set
    @Volatile private var closed=false
    val isClosed:Boolean get()=closed
    fun connect(host:String,port:Int,call:String,pass:String,filter:String){
        require(AprsProtocol.validCall(call)&&pass.matches(Regex("-1|[0-9]{1,6}"))&&filter.length<=200&&!filter.any{it=='\r'||it=='\n'})
        pool.execute{
            try{val s=Socket();socket=s;check(!closed);NetDelay.connect(s,"APRS-IS",host,port,5000);s.tcpNoDelay=true;s.soTimeout=15000
                val input=s.getInputStream().bufferedReader(Charsets.ISO_8859_1);val out=s.getOutputStream().bufferedWriter(Charsets.ISO_8859_1);output=out
                val banner=input.readLine()?:error("Server fără răspuns")
                out.write("user $call pass $pass vers RadioIoT 0.11"+if(filter.isBlank())"" else " filter $filter");out.write("\r\n");out.flush()
                status("APRS-IS: autentificare…");s.soTimeout=90000
                while(!closed){val line=input.readLine()?:break;if(line.length>1024)continue
                    if(line.startsWith("#")){if(line.contains("logresp",true)){verified=loginVerified(line,call)&&pass!="-1";status(if(verified)"APRS-IS verificat" else "APRS-IS RX-only")}}
                    else AprsProtocol.parse(line)?.let(packet)
                };if(!closed)status("APRS-IS închis")
            }catch(e:Exception){if(!closed)status("APRS-IS: ${e.message}")}finally{close()}
        }
    }
    companion object{
        fun loginVerified(line:String,call:String):Boolean{
            val tokens=line.trim().split(Regex("\\s+"))
            val i=tokens.indexOfFirst{it.equals("logresp",true)}
            return i>=0&&tokens.size>i+2&&AprsProtocol.normalize(tokens[i+1])==AprsProtocol.normalize(call)&&tokens[i+2].trimEnd(',').equals("verified",true)
        }
    }
    fun send(line:String):Boolean{
        if(!verified||closed||line.length>512||line.any{it=='\r'||it=='\n'})return false;val out=output?:return false
        return runCatching{writer.execute{try{out.write(line);out.write("\r\n");out.flush()}catch(e:Exception){status("APRS-IS scriere eșuată");close()}};true}.getOrDefault(false)
    }
    /** Changes the filter of an open connection; it sends no packet, so it needs no passcode. */
    fun ask(filter:String){val out=output;if(closed||out==null||filter.length>200||filter.any{it=='\r'||it=='\n'})return
        runCatching{writer.execute{try{out.write("#filter $filter\r\n");out.flush()}catch(e:Exception){status("APRS-IS scriere eșuată");close()}}}}
    fun close(){closed=true;verified=false;output=null;runCatching{socket?.close()};pool.shutdownNow();writer.shutdownNow()}
}
