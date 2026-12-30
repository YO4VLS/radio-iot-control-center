package ro.radioiot.control

import android.app.Activity
import android.widget.*
import java.net.Socket
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** Hamlib rigctld client. One explicit user command per socket. No implicit TX.
 * Audio can use a separate user-configured HTTP(S) receive stream. */
class RemoteRadioPanel(private val a:Activity,private val root:LinearLayout,private val fixedSlot:Int?=null){
    private val ui=PanelUi(a);private val pool=Executors.newSingleThreadExecutor()
    private val prefs=a.getSharedPreferences("radio_iot",0)
    @Volatile private var active=true
    private val title get()=if(slot==0)"Yaesu FT-857" else "Xiegu X6100"
    private fun mine()=SoundSession.now?.let{it.stream&&it.title==title}==true
    private var sock:Socket?=null
    private var slot=fixedSlot?:0
    fun close(){active=false;runCatching{sock?.close()};pool.shutdownNow();SoundSession.leave(this)}
    private fun stopAudio(){if(mine()&&SoundSession.active)SoundSession.stop()}
    fun render(){
        ui.put(root,ui.text(if(fixedSlot==null)"Stații la distanță" else if(slot==0)"Yaesu FT-857" else "Xiegu X6100",24f,true))
        val selector=if(fixedSlot==null)ui.card(root,"Selectează stația") else ui.col()
        val radio=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("Yaesu FT-857","Xiegu X6100"))}
        ui.put(selector,radio)
        val c=ui.card(root,"Control CAT prin Hamlib")
        val host=EditText(a).apply{hint="IP / hostname Tailscale sau LAN";setSingleLine()}
        val port=EditText(a).apply{hint="Port rigctld";inputType=2;setSingleLine()}
        val freq=EditText(a).apply{hint="Frecvență MHz";inputType=8194;setSingleLine()}
        val mode=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("USB","LSB","AM","FM","CW","CWR"))}
        val audioUrl=EditText(a).apply{hint="URL flux audio RX (opțional)";setSingleLine()}
        val status=ui.text("Neconectat");ui.put(c,status)
        fun save(){prefs.edit().putString("rigHost$slot",host.text.toString()).putString("rigPort$slot",port.text.toString()).putString("rigAudio$slot",audioUrl.text.toString()).apply()}
        fun load(){host.setText(prefs.getString("rigHost$slot",""));port.setText(prefs.getString("rigPort$slot","4532"));audioUrl.setText(prefs.getString("rigAudio$slot",""))}
        load()
        if(fixedSlot==null)radio.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,v:android.view.View?,p:Int,id:Long){if(p!=slot){save();stopAudio();slot=p;load();status.text="Neconectat"}}
        }
        listOf(host,port,freq,mode).forEach{ui.put(c,it)}
        fun request(command:String, lines:Int=1, onResult:(List<String>)->Unit){
            val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull()
            if(h.isBlank()){status.text="Scrie adresa stației: IP-ul sau numele calculatorului cu rigctld.";return}
            if(p==null||p !in 1..65535){status.text="Portul trebuie să fie un număr între 1 și 65535; de obicei 4532.";return}
            save();status.text="Interoghez rigctld…";val chosen=slot
            pool.execute{
                try{
                    val reply=Socket().use{s->
                        sock=s;s.connect(InetSocketAddress(h,p),3500);s.soTimeout=3500
                        s.getOutputStream().bufferedWriter().apply{write(command+"\n");flush()}
                        val r=s.getInputStream().bufferedReader()
                        val list=mutableListOf<String>()
                        repeat(lines){val line=r.readLine()?:error("Răspuns incomplet");list.add(line);if(line.startsWith("RPRT")&&line!="RPRT 0")error(line)}
                        list
                    }
                    a.runOnUiThread{if(active&&slot==chosen){status.text="CAT: "+reply.joinToString(" • ");onResult(reply)}}
                }catch(e:Exception){a.runOnUiThread{if(active&&slot==chosen)status.text="CAT: "+e.message}}
                finally{sock=null}
            }
        }
        ui.put(c,ui.button("Citește frecvența"){request("f"){it.firstOrNull()?.toLongOrNull()?.let{v->freq.setText(java.lang.String.format(java.util.Locale.US,"%.6f",v/1e6))}}})
        ui.put(c,ui.button("Citește modul"){request("m",2){val n=listOf("USB","LSB","AM","FM","CW","CWR").indexOf(it.first());if(n>=0)mode.setSelection(n)}})
        ui.put(c,ui.button("Aplică frecvența"){val mhz=freq.text.toString().replace(',','.').toDoubleOrNull();if(mhz==null||!mhz.isFinite()||mhz !in .03..1000.0){status.text="Frecvență invalidă"}else request("F "+(mhz*1e6).toLong()) {}})
        ui.put(c,ui.button("Aplică modul"){request("M "+mode.selectedItem.toString()+" 0") {}})
        ui.put(c,ui.button("Citește S-meter"){request("l STRENGTH") {}})
        ui.put(c,ui.button("Citește SWR (dacă rigctld suportă)"){request("l SWR"){}})
        ui.put(c,ui.text("Instalează rigctld pe calculatorul conectat prin CAT. Acces numai LAN/Tailscale; rigctld nu autentifică în mod implicit. Comenzile depind de model și firmware. TX/PTT neactivat în această versiune.",12f))
        val audio=ui.card(root,"Audio RX")
        ui.put(audio,audioUrl);val heard=ui.text("",14f,true);ui.put(audio,heard)
        fun show(){heard.text=if(mine())SoundSession.stage.text else "Oprit"}
        SoundSession.watch(this){if(active)show()};show()
        ui.put(audio,ui.button("Ascultă fluxul RX"){
            val u=audioUrl.text.toString().trim();if(!u.startsWith("http://")&&!u.startsWith("https://")){status.text="URL audio HTTP(S) necesar";return@button}
            save()
            SoundSession.play(a,SoundSession.Sound(u,title,"Stații la distanță",true))
        })
        ui.put(audio,ui.button("Oprește audio"){stopAudio()})
        ui.put(audio,ui.text("Necesită un server audio separat; stația și rigctld nu furnizează automat sunet prin TCP.",12f))
    }
}
