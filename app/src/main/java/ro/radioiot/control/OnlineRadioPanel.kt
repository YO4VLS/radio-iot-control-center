package ro.radioiot.control

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.webkit.*
import android.widget.*

/** Public web receivers use their operator's own interface, not a guessed IQ protocol.
 * No JavaScript bridge, no file access, and no TLS bypass.
 */
class OnlineRadioPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a)
    private var web:WebView?=null
    private var status:TextView?=null
    private var current=""
    private val prefs=a.getSharedPreferences("radio_iot",0)
    private val form=PanelForm(a,ui)
    private val io=java.util.concurrent.Executors.newSingleThreadExecutor()
    private var closed=false
    private var all=emptyList<WebReceiver>()
    private var favorites=emptyList<WebReceiver>()
    private var query="";private var region=0;private var type="";private var band=0;private var onlyFavorites=false;private var limit=30
    private var frequency="";private var mode="AM"
    private var list:LinearLayout?=null
    private var webCard:LinearLayout?=null
    private val cache=java.io.File(a.filesDir,"sdr-directory.json")
    fun close(){closed=true;io.shutdownNow();web?.let{it.stopLoading();it.onPause();(it.parent as? android.view.ViewGroup)?.removeView(it);it.destroy()};web=null}
    fun render(rolink:Boolean=false,compact:Boolean=false){
        if(!rolink)picker()
        val c=ui.card(root,if(rolink)"RoLink Live" else "Receptor deschis")
        webCard=c
        status=ui.text(if(rolink)"Sursa oficială • ultimele 10 transmisii" else "Alege un receptor din listă sau deschide un catalog.")
        ui.put(c,status!!)
        val w=WebView(a).apply{
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled=true
            settings.domStorageEnabled=true
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.mediaPlaybackRequiresUserGesture=true
            settings.setSupportZoom(true)
            settings.builtInZoomControls=true
            settings.displayZoomControls=false
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean{
                    val url=r.url
                    return if(url.scheme in listOf("https","http"))false else true
                }
                override fun onPageFinished(v:WebView,url:String){current=url;if(rolink)status?.text="Pagină încărcată • date furnizate de operator"}
                override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){if(r.isForMainFrame)status?.text="Eroare pagină: "+e.description}
            }
        }
        web=w
        if(rolink){
            ui.put(c,ui.button("Reîncarcă RoLink"){load("https://admin.rolink-net.ro/status10/")})
            c.addView(w,LinearLayout.LayoutParams(-1,ui.dp(if(compact)260 else 540)))
            load("https://admin.rolink-net.ro/status10/")
        }else{
            c.addView(w,LinearLayout.LayoutParams(-1,ui.dp(560)))
            val catalogs=listOf("KiwiSDR • listă" to "https://rx.kiwisdr.com/","KiwiSDR • hartă" to "https://map.kiwisdr.com/","WebSDR" to "https://www.websdr.org/","OpenWebRX / Receiverbook" to "https://www.receiverbook.de/")
            catalogs.forEach{(n,u)->ui.put(c,ui.button(n){load(u)})}
            val address=EditText(a).apply{hint="URL receptor public";inputType=android.text.InputType.TYPE_TEXT_VARIATION_URI;setSingleLine(true);setText(prefs.getString("onlineFavorite",""))}
            ui.put(c,address)
            ui.put(c,ui.button("Deschide URL"){load(address.text.toString())})
            ui.put(c,ui.button("Salvează receptor curent ca favorit"){if(valid(current)){prefs.edit().putString("onlineFavorite",current).apply();address.setText(current);val u=current;if(favorites.none{it.url==u}){favorites=favorites+(all.firstOrNull{it.url==u}?:WebReceiver(Uri.parse(u).host.orEmpty(),u,"",0.0,0.0));saveFavorites();show()};status?.text="Favorit salvat"}})
            ui.put(c,ui.button("Înapoi în pagină"){if(w.canGoBack())w.goBack()})
        }
        ui.put(c,ui.button("Deschide în browser"){if(valid(current))a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(current)))})
    }
    private fun saveFavorites(){prefs.edit().putString("onlineFavorites",SdrDirectory.write(favorites)).apply()}
    private fun here()=runCatching{HamMath.center(prefs.getString("hamLocator","").orEmpty())}.getOrNull()
    private fun picker(){
        favorites=SdrDirectory.read(prefs.getString("onlineFavorites","[]").orEmpty())
        val old=prefs.getString("onlineFavorite","").orEmpty()
        if(favorites.isEmpty()&&SdrDirectory.safe(old))favorites=listOf(WebReceiver(Uri.parse(old).host.orEmpty(),old,"",0.0,0.0))
        frequency=prefs.getString("onlineFreq","").orEmpty();mode=prefs.getString("onlineMode","AM")?:"AM"
        val c=ui.card(root,"SDR din toată lumea")
        val search=form.field{query=it;limit=30;show()}.apply{hint="Caută țară, oraș, indicativ sau antenă"}
        ui.put(c,search)
        form.pair(c,"Zona",form.spinner(SdrDirectory.regions,region){if(region!=it){region=it;limit=30;show()}},"Acoperire",form.spinner(SdrDirectory.bands,band){if(band!=it){band=it;limit=30;show()}})
        val types=listOf("" to "Toate","KiwiSDR" to "KiwiSDR","OpenWebRX" to "OpenWebRX","WebSDR" to "WebSDR")
        val row=LinearLayout(a);val buttons=ArrayList<Button>()
        types.forEach{(id,n)->val b=ui.chip(n,type==id){type=id;limit=30;types.forEachIndexed{i,t->ui.mark(buttons[i],t.first==type)};show()};b.textSize=11f*AppTheme.scale/100f;b.setPadding(0,b.paddingTop,0,b.paddingBottom);b.maxLines=1;buttons+=b;row.addView(b,LinearLayout.LayoutParams(0,-2,1f))}
        ui.put(c,row)
        ui.put(c,CheckBox(a).apply{text="Numai favorite";setTextColor(ui.fg);setOnCheckedChangeListener{_,v->onlyFavorites=v;limit=30;show()}})
        form.pair(c,"Pornește pe (MHz, opțional)",form.field(frequency,number=true){frequency=it;prefs.edit().putString("onlineFreq",it).apply()},"Mod",form.spinner(SdrDirectory.modes,SdrDirectory.modes.indexOf(mode)){mode=SdrDirectory.modes[it];prefs.edit().putString("onlineMode",mode).apply()})
        val o=ui.col().apply{tag="sdr:list"};list=o;ui.put(c,o,4)
        ui.put(c,ui.button("Actualizează lista"){download()})
        ui.put(c,ui.text("Lista publică receiverbook.de; receptoarele aparțin operatorilor lor și pot fi ocupate sau oprite. Frecvența pornește singură pe KiwiSDR și WebSDR; pe OpenWebRX numai dacă profilul activ al stației o acoperă.",12f),0)
        io.execute{val l=if(cache.exists())SdrDirectory.read(cache.readText()) else emptyList();post{all=l;show();if(l.isEmpty()||System.currentTimeMillis()-cache.lastModified()>24*3600000L)download()}}
    }
    private fun post(f:()->Unit)=a.runOnUiThread{if(!closed)f()}
    private var loading=false
    private fun download(){
        if(loading||closed)return;loading=true;show()
        io.execute{
            val r=runCatching{val l=SdrDirectory.parse(PanelForm.download(SdrDirectory.PAGE,6_000_000));val n=java.io.File(cache.path+".new");n.writeText(SdrDirectory.write(l));check(n.renameTo(cache));l}
            post{loading=false;r.onSuccess{all=it};show();r.onFailure{form.toast("Lista nu poate fi actualizată: "+(it.message?:"conexiune"))}}
        }
    }
    private fun show(){
        val o=list?:return;o.removeAllViews();val at=here()
        val found=SdrDirectory.filter(if(onlyFavorites)favorites else (favorites+all).distinctBy{it.url},query,region,type,band,at)
        val star=favorites.map{it.url}.toSet();val rows=found.sortedByDescending{it.first.url in star}
        ui.put(o,ui.text(if(loading&&all.isEmpty())"Descarc lista…" else "${rows.size} receptoare"+(if(at!=null)" • cele mai apropiate primele" else " • setează locatorul în Unelte radioamator pentru distanță"),13f),6)
        for((r,km) in rows.take(limit)){
            val line=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL;background=ui.ripple(ui.surface2,12);setPadding(ui.dp(12),ui.dp(9),ui.dp(4),ui.dp(9));isClickable=true;isFocusable=true;contentDescription="Ascultă "+r.name;setOnClickListener{listen(r)}}
            val t=ui.col();ui.put(t,ui.text(r.name,15f,true),2)
            ui.put(t,ui.text(listOf(r.type,if(r.lat==0.0&&r.lon==0.0)"" else SdrDirectory.region(r.lat,r.lon),if(r.lat!=0.0||r.lon!=0.0)km?.let{"$it km"}.orEmpty() else "").filter{it.isNotBlank()}.joinToString(" • "),12f),0)
            line.addView(t,LinearLayout.LayoutParams(0,-2,1f))
            line.addView(ui.button(if(r.url in star)"★" else "☆",ButtonKind.NORMAL){favorites=if(r.url in star)favorites.filter{it.url!=r.url} else favorites+r;saveFavorites();show()}.apply{contentDescription=if(r.url in star)"Scoate din favorite" else "Adaugă la favorite"},LinearLayout.LayoutParams(ui.dp(52),-2))
            ui.put(o,line,6)
        }
        if(rows.size>limit)ui.put(o,ui.button("Arată încă 30"){limit+=30;show()},4)
    }
    private fun listen(r:WebReceiver){
        load(SdrDirectory.tuned(r,PanelForm.mhz(frequency),mode));status?.text=r.name+"\nDacă nu auzi nimic, atinge pagina: sunetul pornește la prima atingere."
        val c=webCard?:return;c.post{var v:android.view.View=c;var y=0;while(v !is ScrollView){y+=v.top;v=v.parent as? android.view.View?:return@post};v.smoothScrollTo(0,y)}
    }
    private fun valid(url:String):Boolean=runCatching{val u=Uri.parse(url);u.scheme in listOf("https","http") && !u.host.isNullOrBlank() && u.userInfo==null}.getOrDefault(false)
    private fun load(url:String){val trimmed=url.trim();if(!valid(trimmed)){status?.text="URL HTTP/HTTPS invalid";return};current=trimmed;status?.text="Se încarcă…";web?.loadUrl(trimmed)}
}
