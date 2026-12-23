package ro.radioiot.control

/** Airports that appear as weather objects on APRS. Names and positions come from OurAirports (public domain). */
data class Airport(val icao: String, val iata: String, val country: String, val lat: Double, val lon: Double, val name: String) {
    val title get() = if (name.contains("Airport") || name.startsWith("Baza")) name else "Aeroportul $name"
}
object Airports {
    /** The code alone is not proof: the object must also be close to the airport. */
    fun match(code: String, lat: Double, lon: Double): Airport? =
        byCode[code.trim().uppercase()]?.takeIf { AprsProtocol.distance(lat, lon, it.lat, it.lon) <= 15 }
    val byCode: Map<String, Airport> by lazy {
        DATA.lineSequence().filter { it.isNotBlank() }.map { val f = it.trim().split('|'); Airport(f[1], f[2], f[0], f[3].toDouble(), f[4].toDouble(), f[5]) }.associateBy { it.icao }
    }
    private const val DATA = """
RO|LRAR|ARW|46.176|21.264|Arad
RO|LRBA||44.225|26.121|Grădiștea
RO|LRBC|BCM|46.522|26.91|Bacău „George Enescu”
RO|LRBM|BAY|47.658|23.464|Maramureș (Baia Mare)
RO|LRBO||45.216|26.979|Baza aeriană Boboc
RO|LRBS|BBU|44.503|26.103|București Băneasa „Aurel Vlaicu”
RO|LRBV|GHV|45.706|25.523|Brașov-Ghimbav
RO|LRCB||46.269|21.605|Charlie Bravo Șiria
RO|LRCD||45.737|24.165|Măgura
RO|LRCK|CND|44.362|28.488|Constanța „Mihail Kogălniceanu”
RO|LRCL|CLJ|46.786|23.686|Cluj „Avram Iancu”
RO|LRCS|CSB|45.42|22.253|Caransebeș
RO|LRCT||46.502|23.886|Baza aeriană Câmpia Turzii
RO|LRCV|CRA|44.318|23.889|Craiova
RO|LRFT||44.392|27.727|Baza aeriană Fetești-Borcea
RO|LRIA|IAS|47.18|27.621|Iași
RO|LRIC||45.159|27.431|Ianca
RO|LRIS||47.158|27.637|Iași Sud
RO|LRMM||47.659|23.475|Aerodrom Baia Mare
RO|LRMS||46.533|24.529|Elie Carafoli Sport
RO|LROD|OMR|47.025|21.902|Oradea
RO|LROP|OTP|44.572|26.103|București Otopeni „Henri Coandă”
RO|LRPT||44.818|24.898|Geamăna
RO|LRPW||44.924|25.963|Ploiești-Strejnicu
RO|LRSB|SBZ|45.786|24.087|Sibiu
RO|LRSM|SUJ|47.703|22.886|Satu Mare
RO|LRSP||45.721|25.634|Sânpetru-Brașov Aerodrome
RO|LRSV|SCV|47.688|26.354|Suceava „Ștefan cel Mare”
RO|LRTC|TCE|45.062|28.714|Tulcea „Delta Dunării”
RO|LRTM|TGM|46.468|24.413|Târgu Mureș „Transilvania”
RO|LRTR|TSR|45.81|21.338|Timișoara „Traian Vuia”
RO|LRTZ||43.984|28.606|Tuzla
AT|LOWG|GRZ|46.991|15.44|Graz Airport
AT|LOWI|INN|47.26|11.344|Innsbruck Airport
AT|LOWK|KLU|46.643|14.338|Klagenfurt Airport
AT|LOWL|LNZ|48.235|14.188|Linz-Hörsching Airport
AT|LOWS|SZG|47.793|13.004|Salzburg Airport
AT|LOWW|VIE|48.11|16.57|Vienna International Airport
BG|LBBG|BOJ|42.57|27.515|Burgas Airport
BG|LBPD|PDV|42.068|24.851|Plovdiv International Airport
BG|LBSF|SOF|42.696|23.418|Sofia Airport
BG|LBWN|VAR|43.232|27.825|Varna Airport
CZ|LKCS|JCL|48.948|14.428|České Budějovice South Bohemian Airport
CZ|LKKV|KLV|50.203|12.915|Karlovy Vary Airport
CZ|LKMT|OSR|49.696|18.111|Leoš Janáček Airport Ostrava
CZ|LKPD|PED|50.015|15.74|Pardubice Airport
CZ|LKPR|PRG|50.101|14.26|Václav Havel Airport Prague
CZ|LKTB|BRQ|49.151|16.694|Brno-Tuřany Airport
DE|EDAH|HDF|53.879|14.152|Heringsdorf Airport
DE|EDDB|BER|52.362|13.502|Berlin Brandenburg Airport
DE|EDDC|DRS|51.134|13.768|Dresden Airport
DE|EDDE|ERF|50.978|10.961|Erfurt-Weimar Airport
DE|EDDF|FRA|50.027|8.558|Frankfurt Main Airport
DE|EDDG|FMO|52.134|7.688|Münster Osnabrück Airport
DE|EDDH|HAM|53.63|9.988|Hamburg Helmut Schmidt Airport
DE|EDDK|CGN|50.866|7.143|Cologne Bonn Airport
DE|EDDL|DUS|51.29|6.767|Düsseldorf Airport
DE|EDDM|MUC|48.354|11.786|Munich Airport
DE|EDDN|NUE|49.499|11.078|Nuremberg Airport
DE|EDDP|LEJ|51.421|12.233|Leipzig/Halle Airport
DE|EDDR|SCN|49.215|7.11|Saarbrücken Airport
DE|EDDS|STR|48.69|9.222|Stuttgart Airport
DE|EDDV|HAJ|52.461|9.685|Hannover Airport
DE|EDDW|BRE|53.047|8.789|Bremen Airport
DE|EDFH|HHN|49.946|7.262|Frankfurt-Hahn Airport
DE|EDFM|MHG|49.473|8.514|Mannheim-City Airport
DE|EDHL|LBC|53.805|10.719|Lübeck Blankensee Airport
DE|EDJA|FMM|47.988|10.238|Memmingen Allgau Airport
DE|EDLP|PAD|51.613|8.617|Paderborn Lippstadt Airport
DE|EDLV|NRN|51.601|6.141|Weeze (Niederrhein) Airport
DE|EDLW|DTM|51.518|7.612|Dortmund Airport
DE|EDNY|FDH|47.671|9.511|Bodensee Airport Friedrichshafen
DE|EDSB|FKB|48.779|8.081|Karlsruhe Baden-Baden Airport
DE|EDVK|KSF|51.418|9.392|Kassel Airport
DE|EDWE|EME|53.391|7.228|Emden Airport
DE|EDWG|AGE|53.783|7.92|Wangerooge Airport
DE|EDWJ|JUI|53.681|7.056|Juist Airport
DE|EDWR|BMK|53.596|6.709|Borkum Airport
DE|EDWS|NOD|53.633|7.19|Norden-Norddeich Airport
DE|EDWY|NRD|53.707|7.23|Norderney Airport
DE|EDWZ|BMR|53.725|7.373|Baltrum Airport
DE|EDXB|HEI|54.153|8.902|Heide-Büsum Airport
DE|EDXH|HGL|54.185|7.916|Helgoland-Düne Airport
DE|EDXP||53.707|7.82|Harle Airfield
DE|EDXW|GWT|54.913|8.34|Westerland Sylt Airport
DE|ETMN|FCN|53.768|8.659|Sea-Airport Cuxhaven/Nordholz / Nordholz Naval Airbase
DE|ETNL|RLG|53.918|12.278|Rostock-Laage Airport
GR|LGAL|AXD|40.856|25.956|Alexandroupoli Democritus Airport
GR|LGAV|ATH|37.936|23.945|Athens Eleftherios Venizelos International Airport
GR|LGBL|VOL|39.22|22.794|Nea Anchialos National Airport
GR|LGHI|JKH|38.343|26.141|Chios Island National Airport
GR|LGIK|JIK|37.683|26.347|Ikaria Airport
GR|LGIO|IOA|39.696|20.823|Ioannina King Pyrrhus National Airport
GR|LGIR|HER|35.34|25.18|Heraklion International Nikos Kazantzakis Airport
GR|LGKA|KSO|40.446|21.282|Kastoria National Airport Aristotle
GR|LGKC|KIT|36.274|23.017|Kithira Airport
GR|LGKF|EFL|38.12|20.5|Kefalonia International Airport "Anna Pollatou"
GR|LGKJ|KZS|36.142|29.576|Kastelorizo Airport
GR|LGKL|KLX|37.068|22.025|Kalamata Airport
GR|LGKO|KGS|36.795|27.091|Kos International Airport "Ippokratis"
GR|LGKP|AOK|35.421|27.146|Karpathos Airport
GR|LGKR|CFU|39.601|19.912|Corfu Ioannis Kapodistrias International Airport
GR|LGKS|KSJ|35.421|26.91|Kasos Airport
GR|LGKV|KVA|40.913|24.619|Kavala Alexander the Great International Airport
GR|LGKY|JKL|36.963|26.941|Kalymnos Airport
GR|LGKZ|KZI|40.286|21.841|Kozani National Airport Filippos
GR|LGLE|LRS|37.185|26.8|Leros Airport
GR|LGLM|LXS|39.917|25.236|Limnos Airport
GR|LGMK|JMK|37.435|25.348|Mykonos Island National Airport
GR|LGML|MLO|36.697|24.477|Milos Airport
GR|LGMT|MJT|39.057|26.599|Mytilene International Airport
GR|LGNX|JNX|37.081|25.368|Naxos Island National Airport
GR|LGPA|PAS|37.02|25.113|Paros National Airport
GR|LGPL|JTY|36.58|26.376|Astypalaia Airport
GR|LGPZ|PVK|38.925|20.765|Aktion National Airport
GR|LGRP|RHO|36.405|28.086|Rhodes International Airport "Diagoras"
GR|LGRX|GPA|38.151|21.426|Patras Araxos Agamemnon Airport
GR|LGSA|CHQ|35.531|24.151|Chania International Airport
GR|LGSK|JSI|39.177|23.504|Skiathos Island National Airport
GR|LGSM|SMI|37.69|26.912|Samos Airport
GR|LGSO|JSY|37.423|24.951|Syros Airport
GR|LGSR|JTR|36.4|25.479|Santorini International Airport
GR|LGST|JSH|35.216|26.101|Sitia Airport
GR|LGSY|SKU|38.968|24.487|Skiros Airport
GR|LGTS|SKG|40.519|22.97|Thessaloniki Macedonia International Airport
GR|LGZA|ZTH|37.751|20.884|Zakynthos International Airport "Dionysios Solomos"
HR|LDDU|DBV|42.562|18.266|Dubrovnik Ruđer Bošković Airport
HR|LDOS|OSI|45.462|18.811|Osijek Airport
HR|LDPL|PUY|44.894|13.922|Pula Airport
HR|LDRI|RJK|45.216|14.571|Rijeka Airport
HR|LDSB|BWK|43.284|16.678|Brač Airport
HR|LDSP|SPU|43.539|16.298|Split Saint Jerome Airport
HR|LDZA|ZAG|45.743|16.069|Zagreb Franjo Tuđman International Airport
HR|LDZD|ZAD|44.097|15.354|Zadar Airport
HU|LHBP|BUD|47.43|19.262|Budapest Liszt Ferenc International Airport
HU|LHDC|DEB|47.489|21.616|Debrecen International Airport
HU|LHPP|PEV|45.989|18.242|Pécs-Pogány International Airport
HU|LHPR||47.628|17.805|Győr-Pér Airport
HU|LHSM|SOB|46.686|17.159|Hévíz–Balaton Airport
IT|LIBC|CRV|38.997|17.08|Crotone Sant'Anna Pythagoras Airport
IT|LIBD|BRI|41.139|16.761|Bari Karol Wojtyła International Airport
IT|LIBF|FOG|41.434|15.535|Foggia Gino Lisa Airport
IT|LIBP|PSR|42.431|14.183|Abruzzo Airport
IT|LIBR|BDS|40.658|17.947|Brindisi Airport
IT|LICA|SUF|38.906|16.246|Lamezia Terme Sant'Eufemia International Airport
IT|LICB|CIY|36.996|14.609|Comiso Airport
IT|LICC|CTA|37.467|15.066|Catania-Fontanarossa Airport
IT|LICD|LMP|35.498|12.618|Lampedusa Airport
IT|LICG|PNL|36.817|11.969|Pantelleria Airport
IT|LICJ|PMO|38.176|13.091|Falcone–Borsellino Airport
IT|LICR|REG|38.071|15.652|Reggio Calabria Airport
IT|LICT|TPS|37.911|12.488|Vincenzo Florio Airport Trapani-Birgi
IT|LIDT||46.023|11.125|Trento-Mattarello Airport
IT|LIEA|AHO|40.632|8.291|Alghero-Fertilia Airport
IT|LIEE|CAG|39.251|9.054|Cagliari Elmas Airport
IT|LIEO|OLB|40.899|9.518|Olbia Costa Smeralda Airport
IT|LIMC|MXP|45.631|8.728|Milan Malpensa International Airport
IT|LIME|BGY|45.669|9.709|Il Caravaggio International Airport
IT|LIMF|TRN|45.201|7.65|Turin Airport
IT|LIMJ|GOA|44.412|8.841|Genoa Cristoforo Colombo Airport
IT|LIML|LIN|45.445|9.277|Milano Linate Airport
IT|LIMP|PMF|44.826|10.297|Parma Airport
IT|LIMZ|CUF|44.547|7.623|Cuneo International Airport
IT|LIPB|BZO|46.459|11.326|Bolzano Airport
IT|LIPE|BLQ|44.535|11.289|Bologna Guglielmo Marconi Airport
IT|LIPH|TSF|45.648|12.194|Treviso Airport
IT|LIPK|FRL|44.195|12.07|Forlì-Luigi Ridolfi International Airport
IT|LIPO|VBS|45.429|10.331|Brescia Gabriele d'Annunzio Airport
IT|LIPQ|TRS|45.828|13.467|Trieste Airport
IT|LIPR|RMI|44.02|12.612|Federico Fellini International Airport
IT|LIPX|VRN|45.395|10.887|Verona Villafranca Valerio Catullo Airport
IT|LIPY|AOI|43.616|13.362|Marche Airport
IT|LIPZ|VCE|45.505|12.352|Venice Marco Polo Airport
IT|LIRA|CIA|41.799|12.595|Ciampino–G. B. Pastine International Airport
IT|LIRF|FCO|41.805|12.252|Rome–Fiumicino Leonardo da Vinci International Airport
IT|LIRI|QSR|40.62|14.911|Salerno Costa d'Amalfi Airport
IT|LIRJ|EBA|42.761|10.24|Marina di Campo Airport
IT|LIRN|NAP|40.886|14.291|Naples International Airport
IT|LIRP|PSA|43.684|10.393|Pisa International Airport
IT|LIRQ|FLR|43.809|11.203|Florence Airport, Peretola
IT|LIRZ|PEG|43.096|12.513|Perugia San Francesco d'Assisi – Umbria International Airport
MD|LUKK|RMO|46.928|28.932|Chişinău International Airport
PL|EPBY|BZG|53.097|17.978|Ignacy Jan Paderewski Bydgoszcz Airport
PL|EPGD|GDN|54.378|18.466|Gdańsk Lech Wałęsa Airport
PL|EPKK|KRK|50.078|19.785|Kraków John Paul II International Airport
PL|EPKT|KTW|50.476|19.081|Katowice Wojciech Korfanty International Airport
PL|EPLB|LUZ|51.24|22.713|Lublin Airport
PL|EPLL|LCJ|51.722|19.398|Łódź Władysław Reymont Airport
PL|EPMO|WMI|52.451|20.652|Warsaw Modlin Airport
PL|EPPO|POZ|52.422|16.823|Poznań-Ławica Airport
PL|EPRA|RDO|51.389|21.215|Warsaw Radom Airport
PL|EPRZ|RZE|50.11|22.024|Rzeszów-Jasionka Airport
PL|EPSC|SZZ|53.585|14.902|Solidarity Szczecin–Goleniów Airport
PL|EPSY|SZY|53.482|20.938|Olsztyn-Mazury Airport
PL|EPWA|WAW|52.166|20.967|Warsaw Chopin Airport
PL|EPWR|WRO|51.104|16.882|Copernicus Wrocław Airport
PL|EPZG|IEG|52.139|15.799|Zielona Góra-Babimost Airport
RS|LYBE|BEG|44.818|20.309|Belgrade Nikola Tesla Airport
RS|LYKV|KVO|43.818|20.587|Morava Airport
RS|LYNI|INI|43.337|21.856|Niš Constantine the Great Airport
SI|LJLJ|LJU|46.224|14.458|Ljubljana Jože Pučnik Airport
SI|LJMB|MBX|46.48|15.686|Maribor Edvard Rusjan Airport
SK|LZIB|BTS|48.17|17.213|M. R. Štefánik Airport
SK|LZKZ|KSC|48.663|21.241|Košice International Airport
SK|LZSL|SLD|48.638|19.134|Sliač Airport
SK|LZTT|TAT|49.071|20.241|Poprad-Tatry Airport
TR|LTAC|ESB|40.128|32.995|Esenboğa International Airport
TR|LTAI|AYT|36.899|30.801|Antalya International Airport
TR|LTAJ|GZT|36.947|37.479|Gaziantep Oğuzeli International Airport
TR|LTAL|KFS|41.314|33.796|Kastamonu Airport
TR|LTAN|KYA|37.979|32.562|Konya Airport
TR|LTAP|MZH|40.829|35.522|Amasya Merzifon Airport
TR|LTAR|VAS|39.814|36.904|Sivas Nuri Demirağ Airport
TR|LTAS|ONQ|41.506|32.089|Zonguldak Çaycuma Airport
TR|LTAT|MLX|38.435|38.091|Malatya Erhaç Airport
TR|LTAU|ASR|38.77|35.495|Kayseri Erkilet International Airport
TR|LTAW|TJK|40.325|36.391|Tokat Airport
TR|LTAY|DNZ|37.786|29.701|Çardak Airport
TR|LTAZ|NAV|38.772|34.535|Nevşehir Kapadokya Airport
TR|LTBA|ISL|40.972|28.824|İstanbul Atatürk Airport
TR|LTBF|BZI|39.619|27.926|Balıkesir Airport
TR|LTBH|CKZ|40.138|26.427|Çanakkale Airport
TR|LTBJ|ADB|38.292|27.157|Adnan Menderes International Airport
TR|LTBR|YEI|40.255|29.563|Bursa Yenişehir Airport
TR|LTBS|DLM|36.713|28.793|Dalaman International Airport
TR|LTBU|TEQ|41.138|27.919|Tekirdağ Çorlu Airport
TR|LTBY|AOE|39.812|30.519|Hasan Polatkan Airport
TR|LTBZ|KZR|39.111|30.13|Zafer Airport
TR|LTCA|EZS|38.598|39.283|Elazığ Airport
TR|LTCB|OGU|40.967|38.086|Ordu–Giresun Airport
TR|LTCC|DIY|37.894|40.201|Diyarbakır Airport
TR|LTCD|ERC|39.71|39.527|Erzincan Airport
TR|LTCE|ERZ|39.957|41.17|Erzurum International Airport
TR|LTCF|KSY|40.562|43.115|Kars Airport
TR|LTCG|TZX|40.995|39.79|Trabzon International Airport
TR|LTCI|VAN|38.468|43.332|Van Ferit Melen Airport
TR|LTCJ|BAL|37.929|41.117|Batman Airport
TR|LTCK|MSR|38.748|41.661|Muş Airport
TR|LTCM|NOP|42.018|35.072|Sinop Airport
TR|LTCN|KCM|37.539|36.954|Kahramanmaraş Airport
TR|LTCO|AJI|39.656|43.026|Ağrı Airport
TR|LTCP|ADF|37.731|38.469|Adıyaman Airport
TR|LTCR|MQM|37.223|40.632|Mardin Airport
TR|LTCS|GNY|37.446|38.896|Şanlıurfa GAP Airport
TR|LTCT|IGD|39.977|43.877|Iğdır Airport
TR|LTCU|BGG|38.86|40.594|Bingöl Airport
TR|LTCV|NKT|37.365|42.058|Şırnak Şerafettin Elçi Airport
TR|LTCW|YKO|37.55|44.238|Hakkari Yüksekova Airport
TR|LTDA|HTY|36.361|36.286|Hatay Airport
TR|LTDB|COV|36.891|35.071|Çukurova International Airport
TR|LTFC|ISE|37.855|30.368|Süleyman Demirel International Airport
TR|LTFD|EDO|39.553|27.01|Balıkesir Koca Seyit Airport
TR|LTFE|BJV|37.249|27.664|Milas Bodrum International Airport
TR|LTFG|GZP|36.299|32.297|Gazipaşa-Alanya Airport
TR|LTFH|SZF|41.254|36.568|Samsun-Çarşamba Airport
TR|LTFJ|SAW|40.899|29.309|Istanbul Sabiha Gökçen International Airport
TR|LTFM|IST|41.275|28.732|İstanbul Airport
TR|LTFO|RZV|41.18|40.849|Rize–Artvin Airport
UA|UKBB|KBP|50.345|30.895|Boryspil International Airport
UA|UKFF|SIP|45.052|33.975|Simferopol International Airport
UA|UKLL|LWO|49.812|23.956|Lviv International Airport
UA|UKOO|ODS|46.427|30.673|Odesa International Airport
"""
}
