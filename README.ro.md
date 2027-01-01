# Radio & IoT Control Center

Aplicație Android experimentală (Android 8+, API 26), în română și parțial în engleză, pentru radioamatorism, SDR, IoT și diagnostic rețele, adaptată pentru telefon și Samsung DeX.

**Dezvoltare Claude Code / ChatGPT:** [reguli comune](AGENTS.md) · [ghid compilare și semnare](docs/DEVELOPMENT.md) · [istoric](CHANGELOG.md) · [compilări APK](https://github.com/YO4VLS/radio-iot-control-center/actions/workflows/build.yml).

## Sursa curentă — v0.77.0 (build 83)
Versiunea experimentală aduce simularea acoperirii repetoarelor pe relief (ITM / Longley-Rice), calculată pe telefon cu relieful României inclus, și urmărirea mai bună a stațiilor APRS: linkuri aprs.fi, toate stațiile unui indicativ, lungimea traseului la alegere și trasee mai lungi. Acoperirea este o estimare, necomparată încă prin măsurători. Testată numai cu suite JVM, imagini randate și emulatoare; [probele fizice](docs/PROBE-077.md) rămân deschise. Vezi [lista versiunii](BACKLOG-v0.77.md).

### Versiunea anterioară — v0.76.0 (build 82)
Versiunea experimentală aduce un editor de memorii cu CSV CHIRP, citirea memoriilor din FT-857/897, FT-817 și FT-818, confirmarea că pachetele APRS au ajuns la server și prin ce iGate, harta de acoperire și istoricul propagării APRS, pagina „Nave și avioane”, spectrul panoramic, numele multiplexurilor DAB (fără sunet), FM stereo, analizorul de semnale, NAVTEX și hărți meteo, contul QRZ.com și identificarea firmware-ului, numai prin citire. Nicio funcție nouă nu scrie în stații. Testată numai cu suite JVM, semnale simulate și emulatoare; [probele fizice](docs/PROBE-076.md) rămân deschise. Vezi [lista actuală](BACKLOG-v0.76.md).

### Versiunea anterioară — v0.75.0 (build 81)
Versiunea experimentală aduce controlul stațiilor Yaesu și Xiegu prin rigctld sau cablu USB: starea actualizată continuu, frecvența și modul cu recitire, sunetul recepționat prin placa USB și PTT protejat, cu acord separat și oprire confirmată de stație. Două stații pot fi urmărite deodată. Dacă legătura cade în timpul emisiei, aplicația nu poate opri stația până la reconectare. Testată numai cu suite JVM, stații simulate, imagini randate și emulatoare; [probele fizice](docs/PROBE-075.md) rămân deschise. Vezi [lista versiunii](BACKLOG-v0.75.md).

### Versiunea anterioară — v0.74.0 (build 80)
Versiunea experimentală aduce un spațiu de lucru pentru Samsung DeX și alte ferestre late: până la patru module în file lângă pagina deschisă, cinci spații de lucru, ecran complet, fișiere trase din altă fereastră și scurtături Ctrl alese de tine. APRS, harta radio și nodurile mesh pot sta lângă orice pagină; acolo APRS doar arată și nu emite. Testată numai cu suite JVM, imagini randate și emulatoare; [probele fizice](docs/PROBE-074.md) rămân deschise. Vezi [lista versiunii](BACKLOG-v0.74.md).

### Versiunea anterioară — v0.73.0 (build 79)
Versiunea experimentală aranjează paginile pentru Fold deschis, tabletă și ferestre desktop, păstrează pagina la rotire și redimensionare și arată toate conexiunile într-o singură listă. Un aparat USB sau Bluetooth este folosit de un singur modul odată. MQTT, DX Cluster, terminalul serial, redarea audio și playerul SDR rămân la îndemână în orice pagină. Testată numai cu suite JVM, servere locale și emulatoare; [probele fizice](docs/PROBE-073.md) rămân deschise. Vezi [lista actuală](BACKLOG-v0.73.md).

### Versiunea anterioară — v0.72.1 (build 78)
Versiunea experimentală adaugă flux USB continuu pentru RTL-SDR și HackRF, avertizări de suprasarcină RF, reconectare APRS prin Bluetooth, operații pe discuri USB în fundal, Diagnostic Center cu grafice, istoric și stare mesh, latența TCP și datele convorbirilor DMR, C4FM și P25 (fără voce). Noutățile sunt testate numai pe date sintetice sau simulate; validarea fizică rămâne deschisă. Vezi [lista actuală](BACKLOG-v0.72.1.md).

### Versiunea anterioară — v0.70.0 (build 75)
Receptoarele online se opresc și pornesc cu un singur buton, iar comenzile lor sunt sus. QO-100 se poate asculta printr-un receptor public, fără antenă proprie. În Samsung DeX, paginile care au nevoie de USB spun că Android întreabă pe telefon și îl pot lăsa să țină minte aparatul. Neîncercat încă pe un telefon real.

### Versiunea anterioară: v0.69.0 (build 74)
Transferurile deranjate cu discurile USB se reiau, în loc să oprească formatarea. Nou: butoane și taste Înapoi și Înainte pe ferestre late și DeX, compensarea busolei cu giroscopul, repetoare analogice și digitale alese după mod, cu o listă opțională pentru Turcia, mesaje APRS marcate ca răspunse și română sau engleză din Setări (circa jumătate din texte sunt traduse). Neîncercat încă pe un telefon sau disc real.

### Versiunea anterioară: v0.68.0 (build 73)
USB Analyzer arată capacitatea și spațiul liber ale unui disc USB și îl poate formata și ejecta fără setările Android. Discurile numai UAS cer în continuare setările. Neîncercat cu un disc real.

### Versiunea anterioară: v0.67.0 (build 72)
Meshtastic și MeshCore se folosesc complet din aplicație: mesaje, noduri, hartă, toate setările, trasee, administrarea nodurilor la distanță. Pagina nouă „Mesh” le pune la un loc. Pot fi conectate deodată câte două noduri din fiecare, de exemplu pe 433 și 868 MHz; aplicația le ține minte și le reconectează. Vocea din casca Bluetooth poate ajunge la stațiile cu sunet prin USB. Verificat numai cu noduri simulate.

### Versiunea anterioară: v0.64.0 (build 69)
O trecere de satelit se poate înregistra întreagă, imaginile SSTV sunt prinse și salvate singure, iar pagina nouă „Înregistrări și spațiu” arată ce păstrează aplicația și te lasă să ștergi. Se calculează și sateliții cu orbită înaltă. Încă neîncercat la o trecere reală.

### Versiunile anterioare: v0.60.0 – v0.63.0
Pagina „Ascultă trecerea” cu corecție Doppler pentru receptorul SDR și pentru mai multe stații, ajutor la orientarea antenei, locator acasă și pe drum și un jurnal mai detaliat. Prognoza meteo se actualizează și din fundal, cam la 30 de minute, pentru ultimul loc cunoscut. Cardul Meteo arată ora ultimei actualizări, iar jurnalul notează unde s-a oprit prognoza, fără coordonate. Android poate întârzia verificările din fundal.

### Versiunea anterioară: v0.59.0 (build 64)
APRS se poate primi direct cu un RTL-SDR sau HackRF legat la telefon, iar cu HackRF sau PortaPack pachetul pregătit se poate și emite, numai după confirmarea ta. Pagina SDR începe cu benzile, cascada este mai mică și reglabilă, iar la FT8 apare și țara. Încă neîncercat cu un receptor real sau în emisie.

### Versiunea anterioară: v0.58.0 (build 63)
Repetoarele se găsesc după localitate, județ sau rețea. Cele cu autorizația expirată în lista ANCOM apar și ele, cu această mențiune. Tonurile cunoscute arată cine le-a dat, iar orice repetor poate fi corectat. RoLink Live deschide patru pagini RoLink. Localitățile sunt derivate din GeoNames (CC BY 4.0).

### Versiunea anterioară: v0.57.0 (build 62)
QO-100 este acum în busolă, cu îndrumare la stânga–dreapta și sus–jos, iar pagina lui are un buton care deschide direct busola. Încă neîncercat cu o parabolă reală.

### Versiunea anterioară: v0.56.0 (build 61)
Alerte de propagare, oprite până le pornești: notificare când un indicativ urmărit este raportat în zona ta sau anunțat în DX Cluster și când apar distanțe neobișnuite pe 6 m, 4 m, 2 m, 70 cm sau 23 cm. Fiecare fel poate fi oprit, fără sunet sau cu sunet. Android poate întârzia verificarea din fundal, deci o deschidere scurtă poate fi pierdută. Încă neîncercate pe un telefon real.

### Versiunea anterioară: v0.55.0 (build 60)
Pagină nouă „Propagare live”: cine pe cine aude în zona ta, din PSK Reporter, pe hartă, după bandă și sens; cine îți aude semnalul, numai la buton; și anunțurile unui nod DX Cluster ales de tine, numai pentru citire. Aplicația nu trimite nicăieri ce recepționează. Nodurile DX Cluster publice nu au putut fi încercate din mediul de dezvoltare; clientul a fost verificat numai cu un nod local de test.

### Versiunea anterioară: v0.54.0 (build 59)
Pagină nouă „Hartă radio”: repetoare, balize, stații APRS auzite, contacte MeshCore, receptoare online și locurile tale pe o singură hartă, cu filtre, cercuri de distanță, lobul antenei, import și export CSV, JSON, KML și GPX. Lista mondială hearham.com se descarcă numai la cerere și nu este inclusă în aplicație. Calculatoare noi: Yagi, J-pole, Slim Jim, end fed, elicoidală, parabolică, pierderi în cablu, ERP și EIRP. Valorile pentru Yagi, J-pole, Slim Jim și elicoidală vin din simulare NEC2, nu din antene măsurate.

### Anterior: v0.53.0 (build 58)

Prima parte din Antenna & Propagation Lab: o busolă radio care spune încotro să rotești antena, profilul terenului cu pierderea estimată și diagrama relativă a antenei, măsurată cu receptorul SDR. Pagina Emisie HackRF este refăcută în stilul simplu. Verificat prin teste și ecrane simulate, încă nu pe o antenă.

În v0.52: Pagina HF și propagare începe cu răspunsul: ce bandă merge acum, din recepții WSPR reale din zona ta. Apoi alegi ce asculți, iar un singur buton acordează receptorul și pornește decodorul. Verificat prin teste și ecrane simulate, încă nu cu un receptor pe unde scurte.

În v0.51: Pagina Sateliți este refăcută în jurul unui singur satelit: numărătoare inversă până la trecere, harta cerului cu direcția antenei, harta lumii și un buton care acordează receptorul. QO-100 are pagina lui. Verificat prin teste și ecrane simulate, încă nu la o trecere reală. Prognoza meteo urmează poziția telefonului, oriunde în lume, iar codul APRS se completează din indicativ după confirmare.

În v0.50: Pagina Receptoare / Decodoare este refăcută: semnale descrise pe înțeles, un singur buton care ascultă și apoi decodează, rezultatul sus și sfaturi când nu s-a găsit nimic. Verificat prin teste și ecrane simulate, încă nu cu semnale reale pe telefon.

În v0.49: Pagina Acasă arată vremea, opt module mari cu informații live și ce rulează acum; celelalte module se deschid dintr-un singur card. Meniurile Radio și Instrumente sunt grupate după scop. Verificat prin teste și ecrane simulate, încă nu pe telefon.

În v0.48: Pagina APRS este refăcută în jurul hărții: cinci file, un buton care pornește urmărirea, fișa stației atinse, mesaje ca într-o conversație și setări din care se văd numai cele folosite. Verificat prin teste și ecrane simulate, încă nu pe telefon.

În v0.47: HackRF își reglează singur câștigul, iar valorile alese manual sunt memorate. Ecranul SDR este refăcut: graficul umple pagina, un singur buton pornește receptorul legat, iar frecvența, banda, modul și decodoarele se schimbă fără să oprească recepția. Modul potrivit se alege singur după bandă. Verificat numai cu receptoare simulate.

În v0.46: Toate hărțile se deschid cu o hartă de bază din aplicație, fără internet. Toate cardurile se pot restrânge. Adaugă delta loop și alegerea conductorului la lungimile de antenă, conversii de unități, iar la APRS agendă, căutare după indicativ și alertă pentru indicativele urmărite. Verificat prin teste și ecrane simulate, încă nu pe telefon.

În v0.45: Adaugă pagina „Diagnostic SDR”: recunoaște receptoare și tunere TV vechi, testează RTL-SDR și HackRF fără emisie și fără scriere în ele și explică ce poate recepționa fiecare. Recepția acceptă acum și tunerele RTL-SDR vechi. Încă neprobat pe aparate reale.

În v0.44: Adaugă citirea și crearea codurilor QR și citirea codurilor de bare: contacte și canale MeshCore, rețele Wi-Fi, etichete pentru inventar. Camera pornește numai din butonul de scanare, iar imaginile nu sunt salvate sau trimise. Cititorul nu a fost încercat pe un telefon real.

În v0.43: Adaugă repetoarele din România pe hartă și radiosondele Meteomodem M10/M20 și Graw DFM, recunoscute automat lângă RS41, cu estimarea locului de aterizare și export GPX. M10 și M20 sunt verificate numai pe semnale sintetice; DFM-06 și pe o înregistrare reală scurtă.

În v0.42: Adaugă decodor de telegrafie cu ton și viteză găsite automat, radiosonde Vaisala RS41 cu hartă și lista stațiilor FT8, FT4 și WSPR auzite, cu distanță și direcție. FT8/FT4 se decodează acum în mai multe treceri: pe 60 de înregistrări publice au fost găsite 82% din mesajele de referință, față de 72% înainte. Numai recepție, încă neîncercat cu un receptor real.

Recepționează senzori meteo obișnuiți de 433 și 868 MHz (Ecowitt / Fine Offset, Bresser, Oregon, LaCrosse, inFactory, Prologue, Nexus, Rubicson) cu HackRF sau RTL-SDR, numai recepție, și te lasă să alegi ce senzori radio și din Home Assistant apar în Meteo. Măsurat pe înregistrări publice, încă neîncercat cu un receptor real.

Adaugă Bluetooth Classic cu starea dispozitivelor asociate, drone Remote ID cu hartă, citire NFC, ocuparea benzii de 2,4 GHz cu HackRF și un indiciu de bruiaj GPS. Niciuna nu a fost încă încercată pe echipamente reale.

Adaugă un jurnal beta care grupează problemele, arată de ce s-a închis aplicația, notează blocajele și erorile de conectare, verifică telefonul și pregătește un raport cu adresele mascate. Fișe APRS pe înțeles, cu meteo, direcția vântului și numele aeroporturilor, buton de centrare a hărții pe tine, Back pe calea parcursă, SDR online pe tot ecranul și un companion MeshCore refăcut, cu mesaje, contacte, canale, hartă și locația telefonului pentru noduri fără GPS.

Adaugă trackerul APRS pe internet și radio în același timp, passcode păstrat criptat numai la cerere, rapoarte despre ce s-a auzit de pe ISS, repetoarele din România după lista ANCOM, planul de benzi IARU Regiunea 1, tabel și filtru CTCSS, memoriile SDR pe grafic și mesaje MeshCore cu ecranul stins. Neîncercate încă pe stații reale.

Adaugă un raport hardware al telefonului, numai citire, inclusiv pentru stația radio încorporată.

Reface cardul de început APRS (căutarea stației după nume, beacon în orice moment, alegerea căii), mută banda SDR stânga și dreapta, adaugă o pagină de setări cu datele stației scrise o singură dată și un buton de note pe fiecare pagină.

Adaugă surse audio cu nume clare și import din orice format audio citit de telefon, avertizări meteo în fundal, cu sunet, silențioase sau oprite pentru fiecare alertă, marcarea dispozitivelor noi, nume proprii pentru dispozitivele din rețea, Bluetooth și antenele mobile, măsurarea semnalului mobil pe locuri, cu raport, alegerea simplă între APRS numai cu telefonul și APRS prin radio și starea benzilor HF din recepții WSPR reale. Include o scanare de rețea mult mai rapidă, care arată și dispozitivele tăcute, recunoaștere mai bună în rețea și Bluetooth, valorile senzorilor Bluetooth, sfaturi de canal și securitate Wi-Fi și repară închiderea aplicației la primirea unui mesaj APRS. Include un ceas de semnal mobil cu grafic în timp real și explicații pe înțeles, IP-ul propriu al telefonului pe cardul Rețea și cu VPN pornit, și indicatorul corectat de emisie RoLink. Include configurarea APRS pas cu pas și trecerile ISS în ecranul APRS. Include alerte de sateliți la oră exactă, reluate după repornire, și exportul APRS: traseu GPX și mesaje CSV. Include istoricul APRS păstrat între sesiuni, simboluri APRS grafice pe hartă și alerte înainte de trecerile sateliților. Include acordul legat uplink–downlink pentru sateliții cu transponder liniar, trackerul APRS prin radio în fundal, locatorul automat din GPS și actualizarea automată a listei de sateliți. Include calibrarea oscilatorului (PPM) pentru HackRF, corecție Doppler continuă la recepție și emisie, decodare WSPR și editarea QSO-urilor. Pe Acasă cardurile sunt primele și arată informații live (meteo, nodul RoLink aflat în emisie sau ultimul, SDR, APRS, rețea, sateliți). Scanările de rețea, BLE, Wi-Fi și celule recunosc mai multe dispozitive după numele produsului. SDR Online are o listă mondială cu căutare. Include emisie HackRF în benzile de radioamatori (voce, CW, APRS, SSTV, FT8/FT4, WSPR, RTTY, PSK31), treceri de sateliți cu Doppler și QO-100, unelte HF, mesaje EmComm cu client pentru modemul VARA și copie de siguranță. **Emisia nu a fost testată pe hardware; HackRF nu are filtre de armonici.** Include unelte de radioamator (jurnal QSO cu ADIF, locator, calcule RF), memorii SDR și export complet al jurnalului. Include ecranele SDR și APRS refăcute. Include teme selectabile, un aspect optimizat pentru Samsung DeX și monitoare și căutare de module. Include v0.22.1, care repară regresia recepției SDR din v0.22 și adaugă un jurnal local de evenimente, cu date de acces mascate. Nu există încă un APK arhivat; pentru test se folosește cel generat de CI. Liste: [BACKLOG-v0.39.md](BACKLOG-v0.39.md), [CHANGELOG.md](CHANGELOG.md). **Nu te baza pe APK-ul arhivat v0.22.0 pentru recepția SDR.**

## Ultimul APK arhivat: v0.22.0 (build 23)

- [APK nativ de test](versions/v0.22/Radio-IoT-Control-Center-v0.22-native-test.apk)
- [Sursa versiunii v0.22](versions/v0.22/Radio-IoT-Control-Center-native-source-v0.22.zip)
- [Lista centralizată completă și starea funcțiilor](BACKLOG-v0.22.md)
- [Rezultatele testelor raportate la build](TEST-RESULTS-v0.22.txt)
- [Toate versiunile recuperate, surse și liste](versions/README.md), [SHA-256](versions/SHA256SUMS)

Noutăți v0.22: profil persistent de dispozitiv (nume, tip, URL, locație/favorit), migrare favorite v0.21, detectare conflict MAC, editor și actualizare imediată, recunoaștere RoLink/SVXLink îmbunătățită. Etichetele manuale se păstrează dacă detectarea live eșuează.

Funcții cumulative: SDR RTL-SDR V3/V4 și HackRF, spectru/waterfall, recepție analogică și decodoare experimentale, APRS/KISS și APRS-IS, MeshCore BLE/USB/TCP, Wi-Fi/BLE/LAN, Home Assistant și MQTT, meteo inclusiv MET Norway, instrumente radio și firmware limitate pe modele. Modulul AI Local este exclus în versiunile actuale.

Lista de dezvoltare separă funcțiile implementate, parțiale, experimentale și neimplementate. Raportul v0.22 consemnează 26/26 suite JVM trecute în timpul buildului original, nu teste reale Samsung/DeX/SDR/RoLink RS1. Sincronizarea nu a repetat testele și nu declară problemele hardware rezolvate. Versiunile sunt de test, fără garanție.

## Compilare și distribuție

JDK 17, Android SDK 35, Gradle 8.9: gradle :app:assemblePreview. Pentru sursele native și licențe, consultă [NATIVE-LICENSE-AND-BUILD.md](NATIVE-LICENSE-AND-BUILD.md). Distribuția nativă combinată este GPL-3.0; codul original are licența Apache-2.0, sub rezerva licențelor componentelor.

GitHub Actions compilează APK-uri de dezvoltare. Cheia permanentă nouă pentru versiunile viitoare este configurată în secretele criptate ale mediului preview-signing; nu se publică în Git. Prima instalare a unui APK cu noul certificat nu poate actualiza APK-ul istoric v0.22: exportă configurațiile și autorizează reinstalarea. Actualizările ulterioare semnate cu certificatul permanent vor păstra compatibilitatea dacă package ID și versionCode permit. APK-urile temporare de CI nu sunt echivalente cu cele semnate permanent.

[Documentație în engleză și istoricul funcțional](README.md).
