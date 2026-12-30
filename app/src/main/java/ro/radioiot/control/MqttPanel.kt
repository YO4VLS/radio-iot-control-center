package ro.radioiot.control
import android.app.*
import android.widget.*
import android.text.InputType
import java.util.concurrent.Executors

class MqttPanel(private val a:Activity,private val root:LinearLayout,private val onMeshcoreMessage:()->Unit={}){
    private val ui=PanelUi(a);private var client:MqttClient?=null;private var generation=0;private val pool=Executors.newCachedThreadPool()
    fun close(){LinkBook.drop(this);generation++;client?.close();client=null;pool.shutdownNow()}
    fun render(){
        ui.put(root,ui.text("MQTT / Senzori IoT",26f,true))
        val c=ui.card(root,"Broker MQTT 3.1.1")
        fun field(h:String,v:String="",secret:Boolean=false)=EditText(a).apply{hint=h;setText(v);setSingleLine(true);if(secret)inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
        val host=field("IP / nume broker");val port=field("Port","1883");val user=field("Utilizator");val pass=field("Parolă","",true)
        listOf(host,port,user,pass).forEach{ui.put(c,it)}
        val tls=TrCheck(a).apply{text="TLS (certificat valid)";setOnCheckedChangeListener{_,checked->port.setText(if(checked)"8883" else "1883")}};ui.put(c,tls)
        val retry=TrCheck(a).apply{text="Reconectare automată (sesiune curată)"};ui.put(c,retry)
        val state=ui.text("Neconectat");ui.put(c,state)
        val log=ui.text("",13f).apply{setTextIsSelectable(true)}
        fun leave(){generation++;client?.close();client=null;state.text="Deconectat"}
        ui.put(c,ui.button("Conectează"){
            val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull();val u=user.text.toString();val pw=pass.text.toString();val secure=tls.isChecked;val auto=retry.isChecked
            if(h.isBlank()||p==null||p !in 1..65535){state.text="Host/port invalid";return@button}
            fun connect(){generation++;val gen=generation;client?.close()
                val m=MqttClient({s->AppLog.event(a,"MQTT",s);a.runOnUiThread{if(gen==generation)state.text=s}},{topic,msg->a.runOnUiThread{if(gen==generation){WeatherData.mqtt(topic,msg);if(topic.startsWith("meshcore/",ignoreCase=true))onMeshcoreMessage();log.text=(log.text.toString()+"\n$topic\n$msg\n").takeLast(30000)}}})
                client=m;pool.execute{m.run(h,p,secure,u,pw,auto)}
                LinkBook.put(this,Link("mqtt","MQTT • $h:$p","MQTT",{state.text.toString()},{client?.ended==false},{leave()},{connect()}))
            }
            if(!secure)TrDialog(a).setTitle("MQTT fără TLS").setMessage("Datele pot fi vizibile în rețea. Continuă doar într-o rețea de încredere.").setNegativeButton("Renunță",null).setPositiveButton("Conectează"){_,_->connect()}.show()else connect()
        })
        ui.put(c,ui.button("Deconectează"){leave()})
        val sub=ui.card(root,"Recepție • topic")
        val topic=field("Topic","rtl_433/#");ui.put(sub,topic)
        val subQ=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("QoS 0","QoS 1","QoS 2"))};ui.put(sub,subQ)
        ui.put(sub,ui.button("Abonează-te"){val t=topic.text.toString();val q=subQ.selectedItemPosition;pool.execute{runCatching{client?.subscribe(t,q)?:error("Neconectat")}.onFailure{a.runOnUiThread{state.text=it.message}}}})
        ui.put(sub,ui.button("Preset MeshCore"){topic.setText("meshcore/#")})
        ui.put(sub,ui.button("Preset Home Assistant"){topic.setText("homeassistant/#")})
        ui.put(sub,ui.button("Șterge jurnal"){log.text=""})
        val scroll=ScrollView(a).apply{addView(log)};sub.addView(scroll,LinearLayout.LayoutParams(-1,ui.dp(240)))
        val pub=ui.card(root,"Publicare manuală")
        val dest=field("Topic exact");val payload=EditText(a).apply{hint="Payload text / JSON"};ui.put(pub,dest);ui.put(pub,payload)
        val pubQ=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("QoS 0","QoS 1","QoS 2"))};ui.put(pub,pubQ)
        ui.put(pub,ui.button("Publică fără retain"){
            val t=dest.text.toString();val v=payload.text.toString();val q=pubQ.selectedItemPosition
            TrDialog(a).setTitle("Trimiți mesaj MQTT?").setMessage("Topic: $t\nPoate acționa un dispozitiv.").setNegativeButton("Renunță",null).setPositiveButton("Trimite"){_,_->pool.execute{runCatching{client?.publish(t,v,q)?:error("Neconectat")}.onFailure{a.runOnUiThread{state.text=it.message}}}}.show()
        })
        ui.put(root,ui.text("Recepționează date rtl_433, MeshCore sau HA dacă există deja un serviciu care publică în broker. Nu decodează RF direct. QoS 1/2 cu confirmări. Reconectarea reface abonamentele, dar nu retransmite automat comenzi neconfirmate. Sesiunea se oprește la ieșirea din modul.",13f))
    }
}
