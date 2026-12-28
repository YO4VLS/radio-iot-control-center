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
    private var full:android.app.Dialog?=null
    private var playing:LinearLayout?=null
    private var pageWidth=0
    companion object{
        /** Official RoLink pages, shown as they are; the application copies nothing from them. */
        val rolinkPages=listOf("Ultimele 10" to "https://admin.rolink-net.ro/status10/","Noduri fixe" to "https://admin.rolink-net.ro/fixe/","Harta nodurilor" to "https://admin.rolink-net.ro/map/","rolink.network" to "https://rolink.network/?m=ref")
        var page=0
         /** Opened as soon as the page is shown; set by the radio map. */ var start:WebReceiver?=null }
    private val cache=java.io.File(a.filesDir,"sdr-directory.json")
    fun close(){full?.dismiss();full=null;closed=true;io.shutdownNow();web?.let{it.stopLoading();it.onPause();(it.parent as? android.view.ViewGroup)?.removeView(it);it.destroy()};web=null}
    fun render(rolink:Boolean=false,compact:Boolean=false){
        if(!rolink)picker()
        val c=ui.card(root,if(rolink)"RoLink Live" else "Receptor deschis")
        webCard=c
        status=ui.text(if(rolink)if(compact)"Sursa oficială • ultimele 10 transmisii" else "Pagini ale rețelei RoLink • alege una" else "Alege un receptor din listă sau deschide un catalog.")
        ui.put(c,status!!)
        val w=newPage(rolink)
        web=w
        if(rolink){
            val first=if(compact)0 else page.coerceIn(0,rolinkPages.size-1);if(!compact){page=0
                val tabs=ArrayList<Button>();rolinkPages.forEachIndexed{i,p->tabs+=ui.chip(p.first,i==first){tabs.forEachIndexed{j,b->ui.mark(b,j==i)};load(p.second)}.apply{tag="rolink:$i"}};ui.rows(c,tabs,2,6)}
            ui.put(c,ui.button("Reîncarcă RoLink"){load(current.ifBlank{rolinkPages[first].second})})
            c.addView(w,LinearLayout.LayoutParams(-1,ui.dp(if(compact)260 else 540)))
            load(rolinkPages[first].second)
        }else{
            val now=ui.col().apply{visibility=android.view.View.GONE;tag="sdr:playing"};playing=now;ui.put(c,now,0)
            ui.put(now,ui.button("Deschide pe tot ecranul",ButtonKind.PRIMARY){fullScreen()},4)
            ui.put(now,ui.button("Oprește receptorul",ButtonKind.DANGER){stopPage()},6)
            now.addView(w,LinearLayout.LayoutParams(-1,ui.dp(220)))
            val catalogs=listOf("KiwiSDR • listă" to "https://rx.kiwisdr.com/","KiwiSDR • hartă" to "https://map.kiwisdr.com/","WebSDR" to "https://www.websdr.org/","OpenWebRX / Receiverbook" to "https://www.receiverbook.de/")
            catalogs.forEach{(n,u)->ui.put(c,ui.button(n){load(u)})}
            val address=EditText(a).apply{hint="URL receptor public";inputType=android.text.InputType.TYPE_TEXT_VARIATION_URI;setSingleLine(true);setText(prefs.getString("onlineFavorite",""))}
            ui.put(c,address)
            address.tag="sdr:url";ui.put(c,ui.button("Deschide URL"){load(address.text.toString())}.apply{tag="sdr:open"})
            ui.put(c,ui.button("Salvează receptor curent ca favorit"){if(valid(current)){prefs.edit().putString("onlineFavorite",current).apply();address.setText(current);val u=current;if(favorites.none{it.url==u}){favorites=favorites+(all.firstOrNull{it.url==u}?:WebReceiver(Uri.parse(u).host.orEmpty(),u,"",0.0,0.0));saveFavorites();show()};status?.text="Favorit salvat"}})
        }
        if(!rolink)start?.let{r->start=null;w.post{if(!closed)listen(r)}}
        ui.put(c,ui.button("Deschide în browser"){if(valid(current))a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(current)))})
    }
    /** A receiver page; also used to replace one whose process Android has stopped. */
    private fun newPage(rolink:Boolean)=WebView(a).apply{
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled=true
        settings.domStorageEnabled=true
        settings.allowFileAccess=false
        settings.allowContentAccess=false
        settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.mediaPlaybackRequiresUserGesture=true
        settings.setSupportZoom(true)
        // Pages made for a monitor are first shown whole; pages made for phones keep their own layout.
        settings.useWideViewPort=true;settings.loadWithOverviewMode=true
        settings.builtInZoomControls=true
        settings.displayZoomControls=false
        webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean{
                val url=r.url
                return if(url.scheme in listOf("https","http"))false else true
            }
            override fun onPageFinished(v:WebView,url:String){if(url!="about:blank"){current=url;fit();AppLog.note("WEB","încărcat ${Uri.parse(url).host} în ${android.os.SystemClock.elapsedRealtime()-opened} ms")};if(rolink)status?.text="Pagină încărcată • date furnizate de operator"}
            override fun onPageStarted(v:WebView,url:String,icon:android.graphics.Bitmap?){if(url!="about:blank"){opened=android.os.SystemClock.elapsedRealtime();complaints=0;AppLog.note("WEB","deschid ${Uri.parse(url).host}")}}
            override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){if(r.isForMainFrame){status?.text="Eroare pagină: "+e.description;trouble(r.url,"${e.description} (cod ${e.errorCode})")}}
            override fun onReceivedHttpError(v:WebView,r:WebResourceRequest,e:WebResourceResponse){if(r.isForMainFrame){status?.text="Serverul receptorului a răspuns cu ${e.statusCode}";trouble(r.url,"serverul a răspuns cu ${e.statusCode}")}}
            override fun onReceivedSslError(v:WebView,h:SslErrorHandler,e:android.net.http.SslError){h.cancel();status?.text="Certificat HTTPS invalid; pagina nu a fost deschisă";trouble(Uri.parse(e.url),"certificat HTTPS invalid (cod ${e.primaryError})")}
            // Without this answer Android would also close the application when a heavy page runs out of memory.
            override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean{pageDied(v,rolink,d.didCrash());return true}
        }
        webChromeClient=object:WebChromeClient(){
            override fun onConsoleMessage(m:ConsoleMessage):Boolean{if(m.messageLevel()==ConsoleMessage.MessageLevel.ERROR&&complaints++<3)AppLog.note("WEB","pagina ${Uri.parse(m.sourceId()).host}: ${m.message().take(160)}");return true}
        }
    }
    private var opened=0L;private var complaints=0
    private fun trouble(u:Uri,why:String)=AppLog.problem("WEB","${u.host}: $why")
    private fun pageDied(v:WebView,rolink:Boolean,crashed:Boolean){
        AppLog.problem("WEB","${Uri.parse(current).host}: pagina s-a oprit, "+if(crashed)"cădere în motorul web" else "memorie insuficientă")
        val home=v.parent as? android.view.ViewGroup;val place=v.layoutParams;home?.removeView(v);v.destroy();if(closed){web=null;return}
        web=newPage(rolink).also{home?.addView(it,0,place)};current="";playing?.visibility=android.view.View.GONE;full?.dismiss()
        status?.text="Pagina receptorului s-a oprit. O poți deschide din nou; dacă se repetă, alege un receptor mai simplu."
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
        ui.put(c,TrCheck(a).apply{text="Numai favorite";setTextColor(ui.fg);setOnCheckedChangeListener{_,v->onlyFavorites=v;limit=30;show()}})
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
    }
    private fun stopPage(){web?.loadUrl("about:blank");current="";playing?.visibility=android.view.View.GONE;status?.text="Receptor oprit."}
    /** Width in CSS pixels the page is laid out for; 0 keeps the page's own choice. */
    private fun fit(){if(pageWidth>0)web?.evaluateJavascript("(function(){var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m)}m.content='width=$pageWidth'})()",null)}
    /** The receiver page alone, with one row of small controls at the bottom. Closing it keeps the sound. */
    private fun fullScreen(){
        val w=web?:return;if(full!=null)return
        val home=w.parent as? android.view.ViewGroup?:return;val back=w.layoutParams;home.removeView(w)
        val d=android.app.Dialog(a,android.R.style.Theme_Material_NoActionBar);full=d;val turn=a.requestedOrientation
        val page=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.BLACK);addView(w,LinearLayout.LayoutParams(-1,0,1f))}
        val bar=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER;setBackgroundColor(ui.bg);tag="sdr:bar"}
        fun tool(label:String,name:String,op:()->Unit)=bar.addView(TrButton(a).apply{text=label;isAllCaps=false;textSize=12f*AppTheme.scale/100f;setTextColor(ui.fg);maxLines=1;contentDescription=name;tooltipText=name
            background=ui.ripple(ui.surface,10);stateListAnimator=null;minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0;setPadding(0,0,0,0);setOnClickListener{ui.action("SDR online",op)}},LinearLayout.LayoutParams(0,ui.dp(44),1f).apply{setMargins(ui.dp(2),ui.dp(2),ui.dp(2),ui.dp(2))})
        tool("‹ Înapoi","Pagina anterioară sau lista de receptoare"){if(w.canGoBack()&&w.copyBackForwardList().getItemAtIndex(w.copyBackForwardList().currentIndex-1)?.url!="about:blank")w.goBack() else d.dismiss()}
        tool("Mărime","Schimbă cât din pagină se vede"){
            pageWidth=when(pageWidth){0->600;600->900;900->1200;else->0};form.toast(if(pageWidth==0)"Mărimea aleasă de pagină" else "Pagină văzută ca pe un ecran de $pageWidth px")
            if(pageWidth==0)w.reload() else fit()}
        tool("Rotește","Rotește ecranul"){a.requestedOrientation=if(a.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE)android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE}
        tool("Reia","Reîncarcă pagina"){w.reload()}
        tool("Listă","Înapoi la lista de receptoare; sunetul continuă"){d.dismiss()}
        page.addView(bar,LinearLayout.LayoutParams(-1,-2))
        d.setContentView(page)
        d.setOnDismissListener{full=null;a.requestedOrientation=turn;val page=web?:w;(page.parent as? android.view.ViewGroup)?.removeView(page);if(!closed){home.addView(page,back);playing?.visibility=if(current.isBlank())android.view.View.GONE else android.view.View.VISIBLE}}
        d.window?.let{x->
            if(android.os.Build.VERSION.SDK_INT>=30){
                x.setDecorFitsSystemWindows(false);x.attributes=x.attributes.apply{layoutInDisplayCutoutMode=android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS}
                page.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime());v.setPadding(b.left,b.top,b.right,b.bottom);i}
            }else x.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
        d.show();d.window?.setLayout(-1,-1)
        if(android.os.Build.VERSION.SDK_INT>=30)d.window?.insetsController?.let{it.systemBarsBehavior=android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE;it.hide(android.view.WindowInsets.Type.statusBars())}
    }
    private fun valid(url:String):Boolean=runCatching{val u=Uri.parse(url);u.scheme in listOf("https","http") && !u.host.isNullOrBlank() && u.userInfo==null}.getOrDefault(false)
    private fun load(url:String){val trimmed=url.trim();if(!valid(trimmed)){status?.text="URL HTTP/HTTPS invalid";return};current=trimmed;status?.text="Se încarcă…";web?.loadUrl(trimmed);if(playing!=null){playing?.visibility=android.view.View.VISIBLE;fullScreen()}}
}
