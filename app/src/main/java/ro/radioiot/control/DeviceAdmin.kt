package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.Base64

class ManagedDevices(private val a:Activity){
    private val ui=PanelUi(a)
    private val prefs=a.getSharedPreferences("managed-devices-v1",Context.MODE_PRIVATE)
    fun items():List<ManagedDevice> = ManagedDeviceRegistry.decode(prefs.getString("items","[]").orEmpty())
    private fun save(items:List<ManagedDevice>):Boolean=runCatching{
        prefs.edit().putString("items",ManagedDeviceRegistry.encode(items)).commit()
    }.getOrDefault(false)
    fun find(ip:String,network:String,site:String,mac:String)=ManagedDeviceRegistry.find(items(),ip,network,site,mac)
    fun open(d:ManagedDevice){
        if(DeviceCards.safeEndpoint(d.url)==null){Notice.makeText(a,"Configurează întâi adresa de administrare",Notice.LENGTH_LONG).show();return}
        a.startActivity(Intent(a,DeviceAdminActivity::class.java).putExtra("name",d.name.ifBlank{d.observedName})
            .putExtra("url",d.url).putExtra("recordId",d.id).putExtra("boundIp",d.boundIp)
            .putExtra("network",d.network).putExtra("site",d.site).putExtra("mac",d.mac))
    }
    fun rememberObservation(d:ManagedDevice,r:DeviceCards.Radio):Boolean{
        val list=items()
        val old=list.firstOrNull{it.id==d.id&&it.id.isNotBlank()}?:find(d.boundIp,d.network,d.site,d.mac)?:d
        if(old.id.isBlank()&&list.size>=1000)return false
        if(old.url.isNotBlank()&&DeviceCards.origin(old.url)!=DeviceCards.origin(d.url))return false
        val updated=old.copy(id=old.id.ifBlank{java.util.UUID.randomUUID().toString()},url=old.url.ifBlank{d.url},boundIp=old.boundIp.ifBlank{d.boundIp},network=old.network.ifBlank{d.network},mac=old.mac.ifBlank{d.mac},observedName=r.title,
            observedProduct=r.product,observedAt=System.currentTimeMillis(),observedFields=r.fields,observedHost=r.hostname)
        return save(ManagedDeviceRegistry.upsert(list,updated))
    }
    fun edit(existing:ManagedDevice?=null,name:String="",kind:String="",url:String="",site:String="",
        boundIp:String="",network:String="",mac:String="",favorite:Boolean?=null,onChanged:()->Unit={}){
        val box=ui.col().apply{setPadding(ui.dp(16),ui.dp(8),ui.dp(16),0)}
        fun input(label:String,h:String,v:String):EditText{
            ui.put(box,ui.text(label,12f,true),1)
            return EditText(a).apply{hint=h;setText(v);setSingleLine(true)}.also{ui.put(box,it)}
        }
        val n=input("Nume","Ex. RoLink Spot – YO4VLS",existing?.name?.ifBlank{name}?:name)
        val k=input("Tip","Nod RoLink / SvxLink",ManagedDeviceRegistry.suggestedKind(n.text.toString(),existing?.kind?.ifBlank{kind}?:kind,existing?.url?:url))
        val types=arrayOf("Nod RoLink / SvxLink","Nod radio Pi-Star / WPSD","Home Assistant","Cameră IP","Priză inteligentă","Router / Mesh","Server Linux","Senzor IoT","Dispozitiv necunoscut")
        ui.put(box,ui.button("Alege tipul"){AlertDialog.Builder(a).setTitle("Tip dispozitiv").setItems(types){_,i->k.setText(types[i])}.setNegativeButton("Renunță",null).show()},3)
        val u=input("Adresă administrare","http(s)://IP/cale",existing?.url?:url).apply{inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI}
        val loc=input("Locație (opțional)","Acasă",existing?.site?:site)
        val fav=CheckBox(a).apply{text="Afișează pe Acasă / Favorite";isChecked=favorite?:existing?.favorite?:true}
        ui.put(box,fav,3)
        val attached=boundIp.ifBlank{existing?.boundIp.orEmpty()}
        val scope=network.ifBlank{existing?.network.orEmpty()}
        ui.put(box,ui.text(if(attached.isNotBlank())"Cardul $attached va folosi aceste date și după scanare. Dacă MAC-ul nu este disponibil, verifică IP-ul când schimbi rețeaua." else "Adaugă doar echipamente proprii. Nu salva tokenuri sau parole în URL.",12f))
        val scroll=ScrollView(a).apply{addView(box)}
        val d=AlertDialog.Builder(a).setTitle("Editează dispozitivul").setView(scroll).setNegativeButton("Renunță",null).setPositiveButton("Salvează",null).create()
        d.setOnShowListener{d.getButton(-1).setOnClickListener{
            val raw=u.text.toString().trim()
            val target=if(raw.isBlank())"" else DeviceCards.safeEndpoint(raw)
            if(target==null){u.error="Adresă locală HTTP(S) validă, fără utilizator, query sau fragment";return@setOnClickListener}
            if(fav.isChecked&&target.isBlank()&&attached.isBlank()){u.error="Introdu adresa de administrare";return@setOnClickListener}
            val list=items()
            val old=existing?:if(attached.isNotBlank())find(attached,scope,site,mac) else list.lastOrNull{it.url==target&&it.site==loc.text.toString().trim()}
            if(old==null&&list.size>=1000){u.error="Maximum 1000 profiluri";return@setOnClickListener}
            val nameValue=n.text.toString().trim().take(120)
            val kindValue=ManagedDeviceRegistry.suggestedKind(nameValue,k.text.toString().trim().take(100),target)
            val sameEndpoint=old?.url?.let{DeviceCards.origin(it)==DeviceCards.origin(target)}==true
            val renamed=(old?:ManagedDevice(java.util.UUID.randomUUID().toString(),"","","","")).copy(
                name=nameValue,kind=kindValue,url=target,site=loc.text.toString().trim().take(80),
                boundIp=attached,network=scope,mac=NetworkIdentity.mac(mac).orEmpty().ifBlank{old?.mac.orEmpty()},favorite=fav.isChecked,
                observedName=if(sameEndpoint)old?.observedName.orEmpty() else "",observedProduct=if(sameEndpoint)old?.observedProduct.orEmpty() else "",
                observedAt=if(sameEndpoint)old?.observedAt?:0 else 0,observedFields=if(sameEndpoint)old?.observedFields.orEmpty() else emptyMap(),
                observedHost=if(sameEndpoint)old?.observedHost.orEmpty() else "")
            if(!save(ManagedDeviceRegistry.upsert(list,renamed))){
                Notice.makeText(a,"Salvarea nu a reușit. Datele nu au fost modificate.",Notice.LENGTH_LONG).show();return@setOnClickListener
            }
            d.dismiss();Notice.makeText(a,"Profil salvat",Notice.LENGTH_SHORT).show();onChanged()
        }};d.show()
    }
    fun render(parent:LinearLayout,compact:Boolean=false,onChanged:(()->Unit)?=null){
        parent.removeAllViews()
        ui.put(parent,ui.text("Dispozitive administrate",18f,true))
        val list=items().filter{it.favorite}
        if(list.isEmpty())ui.put(parent,ui.text("Salvează echipamente din scanare sau adaugă o adresă manual.",13f))
        list.forEachIndexed{i,d->
            val c=ui.col().apply{background=ui.shape(ui.bg,14,ui.stroke);setPadding(ui.dp(12),ui.dp(10),ui.dp(12),ui.dp(8))}
            val header=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            val icon=ModuleIcon(a,DeviceCards.icon(ManagedDeviceRegistry.suggestedKind(d.name,d.kind.ifBlank{d.observedProduct},d.url)),ui.accent)
            header.addView(icon,LinearLayout.LayoutParams(ui.dp(32),ui.dp(32)).apply{rightMargin=ui.dp(12)})
            val info=ui.col();ui.put(info,ui.text(d.name.ifBlank{d.observedName.ifBlank{d.boundIp.ifBlank{ManagedDeviceRegistry.host(d.url)}}},16f,true),2);ui.put(info,ui.text(listOf(ManagedDeviceRegistry.suggestedKind(d.name,d.kind.ifBlank{d.observedProduct},d.url),d.site).filter{it.isNotBlank()}.joinToString(" • "),12f),2)
            ui.put(info,ui.text(d.url.ifBlank{d.boundIp},12f),2);header.addView(info,LinearLayout.LayoutParams(0,-2,1f));ui.put(c,header,5)
            val button=ui.button(if(d.url.isBlank())"Configurează adresa" else "Administrare"){if(d.url.isBlank())edit(d,onChanged={if(onChanged!=null)onChanged()else render(parent,compact)}) else open(d)}
            button.setOnLongClickListener{manage(d,i,parent,compact,onChanged);true}
            header.setOnLongClickListener{manage(d,i,parent,compact,onChanged);true}
            ui.put(c,button,5)
            if(!compact)ui.put(c,ui.button("Editează / mută / elimină"){manage(d,i,parent,compact,onChanged)},0)
            ui.put(parent,c,8)
        }
        ui.put(parent,ui.button("+ Adaugă manual"){edit(onChanged={if(onChanged!=null)onChanged()else render(parent,compact)})},0)
    }
    private fun manage(d:ManagedDevice,i:Int,parent:LinearLayout,compact:Boolean,onChanged:(()->Unit)?){
        AlertDialog.Builder(a).setTitle(d.name).setItems(arrayOf("Editează","Mută mai sus","Mută mai jos","Elimină favoritul")){_,n->
            when(n){
                0->edit(d,onChanged={if(onChanged!=null)onChanged()else render(parent,compact)})
                1,2->{val list=items().toMutableList();val shown=list.filter{it.favorite};val to=i+if(n==1)-1 else 1;if(i in shown.indices&&to in shown.indices){java.util.Collections.swap(list,list.indexOf(shown[i]),list.indexOf(shown[to]));save(list);if(onChanged!=null)onChanged()else render(parent,compact)}}
                3->{save(ManagedDeviceRegistry.upsert(items(),d.copy(favorite=false)));if(onChanged!=null)onChanged()else render(parent,compact)}
            }
        }.setNegativeButton("Închide",null).show()
    }
}

/** Opt-in encrypted Basic Auth, keyed by exact origin + realm. No auto-submit. */
private class AdminSecrets(private val a:Activity){
    private val pref=a.getSharedPreferences("device-admin-secrets",Context.MODE_PRIVATE)
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey("device-admin-v1",null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder("device-admin-v1",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun store(id:String,u:String,p:String):Boolean=runCatching{
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());c.updateAAD(id.toByteArray())
        val bytes=c.doFinal(JSONArray().put(u).put(p).toString().toByteArray())
        val b=Base64.getEncoder();pref.edit().putString(id,b.encodeToString(c.iv)+":"+b.encodeToString(bytes)).apply();true
    }.getOrDefault(false)
    fun load(id:String):Pair<String,String>?=runCatching{
        val parts=pref.getString(id,null)?.split(":")?:return null;val b=Base64.getDecoder()
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.decode(parts[0])));c.updateAAD(id.toByteArray())
        val j=JSONArray(String(c.doFinal(b.decode(parts[1])),Charsets.UTF_8));j.getString(0) to j.getString(1)
    }.getOrNull()
    fun remove(id:String){pref.edit().remove(id).apply()}
    fun clear(){pref.edit().clear().apply()}
}

class DeviceAdminActivity:Activity(){
    private lateinit var web:WebView
    private lateinit var status:TextView
    private var allowedOrigin=""
    private var credentials:AlertDialog?=null
    private var destroyed=false
    override fun onCreate(state:Bundle?){
        AppTheme.apply(this)
        super.onCreate(state)
        AppTheme.window(this)
        val target=DeviceCards.safeEndpoint(intent.getStringExtra("url").orEmpty())?:run{finish();return}
        allowedOrigin=DeviceCards.origin(target)?:run{finish();return}
        val ui=PanelUi(this);val secret=AdminSecrets(this)
        val root=ui.col().apply{setPadding(ui.dp(10),ui.dp(8),ui.dp(10),0);setBackgroundColor(ui.bg)}
        val name=intent.getStringExtra("name").orEmpty()
        ui.put(root,ui.text(name.ifBlank{"Administrare dispozitiv"},19f,true),4)
        status=ui.text(target,12f);ui.put(root,status,4)
        val tools=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        fun tool(n:String,op:()->Unit){tools.addView(ui.button(n,op),LinearLayout.LayoutParams(0,-2,1f).apply{rightMargin=ui.dp(3)})}
        tool("Înapoi"){if(web.canGoBack())web.goBack() else finish()};tool("Reîncarcă"){web.reload()};tool("Închide"){finish()};ui.put(root,tools,5)
        ui.put(root,ui.button("Opțiuni / browser extern"){
            AlertDialog.Builder(this).setItems(arrayOf("Deschide în browser extern","Șterge toate autentificările salvate","Șterge sesiuni și cookie-uri WebView")){_,n->
                when(n){0->runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(web.url?.takeIf{DeviceCards.origin(it)==allowedOrigin}?:target)))}
                    1->{secret.clear();WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword();Notice.makeText(this,"Autentificări șterse",Notice.LENGTH_SHORT).show()}
                    2->{CookieManager.getInstance().removeAllCookies(null);WebStorage.getInstance().deleteAllData();web.clearCache(true);web.reload()}}
            }.setNegativeButton("Renunță",null).show()
        },5)
        ui.put(root,ui.button("Identifică din pagina deschisă"){
            val current=web.url.orEmpty()
            if(DeviceCards.origin(current)!=allowedOrigin){Notice.makeText(this,"Deschide mai întâi pagina dispozitivului",Notice.LENGTH_SHORT).show();return@button}
            // Read only visible text and title on explicit request; do not capture form values,
            // page source, cookies, passwords or tokens. Store only parsed radio fields.
            web.evaluateJavascript("(function(){return JSON.stringify({title:document.title||'',text:(document.body?document.body.innerText:'').slice(0,49152)});})()"){result->
                if(destroyed||DeviceCards.origin(web.url.orEmpty())!=allowedOrigin||web.url!=current)return@evaluateJavascript
                val parsed=runCatching{val json=org.json.JSONTokener(result).nextValue() as String
                    val o=JSONObject(json);DeviceCards.radioRendered(o.optString("title"),o.optString("text"),current)}.getOrNull()
                if(parsed==null){
                    Notice.makeText(this,"Nu am găsit câmpuri RoLink / SvxLink suficiente. Verifică pagina Status; poți alege manual tipul.",Notice.LENGTH_LONG).show()
                    return@evaluateJavascript
                }
                val record=ManagedDevice(intent.getStringExtra("recordId").orEmpty(),"","",target,intent.getStringExtra("site").orEmpty(),
                    intent.getStringExtra("boundIp").orEmpty(),intent.getStringExtra("network").orEmpty(),intent.getStringExtra("mac").orEmpty(),false)
                val details=parsed.fields.entries.joinToString("\n"){it.key+": "+it.value}
                AlertDialog.Builder(this).setTitle("Identificat: "+parsed.title)
                    .setMessage(details.ifBlank{"Pagina conține semnături de dashboard. Nu sunt disponibile valori suplimentare."}+"\n\nSalvez numai câmpurile afișate aici; datele sunt marcate cu ora citirii.")
                    .setNegativeButton("Renunță",null).setPositiveButton("Salvează pe card"){_,_->
                        val ok=ManagedDevices(this).rememberObservation(record,parsed)
                        Notice.makeText(this,if(ok)"Date salvate pe card. Revino la Rețea." else "Salvarea nu a reușit",Notice.LENGTH_LONG).show()
                    }.show()
            }
        },5)
        web=WebView(this).apply{
            settings.javaScriptEnabled=true;settings.domStorageEnabled=true
            settings.allowFileAccess=false;settings.allowContentAccess=false
            settings.setSupportMultipleWindows(false);settings.javaScriptCanOpenWindowsAutomatically=false
            settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.saveFormData=false;settings.safeBrowsingEnabled=true
            CookieManager.getInstance().setAcceptThirdPartyCookies(this,false)
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean{
                    val url=r.url.toString()
                    if(DeviceCards.origin(url)==allowedOrigin)return false
                    if(r.isForMainFrame)status.text="Navigare către altă origine blocată. Folosește browserul extern dacă ai încredere."
                    return true
                }
                override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse?{
                    val scheme=r.url.scheme
                    if(scheme in setOf("http","https")&&DeviceCards.origin(r.url.toString())!=allowedOrigin)
                        return WebResourceResponse("text/plain","UTF-8",403,"Forbidden",emptyMap(),java.io.ByteArrayInputStream(ByteArray(0)))
                    return null
                }
                override fun onPageStarted(v:WebView,url:String,favicon:android.graphics.Bitmap?){
                    if(DeviceCards.origin(url)!=allowedOrigin){v.stopLoading();status.text="Origine neautorizată";return}
                    status.text=(if(url.startsWith("http://"))"HTTP necriptat • " else "HTTPS • ")+url
                }
                override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean{AppLog.problem("WEB","administrare dispozitiv: pagina s-a oprit");finish();return true}
                override fun onReceivedSslError(v:WebView,h:SslErrorHandler,e:android.net.http.SslError){h.cancel();status.text="Certificat HTTPS invalid • conexiune refuzată"}
                override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){if(r.isForMainFrame)status.text="Pagina indisponibilă • "+e.description}
                override fun onReceivedHttpAuthRequest(v:WebView,h:HttpAuthHandler,host:String,realm:String){
                    if(destroyed||!host.equals(Uri.parse(target).host,true)||DeviceCards.origin(v.url?:target)!=allowedOrigin){h.cancel();return}
                    credentials?.cancel()
                    val id=allowedOrigin+"|"+realm;val saved=secret.load(id)
                    val form=ui.col().apply{setPadding(ui.dp(16),ui.dp(6),ui.dp(16),0)}
                    val u=EditText(this@DeviceAdminActivity).apply{hint="Utilizator";setSingleLine();setText(saved?.first.orEmpty())}
                    val p=EditText(this@DeviceAdminActivity).apply{hint="Parolă";setSingleLine();inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;setText(saved?.second.orEmpty())}
                    val remember=CheckBox(this@DeviceAdminActivity).apply{text="Salvează criptat pe telefon";isChecked=saved!=null}
                    ui.put(form,u);ui.put(form,p);ui.put(form,remember)
                    val dlg=AlertDialog.Builder(this@DeviceAdminActivity).setTitle("Autentificare • $host").setMessage(if(target.startsWith("http://"))"HTTP: parola circulă necriptată. Continuă numai în rețeaua proprie de încredere." else "Autentificare HTTP pentru această origine.").setView(form)
                        .setNegativeButton("Renunță"){_,_->h.cancel()}.setPositiveButton("Conectează"){_,_->
                            val user=u.text.toString();val pass=p.text.toString()
                            if(remember.isChecked&&!secret.store(id,user,pass))Notice.makeText(this@DeviceAdminActivity,"Parola nu a putut fi salvată",Notice.LENGTH_LONG).show()
                            if(!remember.isChecked)secret.remove(id)
                            p.text.clear();h.proceed(user,pass)
                        }.setOnCancelListener{h.cancel()}.create()
                    credentials=dlg;dlg.show()
                }
            }
        }
        root.addView(web,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        if(target.startsWith("http://"))AlertDialog.Builder(this).setTitle("Administrare HTTP locală").setMessage("Conexiunea nu este criptată. Nu folosi parole reutilizate sau rețele publice.").setNegativeButton("Renunță"){_,_->finish()}.setPositiveButton("Deschide"){_,_->web.loadUrl(target)}.setOnCancelListener{finish()}.show()
        else web.loadUrl(target)
    }
    override fun onDestroy(){destroyed=true;credentials?.cancel();if(::web.isInitialized){web.stopLoading();web.destroy()};super.onDestroy()}
}
