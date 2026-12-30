package ro.radioiot.control
import android.app.*
import android.widget.*
import android.text.InputType

class MqttPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private var closed=false
    fun close(){closed=true;MqttSession.changed=null}
    fun render(){
        ui.put(root,ui.text("MQTT / Senzori IoT",26f,true))
        val c=ui.card(root,"Broker MQTT 3.1.1")
        fun field(h:String,v:String="",secret:Boolean=false)=EditText(a).apply{hint=h;setText(v);setSingleLine(true);if(secret)inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD}
        // The page may be opened again while the broker is connected; the password is asked again for another connection.
        val was=MqttSession.broker
        val host=field("IP / nume broker",was?.host.orEmpty());val port=field("Port","1883");val user=field("Utilizator",was?.user.orEmpty());val pass=field("Parolă","",true)
        listOf(host,port,user,pass).forEach{ui.put(c,it)}
        val tls=TrCheck(a).apply{text="TLS (certificat valid)";setOnCheckedChangeListener{_,checked->port.setText(if(checked)"8883" else "1883")}};ui.put(c,tls);if(was!=null){tls.isChecked=was.tls;port.setText(was.port.toString())}
        val retry=TrCheck(a).apply{text="Reconectare automată (sesiune curată)";isChecked=was?.again==true};ui.put(c,retry)
        val state=ui.text("").apply{tag="mqtt:state"};ui.put(c,state)
        val log=ui.text("",13f).apply{setTextIsSelectable(true)}
        ui.put(c,ui.button("Conectează"){
            val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull();val u=user.text.toString();val pw=pass.text.toString();val secure=tls.isChecked;val auto=retry.isChecked
            if(h.isBlank()||p==null||p !in 1..65535){state.text="Host/port invalid";return@button}
            fun connect(){MqttSession.connect(MqttSession.Broker(h,p,secure,u,pw,auto))}
            if(!secure)TrDialog(a).setTitle("MQTT fără TLS").setMessage("Datele pot fi vizibile în rețea. Continuă doar într-o rețea de încredere.").setNegativeButton("Renunță",null).setPositiveButton("Conectează"){_,_->connect()}.show()else connect()
        })
        ui.put(c,ui.button("Deconectează"){MqttSession.disconnect()})
        val sub=ui.card(root,"Recepție • topic")
        val topic=field("Topic","rtl_433/#");ui.put(sub,topic)
        val subQ=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("QoS 0","QoS 1","QoS 2"))};ui.put(sub,subQ)
        ui.put(sub,ui.button("Abonează-te"){val t=topic.text.toString();val q=subQ.selectedItemPosition;MqttSession.subscribe(t,q)})
        ui.put(sub,ui.button("Preset MeshCore"){topic.setText("meshcore/#")})
        ui.put(sub,ui.button("Preset Home Assistant"){topic.setText("homeassistant/#")})
        ui.put(sub,ui.button("Șterge jurnal"){MqttSession.clear()})
        val scroll=ScrollView(a).apply{addView(log)};sub.addView(scroll,LinearLayout.LayoutParams(-1,ui.dp(240)))
        val pub=ui.card(root,"Publicare manuală")
        val dest=field("Topic exact");val payload=EditText(a).apply{hint="Payload text / JSON"};ui.put(pub,dest);ui.put(pub,payload)
        val pubQ=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("QoS 0","QoS 1","QoS 2"))};ui.put(pub,pubQ)
        ui.put(pub,ui.button("Publică fără retain"){
            val t=dest.text.toString();val v=payload.text.toString();val q=pubQ.selectedItemPosition
            TrDialog(a).setTitle("Trimiți mesaj MQTT?").setMessage("Topic: $t\nPoate acționa un dispozitiv.").setNegativeButton("Renunță",null).setPositiveButton("Trimite"){_,_->MqttSession.publish(t,v,q)}.show()
        })
        ui.put(root,ui.text("Recepționează date rtl_433, MeshCore sau HA dacă există deja un serviciu care publică în broker. Nu decodează RF direct. QoS 1/2 cu confirmări. Reconectarea reface abonamentele, dar nu retransmite automat comenzi neconfirmate. Conexiunea rămâne activă și în alte pagini, cât timp aplicația este deschisă; Android o poate opri când aplicația este în fundal.",13f))
        var drawn=""
        fun draw(){state.text=MqttSession.state;val s=MqttSession.log.toString();if(s!=drawn){drawn=s;log.text=s}}
        MqttSession.changed={if(!closed)draw()};draw()
    }
}
