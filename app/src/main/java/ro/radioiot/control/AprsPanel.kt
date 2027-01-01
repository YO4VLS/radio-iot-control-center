package ro.radioiot.control

import android.Manifest
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.location.*
import android.net.Uri
import android.os.*
import android.view.View
import android.widget.*
import java.util.Locale
import java.util.concurrent.TimeUnit

class AprsPanel(private val a:Activity,private val root:LinearLayout,private val satellites:()->Unit={},private val receiver:(Boolean)->String?={"Receptor indisponibil"},private val transmit:(TxDraft)->Unit={}){
    private val ui=PanelUi(a);private val main=Handler(Looper.getMainLooper());private val prefs=a.getSharedPreferences("aprs_settings",Context.MODE_PRIVATE)
    private var link:KissLink?=null;private var isLink:AprsIsLink?=null;private var linkGen=0;private var isGen=0
    private var pending:(()->Unit)?=null
    private var usbReceiver:BroadcastReceiver?=null
    private var usbPending:(()->Unit)?=null;private var active=true
    private var locationListener:LocationListener?=null
    private var liveLocation:LocationListener?=null
    private var lastGps=0L
    private lateinit var trackGps:CheckBox
    private lateinit var retry:CheckBox
    private lateinit var call:EditText;private lateinit var path:EditText;private lateinit var tx:CheckBox
    private lateinit var autoAck:CheckBox;private lateinit var igate:CheckBox;private lateinit var status:TextView;private lateinit var isStatus:TextView
    private lateinit var log:TextView;private lateinit var to:EditText
    private lateinit var profile:Spinner;private lateinit var way:Spinner;private var setup:AprsSetupCard?=null;private var iss:AprsIssCard?=null;private var locator:StationLocator?=null
    private lateinit var noCall:Button
    private val stateViews=mutableMapOf<String,TextView>()
    private var saveConnection:()->Unit={}
    // What the page shows: one of the five tabs, a page of settings, a conversation, the guided setup or the card of a station.
    private val page=AprsPage(a,ui);private var tab=MAP;private var sub:String?=null;private var talk:String?=null;private var guiding=false;private var sheetKey:String?=null
    private val tabs=ArrayList<AprsPage.Tab>();private val panes=ArrayList<View>();private val subs=LinkedHashMap<String,View>();private val values=HashMap<String,TextView>();private val rows=HashMap<String,View>()
    private var side=false;private lateinit var scroll:ScrollView;private lateinit var lower:ScrollView;private lateinit var mapPane:LinearLayout;private lateinit var chatPane:LinearLayout
    private lateinit var guideBox:FrameLayout;private lateinit var controls:LinearLayout;private lateinit var sheetBox:LinearLayout;private lateinit var trackButton:Button;private lateinit var sendButton:Button;private lateinit var mapChip:Button
    private lateinit var linkTitle:TextView;private lateinit var linkIcon:ModuleIcon;private lateinit var linkDot:View
    private lateinit var threadList:LinearLayout;private lateinit var bubbles:LinearLayout;private lateinit var bubbleScroll:ScrollView;private lateinit var chatName:TextView;private lateinit var chatSeen:TextView;private lateinit var chatNote:TextView;private lateinit var input:EditText
    private lateinit var smart:CheckBox;private var bubbleWidth=0;private var talkDrawn="";private var threadsDrawn="";private var spokeOnline=false
    /** Continues by itself after the connection asked for by a send button is ready. */
    private var waiting:(()->Unit)?=null;private var waitRf=false;private var waitUntil=0L
    private val wide get()=DesktopLayout.wide(a.resources.configuration.screenWidthDp*100/AppTheme.scale)
    private var inlineMap:AprsMapView?=null
    private var filter=AprsFilter()
    private var selectedKey:String?=null
    /** Shared with the tracker service and kept between sessions. */
    private val book=AprsStore.book
    private val trails get()=book.trails
    private class StationList(val count:TextView,val list:LinearLayout,val chips:List<Button>)
    private val stationLists=mutableListOf<StationList>()
    private var refreshPending=false
    private lateinit var lat:EditText;private lateinit var lon:EditText;private lateinit var symbol:EditText;private lateinit var comment:EditText;private lateinit var interval:EditText
    private lateinit var route:Spinner
    private lateinit var trackerStatus:TextView
    private lateinit var tncLine:TextView
    /** Last TNC connected by the user. The key is excluded from backups because it holds a device or network address. */
    private var tnc:Tnc?=Tnc.parse(prefs.getString("tncAddress",null))
    private var trackerCursor=0L
    private var trackerResumeAt=System.currentTimeMillis()
    private var mapDialog:Dialog?=null
    private var mapView:AprsMapView?=null
    private var lastTrackerStatus=""
    private var setFilter:(String)->Unit={}
    private val trackerPoll=object:Runnable{
        override fun run(){if(!active)return;pollTracker();main.postDelayed(this,1500)}
    }
    private val stations get()=book.stations
    private val messages get()=book.outgoing
    private val receivedIds=linkedMapOf<String,Long>()
    private val gateSeen=linkedMapOf<String,Long>()
    private var serial=(System.currentTimeMillis()%90000).toInt();private var periodic=false
    private val ticker=object:Runnable{override fun run(){
        if(!active||!periodic)return
        runCatching{beacon(false)}.onFailure{append("Beacon periodic oprit: "+it.message);periodic=false}
        if(periodic)main.postDelayed(this,((interval.text.toString().toLongOrNull()?:5).coerceIn(2,60))*60000)
    }}
    fun close(){LinkBook.drop(this);active=false;iss?.close();iss=null;setup=null;coverMap?.close();coverMap=null;inlineMap?.close();inlineMap=null;stationLists.clear();mapDialog?.dismiss();mapDialog=null;pause();main.removeCallbacksAndMessages(null);usbReceiver?.let{runCatching{a.unregisterReceiver(it)}};usbReceiver=null;usbPending=null}
    /** Back inside the module: closes what is on top, then returns to the map. */
    fun back():Boolean{when{guiding->showTab(MAP);tab==MAP&&sheetKey!=null->closeSheet();tab==TALK&&talk!=null->openTalk(null);tab==SETUP&&sub!=null->openSub(null);tab!=MAP->showTab(MAP);else->return false};return true}
    fun pause(){AprsCheck.drop(this);waiting=null;finder?.close();beaconLocator?.stop();locator?.stop();hereLocator?.stop();periodic=false;main.removeCallbacks(trackerPoll);main.removeCallbacks(ticker);disconnectRf();disconnectIs();cancelGps();if(::tx.isInitialized)tx.isChecked=false;if(::retry.isInitialized)retry.isChecked=false;if(::igate.isInitialized)igate.isChecked=false;AprsStore.flush()}
    fun resume(){if(active){trackerResumeAt=System.currentTimeMillis();main.removeCallbacks(trackerPoll);main.post(trackerPoll)}}
    private fun cancelGps(){liveLocation?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};liveLocation=null;locationListener?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};locationListener=null}
    private fun field(h:String,v:String="",secret:Boolean=false)=EditText(a).apply{hint=h;setText(v);setSingleLine(true);if(secret)inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD}
    private fun spinner(values:List<String>)=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,values)}
    private fun check(label:String)=TrCheck(a).apply{text=label;isChecked=false}
    private fun save(){prefs.edit().putString("call",call.text.toString()).putString("path",path.text.toString()).putString("symbol",symbol.text.toString()).putString("comment",comment.text.toString()).putString("interval",interval.text.toString()).apply();Station.fromAprs(a,call.text.toString())}
    private fun own():String=AprsProtocol.normalize(call.text.toString()).also{require(AprsProtocol.validCall(it)&&it.any(Char::isDigit)&&it.any(Char::isLetter)){"Introdu indicativul tău autorizat"}}
    private fun remember(t:Tnc){tnc=t;prefs.edit().putString("tncAddress",t.store()).apply();showTnc();followStation()}
    private fun showTnc(){if(::tncLine.isInitialized)tncLine.text=tnc?.let{"TNC: ${it.name} • ${it.kind.label}"}?:"Niciun TNC ales. Caută stația cu butonul de conectare."}
    /** A TNC accepts one connection; while the tracker owns it, the screen must not open another. */
    private fun rfBusy():Boolean{val busy=AprsTrackerState.rf&&(AprsTrackerState.active||AprsTrackerState.starting);if(busy)status.text="TNC-ul este folosit de tracker. Oprește trackerul pentru o conexiune separată.";return busy}
    private fun rfPath()=AprsPath.parse(path.text.toString()).also{require(it.size<=8&&it.all{p->AprsProtocol.validCall(p)}){"Path RF invalid"}}
    fun render(){
        AprsStore.open(a);if(!prefs.contains("talkSince"))prefs.edit().putLong("talkSince",System.currentTimeMillis()).apply()
        val config=a.resources.configuration;side=SideLayout.split(wide||config.screenWidthDp>config.screenHeightDp)
        // The page fills the screen: tabs stay in place, the map takes the rest, only the lists scroll.
        scroll=root.parent as ScrollView;val content=scroll.parent as LinearLayout;content.removeAllViews()
        val stage=FrameLayout(a);val px=a.resources.displayMetrics;val panel=minOf(ui.dp(400),(px.widthPixels*.42f).toInt());bubbleWidth=((if(side)panel else px.widthPixels)*.72f).toInt()-ui.dp(28)
        mapChip=ui.chip(""){chooseAge()}.apply{tag="aprs:filter"}
        val map=AprsMapView(a,{p->if(p.own)Notice.makeText(a,"Poziția ta • ${p.source}",Notice.LENGTH_SHORT).show() else select(p.key,true,inlineMap?.onTrack!=true)},prefs.getBoolean("mapOnline",false));inlineMap=map
        val area=page.stage(map,mapChip,wide,{prefs.edit().putBoolean("mapOnline",it).apply()},{locateMe(map,it)}){showMap()}
        controls=page.column();sheetBox=page.column().apply{visibility=View.GONE;tag="aprs:sheet:place"}
        lower=LimitedScroll(a,60).apply{addView(page.column().apply{addView(controls);addView(sheetBox)})}
        mapPane=page.column();chatPane=page.column()
        val bar=LinearLayout(a).apply{background=ui.shape(ui.surface,16,ui.stroke);setPadding(ui.dp(3),ui.dp(3),ui.dp(3),ui.dp(3))}
        listOf("map" to "Hartă","list" to "Stații","chat" to "Mesaje","person" to "Agendă","gear" to "Setări").forEachIndexed{i,(icon,name)->val t=page.tab(icon,name){if(i==tab&&!guiding){if(i==TALK)openTalk(null);if(i==SETUP)openSub(null)} else showTab(i)};tabs+=t;bar.addView(t.view,LinearLayout.LayoutParams(0,-2,1f))}
        val pad=if(side)0 else ui.dp(14)
        if(side){
            content.orientation=LinearLayout.HORIZONTAL;area.background=ui.shape(ui.surface2,16);area.clipToOutline=true
            content.addView(area,LinearLayout.LayoutParams(0,-1,1f).apply{rightMargin=ui.dp(14)})
            mapPane.addView(lower,LinearLayout.LayoutParams(-1,0,1f))
            content.addView(page.column().apply{addView(bar,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=ui.dp(8)});addView(stage,LinearLayout.LayoutParams(-1,0,1f))},LinearLayout.LayoutParams(panel,-1))
        }else{
            // The map reaches both edges of the screen.
            var p:android.view.ViewParent?=content;while(p is android.view.ViewGroup&&p.id!=android.R.id.content){p.clipChildren=false;p.clipToPadding=false;p=p.parent}
            mapPane.addView(area,LinearLayout.LayoutParams(-1,0,1f));lower.setPadding(pad,ui.dp(10),pad,0);mapPane.addView(lower,LinearLayout.LayoutParams(-1,-2))
            content.addView(stage,LinearLayout.LayoutParams(-1,0,1f).apply{leftMargin=-pad;rightMargin=-pad});content.addView(bar,LinearLayout.LayoutParams(-1,-2).apply{topMargin=ui.dp(4);bottomMargin=ui.dp(6)})
        }
        scroll.setPadding(pad,0,pad,0);chatPane.setPadding(pad,0,pad,0)
        for(v in listOf(mapPane,scroll,chatPane))stage.addView(v,FrameLayout.LayoutParams(-1,-1))
        // While typing on a small screen the tabs leave their place to the text.
        if(Build.VERSION.SDK_INT>=30&&!side)bar.setOnApplyWindowInsetsListener{v,i->v.visibility=if(i.isVisible(android.view.WindowInsets.Type.ime()))View.GONE else View.VISIBLE;i}
        (root as? ResponsiveColumn)?.maxColumns=1;root.setPadding(0,ui.dp(4),0,ui.dp(10))

        val guide=AprsSetupCard(a,ui,{pick->chooseSymbol(pick)},{ok,fail->authorizeLocation{
            locator?.stop();locator=StationLocator(a,{l,_->if(active)ok(l.latitude,l.longitude)},{why->if(active)fail(why)}).also{it.start()}}},{locator?.stop();showTab(MAP)},::finishSetup);setup=guide
        guideBox=FrameLayout(a).apply{addView(guide.view)};ui.put(root,guideBox,0)
        val heard=ui.col();val chats=ui.col();val people=ui.col();val settings=ui.col();panes+=listOf(View(a),heard,chats,people,settings);for(v in listOf(heard,chats,people,settings))ui.put(root,v,0)

        settingsPages(settings)
        controlCard()
        stationPanel(heard);agenda(people);talkPages(chats)
        updateMessages();showTab(MAP);refreshStations();resume()
        // First use: offered on the page, never as a blocking window; the tabs leave it.
        if(call.text.isBlank())startSetup()
    }
    private fun show(){
        val inTalk=tab==TALK&&talk!=null;tabs.forEachIndexed{i,t->val on=i==tab&&!guiding;t.view.isSelected=on;t.view.background=ui.ripple(if(on)ui.accentSoft else Color.TRANSPARENT,13);t.icon.tint(if(on)ui.accent else ui.muted);t.name.setTextColor(if(on)ui.accent else ui.muted)}
        guideBox.visibility=if(guiding)View.VISIBLE else View.GONE;panes.forEachIndexed{i,v->v.visibility=if(i==tab&&!guiding)View.VISIBLE else View.GONE}
        mapPane.visibility=if(tab==MAP&&!guiding)View.VISIBLE else View.GONE;chatPane.visibility=if(inTalk&&!guiding)View.VISIBLE else View.GONE;scroll.visibility=if(guiding||tab!=MAP&&!inTalk)View.VISIBLE else View.GONE
        subs.forEach{(k,v)->v.visibility=if(k==(sub?:""))View.VISIBLE else View.GONE}
    }
    private fun showTab(i:Int){
        val left=tab;val moved=left!=i||guiding;if(left==SETUP&&::smart.isInitialized)keepSettings()
        guiding=false;tab=i;if(moved){sub=null;if(i!=TALK)talk=null;root.findFocus()?.clearFocus();hideKeyboard()};show()
        if(moved)scroll.scrollTo(0,0);if(i==HEARD)refreshStations();if(i==PEOPLE)showBuddies();if(i==MAP)updateMap();showTalk();showUse()
    }
    private fun hideKeyboard(){(a.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(root.windowToken,0)}
    private fun openSub(k:String?){keepSettings();sub=k;pollReach();trendAt=0;pollTrend();coverAt=0;pollCover();show();scroll.scrollTo(0,0);showUse()}
    private fun keepSettings(){save();saveConnection();updateMap()}
    private fun chooseAge(){
        val ages=listOf(null,30,60,180,360)
        TrDialog(a).setTitle("Ce stații arată harta").setItems((listOf("Toate, din ultimele 7 zile","Ultimele 30 de minute","Ultima oră","Ultimele 3 ore","Ultimele 6 ore")+"Alte filtre: sursă, tip, distanță…"+"Cât din traseu se vede…").toTypedArray()){_,i->
            if(i<ages.size){filter=filter.copy(maxAgeMinutes=ages[i]);labelChips();refreshStations()} else if(i==ages.size)showTab(HEARD) else chooseWindow()}.setNegativeButton("Închide",null).show()
    }
    /** Under the map: how APRS is used now, one button that starts everything and one that sends the position. */
    private fun controlCard(){
        val c=page.line().apply{tag="aprs:link";background=ui.ripple(ui.surface,16,ui.stroke);minimumHeight=ui.dp(60);setPadding(ui.dp(14),ui.dp(8),ui.dp(12),ui.dp(8));isClickable=true;isFocusable=true;setOnClickListener{ui.action("APRS"){chooseWay()}}}
        linkIcon=ModuleIcon(a,"phone",ui.accent);c.addView(linkIcon,LinearLayout.LayoutParams(ui.dp(24),ui.dp(24)).apply{marginEnd=ui.dp(14)})
        linkTitle=ui.text("",15.5f,true).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END};linkDot=View(a);useNow=ui.text("",13f).apply{tag="aprs:use:now";maxLines=2}
        c.addView(page.column().apply{addView(linkTitle);addView(page.line().apply{addView(linkDot,LinearLayout.LayoutParams(ui.dp(8),ui.dp(8)).apply{marginEnd=ui.dp(7)});addView(useNow,LinearLayout.LayoutParams(0,-2,1f))})},LinearLayout.LayoutParams(0,-2,1f))
        c.addView(ui.text("Schimbă ▾",14f).apply{setTextColor(ui.accent);setPadding(ui.dp(8),0,0,0)});ui.put(controls,c,6)
        trackerStatus=ui.text("",12f).apply{maxLines=3;visibility=View.GONE;tag="aprs:tracker:state";setPadding(ui.dp(4),0,ui.dp(4),0)};ui.put(controls,trackerStatus,4)
        proofText=ui.text("",13f).apply{maxLines=4;visibility=View.GONE;tag="aprs:proof";setPadding(ui.dp(4),ui.dp(2),ui.dp(4),ui.dp(2));isClickable=true;isFocusable=true;setOnClickListener{showProof()}};ui.put(controls,proofText,4)
        noCall=ui.button("Configurează APRS pas cu pas",ButtonKind.PRIMARY){startSetup()}.apply{tag="aprs:setup"};ui.put(controls,noCall,4)
        trackButton=ui.button("",ButtonKind.PRIMARY){startTracking()}.apply{tag="aprs:tracker:start"};sendButton=ui.button("Trimite acum",ButtonKind.NORMAL){beaconNow()}.apply{tag="aprs:beacon";contentDescription="Trimite poziția acum"}
        ui.put(controls,LinearLayout(a).apply{addView(trackButton,LinearLayout.LayoutParams(0,-1,1.55f));addView(sendButton,LinearLayout.LayoutParams(0,-1,1f))},2)
    }
    private val uses=listOf(Triple("phone","Doar telefonul","Prin internet. Nu îți trebuie stație."),Triple("radio","Stație Radtel","Prin Bluetooth. Emite pe radio."),Triple("network","Altă stație sau TNC","KISS prin Bluetooth, USB sau rețea."),Triple("signal","Receptor SDR","Primește pe 144,800 MHz. HackRF și PortaPack pot și emite."))
    private fun linked()=when(use()){0->isLink?.isClosed==false;SDR->SdrAprs.listening;else->link?.isClosed==false}
    /** Radio packets go through the receiver of the application, not through a station or the tracker. */
    private fun viaSdr(rf:Boolean)=rf&&use()==SDR&&!trackerHere(true)
    private fun chooseWay(){
        val on=linked()
        TrDialog(a).setTitle("Cum folosesc APRS").setSingleChoiceItems(uses.map{it.second+"\n"+it.third}.toTypedArray(),use()){d,i->d.dismiss();if(i!=use())ui.action("APRS"){chooseUse(i)}}
            .setNeutralButton(if(on)"Deconectează" else "Conectează"){_,_->ui.action("APRS"){connectUse()}}.setPositiveButton("Toate setările"){_,_->showTab(SETUP)}.setNegativeButton("Închide",null).show()
    }
    /** Starts the background tracker, which connects by itself; the position is sent only after an explicit choice. */
    private fun startTracking(){
        if(AprsTrackerState.active||AprsTrackerState.starting){AprsTrackerState.stop(a);pollTracker();return}
        if(use()==SDR){connectUse();return}
        if(runCatching{own()}.isFailure){startSetup();return}
        val net=way.selectedItemPosition!=1;val rf=way.selectedItemPosition>=1;val t=tnc
        if(rf&&t==null){say("Alege întâi stația sau TNC-ul. Apoi pornește urmărirea.");connectLink(true);return}
        val every=(interval.text.toString().toIntOrNull()?:5).let{if(smart.isChecked)"adaptiv, între 1 și $it minute" else "la $it minute"}
        TrDialog(a).setTitle("Pornești urmărirea?").setMessage("Primești stațiile și mesajele și cu ecranul stins, "+(if(rf&&net)"prin internet și prin ${t?.name}" else if(rf)"prin ${t?.name}" else "prin internet")+". O oprești din același buton sau din notificare.\n\nAlege dacă trimiți și poziția ta:\n\n"+
            (if(rf)"Stația va emite automat poziția, $every, inclusiv după reconectare.\nIndicativ: ${own()}\nCale: ${PathChoice.title(path.text.toString())}\nFrecvența este cea setată în stație; aplicația nu o poate verifica. Confirmi că ai autorizație pentru ea."+(if(!net)"" else if(AprsCheck.on(a))"\nPoziția pleacă întâi prin radio; dacă în 35 de secunde nu ajunge la server, o trimite telefonul prin internet." else "\nAceeași poziție este publicată și pe internet.")
                else "Poziția din GPS este publicată $every și poate apărea pe aprs.fi. Nu se emite nimic prin radio.")+(if(net)"\nCodul APRS (passcode) este transmis necriptat, așa cere rețeaua APRS." else "")+(if(AprsCheck.on(a))"\nAplicația citește serverul APRS, cu indicativul tău, ca să vadă dacă pachetele ajung." else ""))
            .setNegativeButton("Renunță",null).setNeutralButton("Doar ascultă"){_,_->ui.action("APRS"){begin(false)}}.setPositiveButton("Trimite poziția"){_,_->ui.action("APRS"){
                if(net&&(passField?.text?.toString()?:"-1").trim().let{it=="-1"||it.isEmpty()})askPasscode("Pornește"){begin(true)} else begin(true)}}.show()
    }
    /** Way, path, fixed station and minutes come apart, because a move is prepared before the page changes. */
    private var configure:(Boolean,Int,List<String>,Boolean,Int)->TrackerConfig={_,_,_,_,_->error("Pagina nu este gata")}
    private fun configured(publish:Boolean)=configure(publish,way.selectedItemPosition,rfPath(),prefs.getInt("profile",0)==1,interval.text.toString().toIntOrNull()?:0)
    private fun begin(publish:Boolean){
        runCatching{val c=configured(publish);c.validate()
            authorizeTracker(c.rf?.tnc?.kind){
                runCatching{
                    keepSettings();periodic=false;main.removeCallbacks(ticker)
                    if(c.rf!=null){disconnectRf();tx.isChecked=false};if(c.net){disconnectIs();sessionPass=c.pass;savePass()};igate.isChecked=false
                    AprsTrackerState.start(a,c);trackerSays("");lastTrackerStatus="";pollTracker()
                }.onFailure{trackerSays(it.message?:"Urmărirea nu a putut porni")}
            }
        }.onFailure{trackerSays(it.message?:"Configurare invalidă")}
    }
    /** Takes the running tracker to another way without stopping it. [done] runs only after it moved; until then the old way keeps working. */
    private fun moveTracker(to:Int,hops:List<String>,fixed:Boolean,minutes:Int,publish:Boolean=AprsTrackerState.wanted,ok:Boolean=false,done:()->Unit){runCatching{
        val c=configure(publish,to,hops,fixed,minutes);val t=tnc
        when(AprsRoute.next(AprsTrackerState.route,to,t!=null,publish,ok||AprsTrackerState.txAllowed(c),c.pass!="-1")){
            AprsRoute.Step.STAY->done()
            AprsRoute.Step.STATION->error("Alege întâi stația sau TNC-ul.")
            AprsRoute.Step.ASK_TX->{AprsPath.refusal(hops)?.let{error(it)}
                TrDialog(a).setTitle("Emiți poziția prin radio?").setMessage("Urmărirea trece pe ${t?.name} fără oprire.\n\nStația va emite automat poziția, ${if(smart.isChecked)"adaptiv, între 1 și $minutes minute" else "la $minutes minute"}, inclusiv după reconectare.\nIndicativ: ${c.call}\nCale: ${PathChoice.title(hops.joinToString(","))}\nFrecvența este cea setată în stație; aplicația nu o poate verifica. Confirmi că ai autorizație pentru ea.\n\nPentru aceleași setări nu te mai întreb până oprești urmărirea."+(if(to==AprsRoute.BOTH)"\n\n„Doar ascultă” oprește și trimiterea prin internet." else ""))
                    .setNegativeButton("Renunță",null).setNeutralButton("Doar ascultă"){_,_->ui.action("APRS"){moveTracker(to,hops,fixed,minutes,false,false,done)}}.setPositiveButton("Emite"){_,_->ui.action("APRS"){moveTracker(to,hops,fixed,minutes,true,true,done)}}.show()}
            AprsRoute.Step.PASSCODE->askPasscode("Continuă"){moveTracker(to,hops,fixed,minutes,publish,ok,done)}
            AprsRoute.Step.MOVE->{c.validate();authorizeTracker(c.rf?.tnc?.kind){runCatching{
                periodic=false;main.removeCallbacks(ticker);if(c.rf!=null){disconnectRf();tx.isChecked=false};if(c.net){disconnectIs();sessionPass=c.pass;savePass()}
                AprsTrackerState.move(c);done();lastTrackerStatus="";pollTracker();showUse();say(AprsRoute.title(to)+(if(c.publish)"" else " · doar ascultă"))
            }.onFailure{say(it.message?:"Calea nu a putut fi schimbată")}}}
        }
    }.onFailure{say(it.message?:"Calea nu a putut fi schimbată")}}
    /** Remembers the way in the page; the listener of the list then finds nothing left to do. */
    private fun setWay(i:Int){prefs.edit().putInt("trackerWay",i).apply();way.setSelection(i)}
    /** A list on a closed settings page reports nothing, so the way is written here. A running tracker still changes through the list, which may ask first. */
    private fun pickWay(i:Int){if(AprsTrackerState.active)way.setSelection(i) else setWay(i)}
    /** The conversation list and one conversation, like in a messaging application. */
    private fun talkPages(p:LinearLayout){
        to=AutoCompleteTextView(a).apply{setSingleLine(true);threshold=1;hint="Indicativ, de exemplu YO4VLS-7";tag="aprs:to";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setOnFocusChangeListener{_,on->if(on)setAdapter(ArrayAdapter(a,android.R.layout.simple_dropdown_item_1line,AprsBuddies.suggest(AprsBuddies.load(a),stations.values)))};setOnEditorActionListener{_,_,_->openTalk(text.toString());true}}
        val hint="Scrie indicativul, alege-l din agendă sau atinge o stație pe hartă.";val there=ui.text(hint,13f).apply{tag="aprs:to:state"}
        ui.put(p,ui.text("Mesaj nou",15f,true),0);ui.put(p,LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL;to.textSize=16f*AppTheme.scale/100f;addView(to,LinearLayout.LayoutParams(0,-2,1f));addView(ui.button("Scrie",ButtonKind.PRIMARY){openTalk(to.text.toString())}.apply{tag="aprs:to:open"},LinearLayout.LayoutParams(-2,-2))},0);ui.put(p,there,12)
        to.addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,n:Int){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,n:Int){}
            override fun afterTextChanged(s:android.text.Editable?){val q=AprsProtocol.normalize(s?.toString().orEmpty());there.text=if(q.length<3)hint else "$q: "+AprsBuddies.status(AprsBuddies.last(AprsBuddy(q),stations.values),System.currentTimeMillis())}})
        ui.put(p,ui.text("Conversații",15f,true),6);threadList=page.column().apply{tag="aprs:talks"};ui.put(p,threadList,8)
        retry=check("Repetă mesajul dacă nu este confirmat (de cel mult 3 ori, la 60 s)");ui.put(p,retry,2)
        autoAck=check("Confirmă automat mesajele primite pentru mine (emite un răspuns)");ui.put(p,autoAck,6)
        ui.put(p,ui.text("Confirmarea automată și repetarea merg cât este deschisă pagina APRS. Mesajele se păstrează 30 de zile, numai pe acest telefon.",12f))

        val head=page.line();head.addView(page.icon("back","Înapoi la conversații","aprs:talk:back"){openTalk(null)});chatName=ui.text("",17f,true).apply{tag="aprs:talk:name"};chatSeen=ui.text("",12.5f)
        head.addView(page.column().apply{setPadding(ui.dp(6),0,0,0);addView(chatName);addView(chatSeen)},LinearLayout.LayoutParams(0,-2,1f));head.addView(page.link("Schimbă","aprs:talk:change"){openTalk(null)})
        chatPane.addView(head,LinearLayout.LayoutParams(-1,-2));chatPane.addView(View(a).apply{setBackgroundColor(ui.stroke)},LinearLayout.LayoutParams(-1,ui.dp(1)))
        bubbles=page.column().apply{setPadding(0,ui.dp(10),0,ui.dp(4))};bubbleScroll=ScrollView(a).apply{isVerticalScrollBarEnabled=false;isFillViewport=true;addView(bubbles)};chatPane.addView(bubbleScroll,LinearLayout.LayoutParams(-1,0,1f))
        chatNote=ui.text("",12f).apply{setPadding(ui.dp(4),ui.dp(4),0,ui.dp(4))};chatPane.addView(chatNote)
        val count=ui.text("0/${AprsTalk.LIMIT}",12f).apply{tag="aprs:talk:count"}
        input=EditText(a).apply{this.hint="Scrie mesajul…";tag="aprs:talk:text";maxLines=3;background=null;textSize=16f*AppTheme.scale/100f;setPadding(ui.dp(16),ui.dp(10),ui.dp(6),ui.dp(10));inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            setHorizontallyScrolling(false);maxLines=3;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEND;setOnEditorActionListener{_,i,e->if(i==android.view.inputmethod.EditorInfo.IME_ACTION_SEND||e?.action==android.view.KeyEvent.ACTION_DOWN){ui.action("Mesaje APRS"){sendMessage()};true} else e!=null}
            addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,n:Int){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,n:Int){}
                override fun afterTextChanged(s:android.text.Editable?){val n=AprsTalk.plain(s?.toString().orEmpty()).length;count.text="$n/${AprsTalk.LIMIT}";count.setTextColor(if(n>AprsTalk.LIMIT)AppTheme.palette.danger else ui.muted)}})}
        val send=FrameLayout(a).apply{tag="aprs:talk:send";contentDescription="Trimite mesajul";tooltipText="Trimite mesajul";isClickable=true;isFocusable=true;background=ui.ripple(ui.accent,24);addView(ModuleIcon(a,"send",AppTheme.palette.onAccent),FrameLayout.LayoutParams(ui.dp(22),ui.dp(22),android.view.Gravity.CENTER));setOnClickListener{ui.action("Mesaje APRS"){sendMessage()}}}
        chatPane.addView(page.line().apply{background=ui.shape(ui.surface,28,ui.stroke);setPadding(0,ui.dp(4),ui.dp(4),ui.dp(4));addView(input,LinearLayout.LayoutParams(0,-2,1f));addView(count,LinearLayout.LayoutParams(-2,-2).apply{rightMargin=ui.dp(8)});addView(send,LinearLayout.LayoutParams(ui.dp(48),ui.dp(48)))},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=ui.dp(6)})
    }
    /** First the way of using APRS, then closed rows with their current value; each opens its own page. */
    private fun settingsPages(settings:LinearLayout){
        val first=ui.col();ui.put(settings,first,0);subs[""]=first
        ui.put(first,ui.text("Cum folosesc APRS",15f,true),6)
        uses.forEachIndexed{i,(icon,title,detail)->val o=page.option(icon,title,detail,"aprs:use:$i"){chooseUse(i)};useCards+=o;ui.put(first,o,8)}
        useText=ui.text("",13f).apply{tag="aprs:use:text"};ui.put(first,useText!!,6)
        useAction=ui.button("",ButtonKind.NORMAL){connectUse()}.apply{tag="aprs:use:go"};ui.put(first,useAction!!,2)
        otherRadio=ui.button("Caută altă stație prin Bluetooth",ButtonKind.NORMAL){authorizeBluetooth{findRadio()}};ui.put(first,otherRadio!!,2)
        ui.put(first,ui.text("Setări",15f,true).apply{setPadding(0,ui.dp(10),0,0)},6)
        fun sub(key:String,title:String,value:String=""):LinearLayout{
            val v=ui.text(value,13f);values[key]=v;if(key=="path")v.tag="aprs:path";val r=page.row(title,v,"aprs:set:$key"){openSub(key)};rows[key]=r;ui.put(first,r,8)
            val c=ui.col().apply{visibility=View.GONE};val head=page.line();head.addView(page.icon("back","Înapoi la setări","aprs:back:$key"){openSub(null)});head.addView(ui.text(title,19f,true),LinearLayout.LayoutParams(0,-2,1f));ui.put(c,head,8);subs[key]=c;ui.put(settings,c,0);return c
        }
        val me=sub("me","Stația mea");val where=sub("position","Trimiterea poziției");val internet=sub("internet","Internet");val radio=sub("radio","Stația radio sau TNC-ul");val route0=sub("path","Calea pachetelor radio")
        reachPage(sub("reach","Cât de departe ajung"));coverPage(sub("cover","Harta de acoperire"));trendPage(sub("trend","Istoricul propagării"));val space=sub("iss","Stația Spațială (ISS)","Treceri, rapoarte și profil");val more=sub("more","Avansat","iGate, filtre, jurnal, export GPX și CSV")

        // My station
        ui.put(me,ui.button("Reia configurarea pas cu pas",ButtonKind.NORMAL){startSetup()}.apply{tag="aprs:setup:again"})
        call=field("Indicativ-SSID",prefs.getString("call","")?:"");path=field("Path RF (ex. WIDE1-1,WIDE2-1)",prefs.getString("path","WIDE1-1,WIDE2-1")?:"")
        ui.labeled(me,"Indicativul meu, cu SSID",call,"Indicativul tău și un număr care deosebește stațiile tale, de exemplu -9 pentru mașină, -7 pentru stația de mână, -5 pentru telefon. Sunt convenții.")
        symbol=field("Tabel + simbol (ex. / > fără spațiu)",prefs.getString("symbol","/>")?:"/>");comment=field("Comentariu ASCII ≤43",prefs.getString("comment","RadioIoT")?:"RadioIoT")
        ui.put(me,ui.button("Alege simbolul din listă"){chooseSymbol()}.apply{tag="aprs:symbol"});ui.labeled(me,"Simbolul de pe hartă, ca text",symbol,"Două caractere care aleg pictograma. E mai simplu cu butonul „Alege simbolul din listă”.")
        ui.labeled(me,"Comentariu public",comment,"Text scurt văzut de toți, cel mult 43 de caractere, fără diacritice.")

        // Radio path
        ui.put(route0,ui.text("Calea spune câte repetoare APRS pot retransmite pachetul. Pentru cele mai multe situații este bună cea aleasă de profil. La internet nu contează.",14f));ui.put(route0,ui.button("Alege calea din listă",ButtonKind.PRIMARY){choosePath()})
        ui.labeled(route0,"Calea, scrisă de mine",path,"O cale mai lungă aglomerează frecvența.")
        path.addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,n:Int){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,n:Int){};override fun afterTextChanged(s:android.text.Editable?)=showUse()})

        // Internet
        isStatus=ui.text("Internet deconectat");ui.put(internet,isStatus)
        val ih=field("Server",prefs.getString("isHost","euro.aprs2.net")?:"euro.aprs2.net");val ip=field("Port",prefs.getString("isPort","14580")?:"14580");val pass=field("Passcode propriu (-1 RX)",if(sessionPass!="-1")sessionPass else codeFor(AprsPasscode.owner(call.text.toString())),true);passField=pass;passOwner=AprsPasscode.owner(call.text.toString())
        call.addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,n:Int){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,n:Int){}
            // The code of one callsign must not follow another one.
            override fun afterTextChanged(s:android.text.Editable?){val o=AprsPasscode.owner(s.toString());if(o!=passOwner){passOwner=o;sessionPass=codeFor(o);pass.setText(sessionPass)}}})
        val area=field("Filtru server",prefs.getString("isFilter","").orEmpty().let{if(it==OLD_FILTER)"" else it})
        ui.labeled(internet,"Codul APRS, passcode (-1 = doar primesc)",pass,"Un număr legat de indicativul tău, cerut de rețeaua APRS ca să poți trimite prin internet. Cu -1 vezi stațiile, dar nu trimiți nimic. Aplicația îl completează singură după ce confirmi că indicativul este al tău și îl ține minte.")
        ui.put(internet,ui.button("Completează codul pentru indicativul meu"){askPasscode("Folosește codul"){}}.apply{tag="aprs:pass:auto"})
        keepPass=check("Ține minte passcode-ul pe acest telefon, criptat").apply{tag="aprs:pass:keep";isChecked=prefs.getBoolean("passKeep",true);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("passKeep",v).apply();if(v)savePass(true) else vault.forget();showUse()}};ui.put(internet,keepPass!!)
        ui.labeled(internet,"Ce zonă primesc (filtru)",area,"Gol: 100 km în jurul tău, după poziția telefonului. r/45.0/25.0/100 înseamnă stațiile aflate la cel mult 100 km de punctul 45.0 N, 25.0 E. O zonă mare aduce mult trafic.")
        ui.labeled(internet,"Server",ih,"Calculatorul prin care primești stațiile. euro.aprs2.net alege automat un server din Europa.");ui.labeled(internet,"Port",ip,"14580 este portul obișnuit, cu filtru. Schimbă-l numai dacă serverul cere altul.")
        saveConnection={prefs.edit().putString("isHost",ih.text.toString()).putString("isPort",ip.text.toString()).putString("isFilter",area.text.toString()).apply()};setFilter={area.setText(it)}
        ui.put(internet,ui.text("Conexiunea de mai jos ține cât este deschis ecranul APRS. Pentru fundal folosește urmărirea. Conectarea nu trimite poziția ta.",12f))
        ui.rows(internet,listOf(ui.button("Conectează"){connectInternet?.invoke()},ui.button("Deconectează"){disconnectIs()}),2)
        LinkBook.put(this,Link("aprsis","APRS prin internet","APRS",{isStatus.text.toString()},{isLink?.isClosed==false},{disconnectIs();updateStates()},null))
        LinkBook.put(this,Link("aprsrf","Stație APRS","APRS",{status.text.toString()},{link?.isClosed==false},{disconnectRf();updateStates()},null))
        connectInternet={
            runCatching{sessionPass=pass.text.toString();savePass();val own=own();val h=ih.text.toString().trim();val po=ip.text.toString().toInt();val pw=pass.text.toString();val around=zone(area.text.toString());val f=AprsBuddies.filter(around,AprsBuddies.load(a));pageZone=around
                require(!AprsTrackerState.net||!AprsTrackerState.active&&!AprsTrackerState.starting){"Urmărirea este pornită și folosește deja această conexiune."};require(po in 1..65535&&h.isNotBlank())
                save();saveConnection();route.setSelection(1);disconnectIs();val gen=isGen;val l=AprsIsLink({p->main.post{if(active&&gen==isGen)receive(p,false)}},{s->AppLog.event(a,"APRS-IS",s);main.post{if(active&&gen==isGen)isStatus.text=s}});isLink=l;l.connect(h,po,own,pw,f)
            }.onFailure{isStatus.text=it.message;Notice.makeText(a,it.message?:"Conectare nereușită",Notice.LENGTH_LONG).show()}
        }

        // Sending the position
        profile=spinner(profiles);profile.setSelection(prefs.getInt("profile",0).coerceIn(0,4))
        ui.labeled(where,"Profil: unde și cum ești auzit",profile,"Profilul completează singur calea pachetelor și cât de des se trimite poziția.\n\n• Mobil: cale lungă, la 5 minute, pentru mașină sau mers.\n• Fix: cale scurtă, la 15 minute, pentru acasă.\n• Internet: fără radio.\n• ISS: calea ARISS; frecvența o pui tu în stație.\n\nAplicarea nu pornește nicio emisie.")
        ui.put(where,ui.button("Aplică profilul"){applyProfile(profile.selectedItemPosition)})
        interval=field("Interval minute (2–60)",prefs.getString("interval","5")?:"5").apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER};ui.labeled(where,"Trimite poziția la fiecare (minute, 2–60)",interval,"Fix: 15–30 de minute. Mobil: 5 minute. Mai des aglomerează frecvența.")
        smart=check("Trimite inteligent: mai des la viteză și în viraje, mai rar când stai (SmartBeaconing)").apply{tag="aprs:smart";isChecked=prefs.getBoolean("trackerSmart",false);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("trackerSmart",v).apply()}};ui.put(where,smart)
        // Older settings could keep a radio way under "only the phone": the card said internet and the tracker looked for the station.
        prefs.getInt("trackerWay",0).coerceIn(0,2).let{w->val fit=AprsRoute.agreed(use(),w);if(fit!=w)prefs.edit().putInt("use",use()).putInt("trackerWay",fit).apply()}
        ui.put(where,check("Verifică pe internet dacă pachetele mele ajung la server").apply{tag="aprs:verify";isChecked=AprsCheck.on(a);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("verify",v).apply();if(AprsTrackerState.active)say("Se aplică la următoarea pornire a urmăririi.")}})
        ui.put(where,ui.text("Pentru verificare se deschide o a doua conexiune, numai pentru citire. Merge și când emiți prin stație, dacă telefonul are internet.",12f))
        way=spinner(listOf("Internet (APRS-IS)","Radio (TNC KISS)","Internet și radio, împreună")).apply{tag="aprs:tracker:way";setSelection(prefs.getInt("trackerWay",0).coerceIn(0,2))}
        ui.labeled(where,"Urmărirea folosește",way,"Urmărirea merge și cu ecranul stins. Prin internet ajunge pe hartă fără stație radio. Prin radio folosește stația sau TNC-ul conectat și este auzită de stațiile din jur. Împreună: fiecare parte se reconectează separat, deci rămâi pe hartă și când una cade. Pachetele auzite prin radio nu sunt trimise pe internet.")
        tncLine=ui.text("",13f).apply{tag="aprs:tracker:tnc"};ui.put(where,tncLine)
        fun showWay(){tncLine.visibility=if(way.selectedItemPosition>=1)View.VISIBLE else View.GONE;showTnc()}
        way.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:AdapterView<*>?){}
            override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long){val was=prefs.getInt("trackerWay",0).coerceIn(0,2)
                // A running tracker follows; if that is refused, the list shows the old way again.
                if(was!=i&&AprsTrackerState.active&&AprsTrackerState.route!=i){way.setSelection(was);ui.action("APRS"){moveTracker(i,rfPath(),prefs.getInt("profile",0)==1,interval.text.toString().toIntOrNull()?:0){setWay(i);if(use()!=SDR)prefs.edit().putInt("use",if(i==0)0 else use().coerceAtLeast(1)).apply()}};return}
                val fits=AprsRoute.agreed(use(),i)==i
                if(was!=i)prefs.edit().putInt("use",use()).putInt("trackerWay",i).apply()
                // The card and the list say the same thing: choosing one takes the other along.
                if(!fits)chooseUse(if(i==0)0 else 1)
                showWay();showUse()}};showWay()
        route=spinner(listOf("Radio (stație sau TNC)","Internet (APRS-IS)"));route.setSelection(if(use()==0)1 else 0);ui.labeled(where,"Trimit mesajele prin",route,"Internet: ajung prin rețeaua APRS. Radio: le transmite stația ta și le aud stațiile din jur. Butonul „Trimite acum” urmează alegerea din „Cum folosesc APRS”.")
        lat=field("Latitudine",prefs.getString("fixLat","").orEmpty());lon=field("Longitudine",prefs.getString("fixLon","").orEmpty())
        val fixed=ui.foldCard(where,"Poziție fixă și trimitere cu ecranul deschis","aprs:fixed")
        ui.labeled(fixed,"Latitudine",lat,"Poziția pentru o stație fixă. Se poate lua din GPS cu butonul de mai jos.");ui.labeled(fixed,"Longitudine",lon)
        ui.put(fixed,ui.button("Ia poziția din GPS"){authorizeLocation{gps()}});ui.put(fixed,ui.button("Urmărește poziția GPS"){authorizeLocation{startGpsLive()}})
        trackGps=check("Folosește poziția GPS de moment la trimiterea periodică");ui.put(fixed,trackGps)
        ui.put(fixed,ui.button("Trimite periodic, cât este deschis ecranul"){confirm("Activezi beacon periodic cât timp modulul este deschis?"){
            require(!trackerHere(route.selectedItemPosition==0)){"Urmărirea rulează deja pe această rută"};require((interval.text.toString().toLongOrNull()?:0) in 2L..60L){"Interval invalid"};beacon(false);periodic=true;main.removeCallbacks(ticker);main.postDelayed(ticker,interval.text.toString().toLong()*60000);say("Trimiterea periodică este pornită")
        }})
        ui.put(fixed,ui.button("Oprește trimiterea periodică"){periodic=false;main.removeCallbacks(ticker);say("Trimiterea periodică este oprită")})
        configure={publish,to,hops,fixed,minutes->
            val net=to!=1;val rf=if(to>=1)TrackerRf(tnc?:error("Conectează întâi stația sau TNC-ul o dată."),hops,fixed) else null;val around=zone(area.text.toString())
            TrackerConfig(own(),ih.text.toString().trim(),ip.text.toString().toIntOrNull()?:0,pass.text.toString().trim().ifEmpty{"-1"},AprsBuddies.filter(around,AprsBuddies.load(a)),minutes,symbol.text.toString(),comment.text.toString(),publish,smart.isChecked,rf,net,AprsCheck.on(a),around)
        }

        radioPage(radio)
        iss=AprsIssCard(a,ui,space,book,{ownMapPoint()?.pos?.let{it.lat to it.lon}?:a.getSharedPreferences("radio_iot",Context.MODE_PRIVATE).getString("hamLocator","").orEmpty().takeIf{HamMath.validLocator(it)}?.let{HamMath.center(it)}},
            {AprsProtocol.normalize(call.text.toString())},{i->profile.setSelection(i);applyProfile(i)},satellites)

        // Advanced
        val state=ui.card(more,"Starea legăturilor")
        ui.rows(state,listOf("Internet","RF","GPS","Emisie RF").map{n->page.column().apply{setPadding(ui.dp(4),0,ui.dp(8),0);addView(ui.text(n,11f));val v=ui.text("—",13f,true).apply{maxLines=2};addView(v);stateViews[n]=v}},2,6)
        val gate=ui.card(more,"iGate și filtre")
        igate=check("Trimite pe internet ce aud prin radio (iGate, doar recepție)").apply{setOnCheckedChangeListener{_,checked->if(checked)TrDialog(a).setTitle("Activezi iGate public?").setMessage("Pachetele RF recepționate pot fi vizibile pe internet. Necesită cont APRS-IS verificat. Nu retransmite Internet → RF.").setNegativeButton("Nu"){_,_->isChecked=false}.setPositiveButton("Da",null).setOnCancelListener{isChecked=false}.show()}}
        ui.put(gate,igate);ui.put(gate,ui.button("Filtrele stațiilor",ButtonKind.NORMAL){showTab(HEARD)});ui.put(gate,ui.button("Zona cerută serverului",ButtonKind.NORMAL){openSub("internet")})
        ui.put(gate,TrCheck(a).apply{tag="aprs:all";text="Arată toate setările, inclusiv cele pentru celălalt mod";setTextColor(ui.fg);isChecked=prefs.getBoolean("allSettings",false);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("allSettings",v).apply();showUse()}},4)
        val journal=ui.card(more,"Jurnal și export")
        log=ui.text("",12f).apply{setTextIsSelectable(true)};journal.addView(ScrollView(a).apply{addView(log);isNestedScrollingEnabled=true;setOnTouchListener{v,_->v.parent.requestDisallowInterceptTouchEvent(true);false}},LinearLayout.LayoutParams(-1,ui.dp(200)))
        ui.put(journal,ui.button("Copiază jurnal"){(a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("APRS",log.text))}.apply{tag="aprs:log:copy"})
        ui.rows(journal,listOf(ui.button("Traseul meu (GPX)"){export(AprsExport.GPX)}.apply{tag="aprs:gpx"},ui.button("Mesajele (CSV)"){export(AprsExport.CSV)}.apply{tag="aprs:csv"}),2)
        ui.put(journal,ui.button("Șterge jurnalul și istoricul"){TrDialog(a).setTitle("Ștergi istoricul APRS?").setMessage("Se șterg stațiile, traseele, mesajele, traseul tău și jurnalul recepțiilor, inclusiv cele salvate din sesiunile anterioare.").setNegativeButton("Renunță",null).setPositiveButton("Șterge"){_,_->log.text="";AprsTrackerState.clearHistory();AprsStore.clear();updateMessages();refreshStations()}.show()})
        ui.put(journal,check("Păstrează stațiile, traseele și mesajele între sesiuni").apply{tag="aprs:keep";isChecked=prefs.getBoolean("keepHistory",true);setOnCheckedChangeListener{_,on->AprsStore.keep(a,on)}})
        ui.put(journal,ui.text("Istoricul, inclusiv traseul tău GPS din timpul urmăririi, rămâne numai pe acest telefon și nu intră în copia de siguranță. Stațiile și traseele se păstrează 7 zile, mesajele 30 de zile.",12f))
        ui.put(more,ui.text("Urmărirea merge în fundal; conexiunile, iGate și trimiterea periodică deschise din pagină se opresc la ieșire. Un pachet predat stației este confirmat numai când îl repetă un digipeater. Emisia KISS trebuie verificată pe stația ta. Harta de bază merge fără internet; străzile vin de pe OpenStreetMap.",13f))
    }
    private fun radioPage(radio:LinearLayout){
        ui.explained(radio,"Ce este KISS TNC","TNC-ul transformă sunetul radio în pachete de date. Multe stații îl au încorporat și îl oferă prin Bluetooth, USB sau rețea, într-un format numit KISS. Aplicația trimite și primește pachete; frecvența și puterea le alegi din stație.",14f)
        ui.put(radio,ui.text("$FERRITE Firmware-ul original: folosește numai recepția.",13f))
        status=ui.text("RF deconectat");ui.put(radio,status)
        tx=check("Permite emisia radio în această sesiune").apply{setOnCheckedChangeListener{_,checked->if(checked&&!allowing)TrDialog(a).setTitle("Autorizezi transmisia RF?").setMessage("Folosește propriul indicativ și frecvența autorizată. Original Radtel poate accepta cadre fără a emite. Confirmă că radio are firmware cu TX KISS.").setNegativeButton("Nu"){_,_->isChecked=false}.setPositiveButton("Da, permit TX",null).setOnCancelListener{isChecked=false}.show()}}
        ui.put(radio,tx)
        ui.put(radio,ui.button("Caută stația prin Bluetooth",ButtonKind.PRIMARY){authorizeBluetooth{findRadio()}}.apply{tag="aprs:find"})
        ui.put(radio,ui.button("Alt TNC Bluetooth, deja asociat în Android (SPP)"){authorizeBluetooth{
            if(rfBusy())return@authorizeBluetooth
            val bonded=a.getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList().orEmpty()
            if(bonded.isEmpty()){status.text="Asociază TNC SPP în setările Android";return@authorizeBluetooth}
            TrDialog(a).setTitle("Alege TNC SPP").setItems(bonded.map{"${it.name?:it.address} • ${it.address}"}.toTypedArray()){_,which->
                disconnectRf();val gen=linkGen;val p=parser(gen);link=StreamKissLink({b->p.feed(b)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.classic(bonded[which])};remember(Tnc(TncKind.SPP,bonded[which].address,0,bonded[which].name?:"TNC Bluetooth"))
            }.show()
        }})
        val host=field("de exemplu 192.168.1.20",tnc?.takeIf{it.kind==TncKind.TCP}?.target.orEmpty());val port=field("Port",tnc?.takeIf{it.kind==TncKind.TCP}?.port?.toString()?:"8001");ui.labeled(radio,"TNC prin rețea: adresa",host,"Pentru un TNC software pe PC, de exemplu Direwolf. Scrie IP-ul calculatorului; Direwolf folosește de obicei portul KISS 8001. Pentru stația Radtel nu ai nevoie de asta: ea se leagă direct prin Bluetooth.");ui.labeled(radio,"TNC prin rețea: portul",port)
        ui.put(radio,ui.button("Conectează TNC-ul din rețea"){val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull()
            if(h.isBlank()||p==null||p !in 1..65535){status.text="Scrie adresa TNC-ului și portul";return@button}
            if(rfBusy())return@button
            disconnectRf();val gen=linkGen;val parser=parser(gen);link=StreamKissLink({b->parser.feed(b)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.tcp(h,p)};remember(Tnc(TncKind.TCP,h,p,"KISS TCP"))
        })
        val usb=a.getSystemService(android.hardware.usb.UsbManager::class.java)
        val usbAction="ro.radioiot.control.APRS_USB"
        usbReceiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==usbAction){val f=usbPending;usbPending=null;f?.invoke()}}}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(usbReceiver,IntentFilter(usbAction),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(usbReceiver,IntentFilter(usbAction))
        val baud=field("Baud USB KISS","115200");ui.labeled(radio,"Viteza portului USB (baud)",baud,"Trebuie să fie aceeași ca în TNC. Valori uzuale: 9600, 57600, 115200.")
        ui.put(radio,ui.button("Conectează TNC prin cablu USB"){
            val devices=usb.deviceList.values.toList();val b=baud.text.toString().toIntOrNull()
            if(devices.isEmpty()||b==null||b !in 1200..2000000){status.text="USB/baud invalid";return@button}
            TrDialog(a).setTitle("Alege port USB TNC").setItems(devices.map{it.productName?:it.deviceName}.toTypedArray()){_,i->
                val d=devices[i]
                fun connect(){if(!active||rfBusy())return;disconnectRf();val gen=linkGen;val p=parser(gen);link=UsbKissLink({bytes->p.feed(bytes)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.open(usb,d,b)};remember(Tnc(TncKind.USB,"${d.vendorId}:${d.productId}",b,d.productName?:"TNC USB"))}
                if(usb.hasPermission(d))connect()else{usbPending={if(usb.hasPermission(d))connect()else status.text="USB refuzat"};UsbAccess.request(a, usb, d, 7613, usbAction)}
            }.show()
        })
        ui.put(radio,ui.button("Bridge alternativ nicsure (dacă BLE direct nu merge)"){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/nicsure/RT950Pro-BTLE-TCP-Bridge/releases")))}})
        ui.put(radio,ui.button("Deconectează stația"){disconnectRf()})
    }
    companion object{
        private const val MAP=0;private const val HEARD=1;private const val TALK=2;private const val PEOPLE=3;private const val SETUP=4
        private val profiles=listOf("România • mobil RF","România • fix RF","Europa / Internet","ISS VHF • 145.825 MHz","ISS UHF • 437.825 MHz")
        /** Kept until the application closes; written to storage only by [AprsPasscode], at the owner's choice. */
        private var sessionPass="-1"
        /** Written by versions up to 0.50 for everybody; it named one region. */
        private const val OLD_FILTER="r/44.45/28.55/100"
        /** Fourth choice of "Cum folosesc APRS": the receiver connected to the phone. */
        private const val SDR=3
        private var sdrCursor=0L
        private const val FERRITE="Radtel RT-950 Pro cu firmware Ferrite, setări în stație: MENU 0921 Bluetooth pornit; MENU 058 Bluetooth; MENU 053 KISS; MENU 054 frecvența 144.800 MHz (slotul C)."
    }
    private var connectInternet:(()->Unit)?=null;private val useCards=ArrayList<LinearLayout>();private var useText:TextView?=null;private var useAction:Button?=null
    private fun use()=prefs.getInt("use",if(prefs.getInt("trackerWay",0)==0)0 else 1).coerceIn(0,SDR)
    private var finder:RadioFinder?=null;private var beaconLocator:StationLocator?=null;private var allowing=false;private var passField:EditText?=null;private var passOwner="";private var keepPass:CheckBox?=null;private val vault by lazy{AprsPasscode(a)}
    /** Writes the passcode only when the owner ticked the box; a refused write is reported, never replaced by plain text. */
    /** A code filled in by the application is not stored until the owner confirms or asks for it. */
    private fun savePass(given:Boolean=false){val o=AprsPasscode.owner(call.text.toString());if(!given&&!vault.kept(o)&&passField?.text?.toString()?.trim()==AprsPasscode.of(o))return;val p=passField?.text?.toString().orEmpty().trim();if(keepPass?.isChecked==true&&AprsPasscode.valid(p)&&!vault.keep(call.text.toString(),p))say("Passcode-ul nu a putut fi păstrat criptat; rămâne numai în memorie.")}
    /** Empty means around the phone: the last position, then the fixed one, then the locator. */
    private fun zone(typed:String):String{
        if(typed.isNotBlank())return typed.trim();val m=a.getSystemService(LocationManager::class.java)
        val last=here?:if(StationLocator.allowed(a))runCatching{m.getProviders(true).mapNotNull{m.getLastKnownLocation(it)}.maxByOrNull{it.time}}.getOrNull() else null
        val at=last?.let{it.latitude to it.longitude}?:lat.text.toString().replace(',','.').toDoubleOrNull()?.let{y->lon.text.toString().replace(',','.').toDoubleOrNull()?.let{x->y to x}}
            ?:runCatching{HamMath.center(a.getSharedPreferences("radio_iot",0).getString("hamLocator","").orEmpty())}.getOrNull()
        if(at==null)say("Nu știu unde ești, deci serverul nu trimite stații din jur. Permite locația sau scrie zona în Setări → Internet.")
        return at?.let{String.format(Locale.US,"r/%.1f/%.1f/100",it.first,it.second)}.orEmpty()
    }
    private var useNow:TextView?=null;private var otherRadio:Button?=null
    private fun trackerHere(rf:Boolean)=AprsTrackerState.active&&(if(rf)AprsTrackerState.rf else AprsTrackerState.net)
    private fun need(rf:Boolean,position:Boolean)=BeaconNeed.of(runCatching{own()}.isSuccess,rf,if(trackerHere(rf))true else if(rf)link?.ready==true else isLink?.isClosed==false,
        if(trackerHere(rf))AprsTrackerState.verified(rf) else if(rf)link?.canSend==true else isLink?.verified==true,!rf&&(if(trackerHere(false))AprsTrackerState.receiveOnly else isStatus.text.contains("RX-only")),position,tx.isChecked||trackerHere(rf))
    /** The exact reason instead of a list of possible ones. */
    private fun whyNot(rf:Boolean)=when{
        trackerHere(rf)&&!AprsTrackerState.publish->"Trackerul este pornit doar pentru recepție. Oprește-l sau pornește-l cu trimiterea poziției."
        trackerHere(rf)&&rf&&!AprsTrackerState.verified(true)->"Trackerul nu are legătură cu stația."
        else->need(rf,true)?.text?:"Pachetul nu a fost acceptat. Calea trebuie să fie cea cu care a pornit trackerul."
    }
    private fun say(s:String){Notice.makeText(a,s,Notice.LENGTH_LONG).show();append(s)}
    private fun ask(title:String,text:String,yes:String,go:()->Unit){TrDialog(a).setTitle(title).setMessage(text).setNegativeButton("Renunță",null).setPositiveButton(yes){_,_->ui.action("APRS",go)}.show()}
    /** Settles what is missing for sending; true when the packet can be prepared now. [again] runs after a connection made for it. */
    private fun ready(rf:Boolean,again:()->Unit):Boolean{
        if(trackerHere(rf)&&!AprsTrackerState.publish){say(whyNot(rf));return false}
        if(viaSdr(rf)){
            if(runCatching{own()}.isFailure){say(BeaconNeed.CALL.text);startSetup();return false}
            val usb=(a.getSystemService(Context.USB_SERVICE) as android.hardware.usb.UsbManager).deviceList.values
            if(usb.none{HackRfRx.matches(it)}){say(if(usb.any{RtlNativeRx.matches(it)})"RTL-SDR poate numai să primească. Pentru emisie leagă un HackRF sau un PortaPack." else "Pentru emisie leagă un HackRF prin USB. Pe PortaPack alege întâi HackRF în meniul lui.");return false}
            return true
        }
        fun later(){waiting=again;waitRf=rf;waitUntil=System.currentTimeMillis()+45_000}
        when(val n=need(rf,true)){
            BeaconNeed.CALL->{say(n.text);startSetup();return false}
            BeaconNeed.RADIO->{if(link?.isClosed==false){later();say("Conectarea este în curs: ${status.text}")} else ask("Nu ești conectat la stație","Întâi se face legătura cu stația, apoi continui de unde ai rămas. Conectarea nu emite.","Conectează"){later();connectLink(true)};return false}
            BeaconNeed.INTERNET->{ask("Nu ești conectat la internet","Întâi se face legătura cu serverul APRS, apoi continui de unde ai rămas. Conectarea nu trimite poziția.","Conectează"){later();connectLink(false)};return false}
            BeaconNeed.PASSCODE->{askPasscode("Conectează"){connectInternet?.invoke();later()};return false}
            BeaconNeed.CHECKING->{later();say("Serverul verifică indicativul…");return false}
            BeaconNeed.RECEIVE_ONLY->{say(n.text);return false}
            else->return true
        }
    }
    private fun checkWaiting(){
        val w=waiting?:return
        when(need(waitRf,true)){
            BeaconNeed.RADIO,BeaconNeed.INTERNET,BeaconNeed.CHECKING->if(System.currentTimeMillis()>waitUntil){waiting=null;say("Conectarea nu a reușit. "+(if(waitRf)status.text else isStatus.text))}
            else->{waiting=null;ui.action("APRS",w)}
        }
    }
    /** One press: settles what is missing, then shows what will be sent and asks once. */
    private fun beaconNow(){
        val rf=use()!=0;route.setSelection(if(rf)0 else 1);if(!ready(rf,::beaconNow))return
        val now=System.currentTimeMillis();val fixed=prefs.getInt("profile",0)==1
        val typed=lat.text.toString().replace(',','.').toDoubleOrNull()?.let{y->lon.text.toString().replace(',','.').toDoubleOrNull()?.let{x->y to x}}
        val fix=if(trackerHere(rf))AprsTrackerState.freshFix()?:run{say("Trackerul așteaptă o poziție GPS recentă.");return} else null
        val fresh=here?.takeIf{now-it.time<120_000}
        when{
            fix!=null->confirmBeacon(rf,fix.latitude,fix.longitude,"GPS, din tracker")
            fixed&&typed!=null->confirmBeacon(rf,typed.first,typed.second,"poziția fixă din setări")
            liveLocation!=null&&now-lastGps<120_000&&typed!=null->confirmBeacon(rf,typed.first,typed.second,"GPS")
            fresh!=null->confirmBeacon(rf,fresh.latitude,fresh.longitude,"GPS")
            else->authorizeLocation{say("Caut poziția…");beaconLocator?.stop();var done=false
                beaconLocator=StationLocator(a,{l,new->if(active&&!done&&(new||System.currentTimeMillis()-l.time<120_000)){done=true;here=l;updateMap();beaconLocator?.stop();confirmBeacon(rf,l.latitude,l.longitude,"GPS ±${l.accuracy.toInt()} m")}},
                    {why->if(active&&!done){done=true;if(typed!=null)confirmBeacon(rf,typed.first,typed.second,"poziția scrisă în setări; GPS-ul nu a răspuns") else say(why)}}).also{it.start()}}
        }
    }
    private fun confirmBeacon(rf:Boolean,y:Double,x:Double,source:String){
        val sym=symbol.text.toString();if(sym.length!=2){say("Alege simbolul stației.");chooseSymbol();return}
        val refused=if(rf)AprsPath.refusal(rfPath()) else null;if(refused!=null){say(refused);choosePath();return}
        if(viaSdr(rf)){handOver(packet(AprsProtocol.beacon(y,x,sym[0],sym[1],comment.text.toString()),true));return}
        val asksTx=rf&&!tx.isChecked&&!trackerHere(true)
        ask(if(rf)"Emiți poziția prin radio?" else "Publici poziția pe internet?",
            "Indicativ: ${own()}\nPoziție: "+String.format(Locale.US,"%.4f, %.4f",y,x)+" ($source)\n"+(if(rf)"Cale: ${PathChoice.title(path.text.toString())}\n\nStația emite pe frecvența setată în ea; aplicația nu o poate verifica." else "Prin: internet (APRS-IS)")+"\n\nPoziția devine publică."+
                (if(asksTx)" Confirmarea permite emisia radio până închizi ecranul APRS." else ""),if(rf)"Emite" else "Trimite"){
            if(asksTx)allowTx()
            require(send(packet(AprsProtocol.beacon(y,x,sym[0],sym[1],comment.text.toString()),rf),rf)){whyNot(rf)}
            lastBeacon[if(rf)1 else 0]=System.currentTimeMillis();AppLog.note("APRS","Beacon manual ${if(rf)"predat stației (emisie neconfirmată)" else "trimis spre internet"}");say(if(AprsCheck.on(a)&&AprsCheck.ready)(if(rf)"Poziția a fost predată stației. Aștept confirmarea serverului." else "Poziția a fost trimisă spre internet. Aștept confirmarea serverului.") else if(rf)"Poziția a fost predată stației. Emisia nu este confirmată." else "Poziția a fost trimisă spre internet. Sosirea nu este confirmată.");showUse()
        }
    }
    /** Nothing is transmitted here: the transmit page shows the packet, the power and the confirmation, and the owner starts it. */
    private fun handOver(p:AprsPacket){require(AprsProtocol.encode(p).size<=330){"Pachet prea mare"};save();transmit(TxDraft(SdrAprs.HZ,TxKind.APRS,TxModulation.FM,packet=p))}
    private fun allowTx(){allowing=true;try{tx.isChecked=true}finally{allowing=false}}
    /** Sent by hand: internet, radio. */
    private val lastBeacon=LongArray(2)
    /** The code comes from the callsign; the owner of the callsign confirms once and it stays encrypted on the phone. */
    private fun askPasscode(yes:String,then:()->Unit){
        val me=AprsPasscode.owner(call.text.toString());val code=AprsPasscode.of(me);if(code==null){say("Completează întâi indicativul tău.");return}
        TrDialog(a).setTitle("$me este indicativul tău?").setMessage("Ca să poți trimite, rețeaua APRS cere un cod legat de indicativ. Aplicația îl completează singură"+(if(keepPass?.isChecked==true)" și îl ține minte, criptat, pe acest telefon" else "")+".\n\nContinuă numai dacă $me este al tău și ai autorizație de radioamator.").setNegativeButton("Renunță",null)
            .setNeutralButton("Scriu eu codul"){_,_->typePasscode(yes,then)}.setPositiveButton(yes){_,_->ui.action("APRS"){usePasscode(code);then()}}.show()
    }
    /** The code kept for this callsign; the one of the owner's own callsign is worked out without asking. Any other callsign starts as receive only. */
    private fun codeFor(o:String)=vault.load(o)?:(if(prefs.getBoolean("passKeep",true)&&o.isNotEmpty()&&o==Station.base(Station.call(a)))AprsPasscode.of(o) else null)?:"-1"
    private fun usePasscode(v:String){passField?.setText(v);sessionPass=v;savePass(true);showUse()}
    private fun typePasscode(yes:String,then:()->Unit){
        val f=field("Codul APRS","",true);val box=LinearLayout(a).apply{setPadding(ui.dp(22),ui.dp(8),ui.dp(22),0);addView(f,LinearLayout.LayoutParams(-1,-2))}
        val d=TrDialog(a).setTitle("Codul APRS").setMessage("Numai cifre, cel mult șase.").setView(box).setNegativeButton("Renunță",null).setPositiveButton(yes,null).show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{val v=f.text.toString().trim();if(!AprsPasscode.valid(v))f.error="Numai cifre, cel mult șase" else{d.dismiss();ui.action("APRS"){usePasscode(v);then()}}}
    }
    private fun choosePath(){
        val all=PathChoice.all
        TrDialog(a).setTitle("Calea pachetelor radio").setItems((all.map{"${it.name}${if(it.path.isEmpty())"" else " • ${it.path}"}\n${it.help}\n"}+"Altă cale, scrisă de mine").toTypedArray()){_,i->
            if(i<all.size){path.setText(all[i].path);save();showUse()} else{
                val f=field("WIDE1-1,WIDE2-1",path.text.toString());val box=LinearLayout(a).apply{setPadding(ui.dp(22),ui.dp(8),ui.dp(22),0);addView(f,LinearLayout.LayoutParams(-1,-2))}
                TrDialog(a).setTitle("Calea mea").setView(box).setNegativeButton("Renunță",null).setPositiveButton("Folosește"){_,_->val p=AprsPath.parse(f.text.toString());val bad=AprsPath.refusal(p);if(bad!=null)say(bad) else{path.setText(p.joinToString(","));save();showUse()}}.show()}
        }.setNegativeButton("Renunță",null).show()
    }
    private fun connectBle(d:BluetoothDevice,name:String){
        if(rfBusy())return;disconnectRf();val gen=linkGen;val parser=parser(gen)
        link=BleKissLink(a,{b->synchronized(parser){parser.feed(b)}},{s->main.post{if(active&&gen==linkGen){status.text=s;if(link?.isClosed==true)link=null;updateStates()}}}).also{it.connect(d)};remember(Tnc(TncKind.BLE,d.address,0,name));updateStates()
    }
    private fun findRadio(){if(rfBusy())return;val f=finder?:RadioFinder(a,ui).also{finder=it};f.open{d,name->connectBle(d,name)}?.let(::say)}
    /** The main button: connects what the first choice needs, or disconnects it. */
    private fun connectUse(){
        if(use()==0){if(isLink?.isClosed==false)disconnectIs() else connectInternet?.invoke();updateStates();return}
        if(use()==SDR){receiver(!SdrAprs.listening)?.let(::say);updateStates();return}
        if(link!=null&&link?.isClosed==false){disconnectRf();updateStates();return}
        connectLink(true)
    }
    private fun connectLink(rf:Boolean){
        if(!rf){connectInternet?.invoke();updateStates();return}
        if(use()==SDR){receiver(true)?.let(::say);updateStates();return}
        val t=tnc
        if(t?.kind==TncKind.BLE)authorizeBluetooth{val ad=a.getSystemService(BluetoothManager::class.java).adapter;if(ad?.isEnabled!=true)say("Bluetooth este oprit în telefon.") else connectBle(ad.getRemoteDevice(t.target.uppercase(Locale.ROOT)),t.name)}
        else if(use()==1)authorizeBluetooth{findRadio()}
        else{showTab(SETUP);openSub("radio")}
    }
    /** Another way of using APRS. The path and interval of the radio are kept for the return. A running tracker moves by itself; transmitting is asked once. */
    private fun chooseUse(i:Int){
        val was=prefs.getInt("profile",0);val idx=if(i==0)2 else if(was==2)prefs.getInt("rfProfile",0) else was;val every=interval.text.toString()
        val hops=if(i==0)"" else if(was==2)prefs.getString("rfPath",null)?:AprsSetup.path(idx) else path.text.toString()
        val minutes=if(i!=0&&was==2)prefs.getString("rfEvery",null)?:(if(idx==1)"15" else "5") else every
        val to=if(i==0)0 else way.selectedItemPosition.coerceAtLeast(1)
        val apply={
            if(i==0&&was!=2)prefs.edit().putInt("rfProfile",was).putString("rfPath",path.text.toString()).putString("rfEvery",every).apply()
            prefs.edit().putInt("use",i).apply();if(i!=SDR)setWay(to);profile.setSelection(idx);applyProfile(idx);path.setText(hops);interval.setText(minutes);save();showUse()}
        // The receiver works beside the tracker, so the tracker stays where it is.
        if(!AprsTrackerState.active||i==SDR){apply();return}
        if(to!=0&&tnc==null){apply();follow=true;say("Alege stația; urmărirea trece singură pe ea. Până atunci merge pe calea veche.");connectLink(true);return}
        follow=false;moveTracker(to,AprsPath.parse(hops),idx==1,minutes.toIntOrNull()?:0){apply()}
    }
    /** The tracker waits for the station that is being chosen. */
    private var follow=false
    private fun followStation(){if(!follow)return;follow=false;main.post{if(active&&AprsTrackerState.active&&use() in 1..2)ui.action("APRS"){moveTracker(way.selectedItemPosition.coerceAtLeast(1),rfPath(),prefs.getInt("profile",0)==1,interval.text.toString().toIntOrNull()?:0){}}}}
    private fun showUse(){
        val u=use();useCards.forEachIndexed{i,b->if(b.isSelected!=(i==u)||b.background==null)page.mark(b,i==u)};val all=prefs.getBoolean("allSettings",false)
        useText?.text=when(u){0->"Folosești numai telefonul și internetul. Nu se emite nimic prin radio. Vezi stațiile din zona ta, iar după ce confirmi indicativul poți trimite poziția și mesaje."
            1->"Folosești stația Radtel: telefonul vorbește cu ea prin Bluetooth, iar ea emite și recepționează prin radio. $FERRITE"
            SDR->"Receptorul legat prin USB ascultă 144,800 MHz, iar stațiile apar pe hartă. Recepția continuă și cu ecranul stins. Cu HackRF sau PortaPack în modul HackRF poți și emite: pachetul se deschide în pagina de emisie, unde îl confirmi și îl pornești tu."
            else->"Folosești o altă stație sau un TNC care știe KISS, prin Bluetooth, cablu USB sau rețea. Emisia se face prin radio. Frecvența europeană: 144,800 MHz, setată în stație."}
        val on=linked()
        val label=if(u==SDR)(if(on)"Oprește receptorul" else "Ascultă APRS cu receptorul") else if(on)(if(u==0)"Deconectează internetul" else "Deconectează stația") else if(u==0)"Conectează la internet" else if(u==1)"Conectează stația Radtel" else "Conectează stația sau TNC-ul"
        useAction?.let{if(it.text.toString()!=label)it.text=label};otherRadio?.visibility=if(u==0||u==SDR)View.GONE else View.VISIBLE
        if(!::tx.isInitialized||!::isStatus.isInitialized||!::smart.isInitialized||!::trackButton.isInitialized)return
        val rf=u!=0;val t=AprsTrackerState;val running=t.active||t.starting;fun sent(radio:Boolean)=maxOf(lastBeacon[if(radio)1 else 0],if(running)t.sentAt(radio) else 0L)
        val after=AprsRoute.sent(sent(false),sent(true),System.currentTimeMillis()).let{if(it.isEmpty())"" else " · $it"}
        var good=false
        val now=when{
            running&&t.verified->{good=true;"Pornită"+(if(t.publish)after.ifBlank{" · aștept GPS"} else " · doar ascultă")+(if(follow)" · aștept alegerea stației" else "")}
            running->if(t.receiveOnly){good=true;"Pornită · doar ascultă"} else t.status
            u==SDR&&on->{good=true;"Ascult 144,800 MHz · "+(if(SdrAprs.count==0L)"încă niciun pachet" else "pachete primite: ${SdrAprs.count}")}
            u==SDR->if(SdrPlayback.snapshot.active)"Receptorul merge, dar fără APRS" else "Receptor oprit"
            on&&(if(rf)link?.ready==true else isLink?.verified==true)->{good=true;"Conectat"+after}
            on->if(rf)status.text.toString() else if(isStatus.text.contains("RX-only")){good=true;"Conectat · doar recepție"} else isStatus.text.toString()
            rf&&status.text.toString()!=Tr.of("RF deconectat")->status.text.toString()
            !rf&&isStatus.text.startsWith("APRS-IS")->isStatus.text.toString()
            else->"Neconectat"+after}
        useNow?.let{if(it.text.toString()!=now)it.text=now};linkDot.background=ui.shape(if(good)AppTheme.palette.good else ui.muted,5)
        val way0=way.selectedItemPosition;/* While tracking, the card shows the way in use, not the one that was picked. */val title=if(running)AprsRoute.title(t.route) else if(u==0)"Telefon, prin internet" else (if(u==1)"Stație Radtel, prin Bluetooth" else if(u==SDR)"Receptor SDR" else tnc?.name?:"Altă stație sau TNC")+(if(way0==2&&u!=SDR)" și internet" else "")
        if(linkTitle.text.toString()!=title){linkTitle.text=title;linkIcon.kind=if(running)(if(t.rf)"radio" else "phone") else if(u==0)"phone" else if(u==1)"radio" else if(u==SDR)"signal" else "network"}
        val go=if(running)"■ Oprește urmărirea" else if(u==SDR)(if(on)"■ Oprește receptorul" else "▶ Ascultă APRS") else "▶ Pornește urmărirea"
        if(trackButton.text.toString()!=go){trackButton.text=go;val b=ui.button(go){};trackButton.background=b.background;trackButton.setTextColor(b.textColors)}
        val own=AprsProtocol.normalize(call.text.toString());noCall.visibility=if(own.isBlank())View.VISIBLE else View.GONE;(trackButton.parent as View).visibility=if(own.isBlank())View.GONE else View.VISIBLE
        fun set(k:String,v:String){values[k]?.let{if(it.text.toString()!=v)it.text=v}}
        val p=prefs.getInt("profile",0).coerceIn(0,4)
        set("me",if(own.isBlank())"Indicativ necompletat" else own+symbol.text.toString().let{if(it.length==2)" · "+AprsSymbols.name(it[0],it[1]) else ""})
        set("position",AprsTalk.position(p,interval.text.toString().toIntOrNull()?:5,smart.isChecked))
        set("internet",if((passField?.text?.toString()?:"-1").let{it=="-1"||it.isBlank()})"Doar recepție, fără cod" else if(keepPass?.isChecked==true)"Cod salvat, criptat" else "Cod ținut până închizi aplicația")
        set("radio",tnc?.let{"${it.name} · ${it.kind.label}"}?:"Nicio stație aleasă încă")
        set("path",PathChoice.title(path.text.toString()))
        rows["internet"]?.visibility=if(!rf||all||isLink!=null||way0!=1)View.VISIBLE else View.GONE
        for(k in listOf("radio","path"))rows[k]?.visibility=if(rf&&!(k=="radio"&&u==SDR)||all||link!=null)View.VISIBLE else View.GONE
    }
    private fun export(kind:Int){
        val gpx=kind==AprsExport.GPX
        if(if(kind==AprsExport.REACH)AprsReach.log.shots.isEmpty()&&AprsReach.log.heard.isEmpty() else if(gpx)book.ownTrack.isEmpty() else book.incoming.isEmpty()&&book.outgoing.isEmpty()){Notice.makeText(a,if(gpx)"Niciun traseu: se înregistrează cât timp trackerul rulează cu GPS" else if(kind==AprsExport.REACH)"Jurnalul este gol" else "Niciun mesaj de exportat",Notice.LENGTH_LONG).show();return}
        val go={runCatching{a.startActivityForResult(AprsExport.intent(kind),kind)}.onFailure{Notice.makeText(a,"Nu există aplicație pentru salvarea fișierelor",Notice.LENGTH_LONG).show()};Unit}
        // Leaving the screen closes the connections opened here, as before; the background tracker is not affected.
        if(link==null&&isLink==null)go() else TrDialog(a).setTitle("Exporți acum?").setMessage("Alegerea fișierului închide conexiunile deschise din acest ecran. Trackerul de fundal continuă.").setNegativeButton("Renunță",null).setPositiveButton("Continuă"){_,_->go()}.show()
    }
    private fun applyProfile(idx:Int){
        path.setText(AprsSetup.path(idx));interval.setText(if(idx==1)"15" else "5");route.setSelection(if(idx==2)1 else 0);tx.isChecked=false;save()
        val u=if(idx==2)0 else use().let{if(it==0)2 else it};if(u!=use()){prefs.edit().putInt("use",u).apply();if(::way.isInitialized)pickWay(if(u==0)0 else 1)}
        prefs.edit().putInt("profile",idx).apply();showUse()
        Notice.makeText(a,if(idx>=3)"ARISS: verifică frecvența activă și acordă manual stația; TX oprit." else "Profil selectat; acordul RF rămâne manual.",Notice.LENGTH_LONG).show()
    }
    private fun startSetup(){
        val y=lat.text.toString().replace(',','.').toDoubleOrNull();val x=lon.text.toString().replace(',','.').toDoubleOrNull()
        setup?.open(call.text.toString().trim(),prefs.getInt("profile",0),symbol.text.toString(),comment.text.toString(),if(y!=null&&x!=null)y to x else null)
        guiding=true;show()
    }
    /** Saves the answers. Transmit permission, passcode, tracker and iGate are not touched, except that transmit permission is withdrawn. */
    private fun finishSetup(s:AprsSetup){
        locator?.stop();call.setText(s.call);symbol.setText(s.symbol);comment.setText(s.comment);profile.setSelection(s.profile)
        s.position?.let{(y,x)->val la=String.format(Locale.US,"%.5f",y);val lo=String.format(Locale.US,"%.5f",x);lat.setText(la);lon.setText(lo);prefs.edit().putString("fixLat",la).putString("fixLon",lo).apply()}
        if(s.position==null){lat.setText("");lon.setText("");prefs.edit().remove("fixLat").remove("fixLon").apply()}
        prefs.edit().putInt("use",if(s.internet)0 else use().coerceAtLeast(1)).apply()
        s.filter?.let{setFilter(it)};pickWay(if(s.internet)0 else 1);applyProfile(s.profile);saveConnection();updateMap();showTab(MAP)
    }
    private fun confirm(title:String,fn:()->Unit){TrDialog(a).setTitle(title).setMessage("APRS nu este privat: datele pot fi retransmise și publicate.").setNegativeButton("Renunță",null).setPositiveButton("Confirm"){_,_->runCatching(fn).onFailure{say("Eroare: "+it.message)}}.show()}
    private fun packet(info:String,rf:Boolean)=AprsPacket(own(),"APZRIO",if(rf)rfPath() else listOf("TCPIP*"),info)
    private fun send(p:AprsPacket,rf:Boolean):Boolean{
        save()
        val ok=if(rf){
            // The tracker owns the TNC and carries its own session permission.
            if(trackerHere(true))return AprsTrackerState.send(p).also{if(it)append("În coada KISS prin tracker (RF neconfirmat): "+p.line())}
            if(!tx.isChecked)return false
            val raw=AprsProtocol.encode(p)
            // Limits for small handheld TNCs; conservative maximum.
            require(raw.size<=180){"Cadru prea mare pentru profilul portabil"}
            link?.send(KissDecoder.encode(raw))==true
        }else if(trackerHere(false))AprsTrackerState.send(p) else isLink?.send(p.line())==true
        if(ok)AprsCheck.sent(rf,p)
        if(ok)append("TX ${if(rf)"în coada KISS (RF neconfirmat)" else "în coada APRS-IS"}: "+p.line())
        return ok
    }
    private fun scheduleRetry(id:String){
        main.postDelayed({
            if(!active||!retry.isChecked)return@postDelayed
            val m=messages[id]?:return@postDelayed
            if(!m.open||m.attempts>=3)return@postDelayed
            if(runCatching{send(m.packet,m.rf)}.getOrDefault(false)){m.attempts++;updateMessages();scheduleRetry(id)}
        },60000)
    }
    private fun beacon(unused:Boolean){
        val trackerFix=if(trackerHere(route.selectedItemPosition==0))AprsTrackerState.freshFix()?:error("Trackerul așteaptă GPS recent") else null
        if(trackerFix==null&&trackGps.isChecked)require(liveLocation!=null&&System.currentTimeMillis()-lastGps<120000){"Pornește GPS live și așteaptă o poziție recentă"}
        val x=trackerFix?.latitude?:lat.text.toString().replace(',','.').toDoubleOrNull()?:error("Latitudine lipsă");val y=trackerFix?.longitude?:lon.text.toString().replace(',','.').toDoubleOrNull()?:error("Longitudine lipsă")
        val sym=symbol.text.toString();require(sym.length==2){"Alege două caractere simbol"}
        val rf=route.selectedItemPosition==0;require(send(packet(AprsProtocol.beacon(x,y,sym[0],sym[1],comment.text.toString()),rf),rf)){whyNot(rf)}
    }
    private fun parser(gen:Int)=KissDecoder{cmd,frame->if(cmd and 15==0)AprsProtocol.decode(frame)?.let{p->main.post{if(active&&gen==linkGen)receive(p,true)}}}
    private fun receive(p:AprsPacket,rf:Boolean,at:Long=System.currentTimeMillis(),refresh:Boolean=true,autoActions:Boolean=true){
        append("RX ${if(rf)"RF" else "IS"} "+AprsText.show(p.line()))
        if(autoActions)AprsWx.readings(p,at).forEach(WeatherData::add);AprsWx.telemetry(p.info)?.let{append("Telemetrie: "+it)}
        if(autoActions&&rf)AprsCheck.air(p,at)
        if(autoActions)AprsReach.packet(p,rf,ownMapPoint()?.pos?.let{it.lat to it.lon},at,runCatching{own()}.getOrNull())
        book.add(p,rf,at,runCatching{own()}.getOrNull());AprsStore.changed();if(autoActions)AprsBuddies.heard(a,p,rf,at)
        if(refresh)refreshStations()
        if(AprsMapPoint.deleted(p))return
        val m=AprsProtocol.readMessage(p.info)
        val me=runCatching{own()}.getOrNull()
        if(m!=null&&me!=null&&AprsProtocol.normalize(m.to)==me){
            if(m.ack!=null)updateMessages()
            else{append("MESAJ de la ${p.source}: ${m.text}");showTalk()
                if(autoActions&&autoAck.isChecked&&m.id!=null){
                    val key=p.source+":"+m.id+":"+rf;val now=System.currentTimeMillis()
                    if(now-(receivedIds[key]?:0)>30_000){runCatching{if(send(packet(AprsProtocol.ack(p.source,m.id),rf),rf))receivedIds[key]=now};if(receivedIds.size>200)receivedIds.remove(receivedIds.keys.first())}
                }
            }
        }
        if(autoActions&&rf&&igate.isChecked&&me!=null&&isLink?.verified==true){
            val key=p.source+">"+p.destination+":"+p.info;val now=System.currentTimeMillis()
            if(now-(gateSeen[key]?:0)>30000){
                AprsProtocol.gate(p,me)?.let{line->if(isLink?.send(line)==true){gateSeen[key]=now;append("iGate qAO: ${p.source}")}}
                if(gateSeen.size>500)gateSeen.remove(gateSeen.keys.first())
            }
        }
    }
    private val stamp=java.text.SimpleDateFormat("dd.MM HH:mm",Locale.getDefault())
    private fun updateMessages(){while(messages.size>50)messages.remove(messages.keys.first());AprsStore.changed()
        showTalk()}
    private fun said(m:AprsOutgoing)=AprsProtocol.readMessage(m.packet.info)?.text.orEmpty()
    private val hour=java.text.SimpleDateFormat("HH:mm",Locale.getDefault())
    private fun clock(t:Long)=if(System.currentTimeMillis()-t<20*3_600_000L)hour.format(java.util.Date(t)) else stamp.format(java.util.Date(t))
    /** Opens the conversation with a station, or returns to the list of conversations. */
    private fun openTalk(call:String?){
        val c=call?.let(AprsProtocol::normalize);if(c!=null&&!AprsProtocol.validCall(c)){say("Scrie un indicativ, de exemplu YO4VLS-7");return}
        if(c!=talk)input.setText("");talk=c;talkDrawn="";show();showTalk()
    }
    /** Conversations, the open one and the unread counter; drawn again only when something changed. */
    private fun showTalk(){
        if(!::input.isInitialized)return
        val now=System.currentTimeMillis();val read=AprsTalk.parse(prefs.getString("talkRead","").orEmpty()).toMutableMap();val since=prefs.getLong("talkSince",now);val open=talk
        var all=AprsTalk.threads(book.incoming.values,messages.values,read,since)
        if(open!=null&&chatPane.isShown&&all.any{it.call==open&&it.unread>0}){read[open]=now;prefs.edit().putString("talkRead",AprsTalk.format(read)).apply();all=AprsTalk.threads(book.incoming.values,messages.values,read,since)}
        val unread=all.sumOf{it.unread};tabs.getOrNull(TALK)?.let{t->t.badge.text=if(unread>99)"99+" else "$unread";t.badge.visibility=if(unread>0)View.VISIBLE else View.GONE;t.view.contentDescription="Mesaje"+if(unread>0)", $unread necitite" else ""}
        val look=all.joinToString("|"){"${it.call} ${it.unread} ${it.last.text} ${it.last.at} ${it.last.out?.let{m->AprsTalk.state(m,now)}}"}+all.isEmpty()
        if(look!=threadsDrawn){threadsDrawn=look;threadList.removeAllViews()
            if(all.isEmpty())ui.put(threadList,ui.text("Încă nu ai mesaje. Scrie un indicativ mai sus sau atinge o stație de pe hartă și apasă „Scrie-i”.",14f),6)
            all.forEach{t->
                val r=page.line().apply{tag="aprs:talk:${t.call}";isClickable=true;isFocusable=true;minimumHeight=ui.dp(58);setPadding(ui.dp(14),ui.dp(8),ui.dp(14),ui.dp(8));background=ui.ripple(ui.surface,14,ui.stroke);setOnClickListener{ui.action("Mesaje APRS"){openTalk(t.call)}}}
                r.addView(page.column().apply{addView(ui.text(t.call,15.5f,true));addView(ui.text((if(t.last.out!=null)"Eu: " else "")+t.last.text,13f,raw=true).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END})},LinearLayout.LayoutParams(0,-2,1f))
                r.addView(page.column().apply{gravity=android.view.Gravity.END;addView(ui.text(clock(t.last.at),12f));if(t.unread>0)addView(ui.text(if(t.unread==1)"1 nou" else "${t.unread} noi",12f,true).apply{setTextColor(ui.accent)})
                    else t.last.out?.let{addView(ui.text(AprsTalk.state(it,now).substringBefore(","),12f))}});ui.put(threadList,r,8)}
        }
        if(open==null)return
        val mine=all.firstOrNull{it.call==open};val s=AprsBuddies.last(AprsBuddy(open),stations.values);chatName.text=open
        chatSeen.text=if(s==null)"încă neauzită de acest telefon" else "auzită "+AprsTalk.heard(s.time,now)
        chatNote.text="Mesajele APRS sunt publice. "+(if(route.selectedItemPosition==0)"Se trimit prin radio." else "Se trimit prin internet.")
        val lines=mine?.lines.orEmpty();val text=open+lines.joinToString("|"){"${it.at} ${it.text} ${it.out?.let{m->AprsTalk.state(m,now)}}"};if(text==talkDrawn)return;talkDrawn=text;bubbles.removeAllViews()
        if(lines.isEmpty())ui.put(bubbles,ui.text("Niciun mesaj cu $open încă.",14f).apply{gravity=android.view.Gravity.CENTER;setPadding(0,ui.dp(30),0,0)})
        lines.forEach{l->ui.put(bubbles,page.bubble(l,clock(l.at),now,bubbleWidth,::again),8)};bubbleScroll.post{bubbleScroll.fullScroll(View.FOCUS_DOWN);if(chatPane.isShown&&input.text.isNotEmpty())input.requestFocus()}
    }
    /** Radio always asks; on the internet the first message of the session explains that everybody can read it. */
    private fun askSend(rf:Boolean,title:String,text:String,yes:String,go:()->Unit){
        val asksTx=rf&&!tx.isChecked&&!trackerHere(true);val run={if(asksTx)allowTx();spokeOnline=true;go()}
        if(!rf&&spokeOnline)run() else ask(title,text+"\n\nMesajele APRS nu sunt private: oricine le poate citi."+(if(rf)" Stația emite pe frecvența setată în ea." else "")+(if(asksTx)" Confirmarea permite emisia radio până închizi ecranul APRS." else ""),yes,run)
    }
    private fun sendMessage(){
        val dest=talk?:return;val text=AprsTalk.plain(input.text.toString());if(text.isEmpty())return
        if(text.length>AprsTalk.LIMIT){say("Mesajul are ${text.length} caractere; APRS permite cel mult ${AprsTalk.LIMIT}.");return}
        val rf=route.selectedItemPosition==0;if(rf)AprsPath.refusal(rfPath())?.let{say(it);choosePath();return}
        if(!ready(rf,::sendMessage))return
        if(viaSdr(rf)){do serial++ while((serial%100000).toString() in messages);handOver(packet(AprsProtocol.message(dest,text,(serial%100000).toString()),true));return}
        askSend(rf,if(rf)"Emiți mesajul prin radio?" else "Trimiți mesajul?","Către $dest: „$text”",if(rf)"Emite" else "Trimite"){
            do serial++ while((serial%100000).toString() in messages);val id=(serial%100000).toString();val p=packet(AprsProtocol.message(dest,text,id),rf)
            if(!send(p,rf))say(whyNot(rf)) else{messages[id]=AprsOutgoing(p,dest,id,rf,"În coadă, ACK așteptat");input.setText("");updateMessages();if(retry.isChecked)scheduleRetry(id)}
        }
    }
    private fun again(m:AprsOutgoing){
        if(!m.open)return;if(m.attempts>=AprsTalk.ATTEMPTS){say("Mesajul a fost deja trimis de ${m.attempts} ori fără răspuns.");return}
        if(!ready(m.rf){again(m)})return
        if(viaSdr(m.rf)){handOver(m.packet);return}
        ask("Retrimiți mesajul?","Către ${m.recipient}, din ${stamp.format(java.util.Date(m.at))}: „${said(m)}”"+(if(m.rf)"\n\nStația emite pe frecvența setată în ea." else ""),"Retrimite"){
            if(m.rf&&!tx.isChecked&&!trackerHere(true))allowTx()
            if(!send(m.packet,m.rf))say(whyNot(m.rf)) else{m.attempts++;updateMessages()}}
    }
    private fun append(s:String){if(::log.isInitialized)log.text=(log.text.toString()+"\n"+s).takeLast(40000)}
    /** Several packets can arrive at once; the lists are rebuilt at most about three times per second. */
    private fun refreshStations(){
        if(refreshPending||!active)return;refreshPending=true
        main.postDelayed({refreshPending=false;if(active){updateMap();stationLists.toList().forEach{if(it.list.isShown)fillStations(it)};showSheet()}},300)
    }
    private fun visibleStations():List<Pair<String,AprsStation>>{
        val now=System.currentTimeMillis();val me=ownMapPoint()?.pos
        return stations.entries.filter{(_,s)->filter.matches(AprsMapPoint.label(s.packet),s.position,s.source,s.time,now,me)}.map{it.key to it.value}.asReversed()
    }
    private fun fillStations(target:StationList){
        val now=System.currentTimeMillis();val me=ownMapPoint()?.pos;val shown=visibleStations()
        target.count.text=(if(filter.active)"${shown.size} din ${stations.size} stații" else "${stations.size} stații")+" • ${shown.count{it.second.position!=null}} cu poziție"+
            if(filter.maxKm!=null&&me==null)" • distanța nu se poate filtra fără poziția proprie" else ""
        target.list.removeAllViews()
        if(shown.isEmpty())ui.put(target.list,ui.text(if(stations.isEmpty())"Nicio stație încă. Pornește urmărirea din fila Hartă sau conectează-te din Setări." else "Nicio stație nu corespunde filtrelor.",14f))
        shown.take(60).forEach{(key,s)->
            val pos=s.position
            val row=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;tag="aprs:station:$key";setPadding(ui.dp(12),ui.dp(9),ui.dp(12),ui.dp(9));isClickable=true;isFocusable=true
                background=ui.ripple(if(key==selectedKey)ui.accentSoft else ui.surface2,14,if(key==selectedKey)ui.accent else null);setOnClickListener{select(key,true)}}
            val line=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL}
            if(pos!=null)line.addView(AprsGlyphView(a,pos.table,pos.symbol,if(s.source=="RF")0xffffbd5b.toInt() else 0xff25b987.toInt()),LinearLayout.LayoutParams(ui.dp(32),ui.dp(32)).apply{marginEnd=ui.dp(10)})
            val texts=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL};line.addView(texts,LinearLayout.LayoutParams(0,-2,1f));row.addView(line)
            val head=LinearLayout(a)
            val port=pos?.let{Airports.match(key.substringAfterLast('/'),it.lat,it.lon)}
            head.addView(ui.text(port?.title?:AprsMapPoint.label(s.packet),15f,true),LinearLayout.LayoutParams(0,-2,1f))
            head.addView(ui.text(s.source+" • "+AprsGeo.age(s.time,now),12f));texts.addView(head)
            texts.addView(ui.text(if(pos==null)"Fără poziție" else AprsSymbols.name(pos.table,pos.symbol)+(if(me!=null)" • "+AprsGeo.relation(me,pos) else ""),13f))
            AprsWx.parse(s.packet)?.let{AprsFacts.brief(it)}?.takeIf{it.isNotBlank()}?.let{texts.addView(ui.text(it,13f).apply{setTextColor(ui.accent)})}
            ui.put(target.list,row,6)
        }
        if(shown.size>60)ui.put(target.list,ui.text("Sunt afișate cele mai recente 60. Folosește căutarea sau filtrele pentru restul.",12f))
    }
    private fun chooseSymbol(pick:(String)->Unit={symbol.setText(it);save();updateMap()}){
        val l=AprsSymbols.common
        val list=ListView(a).apply{adapter=object:BaseAdapter(){
            override fun getCount()=l.size;override fun getItem(i:Int)=l[i];override fun getItemId(i:Int)=i.toLong()
            override fun getView(i:Int,old:View?,parent:android.view.ViewGroup?)=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(ui.dp(20),ui.dp(8),ui.dp(20),ui.dp(8))
                addView(AprsGlyphView(a,l[i][0],l[i][1],0xff64a9ff.toInt()),LinearLayout.LayoutParams(ui.dp(36),ui.dp(36)).apply{marginEnd=ui.dp(14)});addView(ui.text(AprsSymbols.name(l[i][0],l[i][1])+"   "+l[i],16f))}}}
        val d=TrDialog(a).setTitle("Simbolul meu APRS").setView(list).setNegativeButton("Închide",null).create();list.setOnItemClickListener{_,_,i,_->pick(l[i]);d.dismiss()};d.show()
    }
    private fun stationPanel(parent:LinearLayout){
        val search=field("Caută indicativ sau comentariu",filter.query).apply{addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,n:Int){}
            override fun onTextChanged(s:CharSequence?,st:Int,b:Int,n:Int){}
            override fun afterTextChanged(s:android.text.Editable?){val q=s?.toString().orEmpty();if(q!=filter.query){filter=filter.copy(query=q);refreshStations()}}
        })};ui.put(parent,search,4)
        fun pick(title:String,names:List<String>,apply:(Int)->Unit){TrDialog(a).setTitle(title).setItems(names.toTypedArray()){_,i->apply(i);refreshStations();labelChips()}.show()}
        val ages=listOf(null,30,60,180,360);val distances=listOf(null,10,25,50,100,250)
        val chips=listOf(
            ui.chip(""){pick("Sursă",listOf("Toate","RF","Internet (IS)")){filter=filter.copy(source=listOf(null,"RF","IS")[it])}},
            ui.chip(""){pick("Tip stație",AprsCategory.entries.map{it.label.replaceFirstChar(Char::uppercase)}){filter=filter.copy(category=AprsCategory.entries[it])}},
            ui.chip(""){pick("Ultima recepție",listOf("Oricând","Ultimele 30 minute","Ultima oră","Ultimele 3 ore","Ultimele 6 ore")){filter=filter.copy(maxAgeMinutes=ages[it])}},
            ui.chip(""){pick("Distanță față de mine",listOf("Oricare")+distances.drop(1).map{"Până la $it km"}){filter=filter.copy(maxKm=distances[it])}})
        ui.rows(parent,chips,2,0)
        val count=ui.text("",13f);ui.put(parent,count,6);val list=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;tag="aprs:list"};ui.put(parent,list,4)
        val item=StationList(count,list,chips);stationLists.add(item);labelChips();fillStations(item)
    }
    private fun labelChips()=stationLists.forEach{t->
        val f=filter
        listOf("Sursă: ${f.source?:"toate"}" to (f.source!=null),"Tip: ${f.category.label}" to (f.category!=AprsCategory.ALL),
            "Vechime: ${f.maxAgeMinutes?.let{if(it<60)"$it min" else "${it/60} h"}?:"oricare"}" to (f.maxAgeMinutes!=null),"Distanță: ${f.maxKm?.let{"$it km"}?:"oricare"}" to (f.maxKm!=null))
            .forEachIndexed{i,(n,on)->t.chips[i].text=n;ui.mark(t.chips[i],on)}
    }
    private var buddyList:LinearLayout?=null
    /** Used by the callsign search, which can be opened from any page. */
    fun write(call:String){showTab(TALK);openTalk(call)}
    fun showOnMap(key:String){showTab(MAP);root.post{if(active)select(key,true)}}
    /** Area asked by the connection of this page; a newly followed callsign is added to it at once. */
    private var pageZone=""
    private fun followed(){showBuddies();showWindow();isLink?.takeIf{!it.isClosed}?.let{l->AprsBuddies.filter(pageZone,AprsBuddies.load(a)).let{if(it.isNotBlank())l.ask(it)}}}
    private fun lookup(call:String){CallLookup(a,::showOnMap,::write){followed()}.open(call,true)}
    private fun track(key:String,now:Long=System.currentTimeMillis())=AprsTrack.since(trails[key].orEmpty(),AprsTrack.hours(a),now)
    /** Draws the tracks again after another length was chosen. */
    private fun showWindow(){drawnSheet="";updateMap();showSheet()}
    private fun chooseWindow(){val l=AprsTrack.windows
        TrDialog(a).setTitle("Cât din traseu se vede").setSingleChoiceItems(l.map{AprsTrack.window(it).replaceFirstChar(Char::uppercase)}.toTypedArray(),l.indexOf(AprsTrack.hours(a))){d,i->AprsTrack.keepHours(a,l[i]);d.dismiss();showWindow()}.setNegativeButton("Închide",null).show()}
    /** Callsign book: who is on the air now, and what is known about any callsign. */
    private fun agenda(p:LinearLayout){
        val f=field("Indicativ sau link aprs.fi").apply{tag="aprs:find:call";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;setOnEditorActionListener{_,_,_->lookup(text.toString());true}}
        ui.explained(p,"Caută orice indicativ","Arată când a fost auzit pe APRS, dacă este pe RoLink, legăturile din jurnalul tău QSO și lista ANCOM. De acolo îl poți adăuga în agendă, urmări sau îi poți scrie. Poți lipi și un link aprs.fi: stația din el intră direct la urmărite, cu același interval de traseu.\n\nCând urmărești un indicativ, serverul APRS trimite pachetele lui de oriunde, iar tu primești o alertă. „Online” înseamnă auzit în ultima oră.")
        ui.put(p,f,4);ui.put(p,ui.button("Caută indicativul",ButtonKind.PRIMARY){lookup(f.text.toString())}.apply{tag="aprs:find:go"},8)
        buddyList=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;tag="aprs:buddies"};ui.put(p,buddyList!!,4);showBuddies()
    }
    private fun showBuddies(){
        val l=buddyList?:return;val now=System.currentTimeMillis();l.removeAllViews();val all=AprsBuddies.load(a).map{it to AprsBuddies.last(it,stations.values)}.sortedByDescending{it.second?.time?:0}
        if(all.isEmpty())ui.put(l,ui.text("Agenda este goală. Caută un indicativ și apasă „Adaugă în agendă”.",14f))
        all.forEach{(b,s)->
            val row=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(ui.dp(12),ui.dp(9),ui.dp(12),ui.dp(9));background=ui.ripple(ui.surface2,14);isClickable=true;isFocusable=true;tag="aprs:buddy:${b.call}";setOnClickListener{lookup(b.call)}}
            row.addView(ui.text(b.call+(if(b.name.isBlank())"" else " • ${b.name}")+(if(b.follow)" • urmărit" else ""),15f,true));row.addView(ui.text(AprsBuddies.status(s,now),13f).apply{if(s!=null&&now-s.time<=AprsBuddies.ONLINE)setTextColor(AppTheme.palette.good)});ui.put(l,row,6)}
    }
    private fun select(key:String,details:Boolean,centre:Boolean=true){
        selectedKey=key;if(centre)mapView?.show(key)
        // The large map has its own window; on the page the card opens under the map.
        if(details){if(mapDialog?.isShowing==true)stationDetails(key) else{sheetKey=key;drawnSheet="";if(tab!=MAP||guiding)showTab(MAP);showSheet()}}
        if(centre)inlineMap?.let{m->m.show(key);m.post{m.show(key)}};refreshStations()
    }
    private var drawnSheet=""
    private fun closeSheet(){sheetKey=null;showSheet()}
    private fun showSheet(){
        val key=sheetKey;val s=key?.let{stations[it]};if(s==null)sheetKey=null
        controls.visibility=if(s==null)View.VISIBLE else View.GONE;sheetBox.visibility=if(s==null)View.GONE else View.VISIBLE
        if(key==null||s==null){drawnSheet="";return}
        val call=AprsProtocol.normalize(s.packet.source);val mine=AprsBuddies.load(a).firstOrNull{it.call==call};val me=ownMapPoint()?.pos;val now=System.currentTimeMillis()
        val shownTrack=track(key,now);val look="$key ${trails[key]?.size} ${shownTrack.size} ${AprsTrack.hours(a)} ${s.time} ${AprsGeo.age(s.time,now)} $mine ${AprsTalk.facts(s,me)}";if(look==drawnSheet)return;drawnSheet=look
        sheetBox.removeAllViews();ui.put(sheetBox,page.station(s,me,mine!=null,mine?.follow==true,shownTrack,(trails[key]?.size?:0)>1){what->
            fun store(l:List<AprsBuddy>){AprsBuddies.save(a,l);followed()}
            val all=AprsBuddies.load(a)
            when(what){
                "call"->lookup(call)
                "close"->closeSheet();"write"->write(call);"all"->stationDetails(key)
                "star"->store(if(mine==null)AprsBuddies.put(all,AprsBuddy(call)) else all.filter{it.call!=call})
                "follow"->{val b=mine?:AprsBuddy(call);store(AprsBuddies.put(all,b.copy(follow=!b.follow)));if(!b.follow)Notice.makeText(a,AprsBuddies.told(),Notice.LENGTH_LONG).show()}
                "window"->chooseWindow()
                "trail"->if(inlineMap?.fitTrail(key)!=true)Notice.makeText(a,if((trails[key]?.size?:0)>1)"Nu s-a mișcat în intervalul ales. Alege unul mai lung, sub traseu." else "Până acum am auzit o singură poziție a acestei stații.",Notice.LENGTH_LONG).show()
            }
        },8)
    }
    private fun stationDetails(key:String){
        val s=stations[key]?:return;val pos=s.position
        val b=TrDialog(a).setView(AprsStationSheet(a,ui).view(s,ownMapPoint()?.pos,trails[key]?.size?:0)).setNegativeButton("Închide",null)
            .setPositiveButton("Scrie mesaj"){_,_->mapDialog?.dismiss();write(s.packet.source)}
        if(pos!=null)b.setNeutralButton("Altă hartă"){_,_->runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("geo:${pos.lat},${pos.lon}?q=${pos.lat},${pos.lon}(${Uri.encode(s.packet.source)})")))}.onFailure{Notice.makeText(a,"Aplicație de hărți absentă",Notice.LENGTH_SHORT).show()}}
        b.show()
    }
    private fun updateStates(){
        checkWaiting();showUse()
        fun set(n:String,v:String,good:Boolean?=null){stateViews[n]?.let{if(it.text.toString()!=v)it.text=v;it.setTextColor(when(good){true->AppTheme.palette.good;false->AppTheme.palette.warn;else->ui.fg})}}
        val t=AprsTrackerState
        when{
            t.active&&t.net&&t.publish->set("Internet",if(t.verified(false))"Tracker, publică poziția" else "Tracker, aștept verificare",t.verified(false))
            t.active&&t.net->set("Internet",if(t.receiveOnly)"Tracker, recepție" else t.status(false),if(t.receiveOnly)true else null)
            isLink?.verified==true->set("Internet","Conectat, verificat",true)
            isLink!=null->set("Internet",isStatus.text.toString())
            else->set("Internet","Deconectat")
        }
        if(t.active&&t.rf)set("RF",(if(t.heardAt>0)"Repetat de ${t.heardVia}" else t.status(true))+(t.signal?.let{" • semnal $it"}?:""),if(t.heardAt>0)true else null) else set("RF",if(link==null)"Deconectat" else status.text.toString())
        set("GPS",when{t.active->t.gpsStatus;liveLocation!=null->if(System.currentTimeMillis()-lastGps<120000)"Activ în modul" else "Aștept poziția";ownMapPoint()!=null->"Poziție manuală";else->"Oprit"},if(t.freshFix()!=null)true else null)
        (t.active&&t.rf&&t.publish).let{auto->set("Emisie RF",if(auto)"Automată, prin tracker" else if(tx.isChecked)"Permisă" else "Blocată",if(auto||tx.isChecked)false else null)}
    }
    private fun disconnectRf(){linkGen++;link?.close();link=null;if(::status.isInitialized)status.text="RF deconectat"}
    private fun disconnectIs(){isGen++;isLink?.close();isLink=null;if(::isStatus.isInitialized)isStatus.text="Internet deconectat"}
    private fun authorizeBluetooth(fn:()->Unit){
        val p=if(Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        permissions(p,fn)
    }
    private fun authorizeTracker(kind:TncKind?,fn:()->Unit){
        val p=mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        if(Build.VERSION.SDK_INT>=33)p.add(Manifest.permission.POST_NOTIFICATIONS)
        if(Build.VERSION.SDK_INT>=31&&(kind==TncKind.BLE||kind==TncKind.SPP))p.add(Manifest.permission.BLUETOOTH_CONNECT)
        permissions(p.toTypedArray(),fn)
    }
    private fun authorizeLocation(fn:()->Unit)=permissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),fn)
    private fun permissions(p:Array<String>,fn:()->Unit){if(p.all{a.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})fn()else{pending=fn;a.requestPermissions(p,7601)}}
    fun permissionResult(code:Int,results:IntArray){if(code==7601){val f=pending;pending=null;if(active&&results.isNotEmpty()&&results.all{it==PackageManager.PERMISSION_GRANTED})runCatching{f?.invoke()}.onFailure{append(it.message?:"Eroare")}else {setup?.message("Permisiunea nu a fost acordată. Poți scrie locatorul manual.");append("Permisiune refuzată");if(::trackerStatus.isInitialized)trackerSays("Permisiune refuzată")}}}
    private fun startGpsLive(){
        cancelGps();val lm=a.getSystemService(LocationManager::class.java)
        val listener=object:LocationListener{
            override fun onLocationChanged(loc:Location){if(active){lat.setText(String.format(Locale.US,"%.6f",loc.latitude));lon.setText(String.format(Locale.US,"%.6f",loc.longitude));lastGps=System.currentTimeMillis();updateMap()}}
            override fun onProviderEnabled(provider:String){}
            override fun onProviderDisabled(provider:String){lastGps=0}
            override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
        }
        liveLocation=listener;lastGps=0
        runCatching{lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,10000L,5f,listener,Looper.getMainLooper());trackGps.isChecked=true;append("GPS live pornit")}.onFailure{cancelGps();append("GPS: "+it.message)}
    }
    private fun gps(){
        cancelGps();val lm=a.getSystemService(LocationManager::class.java)
        val listener=object:LocationListener{
            override fun onLocationChanged(loc:Location){if(!active)return;lat.setText(String.format(Locale.US,"%.6f",loc.latitude));lon.setText(String.format(Locale.US,"%.6f",loc.longitude));lastGps=System.currentTimeMillis();append("GPS ±${loc.accuracy.toInt()} m");updateMap();cancelGps()}
            override fun onProviderEnabled(provider:String){}
            override fun onProviderDisabled(provider:String){}
            override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
        };locationListener=listener
        runCatching{lm.requestSingleUpdate(LocationManager.GPS_PROVIDER,listener,Looper.getMainLooper());append("Aștept GPS…")}.onFailure{append("GPS: "+it.message);cancelGps()}
        main.postDelayed({if(locationListener===listener){cancelGps();append("GPS timeout — introdu manual coordonatele")}},30000)
    }

    private lateinit var proofText:TextView;private lateinit var reachText:TextView
    private fun reachPage(p:LinearLayout){
        ui.put(p,ui.text("Numai recepții radio dovedite: cine te-a auzit și pe cine ai auzit fără digipeater. Se păstrează un an, numai pe acest telefon.",13f))
        rigText=ui.text("",15f,true).apply{tag="aprs:rig"};ui.put(p,rigText,8)
        ui.rows(p,listOf(ui.button("Alege antena și puterea"){chooseRig()}.apply{tag="aprs:rig:choose"},ui.button("Adaugă"){addRig()}.apply{tag="aprs:rig:add"}),2)
        ui.explained(p,"Cum compar două antene","Alege profilul înainte să emiți; aplicația îl scrie lângă fiecare poziție. Nu poate măsura sau schimba nici antena, nici puterea.\n\nStai pe loc, pornește urmărirea prin stație la 2 minute, fără trimitere inteligentă, și schimbă antena după fiecare emisie, alegând de fiecare dată profilul. Oprește emisia cât umbli la antenă.\n\nSe compară numai emisiile vecine, la cel mult 20 de minute și 200 m. Altfel ar câștiga locul mai bun, nu antena. Sunt necesare cel puțin 8 perechi în care a ajuns numai una dintre ele.\n\nPentru putere, folosește aceeași antenă în ambele profiluri.")
        reachText=ui.text("",14f).apply{tag="aprs:reach";setTextIsSelectable(true)};ui.put(p,reachText,10)
        ui.put(p,ui.button("Exportă jurnalul (CSV)"){export(AprsExport.REACH)}.apply{tag="aprs:reach:csv"})
        ui.put(p,ui.text("Prin digipeater, distanța este până la el, nu până la iGate: atât a ajuns stația ta. Distanța apare după ce se află poziția stației care te-a auzit. Lipsa confirmării nu dovedește lipsa acoperirii.",12f))
    }
    private fun km(v:Double)=if(v<10)AprsFacts.number(v)+" km" else "${Math.round(v)} km"
    private lateinit var trendText:TextView;private lateinit var dayBars:AprsBars;private lateinit var hourBars:AprsBars;private var trendTx=false;private var trendAt=0L
    private fun trendPage(p:LinearLayout){
        ui.put(p,ui.text("Legături directe prin radio, fără digipeater la recepție. La emisie, distanța este până la prima stație care te-a auzit.",13f))
        val row=ArrayList<Button>();fun mark(){row.forEachIndexed{i,b->ui.mark(b,(i==1)==trendTx)}}
        listOf("Pe cine am auzit","Cine m-a auzit").forEachIndexed{i,t->row+=ui.chip(t,i==0){trendTx=i==1;mark();trendAt=0;pollTrend()}.apply{tag="aprs:trend:$i"}};ui.rows(p,row,2);mark()
        dayBars=AprsBars(a,"Cea mai mare distanță pe zi").apply{tag="aprs:trend:days"};ui.put(p,dayBars,10);hourBars=AprsBars(a,"Distanța obișnuită după ora zilei").apply{tag="aprs:trend:hours"};ui.put(p,hourBars,10)
        trendText=ui.text("",14f).apply{tag="aprs:trend";setTextIsSelectable(true)};ui.put(p,trendText,10)
        ui.explained(p,"Ce este o legătură neobișnuită","Aplicația învață ce distanțe sunt normale pe o rază de 20 km în jurul tău, din ultimele 30 de zile. Are nevoie de cel puțin 20 de ore cu recepție, în 5 zile diferite.\n\nO legătură este neobișnuită dacă depășește normalul cu cel puțin 50% și 30 km. Este o regulă a aplicației, nu o măsurătoare a propagării.\n\nPoate fi propagare troposferică, dar și un loc mai înalt, o antenă mai bună sau o poziție greșită a celeilalte stații.\n\nUn loc gol în grafic înseamnă că nu s-a auzit nimic sau că aplicația nu asculta.")
        ui.put(p,ui.text("Anunțul se alege din Setări → Alerte: „Legătură APRS neobișnuit de lungă”.",12f))
    }
    private fun pollTrend(){
        if(!::trendText.isInitialized)return;val now=System.currentTimeMillis();if(now-trendAt<10_000)return;trendAt=now;val l=AprsReach.log;val me=ownMapPoint()?.pos;val u=me?.let{l.usual(trendTx,now,it.lat,it.lon)}
        val normal=if(u==null)"Este nevoie de poziția ta" else if(u.km!=null)"Normal aici: până la ${km(u.km)}" else "Se adună date: ${u.hours} din ${AprsReachLog.ENOUGH} de ore, ${u.days} din ${AprsReachLog.DAYS} zile"
        values["trend"]?.let{if(it.text.toString()!=normal)it.text=normal};if(sub!="trend")return
        val z=java.time.ZoneId.systemDefault();dayBars.show(l.byDay(trendTx,now,30,z),"Încă nicio legătură directă");hourBars.show(l.byHour(trendTx,now,z).mapIndexed{h,v->AprsDay("%02d:00".format(Locale.ROOT,h),v)},"Încă nicio legătură directă")
        val f=java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",Locale.ROOT);val out=arrayListOf(normal,"","LEGĂTURI NEOBIȘNUIT DE LUNGI");val r=l.rare.filter{it.tx==trendTx}.asReversed().take(20)
        r.forEach{out+="${f.format(it.at)}: ${it.call}, ${km(it.km)}, față de ${km(it.usual)} normal"};if(r.isEmpty())out+="Încă niciuna."
        val s=out.joinToString("\n");if(trendText.text.toString()!=s)trendText.text=s
    }
    private var coverMap:AprsMapView?=null;private lateinit var coverText:TextView;private lateinit var coverPick:TextView;private lateinit var coverRig:Button;private var coverSize=1.0;private var coverWith:String?=null;private var coverAt=0L;private var coverAreas=emptyList<AprsArea>();private var coverCell:Pair<Double,Double>?=null
    private fun coverPage(p:LinearLayout){
        ui.put(p,ui.text("De unde te-a auzit cineva când ai trimis poziția prin radio. Locurile fără pătrat nu sunt testate.",13f))
        val map=AprsMapView(a,{q->val r=AprsReach.log.receivers().firstOrNull{it.call==q.key};coverCell=null;coverPick.text=if(q.own)"Poziția ta" else if(r==null)q.label else "${r.call}: te-a auzit de ${r.count} ori"+(r.km?.let{", până la ${km(it)}"}?:"")},prefs.getBoolean("mapOnline",false));coverMap=map
        map.tap={y,x->ui.action("Harta de acoperire"){coverCell=y to x;showCell()}}
        val f=MapFrame(a,ui,map,"Verde ✓ auzit • Portocaliu ~ uneori • Roșu ✕ neauzit • Gri ? puține încercări","Harta de acoperire",false,{prefs.edit().putBoolean("mapOnline",true).apply()}){b->locateMe(map,b)}
        f.view.tag="aprs:cover:map";ui.put(p,f.view,8);f.view.layoutParams=f.view.layoutParams.apply{height=ui.dp(400)}
        coverPick=ui.text("Atinge un pătrat ca să vezi cine te-a auzit de acolo.",14f).apply{tag="aprs:cover:cell";setTextIsSelectable(true)};ui.put(p,coverPick,8)
        val row=ArrayList<Button>();fun mark(){row.forEachIndexed{i,b->ui.mark(b,AprsCover.sizes[i]==coverSize)}}
        AprsCover.sizes.forEachIndexed{i,s->row+=ui.chip(AprsFacts.number(s)+" km",s==coverSize){coverSize=s;mark();coverAt=0;pollCover();showCell()}.apply{tag="aprs:cover:size:$i"}};ui.rows(p,row,4);mark()
        coverRig=ui.button("Toate antenele",ButtonKind.NORMAL){chooseCover()}.apply{tag="aprs:cover:rig"};ui.put(p,coverRig,4)
        coverText=ui.text("",14f).apply{tag="aprs:cover";setTextIsSelectable(true)};ui.put(p,coverText,8)
        ui.explained(p,"Cum citesc harta","„Auzit” înseamnă că un iGate sau un digipeater a primit cel puțin jumătate dintre pozițiile trimise din acel pătrat. „Uneori” înseamnă mai puțin de jumătate.\n\n„Neauzit” apare după cel puțin ${AprsCover.TRIES} poziții fără răspuns. Nu dovedește că nu există acoperire: pachetele se pot ciocni, iar iGate-ul sau internetul lui poate fi oprit.\n\nPentru o hartă bună, trimite des prin radio pe drum și treci prin același loc în zile diferite. Pătratele mari au mai multe încercări, deci sunt mai sigure, dar mai puțin exacte.\n\nHarta arată acoperirea APRS a stației tale, nu pe cea a repetoarelor de voce.")
        ui.put(p,ui.text("Locurile se păstrează un an, numai pe acest telefon, și se șterg odată cu istoricul APRS.",12f))
    }
    private fun chooseCover(){val l=(AprsReach.log.shots.map{it.rig}+AprsReach.log.past.keys.map{it.second}).filter{it.isNotEmpty()}.distinct()
        TrDialog(a).setTitle("Cu ce antenă și putere").setItems((listOf("Toate antenele")+l).toTypedArray()){_,i->coverWith=l.getOrNull(i-1);coverRig.text=coverWith?:"Toate antenele";coverAt=0;pollCover();showCell()}.setNegativeButton("Renunță",null).show()}
    private fun showCell(){val (y,x)=coverCell?:return;val q=coverAreas.firstOrNull{it.has(y,x)};val f=java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",Locale.ROOT)
        coverPick.text=if(q==null)"Loc netestat: nu ai trimis nicio poziție prin radio de aici." else{val (lo,hi)=AprsRig.range(q.yes,q.all)
            listOfNotNull("Auzite: ${q.yes} din ${q.all}","Rata reală probabilă: între $lo% și $hi%",q.calls.take(5).takeIf{it.isNotEmpty()}?.let{"Te-a auzit: ${it.joinToString(", ")}"},q.km?.let{"Cel mai departe: ${q.far}, la ${km(it)}"},"Ultima încercare: ${f.format(q.last)}").joinToString("\n")}}
    private fun pollCover(){
        if(!::coverText.isInitialized)return;val now=System.currentTimeMillis();if(now-coverAt<10_000)return;coverAt=now;val l=AprsReach.log;val r=AprsCover.areas(l,coverSize,coverWith);coverAreas=r
        fun n(v:AprsArea.Level)=r.count{it.level==v}
        val good=n(AprsArea.Level.HEARD);val some=n(AprsArea.Level.SOMETIMES)
        val s=if(r.isEmpty())"Nicio zonă testată" else "Auzit din ${good+some} din ${r.size} zone testate";values["cover"]?.let{if(it.text.toString()!=s)it.text=s};if(sub!="cover")return
        val out=if(r.isEmpty())"Nicio zonă testată. Pornește urmărirea prin stația radio, cu trimiterea poziției și cu internetul pornit pe telefon, apoi mergi prin zonă." else "Zone de ${AprsFacts.number(coverSize)} km\nAuzite: $good\nAuzite uneori: $some\nNeauzite: ${n(AprsArea.Level.SILENT)}\nPrea puține încercări: ${n(AprsArea.Level.FEW)}"
        if(coverText.text.toString()!=out)coverText.text=out
        val map=coverMap?:return;map.areas=r;map.setPoints(l.receivers().mapNotNull{x->l.place(x.call)?.let{AprsMapPoint(x.call,x.call,AprsPosition(it.first,it.second,'/',if(x.gateway)'&' else '#'),"RF",now)}}+listOfNotNull(ownMapPoint()?.copy(trail=emptyList())))
    }
    private lateinit var rigText:TextView
    private fun rigs()=AprsRig.parse(prefs.getString("rigs","[]").orEmpty())
    private fun useRig(label:String){AprsReach.use(a,label);AppLog.note("APRS",if(label.isEmpty())"Fără profil de antenă" else "Emit cu: $label");pollReach()}
    private fun chooseRig(){
        val l=rigs();if(l.isEmpty()){addRig();return}
        TrDialog(a).setTitle("Cu ce emit acum").setItems((l.map{it.label}+"Fără profil").toTypedArray()){_,i->useRig(l.getOrNull(i)?.label.orEmpty())}
            .setNeutralButton("Șterge un profil"){_,_->TrDialog(a).setTitle("Ce profil ștergi?").setItems(l.map{it.label}.toTypedArray()){_,i->prefs.edit().putString("rigs",AprsRig.format(l-l[i])).apply();if(AprsReach.rig==l[i].label)useRig("")}.setNegativeButton("Renunță",null).show()}
            .setNegativeButton("Renunță",null).show()
    }
    private fun addRig(){
        val name=field("Antena, de exemplu Nagoya 771").apply{tag="aprs:rig:name";filters=arrayOf(android.text.InputFilter.LengthFilter(30))};val watts=field("Puterea setată în stație, în W").apply{tag="aprs:rig:watts";inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL;keyListener=android.text.method.DigitsKeyListener.getInstance("0123456789.,")}
        val box=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(ui.dp(22),ui.dp(8),ui.dp(22),0);addView(name,LinearLayout.LayoutParams(-1,-2));addView(watts,LinearLayout.LayoutParams(-1,-2))}
        TrDialog(a).setTitle("Antenă și putere").setView(box).setNegativeButton("Renunță",null).setPositiveButton("Salvează"){_,_->
            val r=AprsRig.of(name.text.toString(),watts.text.toString());if(r==null)say("Scrie numele antenei și puterea, între 0,01 și 1500 W.") else{val l=rigs();if(l.none{it.label==r.label})prefs.edit().putString("rigs",AprsRig.format((l+r).takeLast(20))).apply();useRig(r.label)}}.show()
    }
    private fun pollReach(){
        if(!::reachText.isInitialized)return;val l=AprsReach.log;val now=System.currentTimeMillis();val best=l.best();val far=l.farthest()
        values["reach"]?.let{val s=if(best!=null)"M-a auzit ${best.call}, la ${km(best.km)}" else if(far!=null)"Am auzit ${far.first}, la ${km(far.second.km)}" else "Încă nicio recepție dovedită";if(it.text.toString()!=s)it.text=s}
        val rig=if(AprsReach.rig.isEmpty())"Emit cu: niciun profil ales" else "Emit cu: ${AprsReach.rig}";if(rigText.text.toString()!=rig)rigText.text=rig
        if(sub!="reach")return;val day=java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",Locale.ROOT);val out=ArrayList<String>()
        out+="CINE M-A AUZIT";if(best!=null)out+="Record: ${best.call}, la ${km(best.km)}, ${day.format(best.at)}"
        for((name,from) in listOf("Ultimele 7 zile" to now-7*86_400_000L,"Ultimul an" to 0L)){val (yes,all)=l.score(from);if(all>0)out+="$name: $yes din $all ajunse la server"}
        l.receivers().take(20).forEach{out+="${it.call}: "+(it.km?.let(::km)?:"poziție încă necunoscută")+", de ${it.count} ori"};if(l.shots.isEmpty())out+="Încă nicio poziție trimisă prin radio."
        val rs=l.rigs();if(rs.isNotEmpty()){out+="";out+="ANTENE ȘI PUTERI"
            rs.take(8).forEach{val (x,y)=AprsRig.range(it.yes,it.all);out+=it.rig;out+="Ajunse: ${it.yes} din ${it.all}, dintre care direct ${it.direct}";out+="Rata reală probabilă: între $x% și $y%"+(it.km?.let{k->", cel mai departe ${km(k)}"}?:"")}
            l.duels().take(3).forEach{d->out+="";out+="COMPARAȚIE";out+=d.a;out+=d.b;out+="Perechi: ${d.pairs}; a ajuns numai prima: ${d.onlyA}; numai a doua: ${d.onlyB}"
                out+=if(d.winner!=null)"Mai bună în aceste condiții: ${if(d.winner==d.a)"prima" else "a doua"}" else "Diferența nu este dovedită. Mai fă perechi."}}
        out+="";out+="PE CINE AM AUZIT DIRECT";l.heard.entries.sortedByDescending{it.value.km}.take(20).forEach{(c,x)->out+="$c: ${km(x.km)} spre ${AprsFacts.direction(x.azimuth)}, de ${x.count} ori"+(if(x.air)", stație aeriană" else "")};if(l.heard.isEmpty())out+="Încă nicio stație. Este nevoie de recepție radio și de poziția ta."
        val s=out.joinToString("\n");if(reachText.text.toString()!=s)reachText.text=s
    }
    /** Under the map: whether the last packet of each way arrived. A touch opens the list. */
    private fun pollProof(){
        val t=AprsTrackerState;val here=link?.ready==true||isLink?.verified==true;val host=prefs.getString("isHost","euro.aprs2.net").orEmpty();val port=prefs.getString("isPort","14580").orEmpty().toIntOrNull()?:0
        if(AprsCheck.on(a)&&!t.active&&here)runCatching{AprsCheck.want(this,host,port,own())} else AprsCheck.drop(this)
        AprsCheck.late();val now=System.currentTimeMillis();val p=AprsCheck.proof
        val s=if(!AprsCheck.on(a))"" else listOf(true,false).mapNotNull{r->p.last(r)?.takeIf{now-it.at<6*3_600_000L}?.let{x->val (yes,all)=p.score(r);(if(r)"Radio" else "Internet")+": "+x.words(now)+(if(all>1)"\nAjunse la server: $yes din $all" else "")}}.joinToString("\n")
        if(proofText.text.toString()!=s){proofText.text=s;proofText.visibility=if(s.isEmpty())View.GONE else View.VISIBLE}
    }
    private fun showProof(){
        val now=System.currentTimeMillis();val f=java.text.SimpleDateFormat("HH:mm:ss",Locale.ROOT)
        val rows=AprsCheck.proof.list.take(15).joinToString("\n"){f.format(it.at)+" • "+(if(it.radio)"Radio" else "Internet")+" • "+it.words(now)}
        TrDialog(a).setTitle("Au ajuns pachetele?").setMessage(rows+"\n\nServerul arată prima copie primită a fiecărui pachet: iGate-ul care a preluat-o din radio și digipeaterele care au repetat-o.\n„Repetat” apare și când stația ta aude digipeaterul.\n„Neconfirmat” nu înseamnă că nu te-a auzit nimeni: poate nu este niciun iGate în zonă sau pachetul s-a suprapus cu altul.\nRepetoarele de voce nu raportează ce aud, deci aplicația nu poate confirma că ai ajuns la ele.").setPositiveButton("Închide",null).show()
    }
    private fun trackerSays(s:String){trackerStatus.text=s;trackerStatus.visibility=if(s.isBlank())View.GONE else View.VISIBLE}
    private fun pollTracker(){
        if(!::trackerStatus.isInitialized||!::log.isInitialized)return
        pollProof();pollReach();pollTrend();pollCover()
        val st=AprsTrackerState
        val sent=if(st.lastQueuedAt>0)java.text.SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(java.util.Date(st.lastQueuedAt)) else "—"
        val status=if(st.active||st.starting)"${st.status} • ${st.gpsStatus} • "+(if(st.publish&&st.verified)if(st.lastQueuedAt>0)"Ultima poziție ${if(st.sentAt(true)>st.sentAt(false))"predată stației" else "trimisă spre internet"}: $sent" else "Beacon: aștept GPS" else if(st.publish)(if(st.rf)"Beacon: aștept TNC-ul" else "Beacon: aștept verificare") else "Beacon oprit")+(if(st.heardAt>0)" • repetat de ${st.heardVia}" else "")+" • mesaje: ${st.receivedMessages}" else st.status
        if(status!=lastTrackerStatus){lastTrackerStatus=status;trackerSays(if(status=="Oprit")"" else "Tracker: $status")}
        if(st.active&&st.net&&isLink==null)isStatus.text="Internet prin tracker" else if((!st.active||!st.net)&&isLink==null)isStatus.text="Internet deconectat"
        updateStates();iss?.tick();showTalk()
        val heard=SdrAprs.after(sdrCursor)
        if(heard.isNotEmpty()){heard.forEach{receive(it.packet,true,it.time,false,it.time>=trackerResumeAt);sdrCursor=it.seq};refreshStations()}
        val events=st.eventsAfter(trackerCursor)
        if(events.isNotEmpty()){
            // Historical receive events update the map and journal without transmitting ACKs.
            events.forEach{e->receive(e.packet,e.rf,e.time,false,e.time>=trackerResumeAt);trackerCursor=maxOf(trackerCursor,e.seq)}
            refreshStations()
        }else updateMap()
    }
    private fun mySymbol(i:Int,other:Char)=if(::symbol.isInitialized)symbol.text.getOrNull(i)?:other else other
    private var here:Location?=null
    private var hereLocator:StationLocator?=null
    private fun ownMapPoint():AprsMapPoint?{
        val fix=AprsTrackerState.freshFix()
        if(fix!=null)return AprsMapPoint("own","Eu • GPS",AprsPosition(fix.latitude,fix.longitude,mySymbol(0,'/'),mySymbol(1,'>')),"GPS tracker",fix.time,true,book.own)
        here?.takeIf{System.currentTimeMillis()-it.time<StationLocator.RECENT}?.let{return AprsMapPoint("own","Eu • GPS",AprsPosition(it.latitude,it.longitude,mySymbol(0,'/'),mySymbol(1,'>')),"GPS telefon",it.time,true,book.own)}
        if(!::lat.isInitialized||!::lon.isInitialized)return null
        val x=lat.text.toString().replace(',','.').toDoubleOrNull()?:return null
        val y=lon.text.toString().replace(',','.').toDoubleOrNull()?:return null
        if(!x.isFinite()||!y.isFinite()||x !in -90.0..90.0||y !in -180.0..180.0)return null
        return AprsMapPoint("own","Eu • poziție locală",AprsPosition(x,y,mySymbol(0,'/'),mySymbol(1,'>')),"Coordonate din modul",lastGps,true,book.own)
    }
    private fun mapPoints():List<AprsMapPoint>{
        val own=ownMapPoint();val now=System.currentTimeMillis()
        val values=visibleStations().asReversed().mapNotNull{(key,s)->s.position?.let{AprsMapPoint(key,AprsMapPoint.label(s.packet),it,s.source,s.positionAt,trail=track(key,now))}}
        return if(own==null)values else values+own
    }
    private fun updateMap(){val points=mapPoints();inlineMap?.setPoints(points);mapView?.setPoints(points);if(::mapChip.isInitialized){val t=AprsTalk.chip(visibleStations().size,filter)+" ▾";if(mapChip.text.toString()!=t)mapChip.text=t}}
    /** Map with overlaid controls. Tiles are requested only after the user has asked for the online map. */
    private fun mapSurface(online:Boolean,full:Boolean):Pair<FrameLayout,AprsMapView>{
        val map=AprsMapView(a,{p->if(p.own)Notice.makeText(a,"Poziția ta • ${p.source}",Notice.LENGTH_SHORT).show() else select(p.key,true,false)},online)
        val frame=MapFrame(a,ui,map,"Verde: internet • Portocaliu: RF • Albastru: eu","Hartă APRS",full,{prefs.edit().putBoolean("mapOnline",true).apply()}){locateMe(map,it)}
        return frame.view to map
    }
    /** Centres at once on the known position, then again when the GPS gives a new one. The fixed station coordinates are not changed. */
    private fun locateMe(map:AprsMapView,button:LocateButton){
        updateMap();val known=map.centerOwn()
        if(button.busy)return
        authorizeLocation{
            button.busy=true;hereLocator?.stop()
            hereLocator=StationLocator(a,{l,new->if(active){here=l;updateMap();map.centerOwn();if(new)button.busy=false}},{why->if(active){button.busy=false;Notice.makeText(a,if(known||here!=null)"Poziția afișată este ultima cunoscută. $why" else why,Notice.LENGTH_LONG).show()}}).also{it.start(true)}
        }
    }
    private fun showMap(){
        if(mapDialog?.isShowing==true)return
        val d=Dialog(a,if(AppTheme.palette.light)android.R.style.Theme_Material_Light_NoActionBar else android.R.style.Theme_Material_NoActionBar);mapDialog=d
        val layout=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(ui.bg);isFocusableInTouchMode=true}
        val header=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(ui.dp(14),ui.dp(4),ui.dp(8),ui.dp(4))}
        header.addView(ui.text("Hartă APRS",20f,true),LinearLayout.LayoutParams(0,-2,1f))
        header.addView(ui.button("Închide"){d.dismiss()},LinearLayout.LayoutParams(-2,-2));layout.addView(header)
        val surface=mapSurface(true,true);val map=surface.second;mapView=map
        val scroll=ScrollView(a).apply{val inner=ui.col().apply{setPadding(ui.dp(14),0,ui.dp(14),ui.dp(12))};addView(inner);stationPanel(inner)}
        val list=stationLists.last()
        val attribution=ui.text("© OpenStreetMap contributors",12f).apply{setTextColor(ui.accent);setPadding(ui.dp(14),ui.dp(4),ui.dp(14),ui.dp(6));setOnClickListener{
            runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.openstreetmap.org/copyright")))}
        }}
        if(wide){
            val row=LinearLayout(a);row.addView(surface.first,LinearLayout.LayoutParams(0,-1,1f))
            val side=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL};side.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));side.addView(attribution)
            row.addView(side,LinearLayout.LayoutParams(ui.dp(380),-1));layout.addView(row,LinearLayout.LayoutParams(-1,0,1f))
        }else{
            layout.addView(surface.first,LinearLayout.LayoutParams(-1,0,1f))
            // Sheet: drag the handle, or tap it to open and close.
            val closed=0;val open=ui.dp((a.resources.configuration.screenHeightDp*100/AppTheme.scale*45/100).coerceAtLeast(180));val most=ui.dp((a.resources.configuration.screenHeightDp*100/AppTheme.scale*70/100).coerceAtLeast(220))
            val handle=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;gravity=android.view.Gravity.CENTER;setPadding(0,ui.dp(8),0,ui.dp(8));isClickable=true;isFocusable=true;contentDescription="Listă stații: trage sau apasă pentru a deschide ori închide"}
            handle.addView(View(a).apply{background=ui.shape(ui.muted,3)},LinearLayout.LayoutParams(ui.dp(44),ui.dp(5)));handle.addView(ui.text("Stații și filtre",13f,true).apply{gravity=android.view.Gravity.CENTER;setPadding(0,ui.dp(6),0,0)},LinearLayout.LayoutParams(-2,-2))
            fun size(h:Int){scroll.layoutParams=scroll.layoutParams.apply{height=h.coerceIn(closed,most)}}
            handle.setOnClickListener{size(if(scroll.height>ui.dp(40))closed else open)}
            var startY=0f;var startH=0;var moved=false
            handle.setOnTouchListener{v,e->
                when(e.actionMasked){
                    android.view.MotionEvent.ACTION_DOWN->{startY=e.rawY;startH=scroll.height;moved=false}
                    android.view.MotionEvent.ACTION_MOVE->{if(Math.abs(e.rawY-startY)>ui.dp(6))moved=true;if(moved)size(startH+(startY-e.rawY).toInt())}
                    android.view.MotionEvent.ACTION_UP->if(!moved)v.performClick()
                };true
            }
            layout.addView(handle,LinearLayout.LayoutParams(-1,-2));layout.addView(scroll,LinearLayout.LayoutParams(-1,open));layout.addView(attribution)
        }
        d.setContentView(layout);layout.requestFocus();d.setOnDismissListener{map.close();stationLists.remove(list);if(mapDialog===d){mapDialog=null;mapView=null}}
        d.window?.let{w->if(Build.VERSION.SDK_INT>=30){
            w.setDecorFitsSystemWindows(false)
            layout.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime());v.setPadding(b.left,b.top,b.right,b.bottom);i}
        }}
        d.show();d.window?.setLayout(-1,-1);updateMap();selectedKey?.let{map.show(it)}
    }
}
