package ro.radioiot.control

import org.json.JSONObject
import java.net.*
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.CRC32

/** Read-only identity discovery. No cloud account, device control, or password guessing. */
object IoTIdentity {
    private fun field(json:JSONObject,key:String)=if(json.isNull(key))"" else json.optString(key,"").trim().take(160)
    fun parseShelly(ip:String,raw:String):ServiceEvidence?=runCatching{
        val j=JSONObject(raw)
        val type=field(j,"type");val model=field(j,"model");val app=field(j,"app");val gen=j.optInt("gen",0)
        val knownGen1=type.startsWith("SH",true)&&field(j,"fw").isNotBlank()&&field(j,"mac").matches(Regex("[0-9a-fA-F]{12}"))
        val knownNew=gen>=2&&app.isNotBlank()&&model.isNotBlank()&&field(j,"id").startsWith("shelly",true)
        if(!knownGen1&&!knownNew)return null
        val name=app.ifBlank{type}
        ServiceEvidence(ip,"Shelly",name,"Identitate HTTP /shelly; "+if(gen>=2)"generația $gen" else "Gen1",80,"http://$ip/shelly","Shelly",model.ifBlank{type},app.ifBlank{type})
    }.getOrNull()
    fun shelly(ip:String):ServiceEvidence?=runCatching{
        val c=URL("http://$ip/shelly").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{
            c.connectTimeout=850;c.readTimeout=850;c.instanceFollowRedirects=false
            if(c.responseCode!=200)return null
            val bytes=c.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(1024)
                while(out.size()<8193){val n=input.read(buffer,0,minOf(buffer.size,8193-out.size()));if(n<=0)break;out.write(buffer,0,n)}
                out.toByteArray()
            }
            if(bytes.size>8192)return null
            parseShelly(ip,bytes.toString(Charsets.UTF_8))
        }finally{c.disconnect()}
    }.getOrNull()
    // Legacy UDP discovery encrypts only the read-only system.get_sysinfo request with rolling XOR.
    private fun legacyQuery():ByteArray{
        var key=171
        return """{"system":{"get_sysinfo":{}}}""".toByteArray().map{b->key=key xor (b.toInt() and 255);key.toByte()}.toByteArray()
    }
    private fun decodeLegacy(data:ByteArray):String{
        var key=171
        return data.map{b->val n=b.toInt() and 255;val plain=n xor key;key=n;plain.toByte()}.toByteArray().toString(Charsets.UTF_8)
    }
    // TDP v2 public identity probe (python-kasa protocol documentation/source).
    // Newer devices request an ephemeral RSA public key. We only consume the public identity fields.
    private fun modernQuery():ByteArray{
        val pub=KeyPairGenerator.getInstance("RSA").apply{initialize(2048)}.generateKeyPair().public.encoded
        val pem="-----BEGIN PUBLIC KEY-----\n"+Base64.getMimeEncoder(64,"\n".toByteArray()).encodeToString(pub)+"\n-----END PUBLIC KEY-----\n"
        val payload=JSONObject().put("params",JSONObject().put("rsa_key",pem)).toString().toByteArray(Charsets.UTF_8)
        val b=ByteBuffer.allocate(16+payload.size).put(2.toByte()).put(0.toByte()).putShort(1.toShort()).putShort(payload.size.toShort()).put(17.toByte()).put(0.toByte()).putInt(SecureRandom().nextInt()).putInt(0x5A6B7C8D).put(payload)
        val bytes=b.array()
        val crc=CRC32().apply{update(bytes)}.value.toInt()
        b.putInt(12,crc)
        return bytes
    }
    fun parseTpLink(ip:String,port:Int,data:ByteArray):ServiceEvidence?=runCatching{
        if(data.size !in 2..16384)return null
        val legacy=port==9999
        val j=if(legacy)JSONObject(decodeLegacy(data)).optJSONObject("system")?.optJSONObject("get_sysinfo") else {
            if(port !in setOf(20002,20004)||data.size<=16||data[0]!=2.toByte())return null
            JSONObject(data.copyOfRange(16,data.size).toString(Charsets.UTF_8)).optJSONObject("result")
        } ?:return null
        if(j.optInt("err_code",0)!=0)return null
        val model=field(j,if(legacy)"model" else "device_model")
        val type=if(legacy)field(j,"mic_type").ifBlank{field(j,"type")} else field(j,"device_type")
        if(model.isBlank()||type.isBlank()||!type.uppercase(java.util.Locale.ROOT).let{it.startsWith("SMART.")||it.startsWith("IOT.")})return null
        val advertisedIp=field(j,"ip")
        if(advertisedIp.isNotBlank()&&advertisedIp!=ip)return null
        val name=if(legacy)field(j,"alias") else field(j,"device_name")
        val vendor=when{type.contains("TAPO",true)->"TP-Link (Tapo)";type.contains("KASA",true)||legacy->"TP-Link (Kasa)";else->"TP-Link"}
        ServiceEvidence(ip,"TP-Link",name.ifBlank{model},"Descoperire UDP $port • $type",port,"",vendor,model,type)
    }.getOrNull()
    fun discover(allowed:Set<String>,local:String?,emit:(ServiceEvidence)->Unit){
        val old=legacyQuery()
        val basic="020000010000000000000000463cb5d3".chunked(2).map{it.toInt(16).toByte()}.toByteArray()
        val modern=runCatching{modernQuery()}.getOrDefault(basic)
        DatagramSocket(null).use{socket->
            socket.bind(InetSocketAddress(local?:"0.0.0.0",0));socket.soTimeout=250
            socket.receiveBufferSize=262144
            // Direct each packet only to the explicitly selected private host set.
            for(ip in allowed){
                if(Thread.currentThread().isInterrupted)return
                if(ip==local)continue
                val dest=InetAddress.getByName(ip)
                for((port,bytes) in listOf(9999 to old,20002 to basic,20002 to modern,20004 to modern))
                    runCatching{socket.send(DatagramPacket(bytes,bytes.size,dest,port))}
            }
            val deadline=System.nanoTime()+4_000_000_000L
            val seen=hashSetOf<ServiceEvidence>()
            while(System.nanoTime()<deadline&&!Thread.currentThread().isInterrupted){
                val packet=DatagramPacket(ByteArray(16384),16384)
                try{socket.receive(packet)}catch(_:SocketTimeoutException){continue}
                val ip=packet.address.hostAddress?:continue
                if(ip !in allowed)continue
                val e=parseTpLink(ip,packet.port,packet.data.copyOfRange(0,packet.length))?:continue
                if(seen.add(e))emit(e)
            }
        }
    }
}

