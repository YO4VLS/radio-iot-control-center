# Radio & IoT Control Center — lista centralizată de dezvoltare (v0.18+)

**Audit: 21 decembrie 2026 • bază: v0.17 native-test.** Aceasta este lista unică de urmărit, cu toate restanțele recuperate din v0.1–0.17, cerințele aprobate ulterior și observațiile utilizatorului. Se păstrează detaliile tehnice din lista v0.18 precedentă, fără a considera funcțiile existente drept complet validate. Revizuirea inițială nu a modificat aplicația; actualizarea de implementare v0.18 este consemnată mai jos.

**Legendă:** [ ] = lucrare rămasă (inclusiv extindere sau validare). „Parțial” = există cod, dar lipsește o parte din cerință; „experimental” = există implementare, fără validare fizică suficientă; „lipsă” = nu am găsit funcționalitate nativă în codul v0.17; „limitat” = depinde de API Android, documentație/protocol, licențe, hardware sau autorizare. Un link extern nu echivalează cu o implementare. Nu se bifează o restanță doar pentru că apare în interfață, compilează sau trece un test sintetic.

## Sinteză audit al versiunii v0.17

| Domeniu | Implementat / prezent în cod | Ce mai rămâne |
|---|---|---|
| SDR și audio | HackRF RX USB; RTL V3/V4 nativ în APK-ul combinat, SDR Driver separat și RTL-TCP; FFT/waterfall, acord digital, zoom/pan, sweep, NFM/WFM mono/AM/USB/LSB, captură WAV/IQ, Player, foreground și retry | Stabilitate audio/USB și ecran stins pe Samsung/DeX; drivere, analizor, stereo WFM, surse audio multiple, multi-canal |
| Decodoare | APRS AFSK, ADS-B cu CRC și date parțiale, AIS un canal experimental, RDS parțial, DTMF, OOK 24 biți | Toate protocoalele care lipsesc și extinderea celor experimentale |
| APRS | APRS-IS foreground, hartă OSM, GPS, mesaje/ACK în panel, KISS BLE/SPP/USB/TCP, iGate RF→IS opt-in | UI operațional, profiluri RO/EU/ISS, RF background, SmartBeaconing, stații meteo/telemetrie, validare fizică |
| Radio Manager | CAT FT-857/897 VFO/mod, plan canale și CSV CHIRP; UV-K5 original experimental | Programare multi-model reală, memorii și setări, identificare radio/backup/readback |
| Remote și radio online | Profiluri FT-857/X6100 rigctld + player HTTP RX separat; cataloage WebView; RoLink status oficial | Două sesiuni, server audio/CAT și PTT autorizat, receivere online native, integrare noduri/digital |
| Firmware | Catalog GitHub și download manual, SHA-256, scriere ESP32-S3 limitată, flash RAW UV-K5 experimental, scriere IMG SD experimentală | Detectare și actualizări, instalare pe modele compatibile, backup/recovery, SD bootabil verificat pe hardware |
| Instrumente RF | Citire USB CDC NanoVNA-H/H4 și tinySA, S11/S21/SWR, CSV; sweep SDR relativ | Control/calibrare instrumente și analizor SDR mai complet, fără a substitui etalonarea/amplitudinea calibrată |
| Rețea | Descoperire LAN, DNS-SD/SSDP/NetBIOS/ONVIF etc., OUI offline, Pi-Star/WPSD și semnături radio, etichete și import inventar PC/router | Corelare date router/HA și identificare mai precisă, tipuri interfețe, inventar persistent, client SSH și control autorizat |
| Wi-Fi, BLE, telefon | Culori Wi-Fi sincronizate, analizor de canale, clasificare BLE parțială; diagnostic v0.17 cu explicații, grafice și rapoarte | Baze complete, update independent, precizie în identificare, teste reale |
| IoT, Home Assistant | Două profiluri HA read-only; OAuth PKCE și descoperire LAN; MQTT generic QoS 0, terminal TCP, USB serial | Control HA și IoT, persistență/sesiuni, ingestie meteo și inventar, automatizări; protocol MeshCore real |
| Meteo | Calculator psihrometric cu intrare manuală/senzori disponibili | Import, istoric, calibrare, grafice comparative, alerte și modele radio |
| AI, stocare, UI | Client AI HTTP compatibil OpenAI; interfață adaptivă, carduri mutate, jurnal local | AI inclus/offline, SSD extern și export/backup, consolidare UX, migrare și teste de regresie |

**Ordine propusă pentru implementare (nu elimină niciun punct):** P0 stabilitate RX/audio/USB, rețea și date corecte, regresii; P1 APRS și receptoare/decodoare, MeshCore, meteo, identificare și UX; P2 extinderi universale firmware/radio/SDR online/instrumente/AI, din care cele dependente de hardware/protocoale rămân experimentale până la validare. Numărul versiunii de livrare nu garantează finalizarea simultană a componentelor dependente de hardware. Obiectivul utilizatorului este o actualizare cumulativă, nu APK-uri intermediare pentru fiecare observație.

## Detalierea cerințelor actuale

## Meteo și mediu
- [ ] Import din ambele instanțe Home Assistant: temperatură, umiditate, presiune, vânt și precipitații.
- [ ] MQTT (MeshCore, ESPHome, rtl_433), stații meteo cu interfețe compatibile (Ecowitt, Ambient Weather), BLE, SDR/rtl_433, date meteo online, senzori telefon, import CSV/JSON și introducere manuală.
- [ ] Sursă selectabilă individual pentru fiecare parametru; proveniență, locație și vechimea măsurătorilor afișate; valori indisponibile marcate ca atare.
- [ ] Panou meteo personalizabil și grafice comune pentru compararea senzorilor (min/max/medie și diferențe).
- [ ] Calibrare individuală prin corecții față de un senzor de referință.
- [ ] Extinde calculatorul psihrometric deja existent: punct de rouă, umiditate absolută, presiunea vaporilor, raport de amestec; estimare risc de condens dacă este disponibilă temperatura suprafeței.
- [ ] Tendință barometrică; diferențiere presiune locală / redusă la nivelul mării.
- [ ] Meteo pentru radioamatori: evaluare propagare troposferică VHF/UHF, refractivitate și limitele estimărilor.
- [ ] Alerte configurabile (temperatură, umiditate, îngheț, vânt, presiune), notificări prin Home Assistant/Telegram, în funcție de integrarea disponibilă.
- [ ] Explicații în limba română pentru fiecare parametru, accesibile prin ⓘ.

## Rețea — identificare IP și inventar consolidat
- [ ] Import automat, la cerere, al listei de clienți din router/mesh prin interfață autorizată, doar citire. Prioritate TP-Link Deco X50/X20/M5/Outdoor; Mercusys MR47BE și alte routere numai după verificarea compatibilității model/firmware. Alternativ: device_tracker / registru de dispozitive din ambele instanțe HA, export CSV/JSON router, import inventar PC/Raspberry Pi/OpenWrt. Nu se solicită dezactivarea MAC randomization, autentificare automată neautorizată sau acces root.
- [ ] Corelează IP, MAC când este disponibil, nume DHCP/hostname, nume setat în router, mDNS/DNS-SD, PTR, NetBIOS, SSDP/UPnP, anunțuri ONVIF cu rol verificat, Tapo/Kasa, HA (model, producător, entități), profiluri radio și IoT. Tratează MAC local administrat/aleatoriu distinct; nu inventa vendorul din prefixul lui. Routerul poate vedea clienți care nu răspund la scanarea din telefon.
- [ ] Separă identitățile: tip, producătorul produsului, modelul, furnizorul MAC/interfeței, numele și eticheta proprie. Surse, vechime și încredere per câmp; nu confunda un producător de componente cu modelul dispozitivului.
- [ ] Afișare compactă cu pictogramă și tip (telefon, PC, laptop dacă există dovezi, router/mesh/AP, TV, cameră, NVR, NAS, hub, priză, bec, senzor, mașină de spălat, imprimantă, stație/nod radio etc.), nume, IP, MAC dacă disponibil, stare online/offline/necunoscută, nod/AP și bandă Wi-Fi dacă raportate de router, debit RX/TX doar dacă raportat. Listă/tabel pentru DeX, căutare, categorii, sortare și filtrare după încredere; evidențiere aparate noi, necunoscute și cele cu IP schimbat.
- [ ] Inventar permanent pe locație și rețea, istoric IP/ultima apariție, etichetă confirmată de utilizator și posibilitate corectare locală. Nu se asociază automat două dispozitive doar după IP, nume generic sau MAC BLE aleatoriu. Marcarea conflictelor de identificare și opțiune de rescannare individuală. Export/import inventar și raport cu dovezi.
- [ ] Teste de regresie din capturi (date personale anonimizate în teste): telefon Galaxy cu nume dat de router și MAC Wi-Fi local administrat (prefix 4E), anterior necunoscut/TCP refuzat; DESKTOP-* deja clasificat PC probabil, MAC fără asociere în baza actuală, ONVIF generic fără rol video (nu sugera RTSP în lipsa semnalelor reale); Pi-Star 4.2.6 și P110 deja recunoscute, nu regresa. Recunoaște denumirile H110 (hub Tapo IR/IoT), L430C și L510 (becuri Tapo, model exact doar dacă este confirmat), P110 (priză), LG_Smart_Laundry* (aparat de spălat LG probabil), Hon Hai Precision (furnizor posibil, tip încă neconfirmat).
- [ ] Etapă de verificare: comparație cu lista autorizată a routerului și identificările utilizatorului, rate de tip corect/model corect, fals pozitive, necunoscute și disponibilitate date; nu optimizează doar procentul de aparate etichetate prin presupuneri.

## BLE — identificare avansată
- [ ] Înlocuiește lista de câteva Company IDs din cod cu baza oficială Bluetooth SIG Assigned Numbers (Company Identifiers, Appearance, UUID-uri servicii/characteristics, AD Types). Păstrează format offline, verificat.
- [ ] Bază de semnături proprii documentate (nume exact/prefix cu separatori, UUID complet, manufacturer ID + pattern payload, service data, Appearance, connectable). Folosește catalogul Theengs Decoder și regulile manifest HA ca surse/referință, cu verificare licență și implementare/teste corespunzătoare. Nu infera model din Company ID singur.
- [ ] Folosește baza IEEE MA-L/MA-M/MA-S doar pentru adresă BLE publică verificabilă, nu pentru adrese random (tipul adresei poate fi necunoscut). Clasifică dispozitivele chiar dacă nu au nume când advertising oferă dovezi, arată producătorul declarat separat de model și tip.
- [ ] Regresie: L430C_DEMO fără cuvântul Tapo, prefix 18:69:45 găsit în baza locală ca TP-Link Systems Inc.; așteptat indiciu puternic de bec Tapo L430C, pe baza modelului anunțat și a unei adrese publice dacă este confirmată. Microsoft Company ID fără nume sau tip: producător declarat Microsoft; nu pretinde că este PC fără alte dovezi.
- [ ] Căutare/filtrare după tip, marcă, nume, RSSI, ultimă apariție, necunoscute, conectabilitate. Istoric și grafic RSSI, etichete și export advertising anonimizabil. Opțional conectare GATT explicită și citire Device Information (manufacturer/model/firmware), servicii permise, fără împerechere/conectare automată sau scrieri în timpul scanării.
- [ ] Recunoaștere Tapo, Shelly, Sonoff, Samsung/Apple, Xiaomi, Govee, BTHome și alte senzori; ceasuri, căști, periferice, balize, noduri MeshCore/Meshtastic și dispozitive radio. Integrare valori BLE compatibile în modul Meteo. NUS UUID singur nu confirmă MeshCore (este folosit și de alte dispozitive); confirmă prin nume + handshake protocol cu acordul utilizatorului.

## Actualizarea bazelor de date
- [ ] Card Setări / Baze de date: versiune, dată/sursă, număr înregistrări, verificare actualizări manuală și opțiune periodică (Wi-Fi). Actualizare independentă de APK, offline ca fallback.
- [ ] IEEE liste MA-L/MA-M/MA-S (longest-prefix match), Bluetooth SIG Assigned Numbers, reguli produse IoT și BLE, semnături rețea/radio/USB documentate. Verifică data și licențele surselor; nu redistribui copii incompatibile.
- [ ] Pachete JSON/TSV declarative cu manifest semnat și SHA-256, validare schemă/limită dimensiune, actualizare atomică, versiunea anterioară și rollback/reset; nu executa cod descărcat și nu transmite inventarul, MAC sau adrese IP către serviciul de actualizare. Baza inițială rămâne inclusă în APK.

## MeshCore Companion
- [ ] Modul separat în Radio/IoT cu card propriu pe Acasă (nu doar MQTT sau terminal). Conectare la Heltec V3 Companion BLE din dotarea utilizatorului, scan/select/pair explicit, reconectare și stare; apoi USB-OTG serial și TCP/Wi-Fi unde firmware-ul Companion oferă transportul. Firmware-ul Repeater/Room nu este Companion; detectare și mod de administrare separat, autorizat.
- [ ] Implementează protocolul oficial MeshCore Companion cu framing transport, handshake, versiune/capabilități, sincronizare timp și stări, buffer, timeout, coadă comenzi și teste cu cadre simulate, fără a amesteca terminalul text pentru repeater cu protocolul binar Companion.
- [ ] Contacte, noduri/roluri, indicativ/nume, mesaje directe și canale, istoric local, confirmări acolo unde protocolul le oferă, stări mesaj și notificări, import/export contacte, advert și path discovery la cerere. Parametri de semnal SNR/RSSI, hop-uri/cale, ultimul contact, baterie/telemetrie dacă sunt raportate, hartă opțională pentru nodurile cu coordonate comunicate.
- [ ] Configurare profil radio doar cu confirmare: nume, frecvență/regiune și parametrii disponibili; păstrează secretele canalelor criptate local, nu le exporta implicit. Nu trimite automat mesaje, advert sau modificări RF la scanare.
- [ ] Integrare Home Assistant/MQTT și Telegram la cerere, inclusiv telemetrie și mesaje bidirecționale cu prevenirea buclelor/debit limitat. Verifică biblioteca/protocolul și firmware-urile efectiv suportate; validare fizică pe Heltec V3 868 MHz înainte de declararea compatibilității.

## Referințe tehnice pentru implementare
- Android restricții rețea și MAC randomization: https://developer.android.com/about/versions/10/privacy/changes ; https://source.android.com/docs/core/connect/wifi-mac-randomization-behavior
- IEEE Registration Authority: https://standards.ieee.org/products-programs/regauth/
- Bluetooth SIG Assigned Numbers: https://www.bluetooth.com/specifications/assigned-numbers/
- Theengs Decoder: https://github.com/theengs/decoder ; https://decoder.theengs.io/devices/devices.html
- HA Bluetooth discovery: https://developers.home-assistant.io/docs/creating_integration_manifest/
- TP-Link Deco HA comunitate: https://github.com/amosyuen/ha-tplink-deco ; https://github.com/roquerodrigo/ha-tplink-deco (API locală, compatibilitate dependentă de firmware)
- TP-Link Tapo produse: https://www.tp-link.com/ro/home-networking/smart-bulb/tapo-l430c/ ; https://www.tp-link.com/ro/home-networking/smart-bulb/tapo-l510e/ ; https://www.tp-link.com/ro/support/faq/4128/ ; https://www.tp-link.com/ro/home-networking/smart-plug/tapo-p110/
- MeshCore protocol: https://github.com/meshcore-dev/MeshCore/blob/main/docs/companion_protocol.md ; https://github.com/meshcore-dev/meshcore_py ; https://github.com/meshcore-dev/meshcore.js ; https://github.com/meshcore-dev/meshcore-ha

## Interfețe de rețea — identificare și selecție inteligentă pentru scanare
- [ ] Înlocuiește lista brută repetată de adrese din "Adresele telefonului" cu un card pe interfață, nume ușor de înțeles și pictograme: Wi-Fi client (SSID/BSSID când permisiunile permit), hotspot propriu (Wi-Fi AP), date mobile (2G/3G/LTE/4G+/5G NSA/SA numai după datele raportate), VPN (Tailscale când există indicii specifice), Ethernet/USB, Bluetooth tethering, Wi-Fi Direct, interfețe virtuale/intern sistem, necunoscute. Numele de sistem rămâne vizibil în detalii. Arată starea conectată/activă, rețeaua implicită și dacă sursa identificării este API ori euristică.
- [ ] Corelează NetworkInterface cu ConnectivityManager.getAllNetworks/getNetworkCapabilities și LinkProperties (interfață, adrese, rute, DNS, MTU), actualizează prin callbacks cât timp pagina este activă; folosește API telephony pentru RAT (permisiuni minime/limitări ale modemului; rmnet nu înseamnă neapărat LTE). Detectare hotspot oficială prin TetheringManager.registerTetheringEventCallback/onTetheredInterfacesChanged pe API 36+ dacă raportat/permis; evaluează actualizarea compileSdk de la 35 la cel puțin 36, fără creșterea automată a minSdk sau targetSdk. Pe versiuni vechi/implementări OEM: euristici nume/route/address doar cu marcaj "probabil/neconfirmat", nu identifica swlan0 drept hotspot doar din nume.
- [ ] Arată pe card IPv4 + prefix/subrețea, gateway, DNS per interfață (nu confunda DNS VPN cu cel Wi-Fi), adresă IPv6 extensibilă cu explicații link-local/global/ULA, SSID și banda când sunt disponibile, operator/rețea pentru mobil, MTU. Separă upstream hotspot (de exemplu date mobile) de rețeaua locală distribuită. Detalii tehnice accesibile prin ⓘ și copiere/export raport.
- [ ] Sele­cție explicită "Scanează Wi-Fi local" / "Scanează hotspotul meu" / "Rețea VPN autorizată" (numai rute/subrețele sau hosturi aprobate, nu intervalele Tailscale/CGNAT întregi); selectare Ethernet când disponibil. Implicit preferă LAN/hotspot confirmat; nu preselectează rmnet/cellular sau dummy/loopback/link-local, nu scanează automat rețeaua operatorului. VPN: respectă politica Android și utilizator, nu ocolește VPN/lockdown; dacă nu se poate lega/valida traficul pe interfața aleasă, afișează limitarea și oprește scanarea, nu trece în tăcere pe altă rețea. Corelează socketurile TCP/UDP și descoperirea multicast cu Network/transportul autorizat când API permite; hotspot downstream poate să nu aibă obiect Network disponibil, atunci verifică ruta, adresa sursă și interfața înainte de probe.
- [ ] Regresie captură: wlan0 192.168.50.20/24 -> Wi-Fi client, subrețea locală 192.168.50.0/24; tun1 100.64.10.2/32 + DNS Quad100 100.100.100.100 și IPv6 fd7a:115c:a1e0::53 -> VPN Tailscale foarte probabil (confirmă prin capabilități/indicii, nu scana /10 sau /32 ca LAN); rmnet1 10.10.20.2/24 -> date mobile probabile, RAT neconfirmat până la TelephonyManager; swlan0 10.10.30.2/24 -> Wi-Fi secundar / hotspot posibil, confirmă tethering sau marchează necunoscut; dummy0 -> virtuală sistem. Nu adăuga date personale brute la teste publice; reproduce structura cu date anonimizate.
- [ ] Teste: multiple interfețe active (Wi-Fi + LTE/5G + hotspot + VPN), schimbare rețea, rețele cu același prefix în două locații, lipsă permisiuni, IPv6-only, Ethernet USB; oprire la pierderea rețelei și nicio scanare neintenționată. Fără concluzii false despre conectare la internet din simpla existență a unei adrese IP.
- Referințe: https://developer.android.com/reference/android/net/NetworkCapabilities ; https://developer.android.com/reference/android/net/LinkProperties ; https://developer.android.com/reference/android/net/TetheringManager ; https://developer.android.com/reference/android/net/TetheringManager.TetheringEventCallback ; https://developer.android.com/reference/android/telephony/TelephonyDisplayInfo ; https://developer.android.com/reference/android/net/Network ; https://tailscale.com/docs/reference/quad100

## APRS — modernizare interfață, tracker și profiluri România/Europa/ISS
- [ ] Deschide cardul APRS direct în ecranul operațional, nu în formularul de parametri (în v0.17 AprsPanel.render începe cu config stație, server/port, apoi tracker și restul). Design propriu, compact și intuitiv în stilul Radio & IoT, adaptat portret și Samsung DeX. Bară cu indicativ/profil, stare GPS, conexiune, RX/TX, buton separat ⚙ Setări.
- [ ] Hartă APRS interactivă principală (OpenStreetMap/alt furnizor permis), poziția proprie, stații, traseu observat, digipeatere/iGate, stații meteo, obiecte, ultima recepție/adresa sursei IS vs RF; zoom/centrare, căutare după indicativ, filtre distanță/categorie și vârstă, detalii la apăsare (direcție/distanță, mesaj, pachet și path, timp). Hartă de bază offline doar unde termenii furnizorului permit; locația nu se publică doar prin deschiderea hărții. Ecran complet hartă. Păstrează decodarea și atribuirea hărții existente.
- [ ] Acțiuni principale accesibile direct: Start/Stop tracker, selector profil România mobil/fix/Internet/ISS, selector conexiune (APRS-IS Internet, TNC KISS BLE Radtel/Ferrite compatibil, Bluetooth Classic SPP, USB OTG serial, KISS TCP/bridge), Conectează/Deconectează, RX numai / publicare poziție explicită, Bea­con acum doar cu TX permis/indicativ/poziție proaspătă. Afișează clar diferența între conexiune activă, GPS local activ, beacon public activ și radio TX autorizat; nu prezenta predarea cadrului KISS drept confirmare emisie. Butoane/icoane pentru Hartă, Tracker, Mesaje, Stații, Jurnal; pagină operațională curată și setări avansate ascunse.
- [ ] Wizard la prima utilizare (indicativul și SSID-ul propriu autorizat, simbol cu previzualizare și nume în română, comentariu, sursă GPS/poziție fixă, transport, parametrii obligatorii). Persistă profiluri și preferințe fără reintroducere; migrări compatibile ale setărilor v0.17; passcode APRS-IS opțional salvat protejat local prin Android Keystore/criptare, fără afișare în rapoarte; passcode -1 pentru RX, niciun indicativ sau passcode inventat. Separă configurația de sesiune (nu memora permisiunea TX ca activă perpetuu). Nu porni automat TX, publicarea GPS sau iGate la instalare, deschidere ori restaurare profil.
- [ ] Profil implicit România/Europa mobil RF: 144,800 MHz AFSK 1200 bps (IARU R1), path WIDE1-1,WIDE2-1 conform APRS.ro, editabil și cu explicații / max 2 hop-uri recomandate. Pentru stație fixă: maxim WIDE1-1 (sau fără hop după acoperire); balize la >10 min (ex. 15 min). Stație fixă cu acces direct internet (iGate/WX): fără hop RF pentru balize proprii, după recomandarea APRS.ro. Nu confunda frecvența recomandată cu programarea efectivă a stației; la TNC KISS simplu frecvența se configurează manual pe radio, doar CAT compatibil și verificat poate seta/confirmă. Explică path/SSID/simbol/interval beacon; praguri de trafic rezonabile, cu opțiune SmartBeaconing după viteză/schimbare direcție cu minimum interval și rate limit, testat.
- [ ] Profil Internet România/Europa: euro.aprs2.net:14580, filtrare regională/distanță (GPS doar cu acord; alternativ centrul regiunii ales manual), fallback rotate.aprs2.net configurabil; nu feed complet. APRS-IS RX implicit fără publicare și fără RF path WIDE. Arată dacă serverul acceptă sesiune verificată, TLS doar dacă endpointul îl suportă (TCP 14580 tradițional poate fi necriptat). Schimbare transport/profil nu transmite automat date; pentru publicare confirmare explicită, oprire rapidă și control în notificare.
- [ ] Profil ISS: VHF 145,825 MHz și UHF 437,825 MHz (AFSK 1200, path ARISS; APRSAT opțional dacă documentația o confirmă), separate de profilul terestru, fără WIDE. Stare ARISS oficială din pagina live, ultima actualizare și indisponibil dacă datele nu pot fi verificate. La data verificării 21 decembrie 2026, status ARISS din 18 decembrie indica APRS activ temporar pe 437,825 MHz (Zvezda RS0ISS) în timp ce documentația generală listează 145,825; nu trata nicio frecvență drept garantat activă. Mod RX ISS implicit, confirmare manuală a frecvenței radio și TX numai la cererea utilizatorului. Oportunitate de adăugat treceri ISS, azimut/elevație, AOS/LOS și alerte pe baza TLE/SGP4 și poziției partajate la cerere, cu dată/vechime orbită și clarificare că trecerea nu garantează APRS activ. Listă pachete via ISS și confirmarea repetării bazată pe path real recepționat, nu simpla predare cadrului TNC. Eventual indicație Doppler pe UHF, fără retuning automat dacă radio nu confirmă suportul.
- [ ] Tracker și sesiuni: păstrează serviciul foreground APRS-IS existent activ când utilizatorul navighează la Hartă/Mesaje/alte module sau stinge ecranul, cu reconectare și stare coerentă; separat extinde RF KISS background doar cu serviciu foreground connectedDevice/location și permisiuni aplicabile, verificat fizic, fără dublarea conexiunilor/beacon. Dacă RF nu poate continua în fundal în mod sigur, marchează clar. Oprirea trackerului să oprească balizele și publicarea, fără a închide obligatoriu harta și RX dacă utilizatorul dorește. Reutilizează actualele capabilități mesaje/ACK, iGate RX, jurnal, scanner și harta, mutându-le în pagini dedicate. Istoric mesaje/traseu local, export și ștergere, limite de retenție; notificări mesaje și ACK separat de "trimis".
- [ ] Teste: deschidere APRS după setup afișează ecranul operațional, setări persistă și pot fi modificate, navigare fără oprirea trackerului IS, oprirea din notificare. Test profil mobil/fix/ISS, ARISS fără WIDE, separare RX/TX, GPS lipsă/vechi, APRS-IS nevalidat, niciun TX/beacon automat la schimbarea profilului sau reconnect; teste KISS, hartă, filtre, ACK și beacon; verificare fizică Radtel RT-950 Pro Ferrite/KISS și alte TNC, GPS și lifecycle Android/DeX.
- Surse: https://www.aprs.ro/ (recomandări România pentru path și balize); https://www.iaru-r1.org/wp-content/uploads/2024/11/VHF_Handbook_V10_02.pdf (144,800 MHz APRS); https://aprs-is.net/APRSServers.aspx ; https://www.aprs-is.net/javAPRSFilter.aspx ; https://www.ariss.org/current-status-of-iss-stations.HTML ; https://www.ariss.org/contact-the-iss.html ; https://www.amsat.org/live-digipeater-satellites/ (ISS și path ARISS).

## Recepție universală, SSTV și decodoare SDR
- [ ] Modul "Receptoare / Decodoare" cu sursă unificată de semnal și selectare din SDR sau SSTV/APRS: RTL-SDR V3/V4 USB, HackRF USB, RTL-TCP/flux IQ documentat, stație radio externă (audio + control opțional), microfon telefon, USB Audio Class (placă de sunet/cablu audio/interfață Digirig/SCU-17 compatibilă), Bluetooth audio RX doar dacă sistemul și radioul expun efectiv o intrare de captură, audio PCM/WAV importat și flux audio remote autorizat. Menține sursa, demodulatorul, playerul, decodorul și setările independente; fan-out PCM către player și decodoare fără dependență de volumul redării. Afișează format, rată, canal, nivel RF/PCM dacă sunt disponibile, underrun/pierderi, clipping, ruta de captură reală, stare conectare și motivul indisponibilității.
- [ ] Sursele IQ oferă spectru RF/waterfall și acord digital în banda capturată. Stațiile cu audio demodulat oferă AF spectrum/waterfall (Hz audio, etichetat separat), nu simula spectru RF larg/IQ; capabilitate CAT de acord și eventual scanare secvențială S-meter/RSSI dacă modelul o expune (marcat drept măsurare secvențială, nu spectru simultan), IQ numai când există interfață/firmware documentată și validată. Nu pretinde că poate demodula alt canal din audio deja filtrat. La control CAT RX-only nu trimite PTT/TX, nu comuta în TX prin RTS/DTR; verifică manualul, starea, acoperirea și readback, niciun TX la conectare/deconectare.
- [ ] Profiluri de compatibilitate pe model și firmware, pentru Radtel RT-950/RT-950 Pro (inclusiv Ferrite KISS), RT-880, Quansheng TK-11 și UV-K5, Baofeng DM-32 (inclusiv firmware WaveX când protocolul este documentat), AnyTone AT-D868UV și AT-D878UV/Pro2, Xiegu X6100; Yaesu FT și FTM (inclusiv FT-3D/FT-5D, FTM-150/500, FT-857/897/817/818, FT-891, FT-991/991A, FT-710 și altele din catalogul Hamlib). Alte mărci Icom, Kenwood, Motorola, Alinco, TYT după dovezi. Catalog actualizabil cu transporturi confirmate și limitări. Verifică separat: Bluetooth programare/serial BLE/KISS, Bluetooth audio capturabil pe Android, USB CAT/CI-V, USB audio, line/data/audio analogic, TCP rigctld/audio, disponibilitate IQ, control frecvență/mod/S-meter read-only. Nu atribui arbitrariu aceeași capabilitate unei serii întregi. Dacă protocolul proprietar lipsește, folosește mod "Receptor manual" audio și acord pe stație, nu bloca decodarea. Pentru stații vechi FT-857/897: păstrează CAT deja existent pentru citire/acord, audio separat prin interfață de date/audio izolată compatibilă; pentru FT-991(A) USB CAT + audio conform manualului, X6100 USB CAT + audio documentat, fizic testat pe telefon înainte de promovare. Interfețe pe cabluri corecte, nu conecta direct ieșirea de difuzor la intrare nepotrivită; producătorul RT-950 avertizează despre accesorii audio incompatibile. Preferă suport prin Hamlib/rigctld autorizat (PC/RPi) pentru modele variate și implementări CAT native documentate, respectând licențele.
- [ ] Bluetooth: detectează profilurile oferite de radio și intrările din AudioManager/AudioDeviceInfo, selectează AudioRecord.setPreferredDevice unde suportat și verifică dispozitivul efectiv rutat (nu presupune că A2DP, SCO, BLE audio, BLE GATT/NUS sau SPP sunt interschimbabile). Bluetooth pentru configurare ori KISS transportă comenzi/cadre, nu PCM implicit. Detectează nivel/mostre, resample corect; test loopback/mostră semnal, fallback USB audio/microfon/remote dacă nu există captură RX. Nu iniția PTT sau scriere firmware la scanare.
- [ ] SSTV RX: card dedicat, acces și din SDR prin Decodoare → SSTV. Selectează sursa audio ori IQ + demod (FM/NFM pentru VHF/UHF, USB/LSB după semnal HF), start/stop, detecție VIS automată cu selectare manuală, sincronizare și progres linie cu linie, mod Robot36/72, Martin M1/M2, Scottie S1/S2/DX, PD50/90/120/160/180/240/290 (prioritate PD120 ISS și Robot36/Martin1), corecție slant/timing, calibrare audio/offset, indicatoare sync și calitate, recuperare manuală sincronizare. Galerie locală PNG/JPEG cu frecvență/mod/sursă/dată, export/share și înregistrare WAV opțională pentru redecode offline; nicio încărcare automată. RX only; fără funcție de emisie cerută aici. Teste cu WAV/IQ sintetice și fișiere legitime, imagine deterministă în moduri principale, cazuri zgomot/clipping/pierderea sync/rotație, verificare fizică.
- [ ] SSTV ISS: preset de recepție 145,800 MHz FM, PD120 pentru evenimentele care anunță acest mod (nu se confundă cu APRS ISS 145,825 sau 437,825 MHz); consultare anunț ARISS înainte de eveniment, treceri și alerte/înregistrare la cerere, fără promisiune permanent activ. Integrare cu profilul ISS din APRS și harta trecerilor.
- [ ] APRS din SDR (AFSK 1200 AX.25/HDLC cu CRC valid) și audio radio direct: extinde decodorul AfskAprs deja experimental din v0.17, rutare pachete valide în modul APRS (hartă, indicativ/path, poziție, stație meteo, mesaje recepționate), fără retransmisie iGate sau emisie implicită; diferențiază recepție RF/SDR, TNC KISS și APRS-IS. Verifică filtre, sampling, NRZI/stuffing, CRC, teste audio și IQ la SNR diferit; opțional 300 baud HF / 9600 bps packet numai dacă lanțul radio și decodorul le suportă efectiv.
- [ ] DMR: decodor semnal digital din sursă IQ sau discriminator/baseband adecvat (nu audio de voce deja decodată / filtrată), mod de recepție și identificare sincronizare/slot/color code/talkgroup și cadre din comunicații radioamatoricești/necriptate autorizate; suport audio voce necriptată numai dacă decodorul/vocoderul este legal redistribuibil și validat. Audio deja decodat din transceiver DMR poate fi redat/înregistrat în sesiune autorizată, dar nu reconstrui arbitrar metadatele. Fără ocolirea criptării, chei, monitorizare privată sau rețele protejate; implicit RX și fără decodare/înregistrare automată. Teste cu cadre sintetice/publice permise și date de test.
- [ ] TETRA: modul experimental RX pe sursă IQ reală (demodulare digitală specifică, sincronizare, FEC și informații de bază; audio doar pentru semnale necriptate ale unui sistem propriu/test sau cu autorizare explicită, dacă vocoderul și licențele permit). Nu promite recepția din audio convențional al unui radio analog; fără decodare comunicații criptate/protejate, extragere chei, monitorizare persoane sau loguri din trafic neautorizat. Evaluare Osmocom osmo-tetra, DMR DSD-FME și licențe, separare metadate vs voce. Teste cu IQ/cadre sintetice autorizate; etichete experimental/indisponibil dacă nu s-a validat.
- [ ] Interfață SDR: selector sursă cu pictograme (HackRF, RTL-SDR, stație Bluetooth, USB audio/CAT, radio remote, fișier), profil model, frecvență raportată/manuală, mod, spectru RF sau AF clar diferențiate, Player, selector Decodor (SSTV, APRS, DMR, TETRA + decodoare existente RDS/AIS/OOK/ADS-B), panou rezultate adaptiv. Control surse și decodoare independent, sesiune audio/SDR în fundal dacă foreground service și permisiuni permit; la lipsa PCM/USB timeout indică problema, fără simulare semnal. Rezervă resursele, oprește sursa și decoderul corect, teste Android/DeX și RF real.
- Referințe: https://github.com/xdsopl/robot36 ; https://github.com/colaclanth/sstv ; https://github.com/F4JTV/sstv_decoder ; https://www.ariss.org/press-releases/ariss-news-release-no-25-39-ariss-sstv-event-scheduled-for-next-week ; https://github.com/wb2osz/direwolf ; https://github.com/lwvmobile/dsd-fme ; https://github.com/osmocom/osmo-tetra ; https://github.com/Hamlib/Hamlib/wiki/Supported-Radios ; https://developer.android.com/reference/android/media/AudioDeviceInfo ; https://xiegu.eu/wp-content/uploads/sites/4/2022/01/X6100-connection-PC-to-operate-FT8-tutorial-20211205-EN.docx.pdf ; https://www.yaesu.com/Files/4CB893D7-1018-01AF-FA97E9E9AD48B50C/FT-991A_OM_ENG_EH067M205_2111A-KS-1.pdf

## Restanțe recuperate — stabilitate SDR, audio, drivere și analiză RF (v0.2–v0.17)
- [ ] **Experimental, prioritate P0:** verificare pe HackRF PortaPack H4 în mod HackRF USB, RTL-SDR V3 și V4 nativ, apoi cu SDR Driver extern și RTL-TCP. Reproduce captura „flux IQ absent (USB timeout)” și fluxul de 7,63/8,00 MS/s cu underrun PCM; testează OTG direct și hub alimentat, reconectare, USB suspend/detașare, alimentare, compatibilitate VID/PID/firmware, rate și gain, semnal de referință WFM și 1 kHz prin traseul AudioTrack. Verifică ruta efectivă a audio, nivel PCM, mute/volum/squelch, audio focus, ieșiri telefon/căști/DeX; raport de diagnostic fără a pretinde că valori PCM trimise garantează sunet la difuzor.
- [ ] **Experimental:** validează foreground mediaPlayback/connectedDevice și playerul independent de RX/spectru: Home, alt modul, ecran stins, DeX, rotire, revenire, Stop și notificare, pierdere focus, deconectare USB, power management Samsung. Verifică că reatașarea UI nu deschide al doilea receptor; nu porni automat la boot/TX. Politicile Android/force-stop rămân limitări.
- [ ] **Parțial:** drivere RTL-SDR V3/V4 și HackRF implicit în build-ul nativ compatibil, indicator versiune/stare, ghid instalare/reinstalare pentru driverul separat, verificare actualizare și revenire la o versiune cunoscută; update bibliotecă nativă prin APK semnat sau mecanism compatibil Android, nu injectare binare neverificate. Testează suport ABI și diferențele R820T/R828D (V4 fără direct-Q), PPM, AGC, gain, rate, durata recepției și compatibilitatea telefoanelor. Păstrează opțiunea RTL-TCP și driver separat, cu licențele respective.
- [ ] **Parțial:** spectru RF/waterfall pe lățimea IQ utilizabilă, explică banda capturată vs zoom/pan și acordul central/offset; verifică axele, margini, DC/spur, aliasing și DSP la rate ridicate, moduri FM/AM/SSB/CW. Navigare și scanare HF/VHF/UHF în limitele receptorului, liste/preseturi radioamatoricești, frecvențe favorite, căutare automată semnale/prag, scanare canale și pauză pe semnal; sweep existent HackRF este secvențial, nu recepție a tuturor frecvențelor concomitent; verificare fizică. Parametri de bandă/filtre/AGC, marker și acord fin.
- [ ] **Parțial:** WFM stereo (făcut în 0.76, de probat pe un post real), RDS extins (PI/PS/RT existente experimental), filtre/audio și performanță în timp real; menține modul RX-only implicit. Captură WAV/IQ: verificare format, continuitate, marcaje de frecvență/timp, management fișiere și redo/decodare din capturi. Suport Android SAF și SSD extern conform secțiunii stocare.
- [ ] **Lipsă:** multi-canal/VFO virtual în aceeași bandă IQ dacă CPU/USB permit, mai multe decodoare simultan, coadă de procesare și limitare resurse; pentru frecvențe separate, receptoare fizice independente sau sweep declarat. MQTT/HA pentru rezultate selectate, numai cu consimțământ.
- [ ] **Experimental / limitat:** proiectul prevedea HackRF TX; v0.17 are numai test scurt pe banc, nu TX complet. Orice extindere se evaluează separat pe semnale proprii autorizate și sarcină artificială 50 Ω adecvată, cu control explicit, oprire, interblocări și validare RF. Fără emisie automată, interferență, retransmiterea comunicațiilor altora sau promisiuni de TX prin RTL-SDR (receptor). Fără extinderea neautorizată a benzilor.
- [ ] **Limitat:** recepție directă din modemul integrat al telefonului: Wi-Fi/BLE/celular/GNSS sunt diagnostice API; nu există IQ generic accesibil în aplicația normală. Nu transforma această limitare în „SDR intern” simulat.

## Restanțe recuperate — toate decodoarele aprobate anterior
Această secțiune extinde „Recepție universală, SSTV și decodoare SDR”, care rămâne specificația pentru SSTV, APRS, DMR și TETRA. Pentru fiecare mod: audit protocol, licențe DSP/vocoder, tip de sursă IQ/discriminator/audio și resurse; teste cu fișiere/cadre sintetice sau publice permise și recepție autorizată.
- [ ] **Parțial (metadate C4FM și P25 faza 1 din v0.72, neverificat pe semnal real; restul lipsesc):** P25, Yaesu C4FM/System Fusion, D-STAR, NXDN, dPMR și M17 — demodulare/sincronizare, metadate documentate și voce numai necriptată autorizată dacă vocoderul și licențierea permit; păstrează DMR și TETRA din secțiunea anterioară. Nu echivala decodarea digitală cu accesul la rețele protejate.
- [ ] **Parțial (v0.20–v0.42; lipsește validarea completă pe receptoare reale):** RTTY, PSK31, FT8 și FT4, CW, WSPR — recepție/decodare din audio sau IQ, cerințe de timp/frecvență, rezultate și preseturi; fără TX automat.
- [ ] **Parțial (identificarea multiplexurilor DAB din 0.76; sunetul DAB+ și DRM lipsesc):** DAB/DAB+, DRM — recepție digitală, servicii identificate, audio dacă backendul și lățimea de bandă suportă formatul.
- [ ] **Lipsă:** ACARS, METEOR LRPT și NOAA APT/HRPT (NOAA-15, -18 și -19 au fost scoase din uz în iunie–august 2025, deci APT nu mai are ce recepționa; rămâne METEOR LRPT), radiosonde, alte semnale satelitare și LoRa documentate; decodare numai a semnalelor proprii/publice permise, recepție de date și imagini pentru modurile care oferă astfel de informații. Preseturi, stare sateliți și actualizare orbită; existența unui decodor nu confirmă că un anumit satelit încă emite.
- [x] NAVTEX și WEFAX automat, cu mesaje păstrate și hărți salvate. De probat pe semnale reale.
- [ ] NAVTEX: alertă la avize importante, alegerea stațiilor, pornire la ora emisiei; WEFAX: programul orar DWD și alte stații, după verificarea surselor oficiale.
- **Repetat, urmărit la „APRS: comparația hărții de acoperire cu Longley-Rice”:** Comparația Longley-Rice cu recepțiile reale: se face în viitorul modul de propagare, pe datele hărții de acoperire APRS.
- [ ] **Experimental:** ADS-B — extindere CPR/poziții când mesajele valide o permit, hartă și corelare opțională feed local readsb/dump1090; AIS — îmbunătățire recepție două canale, hartă și interpretare cadre valide; RDS, DTMF și OOK — verificare fizică și extindere testată. Nu folosi aceste funcții pentru navigație/siguranță critică.
- [ ] **Parțial (v0.41: decodor nativ pentru senzorii meteo obișnuiți, cu alegere și preluare în Meteo):** rtl_433 nativ (OOK generic și afișarea MQTT nu sunt echivalente): protocoale documentate pentru stații meteo/senzori 433/868/915 MHz în funcție de front-end și regiune; identificare, CRC, deduplicare, export către HA/MQTT, selecție și actualizare liste de dispozitive. Preia valorile meteo în modul Meteo.
- [ ] **Parțial:** catalog de moduri cu intrare, rate, lățime, preseturi, rezultat verificat, capabilități, status de implementare și link către soluții externe când nativ lipsește; nu eticheta un link Robot36/acarsdec/DSD drept decodor intern. Respectă drepturile asupra comunicațiilor private.

## Restanțe recuperate — Radio Manager universal (programare, nu doar recepție)
- [ ] **Parțial:** validează CAT FT-857/FT-897 cu cablul corect, USB serial și readback; UV-K5 original firmware 2.01.x — backup EEPROM, citire/editare memorii și restaurare porțiune canale. Extinde gradual la memorii și setări pe modele documentate, nu confunda un VFO acordat cu programarea memoriei.
- [ ] **Lipsă:** profiluri de programare pentru Radtel RT-950/950 Pro Ferrite și RT-880; Quansheng TK-11 și variante UV-K5 pe revizii distincte; Baofeng DM-32/WaveX și alte Baofeng; AnyTone 868/878; Xiegu X6100; Yaesu FT/FTM (inclusiv FT-3D/5D, FTM-150/500, FT-857/897, FT-991/991A), Icom, Kenwood, Motorola, Alinco, TYT și alte modele cu protocol documentat. Folosește USB, BLE/SPP sau rețea doar dacă transportul este documentat. Catalog extensibil pe model, firmware și hardware, nu promite compatibilitate universală.
- [ ] **Parțial:** CHIRP CSV local este prezent; completează import/export, memorii frecvență/nume/offset/CTCSS/DCS/scan list, setări per model, planuri de canale, duplicare și conversie documentată, validare intervale și capabilități; utilizare CHIRP ori alt backend documentat unde licența permite. Citește/backup înainte de modificare, preview diferențe, confirmare, write/readback și restaurare compatibilă. Nu scrie calibrare RF sau limite de emisie.
- [ ] **Experimental:** USB Serial FT232R, CH340/341, CP210x și CDC ACM deja implementate; test real, detectare adaptor/cip, framing configurabil, timeouts, DTR/RTS controlat (fără PTT accidental), mod terminal text/hex, înregistrare locală, export și BLE/SPP serial generic compatibil.

## Restanțe recuperate — Firmware Manager, programare plăci și carduri SD
- [ ] **Parțial:** manager de firmware cu catalog producători și GitHub, căutare liberă, versiune instalată detectată numai când dispozitivul o raportează, release notes, canal stabil/experimental, notificare opțională actualizare, comparație versiuni corectă și fișiere compatibile. Catalogul actual conține linkuri și verificare/descărcare GitHub la cerere, nu actualizare periodică sau instalare completă. Extinde la firmware oficial și alternativ (Ferrite, RT-880 nicFW/Multi-UVTools, DM-32 WaveX, Quansheng, X6100 OpenX6100 și alte proiecte, Yaesu, Icom, Kenwood, Motorola, Alinco, AnyTone, HackRF/PortaPack Mayhem, LoRa/Heltec MeshCore/Meshtastic, ESP32, STM32, RP2040, NanoVNA/tinySA).
- [ ] **Lipsă/parțial:** instalare directă pe model/revizie/bootloader confirmate, inclusiv radio și instrumente, cu utilitare specifice, detectare, imagine originală/backup unde disponibil, hash/semnătură, previzualizare destinație, confirmare explicită, alimentare stabilă, progres, verificare după scriere și procedură de recuperare/rollback documentată. Niciun flash universal pe baza extensiei fișierului; nu ocoli secure boot sau protecții; modelele fără protocol validat rămân linkuri către utilitar oficial. Validează UV-K5 RAW experimental înainte de utilizare pe stație valoroasă.
- [ ] **Parțial:** ESP32-S3 are writer experimental limitat la o partiție aplicație existentă. Extinde numai după teste cu ESP32/ESP32-S2/S3/C3/C6 etc., Heltec LoRa 433/868, ESPHome, STM32, RP2040 și alte plăci documentate: identificare cip/revizie/flash, layout/partiții, backup unde accesibil, flash imagini corespunzătoare, verificare, recuperare; suport USB OTG și OTA autorizat. Dashboard ESPHome existent este doar link, nu manager OTA.
- [ ] **Experimental:** scriere raw IMG pe microSD USB OTG BOT single LUN există cu verificare SHA-256/readback. Validează pe cititor/card de test; flux ghidat X6100 (instalare/boot de pe SD conform firmware-ului concret), imagini descărcate și dezarhivare verificată, alegerea cardului/demontare, backup imagine SD, capacitate și verificare completă, anulare, recuperare. Nu suprascrie memoria internă, SSD-ul sau un dispozitiv greșit. UASP/alte cititoare numai după validare, nu promisiune generică.
- [ ] **Lipsă:** implementare firmware/updater instrumente NanoVNA/tinySA și HackRF/PortaPack compatibil, separat de citirea trasei/RX. Test de regresie pe revizia exactă și fără bypass protecții.

## Restanțe recuperate — stații la distanță, RoLink, WIRES-X și SDR online
- [ ] **Parțial:** acces local/Tailscale la FT-857 și X6100 simultan (două sesiuni independente, nu doar două profile), server pe PC/RPi pentru CAT, audio recepție și reconectare, afișare stare, frecvență/mod/S-meter/SWR numai când raportate; gestiune audio background și selectare receptor. Integrare cu interfață Digirig/SCU-17/HRI-200 doar conform rolului real al hardware-ului și manualului. Audit profiluri Hamlib și alte stații. Pentru audio TX/PTT cerute anterior: proiect separat de control explicit pe stație proprie autorizată, autentificare și watchdog, timeout, oprire fail-safe; RX implicit și niciun PTT accidental.
- [ ] **Parțial:** RoLink Live există ca pagina oficială cu ultimele transmisii. Extinde la stare noduri, stații/repeatere și activitate cu sursă și timestamp; integrare nod propriu SVXLink/RoLink/HRI/WIRES-X în măsura API/protocoalelor documentate și accesului autorizat. RoLink nu este talkgroup DMR; nu confunda dashboard cu audio, conectarea la camere WIRES-X sau decodare C4FM. Acces audio doar dacă serviciul permite un flux autorizat.
- [ ] **Parțial:** cataloage KiwiSDR, WebSDR, Receiverbook și favorit WebView existente. Implementează SDR online cu OpenWebRX, KiwiSDR, WebSDR, RTL-TCP și, când protocolul/licența o permit, SDR++ Server, SoapyRemote; servere publice și proprii, hartă receptoare, filtre bandă/locație/mod, favorite multiple, profiluri, stare/latency și reconectare. Client nativ spectru/waterfall/audio/IQ când protocolul oferă date; dacă serverul oferă numai audio, nu pretinde spectru RF/IQ local. Decodare din flux și comutare local/online cu resurse eliberate; respectă limitele de sesiune și termenii operatorului.

## Restanțe recuperate — instrumente RF și analiza tip tinySA/NanoVNA
- [ ] **Parțial:** analizor tip tinySA cu RTL/HackRF: sweep secvențial și spectru existente, extindere RBW/filtre/averaging/peak hold/markeri, export, detecție semnale și comparație capturi; verificare sensibilitate/dinamică/spurii și limite, calibrare relativă cu referințe cunoscute/atenuare adecvată. Nu prezenta dBFS drept dBm, SWR sau putere calibrată, nu conecta transmisia direct la intrare.
- [ ] **Experimental:** NanoVNA-H/H4 și tinySA prin USB CDC: validare fizică citire trasă/CSV, S11/S21 și SWR calculat, grafice și markeri. Extinde configurare sweep, citire mai multe trase, management preseturi și calibrare prin protocol documentat al instrumentului, Smith chart, impedanță și alți parametri disponibili. Funcție VNA reală necesită hardware cu măsurare fază și calibrare; simplul HackRF/RTL nu înlocuiește NanoVNA. Firmware instrumente în secțiunea Firmware.
- [ ] **Parțial:** modul Diagnostic telefon v0.17 (LTE/NR/Wi-Fi/GNSS/senzori/baterie/hardware/umiditate/zgomot/rețea) verificare fizică și explicații ⓘ coerente în toate modulele: RSRP/RSRQ/SINR, bandă/celulă, RSSI, rate, DNS/gateway, GNSS, dBFS vs dBm vs dBA, presiune etc.; grafice, timestamp, raport și PDF. Nu pretinde că dBFS de microfon măsoară SPL dBA calibrat sau că celula raportată oferă coordonate turn. Verifică testele ping/traceroute/DNS/HTTPS, stările mobile și hotspot pe Android 17.

## Restanțe recuperate — rețea, HA, IoT, terminale
- [ ] **Parțial:** extindere recunoaștere radio/IP pe lângă lista detaliată rețea/BLE: Pi-Star/WPSD/MMDVM, DigiRig și Yaesu HRI ca periferice ale PC-ului, RoLink/SVXLink, SDR, MeshCore/Meshtastic, stații cu IP; inventar PC/RPi existent prin script snapshot, extinde prin surse autorizate și actualizabile. Un periferic USB fără adresă IP proprie nu se poate identifica direct în LAN. Diferențiază dispozitiv, serviciu, aplicație software și interfață.
- [ ] **Parțial:** detalii și control dispozitive proprii din LAN: protocoale/API autentificate documentate pentru Tapo/Kasa, Shelly, Sonoff/eWeLink, ESPHome, Matter/HomeKit prin integrare disponibilă, camere/NVR/ONVIF/RTSP. Identificare servicii/capabilități, deschidere dashboard, control explicit și flux video în player compatibil, fără presupunere din port, fără încercări automate de autentificare. ONVIF read-only și URI/extern player existente; player video integrat și funcții de control depind de model, protocol și autorizare. Onboarding și credențiale proprii, fără scanare agresivă.
- [ ] **Parțial:** Home Assistant L1/L2 — OAuth PKCE, descoperire și GET /api/states există. Validare fizică OAuth/refresh prin LAN/Tailscale, schimbare rapidă L1/L2, date/entități/zone în panou, registry și inventar, selectare senzori, istoric/grafice, control prin servicii HA documentate numai cu acțiune și confirmare autorizată; gestionare sesiuni/cred­ențiale criptat cu acord, fallback token explicit, revocare/logout. HA nu trebuie să execute comenzi nesolicitate.
- [ ] **Parțial:** MQTT generic QoS 0 existent: profiluri broker L1/L2, abonamente/topic-uri, parsare JSON rtl_433/MeshCore/ESPHome, reconectare și foreground opt-in dacă este necesar, jurnal și stări, suport QoS suplimentar și TLS validat, notificări și integrare HA (inventar/date radio/meteo selectate), fără a publica inventar complet automat.
- [ ] **Lipsă:** SSH client real cu host-key verificat și cheie/parolă proprie, terminal pentru propriile PC/RPi/routere; TCP text existent nu este SSH. Terminal central USB/Bluetooth/TCP/MQTT/SSH, profile, istoric local cu redactare secrete; fără autentificare ghicită sau comenzi executate automat.
- [ ] **Lipsă:** MeshCore complet, pe lângă secțiunea Companion: două sesiuni 433/868 separate, pairing USB/BLE, bridge bidirecțional filtrat (evitare bucle și duplicate), configurare repetor/room și status MQTT/OTA numai pe firmware compatibil, gateway Telegram ↔ MeshCore și HA; opțiuni separate de monitorizare, mesagerie și configurare. Test Heltec V3 868 și 433 disponibile, respectă regiunile/frecvențele și nu transmite automat.

## Restanțe recuperate — APRS avansat
- [ ] **Parțial:** interpretarea completă a pachetelor APRS meteo/telemetrie/obiecte și integrare Meteo, filtre și preseturi; recepție prin SDR și KISS conform secțiunilor anterioare.
- [ ] **Parțial:** iGate RF→IS existent cu filtre și deduplicare; validare reală, sesiune explicită în fundal dacă utilizatorul pornește și permisiunile permit. Funcțiile iGate bidirecțional/digipeater și AFSK TX direct au rămas neimplementate; evaluare separată numai pentru stații proprii autorizate, reguli APRS/filtre și control explicit, fără retransmisie automată activată implicit.
- [ ] **Experimental:** validare KISS BLE RT-950 Pro Ferrite, SPP, USB și TCP, GPS cu ecran stins, mesaje/ACK și reconnect; test fix/mobil/ISS; nu marca TX confirmat fără dovadă de recepție. Detalii UI, profiluri și tracking în secțiunea APRS.

## Restanțe recuperate — platformă, AI local, date și experiență utilizator
- [ ] **Lipsă:** AI tehnic/cod complet local/offline, inferență pe telefon (model separat descărcabil cu acord, licență și hash verificat), evaluare memorie/ABI/accelerare/performanță; client HTTP existent către server llama.cpp/OpenAI-compatible rămâne opțiune pentru PC/RPi. Asistent tehnic radio/IoT, explicații rapoarte și documentații offline, fără executare automată de comenzi sau trimitere de date fără acord.
- [ ] **Parțial:** funcționare modulară offline fără abonament obligatoriu; acces Tailscale pentru propriile sisteme. Stocare pe telefon sau SSD extern prin Android SAF: locație selectabilă, spațiu disponibil, capturi IQ/WAV, imagini SSTV/meteo, rapoarte, inventar, hărți permise, backup setări/planuri canale și import/export; gestiune fișiere mari/cancel/detașare și verificarea permisiunilor. Nu stoca secrete în exporturi neprotejate și nu promite acces arbitrar la volume interne.
- [ ] **Parțial:** ecran principal cu carduri reordonabile existent, culori Wi-Fi sincronizate și statusuri; îmbunătățire layout telefon/DeX, acces rapid la funcțiile zilnice, setări separate, căutare în module/inventar, stări reale (activ/ultima citire/eroare/offline), explicații în română pentru fiecare parametru, rapoarte exportabile. Păstrează stilul propriu, ordinea cardurilor și preferințele la update; test Samsung și DeX cu lățimi diferite.
- [ ] **P0:** test de regresie pe toate modulele și pe navigare, permission denied, rețea schimbată, USB detach, Bluetooth disconnect, modul avion și date neactualizate; teste unitare/simulate și test hardware distinct. Audit afirmații vechi din README, texte UI și „Plan dezvoltare” care pot marca greșit funcții deja implementate ori stări operaționale. Actualizează lista numai pe baza codului + testelor, cu status per dispozitiv/firmware.
- [ ] **P0:** livrare cumulativă semnată compatibil cu instalarea curentă v0.17 (același package/signing key), protejarea datelor și migrare preferințe, fără dezinstalare impusă dacă actualizarea compatibilă e posibilă. APK verificat, sursă reproductibilă și changelog; notează testele reale efectuate vs neefectuate și ce mai rămâne. Nu publica secrete, indicativ/date personale ori cheile de semnare.

## Trasabilitate și criterii de închidere
- Surse interne pentru audit: README v0.12–v0.17 și secțiunile istorice v0.4–v0.11, „Plan dezvoltare” în MainActivity (v0.17), codul modulelor SdrPlaybackService/SdrEngine/HackRfRx/RtlNativeRx, RadioManagerPanel/FirmwareCatalog/FirmwarePanel/SdImagePanel, AprsPanel/AprsTrackerService, RemoteRadioPanel/OnlineRadioPanel/RfInstrumentsPanel, NetworkPanel/IdentityHints/HostInventory, MqttPanel/HaOAuth/LocalToolsPanel/PhoneDiagnosticsPanel, 15 fișiere de teste JVM în v0.17. Conversații recuperate: inițiere 19 decembrie, v0.1–0.6, observații v0.8–0.11, lista extinsă SDR/remote/firmware din 20 decembrie, v0.12–0.17 și backlog curent.
- La audit, nu s-a rulat un nou test pe hardware; v0.17 este build de test semnat anterior cu teste software raportate, nu produs complet validat.
- Un punct se închide doar când implementarea și testul relevant sunt documentate (inclusiv test fizic când este necesar); punctele imposibile/limitate se marchează explicit, cu alternativă realistă, nu ca implementate.
- Listele recuperabile sunt reunite aici. Fragmentele istorice disponibile pot fi incomplete; dacă se recuperează ulterior o cerință veche suplimentară, se adaugă în secțiunea potrivită, nu se creează o listă paralelă și nu se șterg detaliile aprobate.


## Stare după build v0.18 native-test — 21 decembrie 2026

**Decizia utilizatorului:** exclude AI Local; păstrează restul listei deschise și livrează o singură variantă cumulativă APK. Aceasta nu este o finalizare a tuturor celor 100 de cerințe. Nu s-au bifat puncte compuse al căror rest necesită implementare sau validare.

| Zonă | Implementare nouă v0.18 | Restanță |
|---|---|---|
| SDR / audio | Fan-out PCM independent de Player, captură limitată din serviciul SDR; toate driverele native existente sunt incluse | Test real HackRF timeout/audio, RTL V3/V4, stereo, sweep și multicanal |
| SSTV / audio RX | WAV PCM16, sursă audio Android (selectare intrare, inclusiv USB/Bluetooth dacă disponibilă), captură SDR, VIS/manual, Robot36, Martin M1/M2, toate modurile PD, export PNG; AFSK/DTMF din audio | Decodare live pe linii, Scottie/Robot72, galerie, recepție/calibrare fizice; DMR, TETRA, restul modurilor digitale nativ neimplementate |
| APRS | Hartă și tracker în card operațional, setări retractabile, profil RO mobil/fix/Internet/ISS, păstrare interval/profil | RF foreground tracker, SmartBeaconing, stații meteo/telemetrie, ISS live și treceri; verificare fizică |
| MeshCore | Două sesiuni BLE NUS, handshake, contacte, mesaje directe/canal, jurnal/ACK, baterie | USB/TCP Companion, bridge 433/868, configurare/telemetrie/hartă, Telegram/HA; validare Heltec reală |
| Meteo | HA L1/L2, MQTT JSON, BTHome necriptat, CSV/JSON text și manual, corecții, grafice/istoric în sesiune, calcul/condens, export CSV | Import direct stații meteo/online, arhivă persistentă, surse avansate, alerte și propagare |
| Rețea | tip interfață prin API/nume, DNS/gateway/MTU per interfață, selecție locală mai prudentă, corelare date cache HA + semnături model Tapo/Samsung/LG | router direct și API proprietare, binding socket pe interfață selectată, inventar persistent/istoric, control video/SSH |
| Baze de date | import local OUI/BLE hash SHA-256, rollback/reset; afișare companie BLE | bază SIG completă și update automat online semnat; filtre și istoric BLE |
| HA și remote | comenzi on/off explicite prin HA pentru domenii allowlist, două profile CAT/audio RX FT-857 și X6100 independente | HA registry și control generic, MQTT persistent, remote PTT/audio TX și alte stații |
| Firmware / RF | funcții v0.17 păstrate, fără nou flasher universal | instalații model-specifice, backup/recovery avansate, analizor/calibrare/control instrumente, SDR online protocoale native |
| AI Local | exclus la cererea utilizatorului; cardul AI a fost eliminat | nu se mai planifică AI Local |

**Verificări:** compilare Kotlin, DEX, aapt2, APK semnat v2/v3 cu același certificat și package ca v0.17, versionCode 19; aliniere biblioteci native 16 KiB, 16/16 suite JVM trecute pe clasele release. Teste sintetice: SSTV VIS Martin M1 și pixeli, MeshCore frame/contact, meteo/BTHome, identitate BLE, PCM fan-out. Nu au fost rulate teste pe emulator sau pe echipamente fizice, nu s-a declarat rezolvată eroarea USB/audio observată.

## Stare după build v0.19 native-test — 21 decembrie 2026

**Cerință suplimentară:** prognoza actualizabilă MET Norway în Meteo, cu prezentare vizuală și temperatură. Se păstrează cele 100 de cerințe originale și decizia de a exclude AI Local. Aceasta este o versiune de test cumulativă, nu finalizarea tuturor punctelor. Statusurile istorice din auditul v0.17/v0.18 sunt păstrate ca istoric; acest tabel este actualizarea lor.

| Zonă | Implementare nouă v0.19 | Rămâne pentru închidere |
|---|---|---|
| Meteo online | Locationforecast 2.0 complete de la MET Norway: temperatură estimată, RH, presiune la nivelul mării, vânt/direcție/rafale, nori, simboluri, precipitații pe interval și probabilitate dacă sunt oferite; grafic 24h, carduri orare și 7 zile; preseturi Săcele/Constanța, coordonate aproximative editabile, ora locală, data modelului, cache persistent per locație cu Expires, If-Modified-Since, stări cache/expirat, actualizare la cerere și la deschiderea modulului după acord. | Verificare HTTP live pe telefon; un mic client personal direct HTTPS, fără actualizare în fundal. Nu sunt observații reale, avertizări MET pentru România sau prognoză de propagare. |
| Stație meteo | Citire HTTP locală Ecowitt get_livedata_info, câmpuri common_list și WH25 unde unitățile sunt explicite; etichetare distinctă presiune absolută / nivelul mării. | Test GW1100/GW2000 și variante de firmware, Ambient Weather, istoric persistent, calibrare și alerte. |
| FT8/FT4 | Backend DSP nativ ft8_lib (MIT, KISS FFT BSD-3), FFT/Costas/LDPC/CRC și mesaj text, PCM mono după captură; 15/7,5 s, offset manual, 200–3000 Hz; două mesaje sintetice decodate. | Decodare continuă aliniată UTC, hash callsign între sloturi, validare pe semnale RF și sensibilitate. Nu transmite. |
| ACARS | Demodulator MSK nativ din acarsdec cu CRC/paritate stricte, secvențe SYN/SOH, text 7-bit din captură AM; test audio sintetic și cadru corupt respins. | Validare RF, detecție multi-canal, re-asamblare/decodare avansată. |
| CW/RTTY/BPSK31 | Căutare ton CW și Morse cu WPM configurabil, ITA2 RTTY cu tonuri/baud/polaritate configurabile, BPSK31 Varicode și sincronizare diferențială; teste sintetice trecute. | Receptoare reale, toleranță RF și sincronizare adaptivă, flux continuu, QPSK. |
| DMR | Detectează candidați de cuvânt de sincronizare 48 biți din PCM discriminator 48 kHz; polaritate neconfirmată, fără voce sau date. | FEC și decodare payload/color code/slot/TA, vocoder, test RF. TETRA, P25, C4FM, NXDN, D-STAR, M17 etc. rămân neimplementate nativ. |
| MeshCore | Două sesiuni USB serial/TCP adiționale BLE; framing 0x3c/0x3e, query/start, contacte, mesaje/canal explicite, coadă/ACK, baterie. Test framing fragmentat/coalesced. | Validare firmware Heltec, bridge 433/868, Telegram, repeater și MQTT/OTA configurare, background/reconectare. |
| BLE / identificare | 4.076 identificatori de companie și 129 servicii UUID din Nordic Bluetooth Numbers Database, afișare nume serviciu, update Company IDs manual online HTTPS cu sursă fixă, parser și rollback existent. | Nu confirmă modelul unui BLE fără advertising relevant; semnături DB criptografice, update IEEE online, filtrare/istoric. |
| Router | Citire export JSON/CSV din URL IPv4 privat read-only; OpenWrt /ubus HTTPS cu utilizator propriu și ACL DHCP leases; import în lista scanată cu verificare conflict MAC. | Test router real și firmware, API direct Deco/Mercusys proprietar; corelare prin HA sau export în continuare. |
| SDR / audio | Drivere native RTL V3/V4 și HackRF RX, foreground Player și captură PCM din v0.18 păstrate. | Proba reală USB timeout/audio, streaming decodoare și multicanal. |
| Firmware / control radio și restul | Păstrate din v0.18 fără flasher universal nou. | Programare/firmware per model, backup/recovery avansate, SSH, video, SDR online, integrări și toate restanțele detaliate din listă. |

**Validare:** 21 suite JVM pe clasele release, inclusiv 5 suite suplimentare, JSON MET 1h/6h, valori absente, unitate invalidă, Ecowitt/router și agregare non-suprapusă, PSK31, CW/RTTY/DMR sync, framing MeshCore. Două decodări FT8/FT4 și un test ACARS native pe host cu semnal sintetizat, CRC și paritate. APK v2/v3 semnat, package preview12, versionCode 20, certificat identic v0.18, ABI arm64-v8a/armeabi-v7a/x86_64, ZIP alignment 16 KiB și integritatea arhivei verificate. Nu există test UI pe emulator sau măsurători la echipamente fizice, și nu s-a apelat live serviciul MET din mediul de dezvoltare.

**Surse noi:** https://api.met.no/weatherapi/locationforecast/2.0/documentation ; https://docs.api.met.no/doc/locationforecast/datamodel ; https://docs.api.met.no/doc/TermsOfService.html ; https://doctest.ecowitt.net/gw-http-api/live-data ; https://github.com/kgoba/ft8_lib ; https://github.com/TLeconte/acarsdec ; https://github.com/w1hkj/fldigi ; https://github.com/nordicsemi/bluetooth-numbers-database ; https://github.com/meshcore-dev/MeshCore/blob/main/docs/companion_protocol.md . Sursa și licențele incluse în arhiva v0.19.

## Stare după build v0.20 native-test — 21 decembrie 2026

Versiune cumulativă, package și cheie de semnare păstrate. AI Local rămâne exclus. Toate punctele compuse rămân urmărite: un test sintetic sau un backend parțial nu închide o cerință integrală.

| Zonă | Nou în v0.20 | Ce mai lipsește |
|---|---|---|
| DMR | NFM_DATA (discriminator fără filtrul de voce), sincronizare BS/MS pentru date cu polaritate explicită la capturi, Golay (20,8) corectează până la 3 biți pentru Color Code și tip de burst; BPTC (196,96) corecție iterativă Hamming și verificare sindroame; RS(12,9) cu mască LC, extrage sursă și TG/destinație din Voice LC Header / Terminator standard FID 0 FLCO 0/3. Din v0.72, experimental: LC din vorbire (Hamming, paritate și sumă de 5 biți), slot din CACH, mod direct TS1/TS2 și numele stației. Fără voce sau decriptare. | Alte FID-uri sau payload-uri, vocoder, sincronizare adaptivă, sensibilitate/validare fizică. Color Code doar după Golay, TG/ID numai după verificările tipului de cadru. |
| SDR / live | FT8/FT4 pe sloturi UTC estimate din timestamp-ul primului bloc USB/TCP și numărul de mostre; ACARS și DMR prin ferestre PCM suprapuse, worker cu coadă limitată și contoare pierderi. Reset la discontinuitate/retune, întreruperea capturii PCM în loc de alipire eronată, mod NFM_DATA fără redare implicită. | Timestamp hardware, compensare latență/rețea/derivă, teste RF pe telefon, vocoder, alte protocoale și multi-VFO. FT hashes între sloturi. Audio HackRF și RTL pe hardware rămâne neconfirmat. |
| SSTV | Robot72 și Scottie S1/S2/DX pe lângă modurile existente, inclusiv sincronizarea specifică Scottie. | Stream cu imagine progresivă înainte de încheierea capturii, galerie și teste pe semnale reale. |
| WEFAX | Decodare PCM HF USB cu aliniere manuală, IOC 288/576, 60/90/120/240 LPM, corecție ppm, inversare alb/negru, export PNG. | Detecție automată APT/phasing/stop, capturi lungi și recepție live; NAVTEX separat rămâne lipsă. |
| Spectru | Peak hold, media exponențială în putere, acord pe maximul ferestrei vizibile, nivel relativ la marker și pas FFT. | RBW control real, precizie dBm calibrată, măsurători hardware, multi-VFO, WFM stereo. |
| APRS | SmartBeaconing conservator opțional în trackerul APRS-IS, cu interval variabil după viteză și viraj (fără TX RF); decodare câmpuri WX uzuale și telemetrie T# brută, import WX automat în Meteo cu timp RX distinct de timpul măsurării. | RF tracker background, digipeater și iGate bidirecțional, telemetrie PARM/UNIT/EQNS și extensii, treceri ISS, teste KISS. |
| Meteo | Istoric local persistent până la 4.000 citiri, retenție 30 zile la redeschidere, export CSV istoric, tendință barometrică 3h când există eșantion comparabil, confirmare ștergere. | Alerte/poll background, istoric extins și integrare stații suplimentare, verificări live MET/Ecowitt. |
| MQTT | QoS 0/1/2 la publicare/abonare, PUBACK/PUBREC/PUBREL/PUBCOMP, limită stări, retry cu abonamente refăcute opțional; TLS validat, sesiune curată și fără replay automat al comenzii neconfirmate. | Sesiuni durabile, retransmisie protocol și timeout ACK per pachet, serviciu foreground, confirmare broker extern. |
| Identificare rețea | Instantanee salvate explicit pe locație și CIDR, până la 8; comparație IP-uri noi/neobservate, MAC diferit și IP schimbat candidat numai pe MAC public unic în ambele liste. | Monitorizare automată și alertare, legare socket la interfața selectată, baze automate semnate, API direct Deco/Mercusys, integrare control video/SSH. |
| Restul modulelor | Păstrate din v0.19 fără condiționare/AI. | Programare/firmware universal, control TX remote, MeshCore bridge/Telegram/HA, TETRA/C4FM/P25/NXDN/D-STAR/M17, DAB/DRM/WSPR/NAVTEX/sateliți/rtl_433 nativ etc., exact lista detaliată de mai sus. |

Surse de specificație pentru modificările v0.20:
- ETSI TS 102 361-1 V2.7.1: https://www.etsi.org/deliver/etsi_ts/102300_102399/10236101/02.07.01_60/ts_10236101v020701p.pdf (BPTC, Golay, RS și CRC mask)
- https://www.classicsstv.com/downloads/daytonpaper.pdf (timing SSTV Scottie/Robot72)
- https://www.sstv-handbook.com/download/sstv-handbook.pdf
- https://sdrplay.com/resources/decoding_wefax.pdf (HF fax manual)
- https://github.com/g4klx/MMDVM-Host (referință interoperabilitate; implementare Kotlin separată bazată pe ETSI)
- https://aprs.ro/ (profiluri și balize)
- https://docs.oasis-open.org/mqtt/mqtt/v3.1.1/os/mqtt-v3.1.1-os.html (QoS, clean session și keepalive)

**Validare v0.20:** 24/24 suite JVM trecute pe clasele compilate, inclusiv I/Q sintetic 4FSK -> NFM_DATA -> DMR Golay/BPTC/RS -> TG/ID și CRC RS respins, polaritate, ferestre UTC, WEFAX, Robot72/Scottie, APRS WX/adaptiv, schimb MQTT TCP localhost QoS1/QoS2 (duplicate PUBREL/PUBLISH), istoricul rețelei și toate testele de regresie v0.19. Teste FT8/FT4/ACARS native reluate pe host cu rezultate valide, bibliotecile JNI sunt identice cu v0.19. APK versionCode 21 versionName 0.20.0, aceeași identitate de pachet și același certificat v2/v3, ABI arm64-v8a/armeabi-v7a/x86_64, aliniere 16 KiB și integritate ZIP confirmate. Fără emulator, fără test fizic HackRF/RTL, Bluetooth, audio sau stații; nu se declară rezolvate problemele hardware.

## Stare după v0.21 native-test — administrare IP
| Zonă | Implementare nouă | Limitări |
|---|---|---|
| Carduri LAN | Titlu, pictogramă specifică, stare observată, IP/hostname, model, încredere, parametri reali, extindere, corecții manuale cu locație, detalii și video | Nu se garantează identificarea/telemetria pentru orice IP |
| RoLink | Semnături RoLink Spot/SvxLink, /rolink/ și redirect sigur, indicativ, frecvență, mod, TG, serviciu, CPU dacă apar în HTML public | Varianta fizică RS1 și paginile generate dinamic necesită test real |
| Administrare | Browser intern origine fixă, formular/HTTP auth, salvare Basic criptată opțional; favorite manuale, ordine și acces Acasă; fallback browser extern | TLS invalid blocat, HTTP necriptat; sisteme SSO/redirect pot necesita browser extern |
| Date dispozitiv | Shelly status read-only, valori HA cache cu IP explicit; reîmprospătare individuală/monitorizare 30 s cât timp modulul e deschis | Tapo direct, control proprietar și telemetrie router/PC necesită adaptoare și credențiale; nu se inventează |
| Istoric | Păstrează istoricul de scanare și comparația MAC/IP v0.20 | Nu se declară offline pe baza lipsei de răspuns; nu există monitorizare permanentă în background |
Rămân punctele nefinalizate documentate în versiunile precedente. Acest build nu este finalizarea tuturor celor ~100 de cerințe istorice și necesită validare pe echipamente reale.

## v0.22 — corecție pentru feedback-ul utilizatorului
- Profil persistent unificat: nume, tip, URL, locație/favorit; corecția se păstrează și fără locație completată. Migrare favoriți v0.21 pe IP/locație. Protecție la MAC diferit; IP-ul fără MAC rămâne o asociere manuală.
- Butonul Administrare folosește adresa salvată. Editor cu tipuri și câmpuri clar etichetate; salvarea este verificată înainte de închiderea editorului, iar lista se reîmprospătează imediat.
- RoLink/SvxLink: detectare HTML și autentificare branded îmbunătățite, plus citire explicită a paginii web randate și salvare selectivă a câmpurilor confirmate. Nedetectarea live nu anulează o corecție manuală.
- Validarea fizică pe RS1 și UI Android rămâne necesară.

## 22 decembrie 2026 — colaborare și automatizare (fără schimbări ale aplicației)
- Configurare reguli comune AGENTS.md/CLAUDE.md, CHANGELOG și verificare a versiunilor, integrității arhivei și actualizărilor listei. Compilarea CI produce APK-uri și metadate cu versiune/commit; suitele JVM sunt integrate în verificare.
- [x] (Remediată în v0.22.1; ambele smoke teste, API 35 și 37, au trecut în rularea GitHub Actions 50981975562, 22 decembrie 2026) Investigare regresie SDR foreground/background pe emulator (rularea GitHub Actions #15, 21 decembrie: build reușit, ambele smoke teste API 35/37 eșuate cu Failed requirement). Nu se declară rezolvată prin modificarea infrastructurii.
- [x] Configurare cheie permanentă nouă de semnare autorizată de proprietar: patru GitHub Environment Secrets, acces doar de pe main, certificat public fixat în docs/preview-signing-cert.sha256, certificat istoric păstrat separat. Cheia originală v0.22 nu a fost recuperată.
- [x] (Închis la v0.23.0: APK semnat permanent în rularea 50986713891; proprietarul l-a instalat și pornit pe un telefon cu Android SDK 37, 22 decembrie 2026) Validare end-to-end a APK-ului semnat permanent după rezolvarea regresiei SDR; prima instalare cu noua cheie necesită backup și reinstalare explicit autorizată. Buildul/debug și suitele JVM din rularea #21 au trecut, ambele smoke teste au eșuat.
- [ ] Backup offline al cheii și parolei într-un seif administrat de proprietar; GitHub Secrets nu permit citirea valorilor după salvare.
- [ ] Validare fizică pe telefon/DeX și echipamente: toate restanțele de mai sus rămân deschise.

## v0.22.1 (build 24) — stabilizare SDR și jurnal de evenimente, 22 decembrie 2026
- Regresie SDR din v0.22, cauză identificată: rezervorul de blocuri IQ era umplut în interiorul `ArrayBlockingQueue.apply`, unde `size` era numărul de elemente din coadă, nu dimensiunea blocului. Primele blocuri aveau 0–49 octeți în loc de 16384/65536, iar FFT-ul și demodulatorul opreau recepția cu „Failed requirement”. Rezervorul este acum o funcție separată, cu test de regresie JVM.
- Jurnal local de evenimente (USB, SDR, MQTT, APRS-IS, navigare, erori), vizibil în Diagnostice, cu copiere, trimitere la cerere și ștergere. Rotație la 256 KB, fără trimitere automată. Parolele, passcode-ul APRS-IS, tokenurile, antetele Authorization și datele din URL sunt mascate la scriere; mascarea este testată JVM.
- Versiunea afișată în ecrane și jurnal este citită din pachetul instalat.
- [ ] Confirmare fizică RTL-SDR V3/V4 și HackRF: recepție, audio, ecran stins, deconectare USB. Remedierea nu demonstrează că problemele USB timeout/underrun observate anterior sunt rezolvate.
- Etapa următoare (teme și aspect DeX) este descrisă mai jos, la v0.23.

## v0.23.0 (build 25) — teme și aspect pentru telefon și DeX, 22 decembrie 2026
- Setări (pictograma din antet): culoare Verde-mentă (implicită), Chihlimbar sau Albastru electric; temă Întunecat, Luminos, Negru OLED, Automat sau DeX / monitor; mărime 90–130%, separată pentru telefon și monitor. Alegerile se aplică imediat și se păstrează.
- Tema DeX se activează automat pe monitor (se poate dezactiva). Detectare: indicatorul Samsung DeX, modul birou Android sau ecran extern.
- Ferestre late: carduri pe 2–3 coloane, butoane pe rând, spectrul SDR lângă comenzi, meniu lateral care se restrânge, 4–6 carduri pe rând pe Acasă. Scurtături: Ctrl+F, Ctrl+H, Ctrl+B, Ctrl+1…4, Ctrl+virgulă.
- Căutare de module, trei niveluri de butoane (pornire/salvare, neutru, oprire/ștergere), pictograme pentru MeshCore și Meteo. Emisia și scrierea rămân neutre intenționat. Graficele și spectrul folosesc culorile temei; paleta Wi-Fi și cea waterfall rămân neschimbate.
- Trecerea telefon/DeX redesenează ecranul fără repornirea activității. Ca înainte, redesenarea închide sesiunile deschise în modulul curent; SDR și trackerul APRS rulează în servicii separate.
- Teste noi: contrast minim 4,5:1 pentru toate combinațiile, setări deteriorate, alegerea temei DeX, coloane; smoke test extins cu toate temele, culorile, mărimile și meniul lateral.
- [ ] Confirmare pe Samsung DeX real: detectare, mutare telefon/monitor, scurtături de tastatură, mouse, monitoare 1080p, 1440p, ultrawide și 4K. Verificat doar prin randare și emulator.
- [ ] Mărimea interfeței nu modifică încă listele derulante și dialogurile Android.
- Ecranele SDR și APRS refăcute sunt descrise mai jos, la v0.24.

## v0.24.0 (build 26) — ecrane SDR și APRS, 22 decembrie 2026
- Corecție raportată de proprietar pe telefon: în v0.22.1 și v0.23.0, Diagnostice afișa calea fișierului în locul evenimentelor, iar copierea și trimiterea jurnalului conțineau tot calea. Test JVM și verificare în smoke test.
- SDR: frecvență mare (apăsare pentru introducere directă), pas de acord ales, moduri într-o singură apăsare, nivel dBFS la frecvența acordată, spectru și waterfall mai înalte. Player și Stop RX rămân fixe jos. Sursa, recepția și decodoarele au carduri separate; RTL-TCP, scanarea HackRF, testul TX, înregistrarea și decodoarele externe se deschid la cerere.
- SDR pe DeX: spectrul ocupă coloana lată; rotița mărește, săgețile schimbă frecvența. Acordul în afara benzii captate este refuzat cu explicație și păstrat pentru următoarea pornire.
- APRS: se deschide direct cu harta, starea (Internet, RF, GPS, emisie RF) și trackerul; setările sunt pe pagină separată. Parțial față de cerința din secțiunea APRS.
- APRS: hartă pe tot ecranul cu panou de stații care se trage (telefon) sau coloană laterală (DeX); căutare, filtre după sursă, tip, vechime și distanță; traseu observat în sesiune; detalii cu direcție, viteză, path și pachet; scriere de mesaj către stație.
- Harta din pagină descarcă imagini OpenStreetMap numai după acord. Deschiderea ecranului nu publică poziția și nu pornește emisia.
- [ ] Confirmare pe echipamente: recepție RTL-SDR/HackRF cu noul ecran, APRS-IS real, TNC KISS, hartă pe telefon și DeX.
- [ ] APRS rămas: validare fizică. (Configurarea pas cu pas și trecerile ISS în ecranul APRS: v0.32; exportul: v0.31. Trackerul RF în fundal: v0.29; icoanele grafice și istoricul între sesiuni: v0.30, rămân de validat pe telefon.)
- [ ] SDR rămas: selector de sursă cu profil de model, schimbarea modului fără repornire, marcaje și memorii de frecvență.

## v0.25.0 (build 27) — jurnal complet, TX diagnosticabil și unelte de radioamator, 22 decembrie 2026
- Dovezi de la proprietar (Samsung SM-A566B, Android 17 / SDK 37): v0.24.0 instalată peste v0.23.0; jurnalul afișează evenimente; HackRF pornește fluxul la 2,048–20 MS/s. Jurnalul nu dovedește calitatea audio. PortaPack apare întâi ca 1D50:6018, apoi, în modul HackRF, ca 1D50:6089.
- Jurnal: copierea include tot (nu ultimele 400 de linii), salvare ca fișier, avertisment la depășirea limitei clipboardului.
- La oprirea SDR se înregistrează ultima stare: flux, IQ pierdute, reconectări, nivel RF, audio.
- Test TX HackRF: rezultatul și refuzurile apar lângă buton și în jurnal; semnalul are ton FM de 1 kHz. Nivelul (gain 0 dB, amplitudine 12/127, amplificator oprit) și durata de 0,5 s sunt neschimbate.
- SDR: schimbarea modului audio din mers; memorii de frecvență cu nume; indiciu pentru PortaPack.
- Modul nou Unelte radioamator: jurnal QSO local cu import și export ADIF, locator Maidenhead, distanță și azimut, dBm/W, SWR, lungimi de antenă, buget de legătură, ceas UTC.
- [ ] Test TX pe sarcină artificială de 50 Ω cu receptor alăturat: ton auzit, nivel și oprire RF măsurate.
- [ ] Decizia proprietarului: nivel TX reglabil și durată mai mare; necesită sarcină artificială sau atenuator, iar pe antenă filtru trece-jos și respectarea limitelor ANCOM.
- [ ] Confirmare audio SDR pe telefon: WFM și NFM, cu starea finală din jurnal.
- [ ] Unelte rămase: editare QSO, legătura QSO cu CAT. (v0.40: planul de benzi, repetoarele și filtrarea CTCSS; trecerile de sateliți există în Sateliți.)
- [x] Trecerea între Spectru și modurile audio cere încă repornirea recepției. **Rezolvat:** trecerea se face fără repornire; proba pe HackRF rămâne mai jos.
- CI: rularea 51000668120 a picat pe API 35 la salvarea logcat (adb, cod 255), după ce testele afișaseră PASS; verificările finale nu au rulat. Salvarea se reîncearcă o dată, testele sunt neschimbate.

## v0.26.0 (build 28) — emisie HackRF, sateliți, HF, EmComm, 22 decembrie 2026
- Cerere a proprietarului: extindere TX inclusiv pe antenă, sateliți cu QO-100, HF, VARA și unelte de urgență; testele fizice se fac la final. Proprietarul declară că are antene și autorizații. Aceasta înlocuiește limita anterioară „numai sarcină artificială”; testul scurt pe banc din ecranul SDR rămâne.
- Emisie HackRF: voce de la microfon (FM cu CTCSS, USB, LSB, AM), CW, APRS, SSTV (Robot 36/72, Scottie S1/S2, Martin M1/M2, PD50/90/120), FT8, FT4, WSPR, RTTY, PSK31, WAV, DTMF, ton, purtătoare de acord. Gain 0–47 dB, amplificator RF, PTT ținut sau blocat, reluarea recepției.
- Limite TX: numai benzi de radioamatori, cu tot cu lățimea semnalului; balizele IBP și QO-100 excluse; indicativ obligatoriu; confirmare valabilă 10 minute; limită de timp; oprire la părăsirea ecranului; fiecare pornire este în jurnal.
- Neincluse intenționat din PortaPack: bruiaj, reluarea sau copierea telecomenzilor, simulare GPS, ADS-B, AIS sau pagere. Afectează alte servicii și nu intră în autorizația de radioamator.
- Sateliți: SGP4 local, treceri 48 h, azimut/elevație, Doppler în SDR, CelesTrak sau fișier, frecvențe SatNOGS. QO-100: orientare, conversie uplink/downlink/LNB.
- HF: balize NCDXF/IARU, linia gri, frecvențe uzuale, buletin WWV la cerere. EmComm: mesaje numerotate cu modele, evidența rețelei, client TCP pentru VARA HF/FM/SAT.
- Copie de siguranță fără parole, tokenuri, adrese sau inventar. Decodare CTCSS în NFM. Repetoarele se importă ca CSV CHIRP în Radio Manager și se pot alege la emisie.
- Corecție recepție SSTV: începutul imaginii era estimat cu până la 10 ms prea devreme; Robot 36/72 și Martin M2 ieșeau greșit. Găsit prin testul emisie–recepție.
- Teste automate: fiecare semnal este decodat din nou; FT8/FT4 identice cu encoderul de referință ft8_lib; WSPR cu vectorul publicat; SGP4 la sub 0,1 km de Spacetrack Report 3; VARA cu server simulat.
- [ ] Test fizic TX, întâi pe sarcină artificială sau atenuator: frecvență, modulație, bandă laterală, armonici, întreruperi USB, oprire RF. Apoi pe antenă, cu filtru.
- [ ] Eroare de frecvență HackRF: calibrare PPM pentru TX, importantă la WSPR, FT8 și QO-100.
- [ ] Marginile de bandă, puterile și statutul secundar: confruntare cu tabelul ANCOM în vigoare (site inaccesibil la dezvoltare) și cu autorizația proprietarului.
- [ ] Planul detaliat al segmentelor QO-100: confruntare cu amsat-dl.org (inaccesibil la dezvoltare).
- [ ] Confirmare reală: descărcare CelesTrak, SatNOGS și WWV de pe telefon, treceri comparate cu o altă sursă, legătură VARA cu modemul real.
- [ ] Rămase: orbite înalte (SDP4), Doppler continuu la emisie, full-duplex cu două SDR-uri, decodare WSPR, DATV, ARDOP, Winlink B2F, modem propriu pentru date, CW cu manipulator, digital voice, calcul MUF, QSO automat FT8, editare QSO, legătura QSO cu CAT, filtrare CTCSS.

## v0.27.0 (build 29) — Acasă live, scanări mai precise, SDR din lume, 22 decembrie 2026
- Cerere a proprietarului: cardurile primele pe Acasă, informații pe card fără a intra în modul, meteo automat, starea sesiunii separat, cine emite pe RoLink, scanări care spun ce este fiecare dispozitiv, alegerea unui SDR din lume.
- Acasă: linie live pe Meteo, RoLink, SDR, APRS, Rețea, RF Analyzer, Home Assistant, Sateliți, HF, Emisie HackRF, USB, Echipamente, TCP, MeshCore, Unelte, Diagnostic. Ordinea salvată de utilizator se păstrează.
- Meteo: reîmprospătare automată cu aplicația deschisă pe Acasă sau Meteo, după acordul MET dat o singură dată și numai după expirarea anunțată de MET.
- RoLink: același flux live ca pagina oficială, o singură conexiune, numai cât Acasă este vizibilă. Pagina arată nodul, nu neapărat indicativul operatorului.
- Rețea: porturi verificate în paralel, a doua trecere mai lentă, enumerare proprie DNS-SD, nume mDNS invers, pagini publice de identitate, certificat TLS, nume comerciale. Fără încercări de autentificare.
- BLE: 30 s, advertising extins, pachete unite pe adresă, semnături noi, rezumat pe tipuri și citirea modelului numai la apăsare. Wi-Fi: producător, model, generație, securitate. Celule: tehnologie și operator.
- SDR Online: listă receiverbook.de cu căutare, zonă, acoperire, tip, distanță, favorite, frecvență și mod la pornire.
- Teste automate: pachete sintetice BLE, mDNS și WPS, pagini de identitate, scanare paralelă locală, RoLink și lista SDR. La dezvoltare au fost citite și datele reale: 1225 receptoare și fluxul RoLink.
- [ ] Test fizic: scanare rețea și BLE în locuința proprietarului; listă cu ce a fost identificat greșit sau deloc.
- [ ] RoLink: aspectul rândului „în emisie” a fost văzut în capturile proprietarului („* TALK *”, rând roșu) și este tratat din v0.33. Serverul are robots.txt restrictiv: de cerut acordul echipei RoLink pentru afișarea în aplicație.
- [ ] SDR Online: sunet și frecvență de pornire pe KiwiSDR, OpenWebRX și WebSDR. Parametrul WebSDR a fost verificat în browser pe receptorul QO-100 de la Goonhilly (28.12.2026); restul, pe telefon.
- [ ] Meteo cu aplicația închisă: widget sau notificare, numai cu acordul proprietarului.
- [ ] Țara fiecărui receptor; lista publică nu o conține, deci există numai zona estimată din coordonate.

## v0.28.0 (build 30) — calibrare, Doppler continuu, WSPR, editare QSO, 22 decembrie 2026
- Lista aprobată de proprietar după v0.27.0: calibrare PPM HackRF, Doppler continuu la emisie, decodare WSPR, editare QSO. Acestea sunt implementate în cod; punctele corespunzătoare din secțiunea v0.26.0 rămân deschise numai pentru validarea fizică.
- Calibrare: corecție zecimală pentru recepție și emisie HackRF, măsurată în 4 runde pe o purtătoare cunoscută; se refuză semnalul slab, instabil sau suprapus pe centrul benzii. Pentru RTL-SDR se salvează valoarea întreagă.
- Doppler: la recepție se aplică în demodulator, fără repornirea decodoarelor, și cu ecranul Sateliți închis. La emisie se recalculează la 10 ms, după ceasul eșantioanelor; protecția de bandă verifică tot intervalul.
- WSPR: decodor propriu (sincronizare, simboluri soft, Fano, scăderea semnalelor puternice). Live, din captură sau WAV. Fără trimitere către WSPRnet.
- QSO: editare cu păstrarea câmpurilor necunoscute; se refuză duplicatele și datele imposibile.
- Teste automate: calibrare simulată la 15 și 432 MHz, Doppler FM, CW și AM în jurul punctului de apropiere maximă, WSPR cu trei stații, zgomot fără decodări, editare QSO.
- Măsurat separat la dezvoltare: 8 stații decodate din înregistrarea reală de exemplu WSJT-X 150426_0918; la semnal simulat 12 din 12 la -28 dB și 10 din 12 la -29 dB; nicio decodare falsă în 25 de ferestre de zgomot.
- [ ] Test fizic: calibrare HackRF și RTL-SDR, comparată cu un frecvențmetru sau o referință GPS.
- [ ] Test fizic: Doppler la recepție și emisie într-o trecere reală, cu frecvența verificată pe alt receptor.
- [ ] Test fizic: WSPR live pe HF timp de cel puțin o oră, comparat cu WSJT-X; consum și intervale pierdute pe telefon.
- [ ] WSPR: rezolvarea indicativelor codate <...>, raportare opțională la WSPRnet numai cu acord, moduri FST4W.
- [x] Doppler pentru transpondere liniare: relația uplink–downlink inversată, cu acord unic pentru ambele frecvențe. **Rezolvat:** transpondere liniare cu uplink inversat și corecție; proba în satelit rămâne deschisă.

## v0.29.0 (build 31) — transpondere liniare, tracker APRS prin radio, sateliți automați, 22 decembrie 2026
- Cerere a proprietarului: acord legat uplink–downlink, tracker APRS prin radio în fundal, locator automat din GPS și lista de sateliți încărcată automat. Sunt implementate în cod; punctele mai vechi corespunzătoare rămân deschise pentru validarea fizică.
- Transpondere liniare: o singură valoare de acord, uplink inversat sau nu, LSB la urcare și USB la coborâre pentru cele inversoare, Doppler pe ambele sensuri, corecție uplink pe satelit. Benzi incluse după AMSAT și ARRL: RS-44, AO-7 mod B, AO-73, FO-29, JO-97.
- Emisie: uplinkul urmărește receptorul numai cât nu se emite; se refuză FM, AM și ieșirea din banda transponderului.
- Locator: ultima poziție de cel mult 12 ore, apoi o poziție nouă; completarea manuală oprește GPS-ul. Lista CelesTrak: la deschiderea ecranului, cel mult zilnic, cu două ore între încercări.
- Tracker radio: BLE, SPP, USB sau TCP, cu ecranul stins, reconectare și oprire din notificare. Permisiunea de emisie este valabilă numai pentru sesiune. Dovadă de emisie: numai repetarea de către un digipeater.
- Teste automate: corespondența benzilor, banda laterală, Doppler pe ambele sensuri, actualizarea listei, căi și intervale APRS; tracker complet cu un TNC simulat prin TCP: recepție fără emisie, un singur beacon, digipeater, deconectare fără beacon suplimentar, oprire.
- [ ] Test fizic: QSO sau semnal propriu prin RS-44, AO-7 sau JO-97, cu receptor separat; valoarea corecției uplink.
- [ ] Test fizic: tracker radio cu RT-950 Pro Ferrite, SPP și USB, ecran stins cel puțin o oră, ieșire din raza Bluetooth și revenire; consum de baterie.
- [ ] TNC Bluetooth LE cu adresă aleatorie neasociat: reconectarea după repornirea telefonului poate cere o nouă scanare.
- [x] Tracker simultan pe internet și radio; trecerea automată de pe unul pe altul. **Rezolvat:** „Internet și radio, împreună”; din 0.76 internetul trimite numai ce nu a ajuns prin radio. Proba cu Radtel rămâne deschisă.
- [ ] Sateliți: activare după program (AO-7 mod A/B, FO-29), stare live AMSAT, acord prin CAT la o stație full-duplex.

## v0.30.0 (build 32) — istoric și simboluri APRS, alerte de treceri, 22 decembrie 2026
- Propunere acceptată de proprietar după v0.29.0. Este implementată în cod; validarea pe telefon rămâne deschisă.
- Istoric APRS: stații, trasee, traseul propriu din tracker și mesaje, într-un fișier local; 7 zile pentru stații și trasee, 30 de zile pentru mesaje, cel mult 200 de stații. Se poate opri sau șterge și nu intră în copia de siguranță. Datele restaurate nu provoacă emisie, ACK sau iGate.
- Simboluri: desene proprii pentru simbolurile uzuale, verificate după indexul public al tabelelor APRS (hessu/aprs-symbol-index); restul apar cu caracterul lor. Săgeată de curs, estompare după o oră, alegerea simbolului propriu din listă.
- Alerte: cel mult 10 sateliți, elevație minimă, timp de anunț, pauză de noapte; o singură alarmă inexactă pentru următoarea trecere, recalculată după fiecare alertă, la deschiderea aplicației, la actualizare și la schimbarea orei.
- Teste automate: istoric scris și recitit, pachete dublate, ACK după repornire, expirare, fișier deteriorat, 200 de stații, tabelul de simboluri, planificarea alertelor; pe emulator, notificarea unică și istoricul salvat de tracker.
- [ ] Test fizic: istoricul după închiderea forțată a aplicației și după actualizarea APK-ului; lizibilitatea simbolurilor pe hartă, la soare și pe monitor.
- [ ] Test fizic: întârzierea reală a alertelor pe Samsung cu ecranul stins și economisirea bateriei activă.
- Decizia proprietarului despre „Alarme și mementouri” și pornirea după repornire: aprobate și implementate în v0.31.0.
- [ ] Simboluri APRS: tabelul alternativ și caracterele suprapuse (overlay), desenate.
- Exportul traseului propriu (GPX) și al mesajelor APRS: implementat în v0.31.0.

## v0.31.0 (build 33) — alerte exacte și export APRS, 22 decembrie 2026
- Cerere a proprietarului, cu acord pentru permisiunile SCHEDULE_EXACT_ALARM și RECEIVE_BOOT_COMPLETED, folosite numai pentru alertele de treceri.
- Alerte: alarmă exactă dacă utilizatorul permite „Alarme și mementouri”, altfel aproximativă, cu starea afișată în ecran; reluare după repornirea telefonului și la acordarea permisiunii.
- Export: traseul propriu în GPX 1.1, cu segmente și ore UTC; mesajele în CSV, protejat împotriva formulelor din textul primit. Fișierul se scrie numai unde alege utilizatorul.
- Teste automate: segmente, păstrare și expirare, istoric v0.30, GPX citit ca XML, CSV; simulat: alarmă exactă și aproximativă, refacere după repornire, salvare; pe emulator, starea alertei și fișierul GPX.
- [ ] Test fizic: ora alertei cu permisiunea acordată, ecranul stins și economisirea bateriei; alerta după repornirea telefonului.
- [ ] Test fizic: fișierul GPX deschis într-o aplicație de hărți și CSV într-un program de calcul tabelar.
- [ ] Dacă permisiunea este retrasă din Android, sistemul șterge alarma; alertele se reiau la deschiderea aplicației.
- [ ] Export: altitudine în GPX și traseele stațiilor recepționate.

## v0.32.0 (build 34) — configurare APRS pas cu pas și treceri ISS, 22 decembrie 2026
- Cele două funcții propuse proprietarului după v0.31.0. Sunt implementate în cod; punctele detaliate din secțiunea APRS rămân deschise pentru ce lipsește și pentru validarea fizică.
- Configurare: mod de folosire, indicativ și SSID, simbol și comentariu, poziție, rezumat. Apare în ecran când lipsește indicativul, fără fereastră care blochează. Nu pornește emisia, trackerul sau publicarea și nu salvează passcode-ul.
- ISS: următoarele treceri peste 5°, azimut, elevație și Doppler în timp real, alertă, pachete repetate dovedite prin path, profilurile 145,825 și 437,825 MHz, legătură la starea oficială ARISS.
- Frecvența ISS: surse secundare din 2026 indică 437,825 MHz activ, după perioade pe 145,825. Paginile ariss.org și aprs.org nu au putut fi citite din mediul de dezvoltare, deci aplicația nu afirmă care frecvență este activă.
- Semnificația SSID-urilor este preluată din surse secundare, care diferă pentru -5 și -10; în aplicație apar drept convenții.
- Teste automate: reguli de indicativ, comentariu și poziție, configurații acceptate de tracker, dovada repetării, semnul Doppler; pe emulator, parcurgerea configurării și cardul ISS fără listă de sateliți.
- [ ] Test fizic: configurarea pe telefon, cu GPS; citirea textelor la mărime 130% și pe DeX.
- [ ] Test fizic: o trecere ISS cu APRS activ, comparată cu alt program de urmărire; pachet propriu repetat de RS0ISS.
- [ ] Starea ARISS afișată direct în aplicație, cu data actualizării. (v0.40, parțial: rapoarte AMSAT cu vechime; ariss.org refuză citirea automată și rămâne ca pagină deschisă în browser.)
- [x] Passcode APRS-IS salvat opțional, criptat cu Android Keystore. **Rezolvat:** vezi v0.40.

## v0.33.0 (build 35) — RoLink corect, IP-ul telefonului și semnal mobil pe înțeles, 22 decembrie 2026
- Cerere a proprietarului, cu capturi din aplicație: IP-ul telefonului la Rețea, emisie RoLink numai pe rând roșu, altfel ultimul care a emis, ceas sau bargraf la 4G/5G și informații ușor de înțeles.
- RoLink: greșeală corectată. Orice stare diferită de STOP era luată drept emisie, inclusiv ONLINE. Acum contează numai TALK sau rândul roșu; la pierderea fluxului, cardul nu mai pretinde că cineva emite.
- Rețea: cu VPN pornit, Android marchează și rețeaua VPN ca Wi-Fi, iar aplicația afișa adresa VPN. Acum apar separat „IP telefon” și „VPN”, pe card și în ecranul Rețea.
- Semnal mobil: ceas în dBm cu calificativ, grafic pe 3 minute, calitate, bandă, distanță estimată din timing advance, antenă și sector, celule vecine cu bare. Citire automată la 5 secunde, numai cu ecranul deschis.
- Pragurile de semnal sunt orientative, din surse ale producătorilor de modemuri; nu există un standard comun. Benzile LTE au fost comparate cu tabelul din srsRAN; pagina 3GPP nu a putut fi citită din mediul de dezvoltare.
- Teste automate: tabelul RoLink cu TALK, ONLINE, OFFLINE și flux pierdut; alegerea adresei cu VPN; praguri, frecvențe, distanță și vecini. Pe emulator: IP-ul de pe card față de ecran și ecranul 4G/5G.
- [ ] Test fizic: cardul RoLink în timpul unui QSO și la schimbarea emisiei.
- [ ] Test fizic: ceasul 4G/5G pe Samsung, cu două SIM-uri și cu 5G NSA, unde telefonul poate raporta numai ancora 4G.
- [ ] Adresa proprie a telefonului când este el însuși hotspot.

## v0.34.0 (build 36) — scanări rapide și mai clare, 22 decembrie 2026
- Cerere a proprietarului, cu captură și jurnal: scanare IP mai rapidă și prima în pagină, interfețele telefonului grupate separat, recunoaștere mai bună în rețea și BLE, scanare Wi-Fi mai utilă, aspect profesional și ușor de înțeles.
- Eroare corectată din jurnal: aplicația se închidea la primirea oricărui mesaj APRS, deoarece Android nu acceptă un tipar pe care Java de pe calculator îl acceptă. Exista din v0.6. Un test verifică acum toate tiparele din surse.
- Rețea: căutare nouă, câte un port pe trecere. Pe o rețea simulată cu 254 de adrese: 7 s în două treceri, față de 43 s cu metoda veche; găsește și dispozitivul care ignoră orice conexiune. Prin VPN sau alt router, tăcerea nu este considerată prezență.
- Recunoaștere: întrebări directe mDNS și UPnP, anunțurile Tuya, salutul public Xiaomi miIO, WiZ, nume date de dispozitiv sau router, TTL ca indiciu slab. Identificatorul Tuya nu se păstrează. Nu se încearcă parole și nu se trimit comenzi.
- BLE: familii noi de produse, TNC KISS, producătorul cipului, valori de la Ruuvi, Govee H5072/H5075, Aranet4, SwitchBot Meter și ATC/pvvx.
- Wi-Fi: semnalul conexiunii actuale la 2 secunde, sfat de canal pe 2,4/5/6 GHz, rețele grupate, avertismente de securitate, clienți și ocupare raportate de router.
- Teste automate: căutare, tipare, anunțuri Tuya criptate, nume, valori BLE, canale și securitate Wi-Fi; pe emulator, mesajele APRS, căutarea și paginile ecranului Rețea.
- Corecție după integrarea PR #12: prima generare a APK-ului semnat s-a oprit la testele JVM (rularea 51142320746). Căutarea putea păstra „refuzat” în locul unui port deschis, după ordinea răspunsurilor. Reprodus în 585 din 1200 de rulări; după corecție, 400 din 400 au trecut.
- [ ] Test fizic: durata scanării și lista de dispozitive în rețeaua proprietarului, comparată cu lista din router; dispozitivele „Conectat, dar tăcut”.
- [ ] Test fizic: mesaj APRS primit, fără închiderea aplicației.
- [ ] Test fizic: valorile senzorilor BLE și sfatul de canal Wi-Fi.
- [ ] Adresele MAC ale altor dispozitive rămân ascunse de Android 10+; o identificare completă cere lista din router.
- [x] Rețea: marcarea automată a dispozitivelor noi față de scanarea precedentă (cod și teste în v0.35.0; testul fizic este mai jos).
- [ ] Router Mercusys/TP-Link: citirea directă a listei de clienți, numai dacă există o metodă documentată.

## v0.35.0 (build 37) — surse audio, alerte, semnal mobil, APRS mai clar și propagare reală, 23 decembrie 2026
- Cerere a proprietarului, listă după testarea v0.34.0; jurnalul trimis nu conținea erori.
- Decodoare: intrări audio cu nume, listă actualizată la conectare, USB recomandat, receptorul SDR, stație Bluetooth, sunet din rețea și de la o adresă, compararea microfoanelor, import din formatele audio citite de telefon, durată cu etichetă, butoane rapide și valoare propusă după semnal.
- Alerte: meteo în fundal, aproximativ la o oră, și mesaje APRS; pentru fiecare: cu sunet, silențios sau oprit.
- Scanări: marcaj NOU, dispozitivele proprii primele, BLE după distanța estimată, nume proprii și în inventar. Rețeaua de scanat se alege după nume, cu hotspotul telefonului marcat. Listă de aparate din spatele unui computer, din tabelul ARP copiat de utilizator.
- Mobil: explicație pentru numele altui operator, celule 2G/3G/4G/5G raportate de modem, parametri suplimentari, măsurători pe locuri, sfat pentru router LTE, raport PDF și CSV. Android nu oferă o scanare completă a tuturor rețelelor pentru aplicații obișnuite.
- APRS: alegere în capul ecranului între telefon cu internet, stație Radtel și altă stație sau TNC; explicații la setări. Alegerea nu pornește emisia.
- Propagare: benzi deschise din recepții WSPR reale (wspr.live), cu acordul utilizatorului; se trimite numai pătratul locatorului.
- Teste automate: suita AlertsSignalV35Test; pe emulator, sursele și durata, import M4A, canalele de alertă, programarea verificării meteo, raportul PDF, alegerea APRS și cardurile din pagina Radio.
- [x] Verificarea interogării wspr.live și a codurilor de bandă pe serverul real (23 decembrie 2026, vezi v0.35.1).
- [ ] Test fizic: numele și poziția microfoanelor, placă audio USB, sunet de la o stație Bluetooth, sunet prin rețea.
- [ ] Test fizic: ora alertelor meteo cu ecranul stins și economisirea bateriei; alerte silențioase pe Samsung.
- [ ] Test fizic: marcajul NOU, recunoașterea hotspotului propriu și numele lui.
- [ ] Test fizic: celulele vecine, numele Vodafone/Orange, măsurarea în mers și raportul PDF.
- [ ] Test fizic: stație Radtel prin Bluetooth KISS; firmware-ul original poate să nu ofere KISS funcțional, conform rapoartelor utilizatorilor.
- [ ] Captarea sunetului altor aplicații: cere o permisiune sensibilă, numai cu acordul proprietarului.
- [ ] Procedura oficială de reclamație la ANCOM, de verificat și legat în raport.

## v0.35.1 (build 38) — propagarea verificată pe serverul real, 23 decembrie 2026
- Interogarea wspr.live a răspuns corect; codurile celor 11 benzi corespund frecvențelor din baza de date.
- Corectat: banda recomandată pentru Europa este cea cu cele mai multe legături sub 3000 km, nu cea aleasă după distanța mediană.
- Corectat: distanțele mari se iau numai din recepții repetate sau de cel puțin -20 dB. Pragul este ales de proiect, nu un standard.
- Test automat cu totalurile unui răspuns real, fără indicative.
- [ ] Test fizic: cardul „Ce bandă merge acum” pe telefon, comparat cu ce se aude în stație.

## v0.36.0 (build 39) — APRS pe înțeles, Back, SDR pe tot ecranul, companion MeshCore, 23 decembrie 2026

Implementat, cu teste JVM și pași de smoke test; nevalidat pe telefon sau pe noduri reale:
- Hartă APRS: buton rotund „centrează pe mine”, cu poziție GPS nouă la apăsare.
- Texte APRS în UTF-8 citite corect; pachetul rămâne neschimbat pentru iGate.
- Fișa stației: temperatură, vânt cu direcție, rafale, presiune, umiditate, ploaie, altitudine, frecvență anunțată; pachetul brut la „Detalii tehnice”.
- Aeroporturi recunoscute după cod ICAO și poziție (cel mult 15 km), din OurAirports: 262, din România și alte 15 țări.
- Back pe calea parcursă, cu poziția din pagină.
- SDR online pe tot ecranul, cu butoane mici jos.
- MeshCore: mesaje cu starea livrării, contacte, canale, hartă, setări, telemetrie, anunțuri, două noduri. Structura comenzilor este luată din sursa oficială (examples/companion_radio/MyMesh.cpp, protocol 14).
- Locația telefonului în mesh: scrisă în nod și anunțată, trimisă ca mesaj sau actualizată automat cât este deschis ecranul; precizie la alegere, ascundere.

De făcut sau de confirmat:
- [ ] Telefon: butonul de centrare, în aer liber și în casă.
- [ ] Telefon: SDR online pe KiwiSDR, OpenWebRX și WebSDR; butonul „Mărime” și rotirea.
- [ ] Heltec V3 real: Bluetooth cu PIN, USB și WiFi; mesaje, canale, confirmări.
- [ ] Heltec V3 real: poziția telefonului văzută de alt nod, apoi ascunderea ei.
- [x] (făcut în v0.65, neprobat cu nod real) MeshCore: camere cu parolă, administrarea repetoarelor la distanță, trasarea drumului, contacte favorite, regiuni. (Codurile QR: implementate în v0.44.)
- [x] MeshCore: conexiune și notificări în fundal, cu ecranul stins. **Rezolvat:** proba cu nod real, o noapte, rămâne deschisă.
- [ ] MeshCore: cheia de identitate și resetarea din fabrică nu sunt incluse; sunt operații distructive, de decis cu proprietarul.
- Spectru 2,4 GHz cu HackRF, Bluetooth Classic, drone Remote ID, NFC și indiciu de bruiaj GPS: aprobate la 24 decembrie, vezi v0.37.0.

## v0.36.1 (build 40) — jurnal beta, 24 decembrie 2026

Implementat, cu teste JVM și pași de smoke test:
- Probleme grupate pe versiune, motivul închiderilor (Android 11+), blocaje ale ecranului, memorie, internet, permisiuni.
- Mesajele de eșec văzute pe ecran sunt notate automat; în MeshCore se notează numai starea legăturii.
- MeshCore, SDR online, RoLink și SDR scriu pașii, codurile de eroare și duratele.
- Verificarea telefonului, „Semnalează o problemă”, raport cu poziții, MAC, IP și e-mail mascate.
- Reparat: pagina unui receptor oprită de Android din lipsă de memorie nu mai închide aplicația.

De făcut sau de confirmat:
- [ ] Telefon: raport după o zi de folosire; motivele închiderilor pe Samsung și eventualele alarme false.
- [ ] Limite: o eroare tratată în cod fără mesaj pe ecran nu este notată; raportul poate conține indicative și nume de dispozitive.
- [ ] Sub Android 11 se știe numai că sesiunea s-a întrerupt, nu și motivul.

## v0.37.0 (build 41) — cinci scanări noi, 24 decembrie 2026

Implementat, cu teste JVM pe date sintetice și pași de smoke test; netestat pe echipamente:
- Bluetooth Classic lângă BLE; dispozitivele asociate, cu starea lor și verificare la cerere.
- Drone Remote ID prin Bluetooth și balize Wi-Fi, cu hartă. Structura mesajelor este comparată cu decodorul de referință opendroneid-core-c.
- NFC numai citire; permisiunea nouă a fost aprobată de proprietar.
- Ocuparea benzii de 2,4 GHz cu HackRF, numai recepție. Pragurile „liber” și „ocupat” sunt alese de proiect, nu un standard.
- Indiciu de bruiaj GPS din C/N₀ și AGC, cât este deschisă pagina. Pragurile sunt alese de proiect.

De făcut sau de confirmat:
- [ ] Telefon: dispozitivele asociate; „Verifică dacă sunt aproape” cu un dispozitiv pornit și cu unul oprit; ce se întâmplă cu sunetul.
- [ ] Telefon: căutare Classic cu o boxă în modul de asociere.
- [ ] HackRF real: banda de 2,4 GHz cu și fără trafic Wi-Fi, viteza la 20 MS/s prin USB, sensibilitatea.
- [ ] Dronă reală cu Remote ID, prin Bluetooth și prin Wi-Fi.
- [ ] Telefon: etichetă NFC cu text, cu link și un card fără date publice; dacă telefonul are NFC.
- [ ] Telefon: indiciul GPS la intrarea într-o clădire; dacă telefonul raportează AGC.
- [ ] Limite: Remote ID prin Wi-Fi NAN nu este citit; tastaturile și TNC-urile conectate pot apărea neverificate; dispozitivele Classic conectate la alt telefon nu se văd.
- [x] Coduri QR și de bare pentru inventar — implementate în v0.44, cu permisiunea aprobată; de confirmat pe telefon.

## v0.38.0 (build 42) — jurnalul beta 0.37.0, 24 decembrie 2026

Confirmat de jurnalul proprietarului, pe telefon Samsung cu Android 17 (v0.37.0):
- [x] NFC: citirea unui card cu procesor. [x] Căutare Bluetooth: 11 dispozitive, dintre care 5 Classic.
- [x] HackRF One/PortaPack: recepție NFM și WFM la 2,4 MS/s, fără pierderi IQ sau audio. [x] APRS-IS: recepție și autentificare verificată.

Implementat, cu teste JVM și pași de smoke test:
- APRS: căutarea stației după nume, reîncercări, pașii legăturii în jurnal, beacon la cerere, alegerea căii, ruta urmează modul ales.
- Scrierea către RT-950 Pro urmează uneltele Ferrite v0.9.13 (FFE1, 20 de octeți, fără răspuns, pauză 25 ms); meniurile 0921, 058, 053 și 054.
- SDR: banda se mută prin tragere, butoane sau frecvență scrisă, în timpul recepției.
- Setări comune: indicativ, SSID, locator, PPM, cale APRS, permisiuni.
- Notă din orice pagină; ștergerea unei singure note sau probleme.
- Reluarea măsurării de 2,4 GHz după un transfer USB respins.
- Buton „Închide”: oprește recepția, trackerul, conexiunile și procesul, după confirmare.

De făcut sau de confirmat:
- [ ] Radtel RT-950 Pro cu Ferrite v0.9.13: conectare, recepție și un beacon auzit de altă stație. Cauza exactă a eșecului din 0.37.0 nu apare în jurnal, pentru că pașii nu erau notați.
- [ ] HackRF real: 2,4 GHz; cauza transferului respins nu este cunoscută, este tratată numai reluarea.
- [ ] HackRF real: mutarea benzii 145 → 121 MHz în timpul recepției și durata întreruperii.
- [ ] Telefon: „Închide” cu SDR și cu trackerul pornite; confirmarea finală nu este testată automat, pentru că ar opri și testul.
- [ ] Limite: mutarea benzii încheie înregistrarea; cu driverul RTL extern este nevoie de repornire.
- [x] Passcode APRS păstrat permanent, criptat: numai la bifare (v0.40).
- [ ] Publicarea APK-urilor semnate în Releases: așteaptă acordul proprietarului.

## v0.39.0 (build 43) — raport hardware, Blackview XPLORE 1, 24 decembrie 2026

Implementat, cu teste JVM și pași de smoke test:
- Buton „Raport hardware” în Diagnostic telefon: numai citire, fără root și fără permisiuni noi.
- Pentru XPLORE 1: aplicația stației, componentele ei publice, porturile interne și driverul intercom, după proiectul XPLORE-Open-Radio.

De făcut sau de confirmat:
- [ ] Blackview XPLORE 1: raportul real. Căile și pachetul provin dintr-un proiect independent, neverificate de noi.
- [ ] Decizie după raport: recepție APRS din stația încorporată prin sunet; comandă directă numai dacă Android permite accesul.
- [ ] Emisia prin stația încorporată: numai după înțelegerea protocolului și cu acordul proprietarului. Nu se trimit comenzi ghicite.

## v0.40.0 (build 44) — APRS, Unelte, SDR și MeshCore în fundal, 25 decembrie 2026

Implementat, cu teste JVM și pași de smoke test:
- Rețea mobilă: titlul arată operatorul SIM-ului și, separat, operatorul anunțat de antenă. Explicația antenei folosite în comun este marcată ca probabilă; Android nu o confirmă.
- SDR: trecerea între Spectru și modurile audio fără oprirea recepției; memoriile apar pe grafic și mută banda la nevoie; tonul CTCSS recepționat afișat și filtru după ton. Memoriile și detectorul CTCSS existau deja și au fost completate.
- MeshCore: conexiunea poate rămâne pornită cu ecranul stins, cu notificare permanentă, reconectare și alertă pentru mesaje. Oprită implicit.
- APRS: tracker pe internet și radio în același timp; passcode păstrat criptat cu Android Keystore, numai la bifare; rapoarte AMSAT despre ce s-a auzit de pe ISS.
- Unelte: 236 de repetoare și radiobalize din lista ANCOM din 21.12.2026, planul de benzi IARU Regiunea 1, tabelul CTCSS.

Surse: https://www.ancom.ro/autorizare-ro/radioamatori/ (Callbook_repetoare.xlsx); planul HF IARU R1 în vigoare din 16.10.2020; IARU R1 VHF Handbook 11.01; https://status.amsat.org/ .

De făcut sau de confirmat:
- [ ] Telefon și nod MeshCore reale: mesaj primit cu ecranul stins o noapte, reconectare după ieșirea din raza Bluetooth, consum de baterie.
- [ ] Tracker pe internet și Radtel în același timp, în mișcare: balize pe ambele căi, fără dubluri supărătoare.
- [ ] HackRF real: trecerea Spectru ↔ NFM fără întrerupere; filtrul CTCSS pe un repetor cu ton.
- [ ] Repetoare: tonurile CTCSS și rețeaua digitală nu sunt în lista ANCOM; lista nu arată dacă stația emite. radioamator.ro refuză citirea automată și este oferit ca pagină în browser.
- [ ] Repetoare: actualizarea listei fără versiune nouă a aplicației. Serverul ANCOM trimite un lanț de certificate incomplet, pe care Android îl refuză; verificarea nu se dezactivează.
- [ ] Repetoare pe hartă; o singură satelitară fără coordonate a fost lăsată afară.
- [ ] Plan de benzi: 23 cm și mai sus; tabelul național ANCOM (puteri, statut secundar).

## v0.41.0 (build 45) — senzori meteo prin radio și din Home Assistant, 25 decembrie 2026

Implementat, cu teste JVM pe semnale sintetice și pași de smoke test:
- Decodor nativ pentru senzori de 433,92 și 868,3 MHz, din HackRF sau RTL-SDR: Ecowitt / Fine Offset / Misol, WH1080, Bresser 3CH, 5-in-1 și 6-in-1, Oregon 2.1/3, LaCrosse TX141, inFactory, Prologue, Nexus, Rubicson. Numai recepție.
- Fiecare mesaj arată dacă suma de control a fost corectă. inFactory are doar un control de 4 biți și este marcat ca nesigur.
- Un senzor radio intră în Meteo numai după „Este al meu”.
- Home Assistant: nume prietenoase, entitățile weather.*, alegerea senzorilor afișați. Fără alegere apar toți, ca înainte.

Măsurat local pe colecția publică rtl_433_tests: 217 din 220 de recepții de referință ale acestor senzori găsite, toate cele 217 cu valori egale. Înregistrările nu sunt incluse în proiect. În 288 de fișiere cu alte dispozitive au apărut câteva identificări fără referință, cel puțin una greșită (alt senzor citit ca inFactory).

De făcut sau de confirmat:
- [ ] HackRF și RTL-SDR reale, pe 433,92 și 868,3 MHz: senzorul propriu găsit, valorile egale cu afișajul lui.
- [ ] Consumul de procesor la 2,4 MS/s pe telefon.
- [ ] WH1080 cu modulație FSK pe 868 MHz: două înregistrări nedecodate.
- [ ] Alte tipuri: Bresser 7-in-1, Ecowitt WS80/WS90, TFA, Auriol, Acurite, pluviometre separate, sol, calitatea aerului, fulgere.
- [ ] Ascultarea senzorilor în fundal, alternarea 433 / 868 și trimiterea valorilor către Home Assistant sau MQTT, numai cu acordul proprietarului.
- [ ] Token Home Assistant păstrat criptat, pentru citire fără autentificare la fiecare pornire: așteaptă acordul proprietarului.

## v0.44.0 (build 48) — coduri QR și de bare, 25 decembrie 2026

Permisiunea pentru cameră a fost aprobată de proprietar la 25 decembrie 2026, numai pentru scanarea codurilor.

Implementat, cu teste JVM pe imagini sintetice și pași de smoke test:
- Pagina „Coduri QR”: citire cu camera sau din imagine, creare de coduri pentru text, Wi-Fi și MeshCore.
- MeshCore: codul nodului, al unui contact și al unui canal, în formatul oficial; adăugare în nod după confirmare.
- Echipamente: „Scanează eticheta”, cu recunoașterea adresei MAC.

De făcut sau de confirmat:
- [ ] Camera pe Samsung, pe Blackview și în DeX: pornire, orientare, focalizare, lanternă, distanța de citire.
- [ ] Schimb de coduri cu aplicația oficială MeshCore, în ambele sensuri, cu un nod real.
- [ ] Salvarea unei rețele Wi-Fi din cod, pe Android 11 sau mai nou.
- [x] (făcut în v0.65) Codul oficial MeshCore cu regiune: regiunea se folosește la conversația canalului adăugat.
- [ ] Salvarea sau trimiterea codului creat ca imagine.

## v0.43.0 (build 47) — repetoare pe hartă, radiosonde M10 / M20 / DFM, 25 decembrie 2026

Implementat, cu teste JVM pe semnale sintetice și pași de smoke test:
- Repetoare: listă sau hartă, cu aceleași filtre. Stațiile din același loc au un singur semn; atingerea deschide stația, cu „Ascultă în SDR”.
- Radiosonde: Meteomodem M10, M10+, M20 și Graw DFM-06/09/17, recunoscute automat împreună cu RS41.
- Estimarea locului de aterizare în timpul coborârii și export GPX.

Măsurat local; înregistrările nu sunt incluse în proiect:
- DFM: o înregistrare reală din 2015, de 20 s, cu două sonde DFM-06. Au rezultat 23 de poziții, egale cu cele ale decodorului rs1729. Primele 3–4 secunde nu sunt afișate, fiindcă se cer două secunde care se potrivesc și seria.
- M10, M20 și DFM-09: numai semnale sintetice, citite la fel și de decodorul rs1729. M10+ nu are test.
- RS41: aceleași 120 și 60 de cadre pe două dintre înregistrările din v0.42.
- Zgomot, 25 s: niciun cadru fals.
- Aterizare: într-o coborâre simulată cu vânt pe straturi, eroarea este sub 12% din distanța rămasă. În realitate vântul se schimbă, deci eroarea poate fi mai mare.

De făcut sau de confirmat:
- [ ] M10, M20, DFM-09 și DFM-17 reale, în zbor; M10+ cu orice semnal. În România se văd de obicei RS41; celelalte tipuri depind de stațiile vecine.
- [ ] Estimarea aterizării comparată cu un zbor real; înălțimea terenului; prognoza vântului pentru sondele aflate încă în urcare.
- [ ] Radiosonde: RS92, iMet, LMS6; umiditate și presiune.
- [ ] Harta repetoarelor pe telefon și în DeX, cu hărți online pornite.

## v0.42.0 (build 46) — CW, radiosonde RS41, liste FT8 / FT4 / WSPR, 25 decembrie 2026

Implementat, cu teste JVM pe semnale sintetice și pași de smoke test:
- CW: ton și viteză găsite automat, live din SDR, din microfon și din fișier. O singură stație, cea mai puternică.
- Radiosonde Vaisala RS41: poziție, altitudine, viteze, temperatură, baterie, traseu pe hartă, căutare în 400–406 MHz cu receptorul pornit.
- FT8/FT4: mai multe treceri cu scăderea stațiilor deja decodate, raport de semnal în dB, indicative refăcute din hash.
- Ecranul „FT8, WSPR și CW”: stații auzite, distanță, direcție, sortare, filtru CQ, benzi pregătite.
- Reparat: ultimul rând incomplet de butoane era ascuns în toate ecranele cu grila comună.

Măsurat local; înregistrările nu sunt incluse în proiect:
- FT8, 60 de înregistrări publice din ft8_lib cu liste de referință: 1055 din 1289 de mesaje (82%), înainte 934 (72%). 42 de mesaje în plus față de referință, neconfirmate. Niciun mesaj fals în 150 de ferestre cu zgomot, FT8 și FT4.
- WSPR, o mostră WSJT-X de 2 minute: 8 stații, fără comparație cu o listă de referință.
- RS41, trei înregistrări reale: 221 de cadre. Pe 180 de cadre comune cu decodorul rs1729, poziția, altitudinea și temperatura sunt egale.
- CW, numai semnale sintetice: fără greșeli la semnal curat între 8 și 45 de cuvinte pe minut; la circa 0 dB în 2500 Hz greșelile apar la fading; la −6 dB textul este greșit în proporție de o treime sau mai mult.

De făcut sau de confirmat:
- [ ] HackRF și RTL-SDR reale: CW, FT8 și WSPR pe unde scurte, RS41 în zbor. Precizia frecvenței receptorului contează la WSPR.
- [ ] CW: înregistrări reale, manipulare manuală neregulată, mai multe stații în același timp.
- [ ] Timpul de decodare FT8 pe telefon; pe server este de circa 0,5 s pentru o fereastră.
- [x] Radiosonde: M10, M20, DFM, estimarea locului de aterizare și export GPX — implementate în v0.43; restul este în lista v0.43.
- [ ] Căutarea baloanelor: pragurile alese pe spectre sintetice, de verificat în eter.
- [ ] Trimiterea datelor către SondeHub, PSK Reporter sau WSPRnet: numai cu acordul proprietarului.
- [ ] FT8: o stație la 30 Hz de una puternică, cu același moment de pornire, se găsește până la circa 18 dB diferență; la 22–26 dB se pierde (semnale sintetice).
- [ ] FT8: decodare cu informații cunoscute dinainte (AP), ca în WSJT-X.

## v0.45.0 — diagnostic SDR (26 decembrie 2026)

Implementat, cu teste JVM și pas de smoke test:
- Pagina „Diagnostic SDR”: recunoaștere după codul USB, acoperire, ce se poate recepționa, ce merită îmbunătățit, alegerea manuală a cipului.
- RTL-SDR: tuner, EEPROM citit de două ori și copie de 256 de octeți, PLL la rece și după încălzire, pierderi USB, câștig, recepție pe benzi, comparație cu testul anterior.
- HackRF: placă, firmware, autotest memorat, flux USB, recepție. Airspy și HackRF Jawbreaker / rad1o: numai modelul și versiunea.
- Recepția din SDR acceptă și tunerele E4000, FC0012, FC0013, FC2580 și R828D fără numele „Blog V4”.
- Reparat: numele „V3” pus oricărui stick cu R820T; salvarea raportului PDF de semnal, stricată în v0.44.

Verificat local: driverul nativ a fost rulat cu un stick simulat pentru fiecare tuner (identificare, EEPROM, pierderi provocate, stick care nu răspunde). Zero scrieri în EEPROM. Simularea nu dovedește funcționarea pe hardware.

De făcut sau de confirmat:
- [ ] Proba pe aparate reale: RTL-SDR V3, V4, un stick vechi, HackRF cu PortaPack. Pragurile de evaluare sunt alese, nu etalonate.
- [ ] Eroarea de frecvență în ppm față de un semnal cunoscut; acum se folosește corecția existentă din SDR.
- [ ] Recepție nativă pentru sticurile Mirics MSi2500 (Hauppauge WinTV 133559 LF, AVerMedia A859, SDRplay RSP1); acum sunt numai recunoscute.
- [ ] Deschiderea aplicației la conectarea unui receptor când aplicația este închisă; Android ar întreba ce aplicație să pornească, deci cere acordul proprietarului.
- [ ] Tunerul Si2157 nu este căutat: verificarea din Linux cere resetarea unor pini și este puțin sigură.
- [ ] Recepție nativă pentru Airspy, SDRplay și altele: fiecare cere driverul propriu.
- [ ] Restaurarea EEPROM: numai cu acordul proprietarului; o scriere greșită poate face stickul de nerecunoscut.
- [ ] Tensiunea pe antenă (bias tee) rămâne oprită; pornirea la cerere, numai cu acordul proprietarului.
- [ ] Dacă testul arată întreruperi la citirea simplă, recepția nativă trebuie trecută pe transferuri în așteptare.

## v0.46.0 — hărți, carduri, antene, conversii, căutare indicativ (26 decembrie 2026)

Cerute de proprietar și implementate, cu teste JVM și pași de smoke test:
- Hartă de bază în aplicație (Natural Earth), pe toate hărțile, fără internet. Detaliile OpenStreetMap se reîncearcă singure, iar motivul lipsei lor apare pe hartă și în jurnal.
- Carduri care se restrâng din titlu, pe toate paginile; „Restrânge toate cardurile”; hartă mai mare din butonul de pe hartă.
- Lungimi de antenă: delta loop, quad, V inversat, 5/8 λ; alegerea conductorului sau factor scris manual.
- Conversii: zece grupe, inclusiv dBm în W și trepte S.
- APRS: scurtături sub titlu, agendă, căutare după indicativ, urmărire cu alertă.

De făcut sau de confirmat:
- [ ] Verificare pe telefon: de ce nu s-au încărcat detaliile OpenStreetMap în v0.44. Jurnalul scrie acum motivul.
- [ ] Factorii pentru izolație (0,93 și 0,91) sunt valori de pornire, nu măsurători.
- [ ] „Ultima dată văzut” cuprinde numai ce a auzit telefonul; APRS-IS nu oferă istoric. Istoricul complet se vede pe aprs.fi, în browser.
- [ ] Indicativele urmărite intră în filtrul serverului la următoarea conectare.
- [ ] Harta de bază are detalii pentru Europa; localitățile mici și străzile vin numai din OpenStreetMap.
- [ ] Hărți OpenStreetMap descărcate pentru folosire fără internet: serverul public nu permite descărcarea în masă, deci ar trebui altă sursă.

## v0.47 — aplicație mai ușor de folosit (cerința proprietarului, 26 decembrie 2026)
Implementat, verificat numai cu receptoare simulate:
- Ecran SDR nou: grafic mare, un singur buton de pornire, file cu setări, mod ales după bandă, bară de semnal cu prag squelch, presetări dintr-o atingere.
- Frecvența, banda, modul, câștigul și decodoarele se schimbă fără repornirea receptorului (HackRF, RTL-SDR, RTL-TCP).
- MeshCore: prima comandă pierdută după conectare este repetată. Numele vechi „Radio & IoT 0.13 Test” este corectat.

Rămas:
- [ ] Probă pe HackRF și RTL-SDR Blog V4 reale: pornire dintr-o atingere, mutarea benzii cu degetul, schimbarea modului și a câștigului în mers.
- [x] Restul paginilor în același stil: APRS (v0.48), Acasă și meniul Radio (v0.49).
- [x] Lățimea canalului reglabilă cu degetul și filtre alese de utilizator (0.76; de probat pe receptor real).
- [x] Căutarea posturilor FM cu numele RDS (0.76; de probat pe receptor real).
- [x] Cifrele frecvenței schimbate separat, cu degetul sau cu rotița. **Rezolvat:** cu rotița mausului, din 0.76; cu degetul se scrie frecvența întreagă sau se folosesc butoanele de pas.
- [ ] Căutarea radiosondelor repornește încă receptorul la fiecare fereastră.
- HackRF One al proprietarului: „DE VERIFICAT” cu v0.46, „BUN” cu v0.47. Motivul primei valori nu a fost înregistrat.

### v0.47.1 — recepția slabă pe HackRF (jurnalul proprietarului, 26 decembrie 2026)
- Cauză: câștigul ales manual (32 + 46 dB) nu era memorat și revenea la 16 + 20 dB. Nivelurile din jurnal corespund pragului convertorului de 8 biți.
- Implementat: câștig automat pentru HackRF, memorarea valorilor manuale, reglaj pe fiecare bandă la diagnostic, câștigul și motivul reconectărilor în jurnal.
- [ ] Probă pe HackRF real, cu antenă: post FM, 2 m, unde scurte.
- [ ] La 8 MS/s jurnalul arată 3 reconectări în 8 secunde; cauza se vede în jurnal de la această versiune.
- [x] Căutare automată a posturilor FM. **Rezolvat:** 0.76; de probat pe receptor real.
- Amplificator de intrare HackRF la cerere, cu avertisment, oprit la fiecare pornire.
- [ ] Proprietarul: la câștig maxim HackRF „abia prinde”. De comparat pe 96,9 MHz cu RTL-SDR V4, pe aceeași antenă, ca să se afle dacă ține de intrarea plăcii.

## v0.48 — pagina APRS refăcută (macheta aprobată de proprietar, 26 decembrie 2026)
Implementat, verificat prin teste și ecrane simulate:
- Cinci file cu pictograme: Hartă, Stații, Mesaje (cu numărul celor necitite), Agendă, Setări. Pagina se deschide pe hartă, de la o margine la alta.
- Un buton pornește și oprește urmărirea; la pornire se alege dacă se trimite și poziția. „Trimite acum” face legătura singur și continuă, după confirmare.
- Fișa stației atinse: distanță și direcție, viteză sau temperatură, internet sau radio, „Scrie-i”, „Urmărește”, „Traseu”, agendă și toate detaliile.
- Mesajele sunt conversații, cu starea fiecărui mesaj, contor de caractere și retrimitere prin atingere. Diacriticele sunt înlocuite, fiindcă APRS nu le transmite.
- Setările: modul de folosire, apoi rânduri cu valoarea curentă. Funcțiile rare sunt la „Avansat”. Pe DeX harta rămâne în stânga.
- Direcția și viteza din pozițiile necomprimate sunt citite; înainte lipseau.

Rămas:
- [ ] Probă pe telefonul proprietarului: urmărire prin internet, mesaj cu confirmare, stația Radtel prin Bluetooth, tastatura în conversație, DeX.
- [x] Acasă și meniul Radio în același stil (v0.49).
- [ ] Ștergerea unei singure conversații și căutarea în mesaje.

## v0.49 — Acasă și meniurile refăcute (cerința proprietarului, 26 decembrie 2026)
Implementat, verificat prin teste și ecrane simulate:
- Acasă: data, ora locală și UTC, meteo pe toată lățimea, 8 module mari cu ce se întâmplă acum, restul într-un card care se deschide. Pe ecranul de telefon simulat pagina a scăzut de la 4157 la 1586 dp.
- Ordinea aleasă de proprietar, tragerea cu degetul și „Aranjează” se păstrează; primele 8 module din listă sunt cele mari. Meteo are loc fix, sus.
- Când rulează SDR, urmărirea APRS sau MeshCore, apare sus un rând cu starea; SDR se poate opri de acolo.
- Radio: rânduri grupate pe „Ascultă”, „Poziții și mesaje”, „Emite și comandă stația”, „Pregătește legătura”, „Ce semnale sunt în jur”. Instrumente este grupat la fel. Pictograme diferite pentru module.
- „Starea sesiunii” și pagina oficială RoLink se pot restrânge, iar alegerea se memorează.

Rămas:
- [ ] Probă pe telefonul proprietarului și pe DeX: tragerea cardurilor, inclusiv din lista celorlalte module, și oprirea SDR de pe Acasă.
- [x] Receptoare / Decodoare în același stil simplu (v0.50).
- [x] Sateliți în același stil simplu (v0.51).
- [x] HF și propagare în același stil simplu (v0.52.0).
- [x] Emisie HackRF în același stil simplu (v0.53.0).

## v0.50 — Receptoare / Decodoare refăcută (cerința proprietarului, 26 decembrie 2026)
Implementat, verificat prin teste și ecrane simulate:
- Cele 12 semnale sunt o listă cu pictograme, pe grupe, cu descriere simplă și cum se aud. Alegerea se memorează.
- Un singur buton ascultă și apoi decodează; rămâne mereu jos, cu progres, sursă și nivel. Și fișierul importat se decodează singur.
- Rezultatul apare sus: imagine de salvat sau text de copiat. Dacă nu s-a găsit nimic, pagina spune ce arată înregistrarea și ce se poate încerca. „Decodează din nou” folosește același sunet.
- Butoane care acordează receptorul SDR pe frecvențe obișnuite. Dacă SDR rulează deja, este propus ca sursă.
- Păstrate: lista de surse care se actualizează singură, intrarea USB recomandată, numele dispozitivelor, compararea microfoanelor, „Importă audio” pentru orice format, durata în secunde cu cele patru butoane și propunerea automată, etichetele permanente (corecții, ton și viteză la „Reglaje”).

Rămas:
- [ ] Probă pe telefonul proprietarului: microfon, cablu USB, Bluetooth, SDR și un fișier importat, cu semnale reale.
- [ ] Imaginea SSTV linie cu linie în timpul recepției; acum apare după înregistrare.
- [x] Galerie cu imaginile și textele decodate. **Rezolvat:** biblioteca de înregistrări păstrează sunete, imagini și texte.

## v0.51 — Sateliți refăcută (cerința proprietarului, 26 decembrie 2026)
Implementat, verificat prin teste și ecrane simulate:
- Un satelit pe rând: numărătoare inversă, ora, cât urcă și cât de bună este trecerea, harta cerului cu drumul și direcția antenei în cuvinte.
- Un buton jos acordează receptorul și pornește corecția Doppler. Simpla deschidere a paginii nu mai schimbă corecția unui receptor acordat pe altceva.
- „Schimbă” arată nouă sateliți cunoscuți, cu următoarea trecere, în ordinea apariției. Repetoarele FM au frecvența de emisie și tonul completate.
- Surse: https://www.amsat.org/fm-satellite-frequency-summary/ (17 decembrie 2026), https://www.amsat.org/linear-satellite-frequency-summary/ (31 octombrie 2026), https://db.satnogs.org/.
- Harta lumii: satelitul, zona care îl aude și drumul din următoarele 100 de minute, fără internet.
- QO-100 separat: direcția antenei, calcul în timp ce scrii, balizele și frecvența de urgență.
- Păstrate: transponder liniar cu acord legat, corecția uplink, limitele benzii, SatNOGS, alertele, import TLE / CSV, actualizarea automată, locatorul din GPS, pregătirea emisiei.

Rămas:
- [ ] Probă la o trecere reală: ora, direcția, Doppler și recepția ISS sau SO-50.
- [ ] Busola telefonului pe harta cerului, ca să arate direct încotro te întorci.
- [ ] Starea AMSAT pentru fiecare satelit; interogarea din 26 decembrie a întors rapoarte numai pentru ISS și PO-101.

### Corecții cerute după raportul de pe un Redmi Note 13 5G (26 decembrie 2026)
Implementat, verificat prin teste și ecrane simulate:
- Meteo după poziția telefonului, oriunde în lume; fără loc prestabilit. Alegere manuală din orașele hărții aplicației.
- Codul APRS se completează singur după confirmarea indicativului și este ținut minte criptat. Zona APRS urmează poziția telefonului.
- Diagnosticul SDR nu mai ia multiplii de 28,8 MHz drept recepție și cere verificarea antenei când nu se aude niciun post FM.
- Jurnalul nu mai conține pachete APRS primite și pozițiile lor; „Indisponibil” nu mai este trecut la probleme.
- Meteo și Stații la distanță spun ce câmp este greșit.

Rămas:
- [ ] Avertizările meteo cu aplicația închisă folosesc ultimul loc cunoscut; urmărirea poziției în fundal cere o permisiune nouă și acordul proprietarului.
- [ ] Conectarea Bluetooth la stație pe Redmi Note 13 5G (cod 133): este nevoie de jurnalul complet.

## v0.52.0 (build 57) — pagina HF și propagare, 26 decembrie 2026
Implementat, verificat prin teste și ecrane simulate:
- Răspunsul stă sus: ce bandă merge acum, din recepțiile reale WSPR din zona ta. Fără acord sau fără date se arată regula generală zi / noapte, numită ca atare.
- Alegi banda, apoi ce asculți: voce, Morse, FT8, FT4, WSPR, SSTV, balize sau frecvența de urgență. Un singur buton acordează receptorul; la semnalele digitale și Morse pornește și decodorul.
- Harta lumii cu ziua, noaptea și linia gri, fără internet; opțional, locul celuilalt.
- Locul se ia din poziția telefonului, la cerere, sau se scrie locatorul.
- Balizele, buletinul NOAA (cu valorile explicate) și sfaturile despre receptor sunt restrânse. Buletinul se descarcă tot numai la cerere.
- Frecvențele de voce și Morse: centrele de activitate din planul IARU Regiunea 1 (ediția 2016, citită dintr-o transcriere publică; site-ul IARU nu a putut fi citit automat). Pentru 6 m sunt orientative, neverificate la sursă.
- Păstrate: pregătirea emisiei, frecvențele uzuale, locatorul corespondentului, căutarea WSPR cu acord și oprire.

Rămas:
- [ ] Probă cu receptor și antenă reale pe unde scurte: voce, FT8 și o baliză.
- [ ] Compararea frecvențelor cu ediția curentă a planului IARU Regiunea 1.

## v0.53.0 (build 58) — Emisie HackRF și Antenna & Propagation Lab, prima parte, 27 decembrie 2026
Implementat, verificat prin teste și ecrane simulate:
- Emisie HackRF: ce trimiți, pe ce frecvență, câtă putere; restul într-un card restrâns. Toate verificările dinaintea emisiei sunt neschimbate.
- Busola radio, traseul cu relief și diagrama relativă a antenei (detalii mai jos).
- Relieful a fost comparat cu SRTM în 300 de puncte dintr-o zonă de munte: abatere mediană sub 1 m; 90% din puncte sub circa 20 m la detaliul maxim. Vârfurile ascuțite ies puțin mai joase.

Rămas:
- [ ] Probă pe telefon și pe o antenă reală: precizia busolei lângă catarg, vocea, vibrațiile, măsurarea diagramei cu SDR.
- [ ] Probă de emisie cu noua pagină, pe sarcină artificială.

## v0.54.0 (build 59) — calculatoare de antene și Hartă radio, 27 decembrie 2026
Implementat, verificat prin teste și ecrane simulate:
- Hartă radio: ANCOM, listă mondială opțională (hearham.com, la cerere), APRS auzite, MeshCore, SDR online și locuri proprii; filtre, cercuri, lob, import și export.
- Calculatoare: Yagi 3–8 elemente, J-pole, Slim Jim, end fed, elicoidală (toate simulate cu NEC2, fără end fed), parabolică, pierderi în cablu cu SWR, ERP/EIRP, câștig din lățimea lobului.

Rămas:
- [ ] Probă pe telefon și DeX: harta cu multe puncte, apăsarea lungă, importul unui fișier real, descărcarea listei mondiale.
- [ ] Verificarea unei antene construite după calculator, cu analizor.
- [ ] Condițiile de folosire ale listei hearham.com nu sunt afișate pe site; de întrebat autorii înainte de orice altă folosire decât descărcarea la cerere.

## v0.55.0 (build 60) — Propagare live, 27 decembrie 2026
Implementat, verificat prin teste și ecrane simulate:
- PSK Reporter pentru zona utilizatorului (cu acord) și pentru semnalul propriu (numai la buton); hartă, filtre, distanțe neobișnuite pe benzile înalte, comparare cu regula generală zi/noapte.
- DX Cluster numai pentru citire, cu anunțuri Reverse Beacon Network prin nod, dacă nodul le are.

Condiții de acces verificate la 27 decembrie 2026:
- PSK Reporter: pagina pentru dezvoltatori cere cel mult o citire la 5 minute și își rezervă dreptul de a limita. Pentru un pătrat serverul a trimis circa 14 minute de rapoarte, oricât s-a cerut.
- Reverse Beacon Network: nu s-a găsit o pagină oficială cu condiții pentru programe; un articol vechi al echipei spune că serverele alimentează nodurile DX Cluster. De aceea aplicația nu se leagă direct la ele.
- DX Cluster: formatul și autentificarea sunt luate din codul sursă și manualul DXSpider. Adresele din listă vin de pe pagini publice și nu au fost încercate.

Rămas:
- [ ] Probă pe telefon: conectarea la un nod DX Cluster real, cu și fără anunțuri automate; „Semnalul meu” după o emisie reală.
- [ ] Noduri DX Cluster din România: de aflat adrese actuale.
- [x] Alertă când apare un indicativ urmărit sau când se deschide 6 m ori 2 m (v0.56).
- [x] Legături APRS directe neobișnuit de lungi, ca semn de propagare troposferică.

## v0.61.0 (build 66) — acasă și pe drum, 27 decembrie 2026
Propuneri aprobate de proprietar: „Da, începe v0.61 cu aceste trei funcții”. Implementat, verificat prin teste și ecrane simulate:
- Locator de acasă și modurile Automat, Acasă, Pe drum; cardul „Unde sunt” pe Acasă; „Repetoare aproape de tine” în Unelte radioamator.

Rămas:
- [ ] Probă la drum: trecerea între acasă și pe drum, ordinea repetoarelor, consumul bateriei cu aplicația pe ecran.
- **Repetat, urmărit la „Repetoare din alte țări în lista din portabil”:** Repetoare din alte țări în lista „aproape de tine”: lista ANCOM cuprinde numai România.
- [ ] Propuse, neîncepute: avertizare de furtună propusă la prima pornire; locatorul din momentul legăturii în jurnalul QSO.

## v0.60.0 (build 65) — actualizarea prognozei, 27 decembrie 2026
Cerere a proprietarului: Meteo nu se actualiza pe un telefon din America; jurnal pentru Meteo, ora actualizării, „actualizări în fundal la 30 minute”. Implementat, verificat prin teste și ecrane simulate, inclusiv cu poziție simulată în New York:
- Cererea următoare a proprietarului: acord pentru poziție o singură dată, la pornire, folosit de toate serviciile, inclusiv în fundal, și actualizare după locație. Implementat: o singură întrebare, locator comun care urmează telefonul, permisiunea „tot timpul” cerută separat, citire în fundal numai pentru prognoză și alerte pornite.
- Actualizare din fundal la 30 de minute; ora ultimei actualizări pe cardul Meteo; pașii prognozei în jurnal, fără coordonate; „Folosește-l și la Meteo” din Setări funcționează.

Rămas:
- [ ] Cauza de pe telefonul din America nu este dovedită: jurnalul v0.59 nu nota pașii Meteo. De verificat cu un jurnal v0.60.
- [ ] Probă: cât întârzie Android actualizarea cu ecranul stins.
- [ ] Probă: poziția citită cu aplicația închisă, după „Permite tot timpul”, pe un telefon adevărat.

## v0.59.0 (build 64) — APRS prin receptor, pagina SDR, țara, reparații, 27 decembrie 2026
Cereri ale proprietarului: pachete APRS primite cu SDR direct în ecranul APRS și emisie cu PortaPack; navigare mai ușoară în SDR; cascadă mai mică; țara la indicativele FT8. Implementat, verificat prin teste și ecrane simulate:
- „Receptor SDR” în „Cum folosesc APRS”; emisia trece prin pagina „Emisie HackRF”, cu confirmare la fiecare pornire.
- Pagina SDR: Benzi, Sunet, Decodoare, Receptor, Mai multe; înălțimea cascadei reglabilă.
- Țara după prefix în listele FT8, FT4, WSPR, CW, Propagare live, căutare și APRS.
- Reparații: transfer USB HackRF refuzat, cascada la scanarea intervalului, revenirea după căutarea radiosondelor, navele AIS fără poziție.

Rămas:
- [ ] Probă: diagnosticul HackRF pe telefonul proprietarului. Cauza refuzului USB este presupusă, nu dovedită.
- [ ] Probă: APRS pe 144,800 MHz cu RTL-SDR V4, 15–20 de minute.
- [ ] Probă: emisie APRS cu HackRF pe sarcină de 50 Ω, la putere minimă, cu altă stație care ascultă.
- **Repetat, urmărit la „La 8 MS/s jurnalul arată 3 reconectări în 8 secunde”:** HackRF la 8 MS/s: trei reconectări în 8 secunde în jurnalul v0.58.
- [ ] Balize APRS automate prin HackRF: numai cu acordul proprietarului.
- [ ] Insulele cu prefix comun (de exemplu FO, TX, CE0, VP8) nu pot fi separate fără lista de indicative.

## v0.58.0 (build 63) — repetoare, 27 decembrie 2026
Cerere a proprietarului: Agigea (439,025, ton 103,5) și Constanța (439,075, ton 173,8) nu erau găsite; să apară și cele cu autorizația expirată; paginile https://admin.rolink-net.ro/fixe/ și https://rolink.network/?m=ref. Implementat, verificat prin teste și ecrane simulate:
- Expirate vizibile; localitate, județ, rețea; căutare după localitate; tonuri cu sursă; corecții proprii, inclusiv „funcționează / oprită”; patru pagini RoLink; tabelul de frecvențe rolink.network, descărcat la apăsare.

Rămas:
- [ ] Nodurile RoLink pe hartă: tabelul rolink.network nu are coordonate. Cele din admin.rolink-net.ro numai cu acordul echipei; robots.txt cere să nu fie citit automat.
- [ ] Starea nodurilor (conectat, ultima emisie) prin API-ul public documentat https://rolink.network/api/docs.
- [ ] Tonurile celorlalte repetoare: lista ANCOM nu le publică.
- [ ] Proprietarul să confirme care repetoare expirate funcționează.

## v0.57.0 (build 62) — QO-100 în busolă, 27 decembrie 2026
Cerere a proprietarului: „adaugă QO-100 în busolă […] și butonul unde îndrept antena”. Implementat, verificat prin teste și ecrane simulate:
- QO-100 ca destinație în busolă, cu azimut și elevație; buton „Îndreaptă antena” în pagina QO-100; azimut magnetic; căutare după „q100”.

Rămas:
- [ ] Probă cu parabolă și LNB reale: direcția din busolă față de semnalul cel mai puternic.
- [ ] Ajutor la reglajul fin: nivelul balizei QO-100 urmărit în timp ce miști antena.

## v0.56.0 (build 61) — alerte de propagare, 27 decembrie 2026
Implementat, verificat prin teste și ecrane simulate:
- Indicative urmărite (cel mult 20, cu * la sfârșit), din PSK Reporter și din DX Cluster cât timp pagina este conectată; distanțe neobișnuite pe 6 m, 4 m, 2 m, 70 cm, 23 cm, de la stații aflate la cel mult 400 km.
- Oprite implicit; sunet separat pentru fiecare fel; cel mult o alertă la 6 ore pentru aceeași știre; indicativele urmărite nu se trimit.

Rămas:
- [ ] Probă pe telefon, câteva zile: cât întârzie Android verificarea cu ecranul stins și cât de dese sunt alertele.
- [ ] Alertă din DX Cluster cu ecranul stins (cere o legătură permanentă și baterie): numai la cererea proprietarului.
- [ ] Pragurile de distanță sunt alese prudent, nu măsurate; de ajustat după folosire.

## Antenna & Propagation Lab — cerința completă a proprietarului (27 decembrie 2026)
Condiții: fără root, fără modificarea firmware-ului telefonului, fără emisie automată, fără date fictive prezentate ca măsurători, funcții experimentale sau indisponibile marcate, licențe și condiții API respectate, offline unde se poate, telefon, tabletă și DeX, păstrarea funcțiilor existente.

### Orientarea antenei
- [x] Azimut magnetic și geografic, elevație, polarizare, direcția necesară, diferența, avertizare de interferență magnetică (v0.53, neprobat pe antenă).
- [x] Marginea de sus a telefonului ca direcție implicită; alte montări, decalaje, calibrare (v0.53).
- [x] Îndrumare vizuală, vocală și prin vibrații (v0.53).
- [ ] Înclinare laterală afișată separat; precizia pe telefoanele care nu o anunță; barometru pentru altitudine.
- [ ] Realitate augmentată cu camera, la cerere.

### Destinația
- [x] Localitate, adresă, coordonate, locator, repetor, stație APRS auzită, satelit, destinații salvate; originea din GPS sau locator (v0.53).
- [x] Alegere pe hartă; contacte MeshCore cu poziție (v0.54).
- [ ] Țară și județ, indicativ din surse publice, noduri RoLink / DMR / C4FM, repetoare Meshtastic.
- [x] Mai multe QTH-uri salvate (v0.67).

### Baza de date cu repetoare și infrastructură
- [ ] RepeaterBook, APRS.fi, BrandMeister, WIRES-X, RoLink, APRS.ro: întâi condițiile de acces ale fiecăreia.
- [x] DMR, D-Star, C4FM, NXDN, P25, analogice, MeshCore, balize, WebSDR, KiwiSDR într-o singură listă, cu sursa (v0.54).
- [ ] Meshtastic în aceeași listă.
- [x] Coordonate, locator, frecvențe, offset, ton, mod, indicativ, distanță, azimut (v0.54).
- [ ] Altitudine, elevație și stare verificată pentru fiecare loc.
- [x] Import și export CSV, JSON, KML, GPX; adăugare și corectare manuală (v0.54).

### Harta radio
- [x] Filtre după bandă, mod, distanță și tip, cercuri de distanță, direcția și lobul antenei, trecere la traseu (v0.54).
- [ ] Favorite și trasee desenate pe hartă; sateliți pe aceeași hartă.
- [ ] Hartă topografică și satelitară, funcționare offline, acoperire estimată.

### Teren și propagare
- [x] Profil, vedere directă, zona Fresnel, curbura Pământului și refracția, pierderi, bugetul legăturii, nivel estimat, înălțime necesară (v0.53).
- [ ] Clădiri și păduri; acoperire estimată pe hartă.
- [ ] Longley–Rice, alte modele ITU-R, VOACAP, unde este fezabil.

### Sateliți
- [x] ISS, radioamatori, treceri, Doppler, notificări, QO-100 (versiuni anterioare); îndreptare asistată cu busola (v0.53).
- [ ] Sateliți meteorologici și geostaționari ca destinații; realitate augmentată.

### Receptoare SDR
- [x] Orientare după nivelul din SDR: RTL-SDR, HackRF și RTL-TCP, prin receptorul aplicației (v0.53, neprobat).
- [ ] Înregistrarea zgomotului și a raportului semnal/zgomot împreună cu direcția.
- [ ] Airspy, SDRplay, S-metru prin CAT.

### Măsurarea antenelor
- [x] Diagramă polară, lob principal, al doilea maxim, lățime la −3 dB, față/spate, comparare, salvare, export CSV (v0.53, neprobat).
- [ ] Notarea înălțimii și a poziției de montare; vedere 3D când sunt destule măsurători.

### Rotoare (numai cu acord explicit, fără pornire automată)
- [ ] USB serial, Bluetooth, Wi-Fi, TCP/IP, MQTT, Hamlib/rotctld, Yaesu GS-232, EasyComm, ESP32, Arduino.
- [ ] Orientare manuală și automată, limite mecanice, calibrare, parcare, oprire de urgență.

### Calculatoare
- [x] Dipol, V întors, verticală, 5/8, delta loop, quad, lungime de undă, SWR, distanță și orizont, locator, conversii (versiuni anterioare).
- [x] Yagi, ground plane, J-pole, Slim Jim, end fed, elicoidală, parabolică, pierderi în coaxial, ERP/EIRP, câștig din lățimea lobului (v0.54).

### Home Assistant prin MQTT (oprit până îl pornește proprietarul)
- [ ] MQTT Discovery: azimut, elevație, poziția antenei, nivel, rotor, satelit, repetor, rezultate, propagare.

### Monitorizarea propagării
- [x] WSPR în jurul utilizatorului și buletinul NOAA cu SFI, K și A (v0.52).
- [x] PSK Reporter, DX Cluster și, prin nod, Reverse Beacon Network; harta legăturilor raportate; semne de sporadic E și troposferic după distanță (v0.55).
- [ ] APRS ca indicator de propagare; compararea cu predicții calculate (acum numai cu regula generală zi/noapte).

### Organizare
- [x] Card principal cu busolă, traseu, diagramă și legături către Sateliți, Propagare, Calculatoare și SDR (v0.53).
- [x] Hartă radio, cu repetoare, import și export (v0.54).
- [ ] Secțiuni proprii pentru Rotoare și Istoric.

## v0.62.0 (build 67) — jurnal care explică problemele, 28 decembrie 2026
- [x] Raport cu evenimentele noi primele; butoane apăsate; mesajele paginii SDR; receptorul ales și dispozitivele USB văzute; recepție fără date, lentă, cu pierderi sau fără volum.
- [ ] Test fizic: un raport trimis de pe telefonul pe care SDR-ul nu pornește.
- [ ] Extinderea aceleiași urmăriri la celelalte pagini cu aparate (TNC, MeshCore, CAT, NanoVNA), după primele rapoarte.

### Sateliți — cerut de proprietar, propunere în așteptarea acordului
- [ ] Mod „Ascultă trecerea”: SDR, stație și telefon pe același suport cu antena; Doppler automat, săgeți de orientare în timp real, nivelul semnalului în același ecran.
- [ ] Doppler pentru toți sateliții din listă, inclusiv orbite înalte (SDP4) și abateri mai mari de 50 kHz de la frecvența de coborâre.
- [ ] Înregistrare și decodare automată pe durata trecerii; raport după trecere.
- [ ] Doppler trimis unei stații prin CAT, numai la modelele cu protocol documentat.

## v0.63.0 (build 68) — „Ascultă trecerea”, Doppler la stații, PTT, 28 decembrie 2026
Făcut, verificat numai cu stații simulate, teste și ecrane simulate:
- Pagina „Ascultă trecerea”: receptor SDR cu Doppler, îndrumare mare pentru antenă, busolă, nivel, timp rămas, raport la final.
- Doppler prin CAT: FT-991/991A, FT-817/818/857/897, FT-847, IC-705, IC-7100, RT-950 Pro cu Ferrite prin Bluetooth, restul prin Hamlib rigctld.
- Emisie din aplicație cu acord la fiecare conectare, numai cât se ține apăsat, cu limită de timp și oprire la apus; buton pe ecran, volum +, telecomandă Bluetooth, butonul căștii.
- Calibrarea busolei pe Soare; avertizare la schimbarea câmpului magnetic.
- Jurnal MeshCore și recunoașterea Meshtastic la scanare, fără texte, nume, chei sau poziții.

Rămas:
- [ ] Probă fizică pentru fiecare stație: identificare, frecvențe, mod, ton, emisie pe sarcină artificială, readucerea setărilor. Adresa CI-V a IC-705 (A4h) trebuie confirmată.
- [ ] Probă fizică RT-950 Pro cu Ferrite: legătura Bluetooth, PIN, schimbarea frecvenței, PTT, oprirea singură la pierderea legăturii.
- [ ] Probă într-o trecere reală: Doppler, îndrumarea antenei, busola pe suport lângă metal, calibrarea pe Soare.
- [x] (făcută în v0.65, neprobată cu stație reală) Vocea din microfonul căștii Bluetooth spre stație (Bluetooth SCO și placa de sunet USB a stației). La RT-950 Pro nu este posibilă prin Bluetooth: Ferrite nu primește voce de la telefon.
- [x] Înregistrarea întregii treceri pe disc: făcută în v0.64, de probat la o trecere reală.
- [x] Orbite înalte (SDP4): făcute în v0.64, comparate cu biblioteca de referință.
- [ ] IC-9700 și TS-2000 direct prin USB, după confirmarea comenzilor pentru benzile principală și secundară.
- [ ] Recepție cu SDR în timpul emisiei stației, cu protecția receptorului.
- [x] Modul Meshtastic: făcut în v0.65, verificat numai cu un nod simulat.
- [ ] La finalul perioadei beta: scoate jurnalul detaliat (butoane, mesaje de ecran, MeshCore, Meshtastic, stații), la cererea proprietarului.

## v0.64.0 (build 69) — înregistrări, SSTV automat, spațiu, orbite înalte, 28 decembrie 2026
Făcut, verificat numai cu teste, imagini SSTV generate și ecrane simulate:
- Înregistrarea întregii treceri în „Ascultă trecerea” și înregistrare fără limită de timp în SDR, scrise direct pe disc.
- SSTV prins, decodat și salvat singur, și căutarea imaginilor într-o înregistrare; salvarea automată a rezultatelor din Receptoare / Decodoare.
- Pagina „Înregistrări și spațiu”: ascultare, vizualizare, copiere în telefon, ștergere cu întrebare, limită de spațiu, spațiul ocupat pe categorii.
- Treceri, orientare, Doppler și alerte pentru sateliții cu orbită înaltă.

Rămas:
- [ ] Probă la o trecere reală: înregistrarea întreagă cu ecranul stins și pagina închisă; mărimea și calitatea fișierului.
- [ ] Probă cu SSTV real (ISS pe 145,800 MHz când este anunțat, 14,230 MHz USB): recunoașterea antetului la semnal slab și cu Doppler.
- [ ] Înregistrarea IQ a întregii treceri: ocupă de zeci de ori mai mult decât sunetul; de hotărât cu proprietarul.
- [ ] Redarea unei înregistrări cu derulare; acum are numai pornire și oprire.

## v0.65.0 (build 70) — Meshtastic și vocea din cască, 28 decembrie 2026
Făcut, verificat numai cu un nod simulat, teste și ecrane simulate:
- Modul Meshtastic: Bluetooth, USB, rețea; mesaje cu confirmare, noduri, canale, hartă, trimiterea poziției, istoric păstrat și șters la cerere.
- Meshtastic și MeshCore complete, fără aplicațiile lor: toate setările, canale și contacte prin cod QR, trasee, reacții, puncte pe hartă, camere și repetoare cu parolă, administrare la distanță, regiuni, statistici, fundal și reconectare.
- Pagina „Mesh”: un singur loc pentru ambele rețele, cu recunoașterea automată a nodului.
- Vocea din casca Bluetooth sau din telefon spre stațiile cu sunet prin USB, în „Ascultă trecerea”.

Rămas:
- [ ] Probă cu un nod Meshtastic real prin Bluetooth: PIN, citirea nodurilor, mesaj primit și trimis, revenirea după repornirea nodului.
- [ ] Probă cu un nod Meshtastic real prin cablu USB și prin Wi-Fi.
- [ ] Probă voce din cască spre FT-991A sau altă stație cu sunet prin USB, pe sarcină artificială: meniurile stației, nivelul, întârzierea, zgomotul din cablu.
- [x] (făcut, neprobat cu nod real) Meshtastic în fundal cu ecranul stins și reconectare singură, ca la MeshCore.
- [x] (făcut, neprobat cu nod real) Setările nodului Meshtastic din aplicație (regiune, nume, canale, cod QR de canal), numai cu confirmare la fiecare scriere.
- [x] (făcut, neprobat cu nod real) Traceroute Meshtastic: pe unde trece un mesaj.
- [ ] Probă MeshCore real: autentificare la cameră și la repetor, consolă, căutarea și măsurarea drumului, regiuni.
- [ ] Probă administrare Meshtastic la distanță, cu două noduri ale proprietarului.
- [ ] Probă recunoaștere automată prin cablu USB, cu fiecare fel de nod.
- [ ] Probă punte MQTT prin telefon, cu serverul propriu.
- [ ] Decizia proprietarului: exportul și importul cheii private, resetarea din fabrică, păstrarea parolelor în telefon.
- [ ] Actualizarea firmware-ului nodurilor din aplicație.
- [ ] Un repetor MeshCore administrat prin cablu USB.
- [x] Două noduri Meshtastic și două MeshCore conectate deodată (de exemplu 433 și 868 MHz), fiecare cu funcțiile lui; banda apare la fiecare nod.
- [x] Noduri ținute minte, recunoscute la căutare și reconectate singure prin Bluetooth sau rețea; alegere pe nod și „Uită nodul”. Probat cu patru noduri simulate prin rețea.
- [ ] Probă reală: două noduri pe Bluetooth deodată, reconectarea după căutare și după pierderea semnalului.
- [ ] Punte de mesaje între nodul de 433 și cel de 868 MHz, cu filtru împotriva buclelor; numai cu acordul proprietarului.
- [ ] Grafice de telemetrie și traseul pozițiilor în timp.
- [ ] Verificarea cheii unui contact Meshtastic prin numere citite la voce.
- [x] APRS: atingerea traseului arată al cui este, ora și viteza; „Cine este?” deschide căutarea indicativului.
- [x] Pagina „Caută indicativ”: DX cluster și RBN fără cont; HamQTH și aprs.fi cu cheile proprii. Fără chei, probat cu serverul real; cu chei, numai cu răspunsuri din documentația lor.
- [ ] Probă cu cheile proprietarului HamQTH și aprs.fi.
- [ ] Istoricul de poziții aprs.fi în aplicație: API-ul lor nu îl oferă; se deschide pe site.
- [ ] Funcții APRS România: nu am găsit un serviciu public documentat; este nevoie de adresa site-ului dorit.
- [ ] Club Log (activitatea unui indicativ): cere o cheie aprobată prin e-mail. QRZ XML: datele complete cer abonament.
- [x] Drone: bară de stare și ghid pentru felurile de drone, zone de conflict și alerte oficiale.
- [ ] Alerte aeriene în aplicație (alerts.in.ua cere o cheie obținută prin formular); numai avertizări oficiale, fără poziții de drone militare.
- [x] Harta radio: lista mondială oferită sus, până la 2000 km, zona Mării Negre.
- [ ] Mai multe repetoare din Turcia: lista publică are circa 70. RepeaterBook cere aprobarea aplicației sau legătura cu aplicația lor (RepeaterBook Connect).
- [ ] Prognoza troposferică pentru legături peste Marea Neagră.
- [x] Accesibilitate: contrast mare, text îngroșat și până la 175%, stângaci, meniul în dreapta. Moduri de consum. La 175%, un ecran de 1280 px trece pe meniul de jos.
- [x] DeX: click dreapta, ordinea modulelor și a grupurilor, partea meniului.
- [ ] Probă pe DeX real cu mouse; probă cu TalkBack, Voice Access și text la 175% pe toate paginile.
- [x] „Copiază tot jurnalul” este primul în pagina Jurnal.

## v0.66 — USB Analyzer și stocare externă
- [x] USB Analyzer: ce este dispozitivul și cât de sigur, viteza reală a legăturii, consumul declarat, interfețe și canale, raport fără serii.
- [x] Test de legătură, test cu mișcarea cablului, istoric cu întreruperi scurte și comparație între cabluri.
- [x] Ascultarea unui port serial la vitezele obișnuite, cu avertizare despre DTR și RTS.
- [x] Stocare: tabele MBR și GPT, verificare FAT12/16/32 și exFAT, test de citire, SMART prin adaptor SATA.
- [x] Reparare cu acord și cu anulare: tabelă, început de volum, tabele de alocare, mărimi, lanțuri rupte, harta spațiului. Rezultatele au fost confirmate cu fsck.fat, fsck.exfat și sgdisk pe imagini de disc.
- [x] Formatare FAT32 și exFAT pe tot discul, cu cuvânt scris; test de capacitate rapid și complet.
- [ ] Probă pe telefon: un stick de test fără date, un card SD în cititor și un SSD prin USB; întâi numai analiza, apoi formatarea stickului de test.
- [ ] Probă: după Eject, aplicația preia discul, iar la final Android îl vede din nou fără să fie scos cablul.
- [ ] Probă: test de legătură pe HackRF și RTL-SDR, cu două cabluri diferite.
- [ ] Continuarea formatării cu aplicația în fundal (serviciu cu notificare); acum aplicația trebuie să rămână pe ecran.
- [ ] Mai multe partiții la formatare, copierea unui disc într-o imagine și recuperarea fișierelor șterse.
- [ ] Verificarea NTFS și ext4; starea SSD-urilor NVMe din carcase USB (comenzi proprii fiecărui adaptor); discuri numai UAS.
- [ ] Nivelul sunetului pentru plăci audio USB direct în USB Analyzer; acum se vede în Receptoare / Decodoare.

## v0.67 — Verificarea plăcilor
- [x] Pagina „Verifică o placă” în USB Analyzer: Raspberry Pi, Orange Pi, ESP, Pico și alte plăci, cu pașii potriviți modelului.
- [x] Recunoașterea procesorului prin USB fără card și compararea cu modelul ales; citirea modelului la Allwinner.
- [x] ESP32 și ESP8266: cip, protecție, memorie flash, program prezent, mesajele de pornire. Fără scriere sau ștergere.
- [x] Codurile ledului Raspberry Pi și pașii cu multimetrul.
- [x] Test prin rețea (SSH) cu parola proprietarului și probă de efort. Probat cu un server OpenSSH real, nu cu o placă.
- [ ] Probă reală: Pi Zero și Pi Zero 2 W fără card, pe portul de date.
- [ ] Probă reală: un Orange Pi cu Allwinner și unul cu Rockchip; portul OTG corect pentru fiecare model.
- [ ] Probă reală: ESP32, ESP32-S3 sau C3 cu USB propriu și ESP8266.
- [ ] Probă reală: testul prin rețea și proba de efort pe un Raspberry Pi.
- [ ] Conectare SSH cu cheie proprie; terminal SSH în aplicație.
- [ ] Testul pinilor GPIO cu fire de legătură, camera, I2C și SPI.
- [ ] Pornirea unui program de test prin USB, fără card (rpiboot, FEL); numai cu acordul proprietarului.
- [ ] Citirea vitezei 74880 pentru mesajele de pornire ESP8266.

### „Unde sunt” (cererea proprietarului, 28.12.2026)
- [x] Locator automat: locatorul pus manual nu mai oprește definitiv urmărirea telefonului; buton „Ia locatorul automat”.
- [x] Mai multe QTH-uri cu nume, recunoscute automat sau alese fix; din card și din Setări.
- [x] „Repetoare din portabil”: listă după relief, până la 200 km, pentru stație în mână, în mașină sau antenă sus. Calcul probat cu relieful real pentru București și Constanța.
- [ ] Probă pe teren: compararea listei cu repetoarele deschise efectiv; ajustarea pragurilor.
- [ ] Repetoare din alte țări în lista din portabil.
- [ ] Numele munților pentru celelalte repetoare de pe înălțimi.

## Consolidare DeX și USB pentru 0.71
- [x] Izolarea mesajului USB după fereastră, acțiune și dispozitiv. Cinci verificări JVM în UsbPromptTest.
- [ ] Pe Samsung DeX, verifică aprobare și refuz imediat, detașare, două dispozitive și recrearea ferestrei în timpul dialogului. Arbitrajul sesiunilor rămâne separat.

## Consolidare Meteo pentru 0.71
- [x] [Cache MET și temporizarea cererilor](docs/MET-CACHE-071.md), nouă verificări JVM în MetTimingTest.
- [ ] Verificarea traficului la schimbare QTH, la deplasare și după Doze, inclusiv după retragerea acordului.

## v0.68 — Stocare fără setările Android (cererea proprietarului, 28.12.2026)
- [x] Capacitatea și spațiul liber ale discului USB, pe card și în Stocare, cât timp îl folosește Android; mărimea exactă după „Deschide”.
- [x] Deschidere, formatare și ejectare direct din aplicație; ordinea scriere, oprire, eliberare este probată cu un disc simulat.
- [ ] Probă pe telefon: capacitatea afișată de Samsung pentru stickurile 0951:1666 și 1234:FE11.
- [ ] Probă pe telefon: ejectarea unui stick folosit de Android; discul nu reapare până la reconectare, iar fișierele se citesc apoi pe calculator.
- [ ] Probă pe telefon: formatarea unui stick de test, apoi „dă discul înapoi lui Android”.
- [ ] Semnul de scoatere incorectă rămas după preluare: ștergere automată numai dacă volumul era curat înainte.
- [ ] Aceeași preluare directă în scrierea imaginilor pe card; acum cere încă Eject din setări.

## Consolidare diagnostice pentru 0.71
- [x] [Resursele aplicației](docs/RESURSE-071.md) cu 12 indicatori și export separat. ResourceSnapshotTest local pe JVM, probă de afișare adăugată în SmokeInstrumentation.
- [ ] Probe fizice pentru senzori și selectorul de fișiere. Istoric pe sesiuni, energie și monitorizare extinsă a conexiunilor rămân deschise.
- [x] Clasificarea contoarelor USB și a mesajelor mixte, verificată local pe JVM cu exemple din BetaLogV361Test și LogTrailV62Test.
- [ ] Verificarea fluxului complet pe Android, severități explicite și export anonim pe sesiune.

## Consolidare sesiuni pentru 0.71
- [x] [Două opțiuni de ieșire](docs/EXIT-071.md), fără modificarea alertelor. Test Android extins pentru opțiuni și recepția RTL-TCP simulată.
- [ ] Verificări pe telefon, Fold și DeX pentru revenire, oprirea procesului și activități protejate.
## v0.69 — cererile proprietarului din 28.12.2026, după v0.68
Rezultat pe telefonul proprietarului cu v0.68: stickul se deschide și capacitatea se vede; formatarea a eșuat cu eroare de transfer.
- [x] Reluarea transferurilor USB deranjate, probată cu un disc simulat care greșește în diferite faze.
- [ ] Probă pe telefon: formatarea aceluiași stick. Cauza reală nu este confirmată (hub, cablu sau stick).
- [x] APRS: „ți-a răspuns ✓” când corespondentul răspunde fără ACK; reply-ack APRS 1.1.
- [x] Compensarea busolei cu giroscopul. [ ] Probă pe telefon: cât se abate în 10 minute.
- [x] Harta radio: FM analogic și orice digital, pentru orice țară; lista Turciei la cerere (501 locuri citite din fișierul din 28.12.2026, 346 FM analogice).
- [ ] Drepturile asupra datelor din lista Turciei nu sunt clare; lista nu se include în aplicație.
- [x] DeX: Înapoi, Înainte, calea paginii, taste, clic dreapta. [ ] Probă în DeX pe Samsung.
- [x] Limba română sau engleză din Setări.
- [ ] Traducerea textelor rămase: Meshtastic, diagnostic telefon, RF Analyzer, BLE, decodoare, cunoștințe SDR, ghidul plăcilor, Radio Manager, instrumente. `lang_en.tsv` are circa 4.150 din 9.270 de texte găsite în cod.

## Reglaj PCM pentru 0.71
- [x] [Politică adaptivă AudioTrack](docs/PCM-BUFFER-071.md) verificată pe JVM cu PcmBufferPolicyTest, inclusiv revenirea după 30 minute virtuale și contorul de redare pe 32 de biți.
- [ ] Eficacitatea pe Android, latența efectivă și comutarea rutelor audio rămân de măsurat.

## Consolidare AIS pentru 0.71
- [x] Context per cadru, verificări structurale și test NRZI/HDLC cu CRC valid și corupt pe JVM.
- [ ] Reproducerea fizică a cazului 420,050 MHz. Vezi [analiza](docs/AIS-071.md). Extindere la celelalte decodoare.

## Consolidare SDR pentru 0.71
- [x] Spectru separat de DSP. SdrEngineTest și SpectrumWorkerTest trecute pe JVM, inclusiv RTL-TCP local, echivalența celor 2048 valori și păstrarea cadrului după reutilizarea IQ.
- [ ] Probe fizice de consum și continuitate, verificarea căutării RS41 după schimbarea centrului.
- [x] Instrumentare PCM și reutilizare blocuri. JVM local, 35 combinații mod/rată și 30 minute PCM virtuale.
- [ ] [Probe RX](docs/SDR-PCM-071.md) 30/60/120 min, identificarea cauzei, buffer adaptiv și separarea procesării decodoarelor.

## v0.70 — SDR online, QO-100 online și permisiunea USB în DeX (cererea proprietarului, 28.12.2026)
- [x] SDR Online: același buton oprește și pornește, în card și deasupra paginii; cardul este deasupra listei, iar comenzile sunt sus.
- [x] QO-100: „Ascultă online, fără antenă” pe frecvența aleasă și „Alte receptoare”.
- [x] DeX: mesajul „Răspunde pe telefon” în toate paginile care cer USB și opțiunea „Ține minte aparatele”, oprită la început.
- [ ] Mutarea întrebării USB pe ecranul DeX: imposibilă din aplicație, fiindcă Android nu primește ecranul prin requestPermission.
- [ ] Probă pe Samsung, telefon și DeX: căsuța pentru deschidere automată apare, iar la reconectare aparatul merge fără întrebare (stick, HackRF, RTL-SDR, adaptor serial).
- [ ] Probă pe telefon: sunetul pornește singur sau după o atingere pe WebSDR, KiwiSDR și OpenWebRX; oprirea și repornirea.
- [ ] Repornirea revine la frecvența de la deschidere, nu la cea schimbată în pagină.
- [ ] Receptorul online continuă când aplicația trece în fundal; de ales împreună cu proprietarul dacă se oprește singur sau primește notificare cu buton.
- [ ] De verificat de pe telefon receptoarele QO-100 YO9HZN (Săcueni) și IS0GRB; din browserul de test accesul a fost refuzat.

## Consolidare 0.71 — USB
- [x] Politică separată pentru scriere, ștergere și anulare, cu 24 de verificări JVM locale.
- [ ] Regresii Android și validare fizică. Vezi [planul și inventarul](docs/CONSOLIDARE-071.md).

## Consolidare 0.71 — KISS și APRS
- [x] Tracker cu o singură temporizare de reconectare, pauză progresivă după eșec. Evenimente distincte pentru coadă și scriere locală. KissSessionTest trecut pe JVM pentru întârzieri, fragmente și deconectare.
- [ ] Teste BLE, SPP, USB și TCP cu transport real, inclusiv RT-950 Pro și Ferrite. RSSI și reapariția dispozitivului rămân de implementat. Vezi [procedura de verificare](docs/KISS-071.md).

## 0.71 — probe de debit SDR
- [x] [Test progresiv USB](docs/SDR-RATES-071.md) cu rezumat în istoric și detalii în raport. SdrRateProbeTest simulează trepte, contor indisponibil, transfer lent sau întrerupt și păstrarea ultimei trepte stabile.
- [ ] Probe fizice pe RTL-SDR V3/V4, HackRF One și PortaPack H4 în mod HackRF, cu hub alimentat și cabluri diferite. Rămân de evaluat AGC și avertizările RF.

## v0.71.0 (build 76) — consolidare experimentală
- [x] PR #54–#65 integrate. Verificarea cumulativă a sursei c6fc265 a trecut pe JVM și emulatoare API 35 și 37.
- **Repetat, urmărit la instalarea versiunii 0.76.0:** Verificarea buildului 76, instalarea peste o copie semnată compatibil și probele fizice din secțiunile anterioare. Păstrează datele existente.

### Corecții după proba cu 0.75.0
- [x] Formatare lentă, hub văzut ca memorie, Heltec V3 mut pe cablu, buton de identificare a plăcii. Suite JVM; vezi [docs/PROBE-FIXES-076.md](docs/PROBE-FIXES-076.md).
- [x] APRS: urmărirea căuta stația deși era ales internetul. Test JVM și pas pe emulator.
- [ ] Probă pe telefon: „Doar telefonul” → „Pornește urmărirea” fără nicio căutare Bluetooth a stației.
- [x] APRS: confirmarea sosirii la server, cu iGate și digipeatere; suite JVM și server simulat pe emulator.
- [ ] Probă fizică: Radtel RT-950 Pro, pachet confirmat de un iGate real; vezi [docs/APRS-PROOF-076.md](docs/APRS-PROOF-076.md).
- [x] APRS: jurnal al recepțiilor păstrat un an, distanță și record în ambele sensuri, export CSV. Suite JVM și probă pe emulator.
- [x] APRS: profiluri de antenă și putere, cu comparație pe perechi. Suite JVM și probă pe emulator.
- [ ] Probă fizică: două antene alternate, cel puțin 20 de emisii, într-o zonă cu iGate.
- [x] APRS: istoricul propagării pe zile și ore, normalul locului și anunț la legături neobișnuit de lungi. Suite JVM și probă pe emulator.
- [ ] Probă fizică: două săptămâni de recepție, apoi verificarea pragului de „neobișnuit” pe date reale.
- [x] SDR: buton de pas sub frecvență, automat după bandă; sunetul revine după notificare sau apel; DeX: tastatură fizică fără cea de pe ecran (cererea proprietarului). Suite JVM.
- [ ] Probă fizică: notificare și apel cu SDR pornit; tastatură în hub, pe DeX, în pagini și ferestre.
- [x] Decodoare SDR explicate: AIS, APRS, ADS-B și senzori cu toate câmpurile și canalul, buton spre hartă, hartă cu nave și hartă cu avioane. Cod și teste cu mesaje publice; vezi [detalii](docs/SHIPS-PLANES-076.md).
- [ ] Probă reală AIS (ambele canale) și ADS-B: comparație cu o hartă publică pentru aceeași navă și același avion.
- [ ] AIS: tipurile 6, 8, 15–17, 20, 22, 23, 25, 26 rămân numai cu antet; ADS-B: altitudine Gillham și înălțime GNSS neinterpretate.
- [x] DeX: aplicația deschisă simultan pe telefon și pe monitor — abandonată la decizia proprietarului (31.12.2026). Aplicația se mută pe ecranul pe care este deschisă, ca înainte. Încercarea este în PR #109, închis fără integrare.
- [x] APRS: hartă confirmat / neconfirmat / netestat, pe zone de 0,5–5 km și pe antene. Suite JVM și probă pe emulator.
- [ ] Probă fizică: hartă de acoperire pe un drum cunoscut, cu iGate în zonă, de două ori în zile diferite.
- [ ] APRS: comparația hărții de acoperire cu Longley-Rice (NTIA ITM). Amânată de proprietar: o va face viitorul modul de calcul al propagării, din „Harta de acoperire” și jurnalul recepțiilor.
- [ ] Probă fizică: durata formatării prin același hub și Heltec T114 legat direct la telefon.
- [ ] RTL-SDR V4: proba de 30 de minute pe 439,075 MHz; până acum numai 48 s pe 3,573 MHz, fără pierderi, dar cu suprasarcină RF.

### Versiunea 0.76.0, build 82 — memorii, acoperire APRS și semnale
- [ ] Instalare semnată peste 0.75.0 și toate [probele fizice](docs/PROBE-076.md).
- [x] Backlog curățat: 8 puncte rezolvate și 8 repetate sunt marcate pe loc, cu motivul; nicio cerință nu a fost ștearsă.

### 0.76 — programarea stațiilor
- [x] Editor de memorii în telefon: listă, căutare, câmpuri CHIRP complete, ordonare, renumerotare, anulare. Suite JVM și probă pe emulator.
- [x] CSV CHIRP: citire tolerantă cu raport, previzualizare (înlocuire sau adăugare), export cu toate valorile cerute. Scris după sursa CHIRP; fișierul exportat nu a fost încă deschis în CHIRP.
- [x] Verificare pentru FT-857/897, FT-817/818 și UV-K5 original, după driverele CHIRP.
- [ ] Probă: export din telefon deschis în CHIRP pe PC și invers; vezi [docs/MEMORY-PLAN-076.md](docs/MEMORY-PLAN-076.md).
- [ ] Limite pentru Radtel RT-950 Pro și Xiegu: în CHIRP nu există driver cu aceste nume; e nevoie de manual sau de un fișier exportat din programul producătorului.
- [x] Citirea memoriilor din FT-857/897, FT-817 și FT-818 prin CLONE, cu copie BIN obligatorie și comparație cu planul. Suită JVM cu stație simulată; decodarea comparată cu imaginile de probă din CHIRP.
- [x] Tonurile, pasul și puterea UV-K5 citite din EEPROM.
- [ ] Probă fizică a citirii: FT-857 cu cablul CAT și UV-K5 original.
- [ ] Scrierea memoriilor în stație, cu recitire și comparație, numai după ce proba de citire este confirmată.
- [x] Repetoarele FM din aplicație (lista ANCOM, cu tonurile și corecțiile proprietarului) adăugate direct în plan.
- [ ] Repetoarele digitale DMR, C4FM și D-STAR în plan: lista ANCOM nu spune rețeaua, codul de culoare sau slotul.
- [x] Firmware: identificarea aparatului și a fișierului, fără scriere ([detalii](docs/FIRMWARE-IDENT-076.md)). De probat pe HackRF, UV-K5 și noduri reale.
- [ ] Firmware: instalare pe model, numai cu acordul separat al proprietarului pentru fiecare model.

### Versiunea 0.75.0, build 81 — control radio la distanță
- **Repetat, urmărit la instalarea versiunii 0.76.0; pașii din document rămân valabili:** Instalare semnată peste 0.74.0 și toate [probele fizice](docs/PROBE-075.md).
- [x] Starea stației numai prin citire, două sesiuni independente (Yaesu și Xiegu), prin rigctld sau USB direct, cu reconectare și în lista conexiunilor. Teste JVM cu stații simulate și probă pe emulator prin rețea.
- [ ] Probă fizică: FT-857 pe cablu CAT, X6100 pe USB (care port serial are CAT), G90 (adresa CI-V), rigctld pe PC sau Raspberry Pi. Pașii sunt în [docs/RIG-STATE-075.md](docs/RIG-STATE-075.md).
- [ ] Verificarea octeților de stare FT-857 și a comenzilor FT-991A în manualele Yaesu; acum se bazează pe Hamlib și flrig.
- [x] Schimbarea frecvenței și a modului, cu acord pentru fiecare legătură, trimitere unică și recitire. Teste JVM cu stații simulate și probă pe emulator.
- [ ] Probă fizică a schimbării frecvenței și a modului pe fiecare stație.
- [x] Sunetul recepționat prin placa de sunet USB a stației, cu traseu verificat. Test JVM pentru alegerea ieșirii; pe emulator numai refuzul fără placă USB.
- [ ] Probă fizică a sunetului: Digirig, SCU-17, FT-991A, X6100.
- [x] Doppler pentru stație: există din v0.63 în „Ascultă trecerea”; nu se dublează aici. Proba fizică rămâne deschisă.
- [ ] Sunetul stației cu aplicația în fundal (serviciu separat).
- [x] PTT protejat: acord separat, numai cât este apăsat butonul, limită de 3 minute, oprire confirmată de stație, avertisment și oprire după reconectare. Teste JVM cu defecte simulate și probă pe emulator cu o stație simulată.
- [ ] Probă fizică a PTT-ului pe sarcină artificială, cu putere mică și TOT activ în stație.
- [ ] Voce prin telefon și server opțional pe PC sau Raspberry Pi.

### Versiunea 0.74.0, build 80 — spațiu de lucru DeX
- **Repetat, urmărit la instalarea versiunii 0.76.0; pașii din document rămân valabili:** Instalare semnată peste 0.73.0 și toate [probele fizice](docs/PROBE-074.md).
- [x] Panou alăturat cu lățime reglabilă, păstrat la schimbarea paginii: Stare, Home Assistant, MQTT, USB Serial, Consolă TCP, Caută indicativ. Teste JVM și probă pe emulator.
- [x] Spații de lucru Radio, Programare, Laborator RF, Casă inteligentă, Diagnostic, cu aranjare păstrată și revenire la cea inițială.
- [x] APRS (numai privire), Hartă radio, Mesh și MeshCore Companion în panoul alăturat; istoric APRS alimentat direct de receptorul SDR. Teste JVM și probă pe emulator.
- [ ] Probă fizică a panoului: nod MeshCore prin Bluetooth și USB, APRS prin SDR cu pagina APRS închisă, hartă cu locația telefonului.
- [ ] Conexiunile proprii ale paginii APRS și Meshtastic ca pagină completă în panoul alăturat.
- [x] File în panoul alăturat, până la patru module, și ecran complet. Teste JVM și probă pe emulator.
- [x] Fișiere trase din altă fereastră, cu întrebare înainte de deschidere, și scurtături Ctrl personalizabile. Teste JVM; probă pe emulator numai pentru scurtături.
- [ ] Probă fizică: fișier tras din My Files în DeX și în ecran împărțit; scurtături cu tastatură reală.
- [ ] Al treilea panou și selecție multiplă; imagini sau WAV trase în pagina de emisie.
- [ ] Probă fizică: DeX cu cablu și wireless, 1920×1080 și 2560×1440, mouse, tastatură și touch; un Android care nu este Samsung.

### Versiunea 0.73.0, build 79 — interfață adaptivă și manager de conexiuni
- **Repetat, urmărit la instalarea versiunii 0.76.0; pașii din document rămân valabili:** Instalare semnată peste 0.72.1 și toate [probele fizice](docs/PROBE-073.md).
- [x] Evidență comună a aparatelor USB și Bluetooth deschise, cu refuz explicat în locul preluării forțate. Teste JVM.
- [ ] Probă fizică: SDR și emisie pe același HackRF, APRS și MeshCore, disc USB în timpul unei verificări.
- [x] Manager comun: o singură listă pentru SDR, APRS, mesh, MQTT, DX Cluster, CAT, VARA, SSH, serial și TCP, cu oprire și, unde nu poate porni emisia, reconectare din același loc. Teste JVM.
- [ ] Probă fizică a listei: oprire și reconectare pentru SDR, nod mesh prin Bluetooth, MQTT și stație CAT.
- [x] Player SDR accesibil din toate modulele: bară cu sunet, oprire și revenire la receptor. Teste JVM.
- [x] Player comun și pentru fluxul audio din „Stații la distanță” și pentru înregistrări.
- [ ] Redare audio cu serviciu propriu, ca să nu fie oprită de Android în fundal.
- [x] Păstrarea formularelor, selecțiilor și conexiunilor la rotire, pliere și redimensionare. Teste JVM și rotire pe emulator.
- [ ] Păstrarea conexiunilor din pagină la trecerea în DeX, când se schimbă densitatea, și a conexiunilor proprii din pagina APRS la rotire.
- [x] Aranjare pentru ferestre de 600–839 dp și alegere manuală telefon / tabletă / desktop. Verificată pe imagini randate la 411, 690, 800 și 1280 dp.
- [ ] Listă și detaliu alături pe Fold; paginile SDR și APRS au aranjare proprie și nu folosesc încă lățimea medie. Balamaua și poziția pe jumătate pliată nu sunt detectate.
- [ ] Probă fizică: Fold deschis și închis, tabletă, DeX cu cablu și wireless.
- [x] MQTT, DX Cluster și consola TCP separate de pagini: conexiunea continuă în alte pagini și la rotire. Teste JVM cu servere locale.
- [x] Terminalul serial separat de pagină.
- [x] Hotărât: stația cu PTT din „Ascultă trecerea”, modemul VARA și conexiunile proprii ale paginii APRS se închid la ieșirea din pagină, pentru că pot emite. Pentru APRS continuu există urmărirea.
- [x] Home Assistant mutat din MainActivity.kt: sesiune testată JVM cu server local, pagină separată.
- [ ] Home Assistant: probă pe serverele reale L1 și L2, cu OAuth2, token manual și o comandă.
- [ ] Micșorarea MainActivity.kt: pagina SDR, după proba RTL-SDR V4.

### Versiunea 0.72.1, build 78 — schimbarea căii APRS
- [x] Urmărirea trece singură între internet și stație; cardul arată calea reală; texte clare pentru trimitere. Teste JVM și probe în emulator cu servere locale.
- [ ] Probă pe Radtel RT-950 Pro: internet → stație → internet, cu ecranul deschis; verifică emisia, reconectarea și lipsa pozițiilor în plus.
- [ ] Receptorul SDR nu este o cale a urmăririi; merge separat de ea.

### Versiunea 0.72.0, build 77 — flux SDR, diagnostic și decodoare
- **Repetat, urmărit la instalarea versiunii 0.76.0; probele de mai jos rămân deschise:** Instalare semnată peste 0.71.0 și toate probele fizice de mai jos. Proprietarul a cerut lansarea înaintea probelor.
- [x] RTL-SDR: transferuri USB multiple, tampon propriu, pierderi numărate, revenire la citirea simplă. Testat numai pe PC, cu USB simulat (ThreadSanitizer, AddressSanitizer).
- [x] APRS, DTMF, ADS-B, OOK și senzorii separate de firul audio. AIS, RDS și CTCSS rămân pe firul DSP. Teste JVM.
- [x] Indicatorul fluxului de la receptor și cauza probabilă a underrun-urilor.
- [x] APRS prin Bluetooth LE: semnal în dBm, așteptarea reapariției stației, codurile 8, 22, 34, 62 și 147. Teste JVM.
- [ ] Bluetooth: probă pe RT-950 Pro și Ferrite, după [pașii notați](docs/APRS-BLUETOOTH-072.md); SPP, USB și TCP nu au încă revenire la reapariție în afara trackerului.
- [x] USB Analyzer: operații lungi într-un serviciu de fundal, rezultat păstrat, blocuri adaptive în ambele sensuri. Reluarea transferurilor exista din 0.66–0.71.
- [ ] USB Analyzer: probă pe un stick fără date importante, cu ecranul stins: citire completă, formatare și test complet de capacitate. Scoate cablul numai în timpul citirii.
- [ ] Confirmarea pe RTL-SDR V4 a cauzei underrun-urilor: [probe comparate 0.71 / 0.72](docs/SDR-USB-072.md) de 30, 60 și 120 de minute.
- [x] HackRF: până la 1 MiB de cereri USB în așteptare și contorul de goluri al plăcii în starea SDR. Teste JVM pe o gazdă USB simulată.
- [ ] HackRF: probă pe PortaPack H4 la 8–20 MS/s, cu ecranul stins și cu scoaterea cablului.
- [ ] Restul etapei 0.72: consum energetic, consolidarea decodoarelor cu înregistrări reale.
- [x] Avertizări de suprasarcină RF, câștig RTL-SDR după semnal (opțional), jurnal comun pentru decodoare. Teste JVM.
- [ ] Compară pe RTL-SDR V4 câștigul automat al tunerului cu cel după semnal: zgomot, underrun-uri, stații puternice.
- [x] Diagnostic Center: monitorizare, grafice, istoric pe sesiuni, conexiuni, raport Home Assistant, stare mesh, recomandări locale. Teste JVM.
- [ ] Diagnostic Center: compară consumul estimat cu un wattmetru USB sau cu scăderea bateriei în 30 de minute.
- [ ] **Experimental (v0.72):** timpii conexiunilor TCP în Diagnostice și testul din Consola TCP; verifică pe Wi-Fi, date mobile și Tailscale, inclusiv pauzele RTL-TCP.
- [ ] **Experimental (v0.72):** DMR din vorbire: ID, grup, slot din CACH și numele stației; verifică pe un repetor de radioamatori și cu o captură IQ, inclusiv semnal slab.
- [ ] **Experimental (v0.72):** C4FM: FICH, indicative, repetor și DG-ID; verifică pe un repetor System Fusion și pe o stație în direct, în modurile DN, VW și DW.
- [ ] **Experimental (v0.72):** P25 faza 1: NAC și tipul cadrului; verifică pe o emisiune de radioamatori. Identitățile și faza 2 lipsesc.
- [ ] Moduri digitale, după docs/DIGITAL-VOICE-072.md: TETRA numai evaluarea sincronizării. Fără vocoder AMBE+2 în APK până la clarificarea brevetelor.
- [x] Diagnostic mesh pentru nodul propriu, cu recomandări. Teste JVM cu noduri simulate; neprobat pe noduri reale.
- [x] Demodulator SDR mai rapid, cu sunet identic. Câștigul de baterie pe telefon nu este măsurat.

## Cereri din 31 decembrie 2026 (după proba 0.75.0)
- [x] Buton „Șterge tot jurnalul” la începutul jurnalului.
- [x] Spectru panoramic prin scanare succesivă, 8–300 MHz, cu preseturi TV și DAB. De probat pe RTL-SDR și HackRF.
- [x] Scanner DAB+ DX: 38 de blocuri, mediere, nivel maxim, fundal, istoric, notificare și identificare prin decodarea FIC (codul și numele multiplexului, posturi, tip, debit). De probat pe un multiplex real.
- [ ] Decodare audio DAB+ după identificare (MSC, dezîntrețesere în timp, Reed-Solomon, HE-AAC prin MediaCodec).
- [ ] DAB: etichete lungi FIG 2, țara multiplexului și identificarea emițătorului (TII).
- [ ] Televiziune digitală: DVB-T2 are 8 MHz lățime, deci nu încape în RTL-SDR. De evaluat numai identificarea semnalului și, separat, un receptor USB dedicat DVB-T2.
- [x] APRS: vechime 3 ore; cod APRS completat singur pentru indicativul propriu; cheia aprs.fi din fișa indicativului.
- [x] Caută indicativ: cont QRZ.com cerut o singură dată, păstrat criptat, cu reconectare automată. HamQTH și aprs.fi folosesc cheile puse o singură dată. De probat cu un cont real; fără abonament XML, QRZ dă date reduse.
- [ ] **Parțial:** butonul hartă mai mare / mai mică din Nave și avioane. Logica este refăcută, defectul nu a fost reprodus; de confirmat pe DeX.
- [x] SDR: golirea listei primite, fereastră cu înălțime fixă.
- [x] SDR: memorii și salvare rapidă deasupra graficului; atingerea numelui memoriei pe grafic.
- [x] SDR: frecvența se schimbă cu rotița mausului.
- [x] SDR: lățime de bandă reglabilă, cu revenire la cea obișnuită.
- [x] FT8, WSPR și CW: banda vizibilă în timpul decodării.
- [x] SDR: analiza unui semnal necunoscut (lățime, modulație probabilă, ritm, ce ar putea fi). De probat pe semnale reale.
- [ ] Analizor de semnale: fișiere I/Q înregistrate, salve rare (așteptare până apare semnalul), FSK cu mai mult de 4 tonuri.
- [ ] SDR: voce DMR, C4FM, P25 și alte moduri digitale, inclusiv TETRA. Condițiile sunt în docs/DIGITAL-VOICE-072.md; numai emisii necriptate.

## Simulator de acoperire (1 ianuarie 2027)
- [ ] **Experimental:** integrarea Radio Propagation Lab 0.1.64-dev ca modul „Simulare acoperire”, cu repetoarele ANCOM, locatorul și tema aplicației. De probat pe telefon ARM64, pe unul pe 32 de biți și pe DeX.
- [ ] Simulare acoperire: compararea estimării cu recepții reale (APRS, repetoare locale).
- [ ] **Experimental:** simulare acoperire cu formular simplu, rază automată până la 150 km, schimbările de semnal pe direcție și exemple marcate. De măsurat durata pe telefon.
- [ ] Simulare acoperire: straturi satelit și topografic, al doilea scenariu, export KML.
- [ ] Simulare acoperire: interfața simulatorului în engleză.
- [ ] Simulare acoperire: relieful ca descărcare separată, pentru un APK mai mic. Necesită o decizie a proprietarului.

## Versiunea 0.77.0, build 83 — simularea acoperirii și urmărirea APRS (1 ianuarie 2027)
- [ ] Instalare semnată peste 0.76.0 și toate [probele fizice](docs/PROBE-077.md).
- [x] APRS: link aprs.fi lipit, pus direct la urmărite. Teste JVM și emulator.
- [x] Caută indicativ: toate stațiile APRS ale unui indicativ scris fără număr. De probat cu o cheie aprs.fi reală.
- [x] APRS: cât din traseu se vede; 1000 de poziții pe stație; traseul nu se mai pierde după o pauză.
- [ ] APRS: sufixele cu litere (D-STAR, de exemplu -B) nu intră în căutarea tuturor stațiilor.
- [ ] APRS: traseul dinainte de pornirea urmăririi se vede numai pe site-ul aprs.fi; API-ul lui dă doar ultima poziție.
