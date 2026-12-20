package ro.radioiot.control
import android.app.*
import android.content.Intent
import android.net.Uri
import android.widget.*
import org.json.*
import java.net.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class LocalToolsPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private val pool=Executors.newSingleThreadExecutor();private var generation=0
    fun close(){generation++;pool.shutdownNow()}
    private fun request(url:String,method:String,body:String?=null):String{
        val u=URL(url);require(u.protocol=="http"||u.protocol=="https");require(u.userInfo==null)
        val c=u.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{c.connectTimeout=4000;c.readTimeout=60000;c.instanceFollowRedirects=false;c.requestMethod=method
            if(body!=null){c.doOutput=true;c.setRequestProperty("Content-Type","application/json");c.outputStream.use{it.write(body.toByteArray())}}
            require(c.responseCode in 200..299){"HTTP ${c.responseCode}"}
            return c.inputStream.use{input->val out=ByteArrayOutputStream();val b=ByteArray(4096);while(out.size()<1048576){val n=input.read(b,0,minOf(b.size,1048576-out.size()));if(n<=0)break;out.write(b,0,n)};out.toString("UTF-8")}
        }finally{c.disconnect()}
    }
    fun render(){
        ui.put(root,ui.text("AI și instrumente IoT",26f,true))
        val c=ui.card(root,"Asistent AI • server compatibil OpenAI")
        val endpoint=EditText(a).apply{hint="http://127.0.0.1:8080/v1/chat/completions";setText("http://127.0.0.1:8080/v1/chat/completions");setSingleLine(true)}
        val model=EditText(a).apply{hint="Numele modelului configurat pe server";setSingleLine(true)}
        val question=EditText(a).apply{hint="Întrebare / cod / raport dispozitiv"}
        listOf(endpoint,model,question).forEach{ui.put(c,it)}
        val result=ui.text("",14f).apply{setTextIsSelectable(true)};ui.put(c,result)
        ui.put(c,ui.button("Trimite către server"){
            val url=endpoint.text.toString().trim();val m=model.text.toString();val q=question.text.toString()
            if(m.isBlank()||q.isBlank()){result.text="Introdu modelul și întrebarea";return@button}
            val gen=generation
            AlertDialog.Builder(a).setTitle("Trimiți text către server?").setMessage(url+"\nDoar textul introdus. Nicio comandă nu este executată automat.").setNegativeButton("Renunță",null).setPositiveButton("Trimite"){_,_->
                result.text="Aștept modelul…";pool.execute{
                    val text=runCatching{val json=JSONObject().put("model",m).put("stream",false).put("messages",JSONArray().put(JSONObject().put("role","user").put("content",q)))
                        JSONObject(request(url,"POST",json.toString())).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                    }.getOrElse{"AI: "+it.message}
                    a.runOnUiThread{if(gen==generation)result.text=text}
                }
            }.show()
        })
        ui.put(c,ui.text("Necesită un server local instalat separat (de exemplu llama.cpp) pe telefon sau LAN. Aplicația nu conține un model AI.",13f))
        ui.put(c,ui.button("Instalare llama.cpp pe Android (documentație)"){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md")))}})
        ui.put(c,ui.button("Copiază comandă server local"){(a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("llama.cpp","llama-server -m /cale/model.gguf --host 127.0.0.1 --port 8080 -c 4096"))})
        val ads=ui.card(root,"ADS-B • server readsb / dump1090")
        val url=EditText(a).apply{hint="http://IP/data/aircraft.json";setSingleLine(true)};ui.put(ads,url)
        val aircraft=ui.text("",13f);ui.put(ads,aircraft)
        ui.put(ads,ui.button("Citește aeronave"){val u=url.text.toString();val gen=generation;aircraft.text="Citesc…";pool.execute{
            val text=runCatching{val arr=JSONObject(request(u,"GET")).getJSONArray("aircraft");(0 until minOf(arr.length(),100)).joinToString("\n"){val o=arr.getJSONObject(it);"${o.optString("hex")} • ${o.optString("flight")} • alt ${o.optString("alt_baro","—")} ft • ${o.optString("lat","—")}, ${o.optString("lon","—")}"}}.getOrElse{it.message?:"Eroare"}
            a.runOnUiThread{if(gen==generation)aircraft.text=text}
        }})
        val esp=ui.card(root,"ESPHome / Heltec • instrumente externe")
        val base=EditText(a).apply{hint="http://IP:6052 (dashboard ESPHome)";setSingleLine(true)};ui.put(esp,base)
        ui.put(esp,ui.button("Deschide dashboard ESPHome"){val s=base.text.toString();if(s.startsWith("http://")||s.startsWith("https://"))runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(s)))}})
        ui.put(esp,ui.text("Programarea OTA necesită ESPHome instalat și dispozitiv configurat. Flash USB ESP32, CH340/FTDI și firmware radio nu sunt implementate în această versiune.",13f))
    }
}
