# Changelog / Istoric modificări

This is the live changelog; archived version notes and files are unchanged.

## [Unreleased]

## [0.77.0] — build 83
- Lansare experimentală pentru simularea acoperirii repetoarelor și urmărirea stațiilor APRS. Pachetul Android și preferințele se păstrează. [Probele pe aparate reale](docs/PROBE-077.md) rămân deschise.
- APRS: un link aprs.fi lipit în „Caută indicativ” sau în Agendă pune stația la urmărite și preia intervalul de traseu din link.
- Caută indicativ: fără număr apar toate stațiile APRS ale indicativului, pe hartă și în listă, cu vârsta poziției. Pentru stațiile neauzite de telefon este nevoie de cheia aprs.fi. Se caută forma fără număr și cele de la -1 la -15.
- APRS: se alege cât din traseu se vede: 1, 3, 6 sau 24 de ore ori tot ce este păstrat (7 zile). La început: 24 de ore.
- APRS: traseul unei stații ține 1000 de poziții, nu 60. După două ore de tăcere traseul vechi era șters; acum rămâne, cu linia întreruptă în acel loc.
- APRS: un indicativ urmărit cât timp urmărirea rulează este cerut serverului imediat, fără reconectare.
- Modul nou „Simulare acoperire”: harta acoperirii unui emițător pe relief, cu modelul ITM (Longley-Rice), calculată pe telefon. Repetoarele ANCOM se aleg din listă, cu frecvențele completate; puterea, înălțimea antenei și sensibilitatea le scrie utilizatorul, fiindcă lista nu le dă. Se deschide și din Hartă radio → „Simulează acoperirea”. Este o estimare, neverificată prin măsurători. [Detalii](docs/COVERAGE-076.md)
- Simulare acoperire: ajung frecvența și înălțimea antenei; restul se deschide la „Avansat”, iar datele lipsă sunt enumerate lângă rezultat. Raza se alege singură, până la 150 km. Atinge harta și vezi nivelul, obstacolul și cum se schimbă semnalul pe acea direcție. Legendă în dBm și distanța pe opt direcții.
- Aplicația crește cu relieful și hărțile României incluse. Nicio permisiune nouă și niciun ecran exportat în plus.

## [0.76.0] — build 82
- Lansare experimentală pentru memorii, acoperire APRS și semnale. Pachetul Android și preferințele se păstrează. Scrierea memoriilor în stații Yaesu și instalarea de firmware nu sunt incluse. [Probele pe aparate reale](docs/PROBE-076.md) rămân deschise.
- Radio Manager: editor nou de memorii, cu listă, căutare, toate câmpurile CHIRP (CTCSS, DCS, tonuri diferite, pas, scanare, putere), ordonare, renumerotare, mutare, dublare și anularea ultimei schimbări. Planul rămâne în telefon; nicio scriere nouă în stație.
- Radio Manager: verificarea planului pentru FT-857/897, FT-817/818 și UV-K5 original, cu scurtarea numelor. Limitele sunt cele din driverele CHIRP, neverificate în manuale.
- CSV CHIRP: canalele create în aplicație aveau câmpuri goale pe care CHIRP le refuză; acum se scriu cu valorile lui implicite. Importul primește canalul 0, comentarii, toate modurile CHIRP și fișiere cu punct și virgulă, arată liniile greșite fără să le piardă pe celelalte și cere confirmare înainte să schimbe planul.
- Radio Manager: citirea memoriilor din FT-857/897, FT-817 și FT-818 prin modul CLONE. Copia BIN se salvează întâi, apoi canalele se compară cu planul. Aplicația trimite numai confirmarea blocurilor; nu poate scrie în aceste stații. Se deschid și copii `.img` făcute cu CHIRP. Neverificat pe stații reale.
- Radio Manager: repetoarele FM din lista ANCOM se adaugă direct în plan, după distanță, bandă sau localitate, cu decalajul, tonul cunoscut și corecțiile tale. Cele cu tonul lipsă, autorizația expirată sau intrarea și ieșirea inversate sunt marcate în comentariu.
- UV-K5: tonurile CTCSS și DCS, pasul și puterea citite din stație apar acum în plan. Până acum lipseau din export.
- Verificarea planului pentru FT-857/897 primește frecvențe până la 164 MHz și refuză în nume semnele `\ { | }`, ca driverul CHIRP.
- USB Analyzer: formatarea nu mai pierde peste un minut la cititoarele de carduri care refuză blocurile de 64 KB. Cauza a fost găsită în jurnalul unei probe reale; durata nouă nu a fost încă măsurată pe aparat. [Detalii](docs/PROBE-FIXES-076.md)
- USB Analyzer: buton „Identifică placa conectată”, care alege singur familia și modelul sau spune ce vede telefonul. Recunoaște plăcile nRF52840, inclusiv Heltec T114.
- USB Analyzer: cititorul de carduri dintr-un hub apare cu numele lui, nu ca o memorie oarecare.
- MeshCore și Mesh: un nod cu firmware „Companion BLE” legat prin cablu primește explicația după 20 de secunde, nu după un minut.
- Diagnostic SDR: jurnalul spune la ce benzi semnalul a fost prea puternic.
- APRS: cu „Doar telefonul” ales, urmărirea putea porni pe stația radio și rămânea la „Caut stația”. Cauza: calea urmăririi era păstrată separat de alegerea de pe card, iar configurarea pas cu pas nu o actualiza. Acum cele două nu se mai pot contrazice, iar setarea veche greșită se corectează singură.
- APRS: aplicația arată dacă pachetele tale au ajuns la server. Pentru cele radio spune iGate-ul care le-a preluat, digipeaterele care le-au repetat și câte au ajuns din cele trimise. Folosește o a doua conexiune APRS-IS, numai pentru citire, care se poate opri. Neverificat încă pe o stație reală. [Detalii](docs/APRS-PROOF-076.md)
- APRS: cu „Internet și radio, împreună”, poziția pleacă întâi prin radio, iar internetul o trimite numai dacă nu a ajuns în 35 de secunde. Înainte, copia de pe internet o putea ascunde pe cea radio.
- APRS: pagină nouă „Cât de departe ajung”: cine te-a auzit prin radio, la ce distanță, câte poziții au ajuns la server și ce stații ai auzit direct, cu recorduri și export CSV. Se păstrează un an, numai pe telefon.
- SDR: după o notificare sau un apel, sunetul revine singur. La o notificare scurtă Android coboară volumul în loc să oprească sunetul. Dacă alt player preia sunetul, SDR rămâne oprit.
- SDR: butonul pasului este sub frecvență. Pasul automat urmează banda, iar cel ales se ține minte pentru fiecare bandă. Unde medii: 9 kHz.
- DeX: cu tastatură fizică, cea de pe ecran nu se mai deschide peste pagină. Opțiune în Setări → Accesibilitate.
- SDR: pagină nouă „Nave și avioane”, cu hartă, listă și fișă pentru fiecare: nume, fel, viteză, drum, destinație, altitudine, urcare, cod transponder, alarme și canalul pe care s-a auzit. Ambele canale AIS se primesc deodată. Pozițiile ADS-B sunt acum calculate. Neverificat încă cu semnale reale. [Detalii](docs/SHIPS-PLANES-076.md)
- SDR → Primite: navele, avioanele și pachetele APRS sunt scrise în cuvinte, cu butoane spre hartă. Un cod necunoscut de telecomandă sau senzor este numit ca atare.
- APRS: pagină nouă „Harta de acoperire”: din ce locuri te-a auzit un iGate sau un digipeater, unde nu, și unde încercările sunt prea puține. Se poate filtra după antenă. Locurile rămân un an, și peste cele 1000 de poziții din listă. [Detalii](docs/APRS-PROOF-076.md)
- APRS: pagină nouă „Istoricul propagării”: cea mai mare distanță pe zi, distanța obișnuită după oră și legăturile neobișnuit de lungi, cu anunț opțional.
- APRS: cu urmărirea pornită și pagina APRS deschisă, un pachet auzit direct era numărat de două ori în jurnalul recepțiilor. Stațiile auzite prin SDR intră acum în jurnal și cu pagina închisă.
- APRS: profiluri de antenă și putere în „Cât de departe ajung”. Fiecare poziție păstrează profilul cu care a fost trimisă, iar două antene se compară numai pe emisii apropiate în timp și loc, cu un prag statistic strict.
- APRS: un pachet repetat de un digipeater care nu își scrie indicativul apărea ca „auzit direct”. Acum scrie „digipeater necunoscut”.
- Radio Manager: frecvența scrisă pentru CAT putea fi rotunjită greșit cu 1 Hz și refuzată.
- SDR: lățimea filtrului se alege din Sunet → Filtru sau se trage cu degetul de marginile lui de pe grafic, pentru fiecare mod în parte.
- SDR: posturile FM se aud stereo. Când semnalul este slab, sunetul trece treptat pe mono. Înregistrările rămân mono. Neverificat încă pe un post real.
- SDR: „Caută posturi” găsește posturile FM din 87,5–108 MHz și, la cerere, le citește numele prin RDS. [Detalii](docs/SDR-LISTEN-076.md)
- SDR, FM larg cu stereo pornit: filtrul audio nou taie pilotul de 19 kHz și resturile de peste el.
- Modul nou „Spectru panoramic”: benzi întregi, până la 300 MHz, pe un singur grafic, lipite din bucăți. Pentru TV (470–694 MHz) și DAB (174–240 MHz) arată canalele care au formă de semnal digital. Nu decodează. [Detalii](docs/SDR-PANORAMA-076.md)
- DAB: scanarea blocurilor 5A–13F merge și cu pagina închisă, păstrează ce s-a auzit și anunță un bloc nou după două treceri la rând.
- SDR: „★ Memorii” și „+ ★” (salvare rapidă) sunt sus, pe grafic, iar numele unei memorii de pe grafic se poate atinge.
- SDR: rotița mausului pe frecvență schimbă cifra de sub cursor; lângă cifre mută cu un pas.
- SDR: rezultatele decodoarelor stau într-o fereastră cu înălțime fixă, cu „Golește lista” lângă „Copiază tot”. Cele mai noi sunt sus.
- FT8, WSPR și CW: banda sau canalul de 0–3 kHz se vede în timpul decodării.
- Diagnostice: „Șterge tot jurnalul” este sus, lângă copiere.
- Jurnal: starea normală a sunetului SDR („rest estimat indisponibil”) nu mai este notată ca problemă.
- APRS: vechime de 3 ore la filtre. Codul APRS se completează singur pentru indicativul tău salvat, dacă păstrarea lui este pornită; se salvează numai după ce îl confirmi. Cheia aprs.fi se poate pune direct din fișa indicativului.
- Hărți: butonul de mărire ține minte singur starea și arată sensul următor. Defectul semnalat pe DeX nu a fost reprodus; dimensiunile se notează acum în jurnal.
- Spectru panoramic: identificarea multiplexurilor DAB. Aplicația citește codul și numele multiplexului, posturile, tipul (DAB sau DAB+) și debitul, pe un bloc ales sau pe toate cele 38, și le păstrează. Scannerul DAB citește singur numele blocurilor găsite. Fără sunet deocamdată. Verificat numai cu semnal simulat.
- SDR: „Ce semnal este?” măsoară semnalul acordat (lățime, modulație, ritm, deviație, salve) și propune ce ar putea fi, cu decodorul potrivit din aplicație. Nu decodează conținutul. Verificat numai cu semnale simulate.
- Modul nou „NAVTEX și hărți meteo”: buletinele NAVTEX (518, 490 și 4209,5 kHz) sunt corectate din cele două transmisii, împărțite în mesaje și păstrate. Hărțile WEFAX sunt găsite, aliniate și salvate singure. Verificat numai cu semnale simulate.
- RTL-SDR: acordul coboară până la 400 kHz, pentru NAVTEX pe 490 kHz. La telegrafie, NAVTEX și WEFAX pe unde scurte, banda este așezată astfel încât semnalul să nu stea pe vârful din mijloc, iar squelch-ul nu mai oprește aceste decodoare.
- Caută indicativ: cont QRZ.com cu o singură conectare. Numele și parola rămân criptate în telefon, sesiunea expirată se reînnoiește singură, iar o parolă refuzată nu este reîncercată automat. Verificat cu un server simulat.
- Firmware: pagina arată versiunea aparatelor care au răspuns (noduri mesh, HackRF, UV-K5, plăci ESP), recunoaște un fișier după conținut și spune dacă se potrivește cu ele. Numai citește. Recunoașterea a fost verificată și pe fișiere publicate pentru UV-K5 și ESP32.

## [0.75.0] — build 81
- Lansare experimentală pentru controlul stațiilor Yaesu și Xiegu. Pachetul Android și preferințele se păstrează. Vocea prin telefon și serverul propriu pe PC sau Raspberry Pi nu sunt incluse. [Probele pe aparate reale](docs/PROBE-075.md) rămân deschise.
- Stații la distanță: starea stației Yaesu și a stației Xiegu, actualizată continuu — frecvență, mod, nivelul semnalului, recepție sau emisie, plus SWR în emisie când stația îl raportează. Merge prin rigctld sau direct prin cablu USB (FT-817/818/857/897, FT-991/991A și alte Yaesu cu comenzi text, X6100, X6200, G90). Numai citire: orice altă comandă este oprită înainte de cablu. Cele două stații se urmăresc simultan, rămân în lista conexiunilor când pleci din pagină și se reconectează singure. Neverificat pe stații reale. [Detalii și surse](docs/RIG-STATE-075.md)
- Stații la distanță: poți schimba frecvența și modul stației urmărite, după ce bifezi acordul pentru legătura respectivă. Comanda se trimite o singură dată, apoi aplicația recitește stația și spune dacă a preluat setarea. Nimic nu se schimbă cât timp stația emite, iar emisia nu poate fi pornită de aici. Neverificat pe stații reale.
- Stații la distanță: sunetul recepționat de stație se aude prin cablul USB, în difuzor sau căști, cu pauză și oprire din bara playerului. Aplicația verifică traseul înainte de primul sunet și îl oprește dacă Android l-ar trimite înapoi în stație. Neverificat pe stații reale.
- Stații la distanță: emisie (PTT) pentru stația urmărită, cu acord separat pentru fiecare legătură. Ține cât apeși butonul, cel mult 3 minute, și se oprește la ieșirea din pagină, la pierderea focusului sau dacă pagina nu mai răspunde. Oprirea este confirmată de stație; altfel apare un avertisment care rămâne pe ecran. O stație care nu raportează emisia nu poate fi pornită de aici. Dacă legătura cade în timpul emisiei, aplicația nu poate opri stația până la reconectare. Neverificat pe stații reale.

## [0.74.0] — build 80
- Lansare experimentală pentru spațiul de lucru DeX și ferestre late. Pe telefon, aranjarea paginilor nu se schimbă. Pachetul Android și preferințele se păstrează. Al treilea panou și selecția multiplă nu sunt incluse. [Probele pe aparate reale](docs/PROBE-074.md) rămân deschise.
- Fișiere trase din altă fereastră (DeX, ecran împărțit): aplicația întreabă unde le deschide, apoi le citește ca și cum le-ai fi ales din pagina respectivă. Sunete pentru decodoare, locuri pentru hartă, ADIF, liste de sateliți, canale CHIRP, backup și firmware numai pentru verificare, copia aplicației. Tragerea nu scrie nimic într-un aparat și este refuzată în timpul unei scrieri sau emisii. Neverificat pe DeX real.
- Taste schimbabile: F1 arată comenzile cu Ctrl; atinge una ca să îi pui altă tastă sau adaugă o scurtătură pentru orice modul sau spațiu de lucru. Combinațiile folosite la scris rămân ale câmpurilor de text.
- Panou alăturat pe ferestre late (DeX, tabletă orizontală): deschide un al doilea modul lângă pagina curentă și îl păstrează când schimbi pagina. Disponibile: Stare (conexiuni și stații APRS auzite), Home Assistant, MQTT, terminal serial, consola TCP și căutarea unui indicativ. Lățimea se schimbă trăgând bara dintre ele sau cu săgețile.
- Panou alăturat: APRS, Hartă radio, Mesh și MeshCore Companion. APRS arată harta, stațiile și mesajele primite, fără să se conecteze și fără să emită; o atingere deschide pagina APRS. În panou nodurile mesh nu se conectează singure. Trimiterea unui mesaj MeshCore rămâne la apăsarea ta. Neverificat cu noduri sau stații reale.
- Pachetele APRS decodate de receptorul SDR intră în istoric și cu pagina APRS închisă. Confirmările automate nu s-au schimbat.
- Spațiul de lucru Radio pornește cu APRS lângă SDR; aranjarea păstrată de tine nu se schimbă.
- Panoul alăturat are file: până la patru module rămân deschise, iar cel din spate își păstrează câmpurile și mesajele. O filă se închide cu × și nu oprește conexiunea.
- Ecran complet pe ferestre late: butonul din antet sau F11 ascund meniul, antetul și barele Android. Înapoi, Esc sau F11 revin, cu pagina neschimbată.
- SDR și APRS: când panoul lasă paginii mai puțin de 760 dp, graficul sau harta stă deasupra comenzilor, nu lângă ele.
- Spații de lucru: Radio, Programare, Laborator RF, Casă inteligentă și Diagnostic. Fiecare deschide o pagină și un modul alături; aranjarea ta se poate păstra și reveni la cea inițială. Niciun spațiu nu pornește conexiuni sau emisie. Neverificat pe DeX real.
- Clic dreapta în meniul lateral → „Deschide alături”; Ctrl + D deschide sau închide panoul.

## [0.73.0] — build 79
- Lansare experimentală pentru interfață adaptivă și manager comun de conexiuni. Pachetul Android și preferințele se păstrează. Pagina SDR rămâne organizată ca până acum. [Probele pe aparate reale](docs/PROBE-073.md) rămân deschise.
- Manager comun de conexiuni, primul pas: aplicația ține o singură evidență a aparatelor USB și Bluetooth deschise. Un modul nu mai poate lua un aparat folosit de altul; mesajul spune cine îl folosește. Un aparat care tocmai se închide este așteptat cel mult 1,5 secunde. Neverificat pe aparate reale.
- Home Assistant are sesiune și pagină proprii, în afara `MainActivity.kt`. Câmpurile și filtrul rămân pe loc când sosește un răspuns. Autentificarea OAuth2 se încheie și dacă Android a închis fereastra aplicației cât erai în browser, dar aplicația a rămas în memorie. Neverificat pe un server real.
- Un răspuns întârziat de la Home Assistant nu mai este folosit după ce schimbi adresa, tokenul sau te deconectezi.
- Fold deschis, tabletă mică și ferestre de la 600 dp: cardurile stau pe două coloane, iar pe Acasă încap trei module pe rând. Până acum primeau aranjarea de telefon. Neverificat pe un Fold sau o tabletă reale.
- Tabletă ținută vertical: meniul lateral pornește restrâns la pictograme, iar titlul aplicației nu mai este tăiat. Alegerea ta pentru meniu se ține minte separat pentru ferestre sub și peste 1000 dp.
- Setări → Aspect → „Aranjarea paginilor”: Automat, Telefon, Tabletă sau Fold, Desktop; separat pentru telefon și pentru monitor.
- MQTT și DX Cluster rămân conectate când pleci din pagina lor, ca până acum consola TCP: mesajele, datele meteo și alertele DX vin în continuare cât timp aplicația este deschisă. În fundal, Android le poate opri. Parola MQTT rămâne numai în memorie.
- Înregistrările și fluxul audio din „Stații la distanță” se aud și după ce pleci din pagina lor, cu pauză și oprire din bara playerului. Nu se mai suprapun cu sunetul SDR: pornirea unuia îl oprește pe celălalt.
- Terminalul serial USB rămâne conectat și în alte pagini. Cât timp este conectat, alt modul nu poate folosi același port.
- Consola TCP are pagină proprie în cod; MainActivity.kt nu mai conține conexiunea.
- Rotirea, plierea și redimensionarea ferestrei nu mai închid pagina: rămân câmpurile, selecțiile, conexiunile făcute în ea și operația în curs. Se reface numai antetul și meniul. Neverificat pe Fold sau DeX.
- Corectat: rotirea în timpul unei scrieri de firmware sau a unei imagini pe card închidea pagina și întrerupea scrierea.
- Acasă, SDR și APRS se rearanjează în continuare la rotire; la trecerea pe monitor cu altă densitate se reface orice pagină. Textele scrise se pun la loc când pagina are aceleași câmpuri.
- Player SDR la îndemână din orice pagină: cât timp receptorul lucrează, o bară deasupra meniului arată frecvența, modul și nivelul, cu sunet pornit sau oprit, oprirea recepției și revenirea la SDR. Neverificat pe un receptor real.
- Lista unică a conexiunilor: atinge sigla din antet, din orice pagină. Arată SDR, urmărirea APRS, APRS, nodurile mesh, MQTT, DX Cluster, stația din „Ascultă trecerea”, modemul VARA, SSH, terminalul serial și consola TCP, cu oprire din același loc.
- Reconectare din listă pentru SDR, noduri mesh, MQTT, DX Cluster, stație și consola TCP. Conexiunile APRS și VARA, care pot porni emisia, se repornesc numai din pagina lor, iar emisia permisă din „Ascultă trecerea” se retrage la oprire. Neverificat pe aparate reale.
- Diagnostice și USB Analyzer arată ce modul folosește fiecare aparat.

## [0.72.1] — build 78
- APRS: urmărirea pornită trece singură de pe internet pe stație și înapoi, când schimbi alegerea, fără oprire. Poziția GPS, stațiile și mesajele rămân. Emisia radio se confirmă o singură dată pe sesiune, pentru aceeași stație, cale și interval.
- APRS: la schimbări repetate nu se trimit poziții în plus; calea radio și intervalul se păstrează la întoarcere.
- APRS: în timpul urmăririi, cardul arată calea folosită real. Înainte arăta alegerea din meniu, chiar dacă urmărirea mergea pe internet.
- APRS: „pus în coadă” este înlocuit cu „trimis spre internet” sau „predat stației”, fără confirmare de sosire. Neverificat pe o stație reală.

## [0.72.0] — build 77
- Lansare experimentală pentru stabilitate SDR, APRS, USB și diagnostic. Pachetul Android și preferințele se păstrează. Probele pe echipamente reale rămân deschise.
- SDR, RTL-SDR prin USB: driverul ține 15 transferuri USB în așteptare și un tampon de 2 MiB. Înainte cerea câte un transfer de 4 ms și putea pierde eșantioane între ele, fără să le numere. Datele aruncate din cauza întârzierii aplicației apar acum la „IQ pierdute”.
- SDR, HackRF prin USB: recepția continuă și testul de debit țin până la 1 MiB de cereri USB în așteptare, cu revenire la citirea veche dacă telefonul le refuză. Starea arată golurile raportate de placă. Verificat numai pe USB simulat.
- SDR: APRS, DTMF, ADS-B, OOK și senzorii radio au fire proprii și nu mai întârzie sunetul. Blocurile sărite se numără, iar eroarea unui decodor nu mai oprește recepția. Detectorul ADS-B este de circa trei ori mai rapid pe PC, cu aceleași rezultate în test.
- SDR: starea arată cât din fluxul cerut a sosit de la receptor și, la underrun, cauza probabilă. Vezi [analiza și probele](docs/SDR-USB-072.md). Neverificat pe un receptor real.
- Diagnostice: starea radio a nodurilor MeshCore și Meshtastic (zgomot, SNR, canal ocupat, timp de emisie, pachete stricate sau aruncate, mesaje neconfirmate, ceas), cu recomandări. Aplicația întreabă numai nodul propriu, fără emisie radio.
- SDR: demodularea face aceleași calcule cu mai puțină muncă; sunetul este identic eșantion cu eșantion. Textele de stare se refac de două ori pe secundă, nu de 12 ori.
- SDR: avertizare când semnalul umple convertorul receptorului sau este sub rezoluția lui, cu sfatul potrivit și durata suprasarcinii. Nu vede distorsiunile apărute mai devreme, în amplificatoare.
- RTL-SDR USB: reglare opțională a câștigului după nivelul semnalului, experimentală și oprită implicit. Neprobată pe un receptor real.
- Decodoare: jurnal cu ora UTC, receptorul, frecvența, modul și CRC-ul verificat, după modelul AIS, plus numărul mesajelor pe decodor.
- Diagnostice: recomandări din reguli locale, grafice pentru procesor, consum, temperatură și flux SDR, starea conexiunilor și istoricul ultimelor 100 de sesiuni, cu export JSON. Consumul este estimat pentru întregul telefon.
- Home Assistant: o citire eșuată spune cauza (autentificare, acces refuzat, certificat, DNS, timp depășit), iar Diagnosticele numără entitățile indisponibile.
- USB Analyzer: verificarea, reparația, formatarea, citirea completă și testele de capacitate continuă cu ecranul stins sau din altă pagină, cu progres în notificări. Rezultatul rămâne pe pagină până la următoarea operație. Neverificat pe un disc real.
- USB Analyzer: după o eroare, blocurile mici revin treptat la mărimea inițială, dacă legătura rămâne stabilă.
- APRS prin Bluetooth LE: trackerul așteaptă reapariția stației și se reconectează singur, alternând așteptarea Android cu încercări directe. Pagina APRS arată semnalul stației în dBm. Neverificat pe o stație reală.
- Bluetooth: explicații separate pentru codurile 8, 34, 62 și 147. Corectat codul 22: legătura a fost închisă de telefon, nu de stație. Vezi [analiza](docs/APRS-BLUETOOTH-072.md).
- Diagnostice: timpul de deschidere al conexiunilor TCP folosite de module, încercările nereușite, răspunsul brokerului MQTT și pauzele fluxului RTL-TCP, cu recomandări. Nu se păstrează adrese și nu se trimite trafic suplimentar.
- Consola TCP: test de latență la cerere, cu 8 conexiuni succesive, fără date trimise.
- Documentație: [cercetarea pentru DMR, C4FM, P25 și TETRA](docs/DIGITAL-VOICE-072.md). Niciun decodor nou în această etapă.
- DMR: identitatea și grupul se citesc și în timpul vorbirii, nu numai din antetul sau finalul apelului. Se adaugă slotul transmis de repetor, modul direct TS1/TS2 și numele trimis de stație. Fără voce. Verificat pe semnal sintetic, inclusiv prin demodulatorul FM; neverificat pe o emisiune reală.
- C4FM / Yaesu System Fusion: decodor nou de metadate, live și din captură. Arată indicativele, destinația, repetorul, DG-ID și felul transmisiei, numai cu CRC corect. Fără voce și fără conținutul mesajelor. Verificat pe semnal sintetic; neverificat pe o emisiune reală.
- P25 faza 1: codul rețelei (NAC) și tipul cadrelor, live și din captură. Fără identități și fără voce. Verificat numai pe semnal sintetic.

## [0.71.0] — build 76
- Consolidare experimentală a PR-urilor #54–#65. Pachetul Android și preferințele se păstrează. Validarea fizică rămâne deschisă.
- SDR: FFT pe fir separat, statistici pentru afișările omise, actualizări vizuale mai rare în standby și filtrarea centrului în căutarea radiosondelor.
- APRS: trackerul gestionează reconectarea KISS. Separăm punerea în coadă de finalizarea locală a scrierii și de observarea unei repetări prin radio.
- Ieșire: comenzi distincte pentru trecerea în fundal și oprirea sesiunilor active. Verificăm operațiile protejate la apăsare.
- USB: testul de capacitate este o scriere distructivă anulabilă. Ieșirea completă așteaptă finalizarea scrierilor și ejectării.
- Meteo: termenul Expires are prioritate față de un max-age mai scurt. Pagina afișează expirarea și evită recitirea prognozei la fiecare minut. Retry-After acceptă și date HTTP.
- Development infrastructure: shared AGENTS.md and CLAUDE.md, review process, repository/archive integrity checks, Gradle host test integration and versioned CI APK artifacts with SHA-256 and source provenance. No application behavior or version number changed.
- SDR: limită AudioTrack adaptivă la underrun-uri repetate, cu reducere graduală după stabilizare și estimarea cadrelor rămase.
- DeX: receptorul pentru răspunsul USB este instalat înainte de cerere. Închiderea ferestrei vechi păstrează mesajul ferestrei noi.
- Owner-approved permanent RSA-4096 signing key generated and stored as encrypted environment secrets in GitHub preview-signing, restricted to main. Historical v0.22 certificate retained separately. Future signed APKs use the permanent certificate; initial migration from old APK requires backup and reinstall. Signed releases remain manual and gated by all application checks.
- Diagnostice: măsurători ale procesului, memoriei, bateriei, stării termice, USB și IQ. Export separat TXT și JSON numai cu valorile prestabilite.
- Diagnostice: contoarele zero din testele USB nu mai declanșează alarme false. Erorile din același mesaj rămân vizibile.
- Diagnostic SDR: test USB progresiv opțional pentru RTL-SDR și HackRF, cu debit măsurat pe treaptă și marcarea continuității necunoscute.
- CI: the emulator log is written on the device and copied, with three attempts, after `adb logcat -d` twice ended in the middle of a line. The test checks are unchanged.

- SDR: rezervă PCM reutilizabilă, prioritate audio și măsurarea întârzierilor de producție, coadă și scriere.

- AIS: jurnal cu sursă, acord, mod, ora UTC a blocului IQ și CRC. Validare suplimentară pentru mesajele interpretate, marcaj pentru acord nestandard.

## [0.70.0] — 2026-12-28 (build 75)
- Online receivers, requested by the owner: one button stops and starts, in the card and above the page, without losing the receiver. The card of the open receiver is now above the list, and the last one is remembered. The controls of the full page moved to the top; reload, size and rotation are under "Pagina ▾". Catalogues and the own address are at the end. The page may start the sound without another touch where the station allows it.
- QO-100 without an own antenna: "Ascultă online, fără antenă" opens the BATC and AMSAT-UK receiver at Goonhilly on the chosen frequency, and "Alte receptoare" opens the list with the satellite filter. Checked in a browser on 28.12.2026: the page answered and took the frequency from the address. The DL0FHR page opened too; its reception was not checked.
- USB permission in DeX: Android opens its question without a screen chosen by the application (seen in the AOSP sources), so it cannot be moved from the phone. Every page that asks now says "Răspunde pe telefon" in DeX and offers to ask again. "Ține minte aparatele", off at first, lets Android give the permission by itself for devices ticked once. It covers disks, serial adapters, SDR receivers and boards.
- Not tried on a real phone or in DeX.

## [0.69.0] — 2026-12-28 (build 74)
- USB disks: the owner's stick failed to format with a transfer error. A disturbed transfer is now repeated from the same place, in smaller pieces, after a full reset of the link; before, the first one ended the work. SMART is no longer asked of sticks and cards. If the disk stops for good, the message says at which command, sector and moment. The cause on that stick is not confirmed. While Android asks for the USB permission, the page says so, because in DeX the question can be on the phone screen.
- APRS messages: a message is shown as "ți-a răspuns" when the other station answered without sending ACK, and is no longer repeated. The reply-ack of APRS 1.1 is understood.
- Compass: "Compensează busola" for a disturbed magnetic field. After pointing at the target, the Sun or a typed azimuth, the direction is held by the gyroscope.
- Radio map: "FM analogic" and "Orice digital" next to each digital mode, for any country. For Turkey a second public list (turk-role-exporter) can be downloaded, only at request; its transmit frequency is calculated with the usual shift and marked so.
- Samsung DeX and wide windows: Back and Forward buttons, the path of the page, Alt+arrows, Esc, F1, Page Up/Down, Home/End, right-click menu, hand pointer, window title.
- Language: Romanian or English, in Settings. About 4,150 texts are translated; what is not translated stays Romanian (mainly Meshtastic, phone diagnostics, RF Analyzer, BLE, decoders, SDR knowledge, board guide and Radio Manager). Stored data, logs and transmitted text do not change.

## [0.68.0] — 2026-12-28 (build 73)
- USB Analyzer, requested by the owner: the capacity and free space of a USB disk are shown on its card and in "Stocare" while Android still uses it. The size told by Android is rounded; "Deschide" reads the exact one.
- A disk can be opened, formatted and ejected without going to the Android settings. The application waits for Android to finish writing, then takes only that disk; if this cannot be confirmed, the disk is not touched. The typed confirmation before erasing is unchanged. "Ejectează" writes everything, stops the disk and leaves it invisible until it is plugged in again.
- Limits: Android may announce that the disk was removed unexpectedly and the volume can keep the sign of an incorrect removal, because the official eject is reserved for system applications. Disks with UAS only still need the settings. Not tried with a real disk.

## [0.67.0] — 2026-12-28 (build 72)
- "Verifică o placă" in USB Analyzer, requested by the owner: is a Raspberry Pi, Orange Pi, ESP, Pico or other board still good. Choose the model and follow four steps: USB without a card, meter, a good card with the meaning of the LED flashes, then a test over the network.
- USB: Raspberry Pi, Allwinner, Rockchip, Amlogic, RP2040/RP2350 and STM32 processors are recognised while they wait for a program; the chip is compared with the chosen model. For Allwinner the exact processor is read. A board that does not appear is never called defective.
- ESP32 family and ESP8266: chip, protection, flash size and whether a program exists, then the messages of the first seconds. The owner confirms first, because the test moves DTR and RTS, which can key a radio on the same kind of cable. Flash is not erased or written.
- Network test through SSH with the owner's user and password: supply drops, temperature, card errors, free space, network, Wi-Fi, Bluetooth, HDMI; on request 40 seconds of full load and a test of a part of the free memory. The key of the board must be accepted before the password is sent; the password is not stored. No administrator rights are used and nothing is written on the card.
- "Unde sunt": the locator follows the phone again. A locator typed anywhere used to stop that for good and was shown as "scris de tine"; now the card says "pus manual" and offers "Ia locatorul automat". Where the position is already allowed, this is undone once at the first start. Locators asked by HF and digipeater pages no longer stop it.
- Several places (QTH) with names: added from the card or Settings, recognised automatically, or fixed by hand. The old home place is kept.
- "Repetoare din portabil": repeaters up to 200 km that the terrain lets through, for a handheld, a car or a roof antenna, highest places first. Terrain is downloaded only on request. The repeaters on Vf. Omu can now be found by that name.
- New library: JSch 2.28.10 (BSD and ISC licenses, text included in the application).
- Not tried with a real board; the SSH part was tried with a real OpenSSH server.

## [0.66.0] — 2026-12-28 (build 71)
- "USB diagnostic" became "USB Analyzer", requested by the owner; saved order and favourites follow the new name. For each device: what it is, how sure that is, real link speed, declared power, interfaces and channels, and a warning when a USB 3 device runs at USB 2 speed. Link test and a 60-second test while the cable is moved, history of connections with short interruptions, results kept for comparing cables, report without serial numbers. Listening to a serial port asks first, because opening some cables can move DTR and RTS.
- External storage (stick, SD card, SSD through USB), requested by the owner: size and type, MBR and GPT tables, check of FAT12/16/32 and exFAT, reading tests, SMART where the adapter allows it. With confirmation: repair of the partition table, boot sectors, allocation tables, sizes, broken chains and space maps; FAT32 or exFAT formatting; capacity test for false sticks. The old content of every repaired place is kept on the phone and the last repair can be undone. Erasing asks for a typed word.
- The disk is used only after it was ejected in Android. The SD image writer now detaches the idle system driver in the same way; before, the claim was refused while that driver was attached.
- Limits: physically damaged zones cannot be repaired; NTFS, ext4 and Apple volumes are recognised but not checked or repaired; hubs, keyboards and mice are hidden by Android; real voltage and current need a USB meter. Not tried with a real disk.

## [0.65.0] — 2026-12-28 (build 70)
- New module Meshtastic, requested by the owner: connection by Bluetooth, USB cable or network; messages on channels and to one node with confirmation, node list with battery, sensors and distance, channels, map, position sent once with chosen precision. Connecting only reads; each transmission asks first. History is kept on the phone and can be deleted. Written from the public protocol description, without copied code.
- Meshtastic, complete use without the official application, requested by the owner: all settings of the node and of its modules, name, channels with QR code or link, reactions, replies, resend, route with the signal of each step, questions for position, sensors, neighbours and stored messages, points on the map, favourite and ignored nodes, administration of another node by radio, amateur radio mode, automatic position while the page is open, restart, and the internet bridge (MQTT) through the phone. Every change asks first.
- MeshCore, likewise: rooms and repeaters with password, their state, neighbours, access list, settings and console by radio; route search, measurement and manual route; favourites, rename, share and import of contacts; nodes in direct range; regions; rules for new contacts; who may read the sensors; Bluetooth PIN; GPS; statistics; repeating. Passwords are not stored.
- New page "Mesh": one search that recognises both kinds of node (also on a USB cable), one inbox, one node list and one map. The two separate modules remain.
- Meshtastic can stay connected with the screen off and is looked for again after a restart, with the same switch as MeshCore.
- MeshCore: changing the shared position no longer resets the repeated confirmations; changing the radio values no longer stops repeating. Meshtastic administration answers nobody asked for are ignored.
- Two Meshtastic and two MeshCore nodes connected at the same time, for example on 433 and 868 MHz, requested by the owner. Each has its own messages, settings, consent for transmitting, automatic position and internet bridge. The band is shown at every node, conversation and alert, and the Mesh page can show one node or all.
- Nodes are remembered on the phone ("Nodurile mele"). Those on Bluetooth or network are connected again when the Mesh page opens or at a new search; a node on USB needs the cable and a tap. A node disconnected by the owner stays so until the next search. Each can be set to connect only on request or be forgotten. Addresses are not logged.
- Changed: MeshCore and Meshtastic connections are no longer closed when leaving their page; they end with "Deconectează" or when the application closes. With the screen off they are kept only with the existing background switch.
- Not included, waiting for the owner's decision: private identity key, factory reset, stored passwords. Firmware update of the nodes is not included.
- In "Ascultă trecerea" the voice can come from the microphone of a Bluetooth headset or of the phone and goes to the station through its USB sound card, requested by the owner. The station is keyed only after the sound reaches it and is released before the sound stops. Not possible for the RT-950 Pro or for stations reached through rigctld.
- APRS, requested by the owner: a touch on a track shows whose it is, the position, its time and speed. The station card tells the length and the hours of the track and opens the callsign search. Times are kept from this version on.
- New page "Caută indicativ", requested by the owner: DX cluster and RBN reports from HamQTH without an account; with the owner's own free keys, the HamQTH profile and uploaded contacts and the last position from aprs.fi. Links for the aprs.fi track, QRZ, HamQTH, PSK Reporter and Club Log. Keys are encrypted on the phone. The search sends the callsign to these services, which the page says.
- Drones, requested by the owner: a status bar tells whether the search runs, and two cards explain the kinds of drones and the official alerts. Military drones cannot be detected by a phone and are not shown.
- Radio map, requested by the owner: the download of the world repeater list is offered at the top, distances up to 2000 km and a filter for the Black Sea. RepeaterBook does not allow its list to be copied without approval, so it is a link.
- Settings, requested by the owner: accessibility (high contrast, bold text, text up to 175%, left-handed layout, side menu on the right) and power use (economy, balanced, performance), which changes the refresh of graphs and cards, the drone search and the tracker's GPS interval.
- DeX, requested by the owner: right click or long press in the side menu moves modules and groups or the menu itself; right click on the page opens general commands.
- The button that copies the whole log is the first on the log page, requested by the owner.
- Checked with simulated nodes, tests and simulated screens only. No real Meshtastic or MeshCore node, headset or station was tried.

## [0.64.0] — 2026-12-28 (build 69)
- Whole-pass recording, requested by the owner: in "Ascultă trecerea" the sound is written to a WAV file from the moment the satellite rises until it sets, also with the page closed. The SDR page has a recording without time limit. A file cut by a stopped application is repaired when the list is opened.
- SSTV caught, decoded and saved automatically while the receiver runs, also with the screen off; optionally with its sound. Pictures can also be searched for in a saved recording. Results of Receptoare / Decodoare are saved by themselves; this can be turned off.
- New page "Înregistrări și spațiu", opened from Settings, SDR and "Ascultă trecerea", requested by the owner: recordings, pictures and texts can be played, seen, copied to the phone and deleted; space taken by maps, terrain, forecasts, lists, APRS history, measurements and log, each with its own delete button and a question first. Recordings stop at a chosen limit (2 GB at first). Nothing is deleted automatically. The QSO log, EmComm and MeshCore data are only shown.
- Satellites with high orbits: passes, pointing, Doppler and alerts now work for them (SDP4, ported from the Python library sgp4, MIT licence included). Ten satellites compared with that library: largest difference 1 m.
- Checked with tests, generated SSTV pictures and simulated screens only. No real pass or on-air picture was tried.

## [0.63.0] — 2026-12-28 (build 68)
- New page "Ascultă trecerea", opened from Sateliți, requested by the owner: SDR receiver with Doppler correction, large pointing advice (turn, raise), compass, signal level, time left and, before the pass, the place where the satellite appears. At the end a short report tells how well the antenna followed the satellite and where the signal was strongest.
- Doppler correction for stations, requested by the owner: Yaesu FT-991/991A, FT-817/818/857/897, FT-847, Icom IC-705 and IC-7100 by USB, Radtel RT-950 Pro with Ferrite by Bluetooth, and other models through Hamlib rigctld on a computer. The settings found in the station are put back when it is disconnected.
- Transmission from the application on that page, requested by the owner: off by default, allowed with a confirmation at each connection, only while the button is held, only with the satellite above the horizon, at most 3 minutes. The button can also be volume +, a Bluetooth camera remote (held) or the headset button (press to start, press to stop; needs the SDR receiver running). The voice goes through the microphone of the station, not through the headset.
- Compass calibration on the mount: with the antenna pointed at the Sun or, in the laboratory, at a known place. The page warns when the magnetic field has changed since.
- Log for mesh radios, requested by the owner: MeshCore messages received (direct or channel, hops, SNR, size, delay), confirmed or not and in how long, contacts, channels, battery and clock of the node; Meshtastic and MeshCore devices heard in a Bluetooth scan. Without texts, names, keys or positions.
- Checked with simulated stations, tests and simulated screens only. No station, antenna or real pass was tried. There is no Meshtastic module yet.

## [0.62.0] — 2026-12-28 (build 67)
- Log made to explain a function that does not work, requested by the owner. The report lists the newest events first, so a pasted text that gets cut loses the old ones.
- New in the log: buttons pressed (without callsigns and locators, and never in MeshCore), every new message of the SDR page, the receiver chosen and used at each start, and the USB devices seen by the phone. The phone check has a USB line.
- "Niciun receptor conectat" and similar messages count as problems. Before, they were shown on the screen only.
- A reception that runs without data, too slowly, with losses or with the media volume at zero is noted as a problem.
- Checked with tests and simulated screens only. Faults inside a silent part of the application or of Android can still leave no trace.

## [0.61.0] — 2026-12-27 (build 66)
- Home and road: a home locator (six or eight characters, typed or taken with "Aici este acasă") is used near home, and the phone is followed elsewhere. Modes Automat, Acasă and Pe drum on the home page and in Settings. Leaving home needs a little more distance than arriving, so the locator does not swing at the edge.
- "Unde sunt" card on the home page: locator, nearest town, altitude, sunrise and sunset, nearest repeater. Altitude is above sea level on Android 14 or newer; on older phones it is the GPS height and is marked so.
- "Repetoare aproape de tine" at the top of the amateur radio tools: the five nearest with shift, distance, direction and tone when known. The list follows the position; the ANCOM list covers only Romania and does not publish tones.
- With the application on the screen, a new position is requested every 5 minutes, or every minute while moving; before, one up to 10 minutes old was accepted.
- Checked with tests and simulated screens only.

## [0.60.0] — 2026-12-27 (build 65)
- One question at the first start for the position of the phone, requested by the owner. It names the services that receive something (MET Norway: coordinates rounded to about 1 km; WSPR.live and PSK Reporter: the four-character square) and replaces their separate questions. Refusing keeps the earlier behaviour. APRS position is still published only at the user's command.
- The station locator follows the phone in the whole application, not only in Satellites; a locator written by hand switches this off. State and buttons in Settings. After this update a locator written earlier follows the phone again if the option in Satellites was on.
- New permission ACCESS_BACKGROUND_LOCATION, requested by the owner and asked separately. With the application closed the position is read about every 30 minutes, only when the background forecast, weather warnings, satellite alerts or propagation alerts need it.
- Forecast refreshed in the background about every 30 minutes, requested by the owner: at the position of the phone when allowed all the time, otherwise at the last known place. With an older agreement it is started with one button in Meteo. It can be stopped there. Android may delay it, and MET data are not requested again before the time given by the server.
- Meteo card on the home page shows the time of the last update, appears at once from the stored forecast, and no longer presents a forecast older than three hours as present weather.
- Log: agreement, position search, download result and background checks of the forecast, without coordinates or place. Before, a forecast that did not arrive left no trace.
- Failed downloads name a plain cause (no internet, slow server, wrong date of the phone, server answer).
- Fixed: "Folosește-l și la Meteo" in Settings had no effect while the forecast followed the phone.
- Checked with tests and simulated screens only, also with a simulated phone in New York.

## [0.59.0] — 2026-12-27 (build 64)
- APRS through the receiver: fourth way in "Cum folosesc APRS". An RTL-SDR or HackRF connected by USB listens on 144.800 MHz and the packets appear in the APRS map, stations and messages, also with the screen off.
- APRS transmission with HackRF or PortaPack (in HackRF mode): position, message or answer opens the transmit page with the packet ready. Nothing is transmitted until the owner confirms and starts it.
- APRS decoder tries three balances between the two tones, so packets weakened by the audio filter of a receiver are recognised.
- SDR page: bands and memories first, five pages instead of six, volume and squelch first in "Sunet", received results first in "Decodoare". The message line no longer covers the spectrum.
- On short screens the SDR settings give more room to the spectrum, which the new message line had made too small in the emulator test.
- Waterfall smaller by default (32%); its height can be changed by dragging the scale or from "Mai multe", and is kept.
- Country of the callsign in FT8, FT4, WSPR and CW lists, live propagation, callsign search and APRS stations. Compared with the DXCC list and with cty.dat, which are not bundled. Some islands share a prefix and are shown together.
- HackRF: when the phone refuses a large USB transfer, smaller ones are tried and the size is remembered; the diagnostic waits and tries again. The cause seen in the owner's log is assumed, not proven.
- HackRF range scan draws one complete row per pass; before, the waterfall showed partial windows.
- After a radiosonde search that finds nothing, the receiver returns to the previous frequency and mode.
- AIS ships without a position are no longer noted as problems.
- Checked with tests and simulated screens only; not tried on a real receiver or on the air.

## [0.58.0] — 2026-12-27 (build 63)
- Repeaters with an authorisation expired in the ANCOM list are shown by default, marked "autorizație expirată în listă"; before, 78 of 217 were hidden, among them working ones reported by the owner.
- Nearest town, county and neighbouring towns for every repeater and beacon, calculated from the rounded position (GeoNames, CC BY 4.0). Search by town, county, network, call sign or frequency, with or without Romanian letters and with several words.
- The list no longer starts with only the 2 m band; when the filters hide what was typed, it is looked for without them.
- Tones given by the owner: 103.5 Hz (YO3KRL-2, Agigea) and 173.8 Hz (YO3KRL-1, Constanța), with their source. The RoLink network is marked for the entries whose holder in the ANCOM list is the RoLink association.
- "Corectează" in the repeater list opens the correction on the radio map, which also has "Cum este acum" (works, stopped, unknown). Corrections stay on the phone, survive updates and now apply to the list, the compass and the callsign search.
- RoLink Live: last ten transmissions, fixed nodes, node map and rolink.network, shown as web pages. Nothing is copied from them; the fixed nodes page asks not to be read automatically.
- RoLink nodes in the repeater list: the public frequency table of rolink.network (place, frequency, shift, tone) is downloaded only at the owner's touch, kept on the phone and searched together with the ANCOM list. It is not bundled and the names of the people responsible are not stored.
- A renewed authorisation no longer appears twice in the list.
- Checked with tests and simulated screens only.

## [0.57.0] — 2026-12-27 (build 62)
- QO-100 in the compass of the Antenna & Propagation Lab: listed first under "Sateliți" and found by typing "QO-100", "q100" or "Es'hail". Azimuth and elevation are calculated from the fixed position, without orbital elements.
- "Îndreaptă antena" button on the QO-100 page. Without a known place the same button asks for the position of the phone; before, that page asked for a locator but the field was hidden.
- The QO-100 page also shows the azimuth for an ordinary magnetic compass, and a note about offset dishes appears in the compass.
- The general search finds the satellite page by "q100".
- Checked with tests and simulated screens only.

## [0.56.0] — 2026-12-27 (build 61)
- Propagation alerts in "Propagare live", off until the owner starts them and working also while the application is closed.
- Watched callsigns: up to 20, a star means any continuation, portable forms are recognised. Announced only after two reports that agree, at most once in six hours on the same band. The list is compared on the phone and never sent.
- While a DX Cluster node is connected and the page is open, its announcements of the last half hour are compared with the same list.
- Unusual distances on chosen bands (6 m, 4 m, 2 m, 70 cm, 23 cm), from stations within 400 km of the user.
- Two new kinds in the alert settings, each off, silent or with sound; the silent night hours apply to them too.
- The check runs about every 15 minutes, the shortest period Android allows; Android may delay it. For the high bands only the 20 by 10 degree field is sent and the answer is small.
- The last alert stays visible on the page, because a second check right after it finds nothing new.
- Withdrawing the PSK Reporter consent stops the alerts as well. No new permission.
- Checked with tests and simulated screens only.

## [0.55.0] — 2026-12-27 (build 60)
- New module "Propagare live" (live propagation), also reachable from the HF page. "Zona mea" shows which distant stations are heard around the user and which hear the area, from PSK Reporter: bands with the number of stations, the farthest one, a map with great-circle lines coloured by band, filters by band and direction, and a card with distance, azimuth, frequency and the last time.
- A station seen in a single report is marked, listed last and never called the farthest one, because it can be a wrong decode.
- Unusual distances on 6 m, 4 m, 2 m, 70 cm and 23 cm are pointed out as possible sporadic E or tropospheric; meteor scatter and Moon modes are named as such. A line compares the reports with the general day and night rule.
- "Semnalul meu": who heard the owner's callsign in the last 6 hours, only at its button.
- "DX Cluster": announcements of a node chosen by the owner, optionally with the automatic ones of the Reverse Beacon Network. The client logs in with the callsign and only reads; it cannot send announcements or passwords.
- From a station: listen with the right dial frequency and decoder, turn the antenna, look up the callsign.
- Privacy: PSK Reporter gets the 2 by 1 degree square only after consent, and at most one request in five minutes, as its operator asks. The callsign goes out only at the "own signal" and "connect" buttons.
- Checked with a real PSK Reporter answer, a local test node, tests and simulated screens. No public DX Cluster node was tried.

## [0.54.0] — 2026-12-27 (build 59)
- New module "Hartă radio" (radio map). One map and one list, nearest first, for the ANCOM repeaters and beacons, heard APRS stations, MeshCore contacts, web receivers already loaded in SDR Online and the owner's own places. Filters by kind, distance, band, mode and text; a text that is not found nearby is looked for everywhere; distance circles, direct line and the antenna lobe towards the chosen place.
- From a place: listen, save in the SDR memories, open the web receiver, turn the antenna, look at the terrain on the way, correct. A long press on the map adds a place or points the antenna there.
- Own places and corrections stay on the phone. Import and export as CSV, JSON, KML and GPX, with a preview before importing. XML files with DOCTYPE or entities are refused.
- Optional world list of about 25,000 repeaters from hearham.com, downloaded only after its own button. The site shows no licence for the data, so the list is not bundled; entries that match the ANCOM list only add the tone and the network to it.
- A renewed authorisation no longer appears twice on the radio map; the newest one is used.
- New calculators: Yagi with 3 to 8 elements, J-pole, Slim Jim, end-fed half wave, axial helix, parabolic dish, cable loss with SWR, ERP and EIRP, gain from beam width. Yagi, J-pole, Slim Jim and helix values come from NEC2 simulation in free space. Cable loss is fitted to data sheet values within about 6 % at VHF and UHF and about 10 % near 10 MHz and 3 GHz.
- Antenna & Propagation Lab: the destination can be chosen on the map, and own places are found by its search.
- Checked with tests and simulated screens only; no antenna was built from these dimensions.

## [0.53.0] — 2026-12-27 (build 58)
- New module "Antenna & Propagation Lab", first part. It never transmits.
- Radio compass: true and magnetic azimuth, elevation and polarisation from the phone's sensors, with words, optional voice and optional vibration that say which way to turn. Other mounting positions, offsets and a calibration on a known place. Warning when metal or a magnet disturbs the compass.
- One search field for the destination: town, repeater, heard APRS station, locator, coordinates or satellite; an address is looked up online only after its own button. Destinations can be saved.
- Path: terrain profile up to 500 km with the curve of the Earth, first Fresnel zone, free-space loss, diffraction (ITU-R P.526, Bullington), estimated level and the extra height needed. Marked as calculated, not measured. Elevation tiles come from the public Terrain Tiles archive only when the owner asks, and stay on the phone (at most 80 MB).
- Antenna pattern: relative reception pattern from the SDR level while the antenna turns, with peak, -3 dB width, front to back and second lobe; saving, comparison and CSV export. It refuses to measure with automatic gain.
- HackRF transmit page in the simple style: what to send, on which frequency, how much power. All checks before transmitting are unchanged.
- New normal permission: vibration, used only when the owner ticks it.
- Checked with tests and simulated screens only.

## [0.52.0] — 2026-12-26 (build 57)
- New HF and propagation page. The answer is at the top: the band that works now, from real WSPR reports around the user. Without consent or data it shows the general day and night rule and says that it is not a measurement.
- Choose the band, then what to hear: voice, Morse, FT8, FT4, WSPR, SSTV, beacons or the emergency frequency. One button at the bottom tunes the receiver and, for Morse and digital signals, opens the SDR page with the decoder already on.
- World map with day, night and the grey line from the map stored in the application; the other station is optional.
- The locator can be taken from the position of the phone, on request.
- Beacons, the NOAA bulletin and receiver advice are folded cards. The bulletin is still downloaded only on request; solar flux, K and A are shown as values with a plain explanation.
- Voice and Morse frequencies follow the IARU Region 1 centres of activity (2016 edition, from a public transcript); those on 6 m are indicative.
- Checked with tests and simulated screens only.

## [0.51.0] — 2026-12-26 (build 56)
- New satellite page. It shows one satellite: when it comes or how long it stays, how good the pass is, and a sky chart with the path, the direction of flight and the satellite itself, with the antenna direction in words.
- One button at the bottom tunes the SDR receiver and starts the Doppler correction. Opening the page no longer changes the correction of a receiver tuned to something else.
- "Schimbă" lists nine known satellites with their next pass, soonest first; the others are behind a search. FM repeaters come with uplink and CTCSS tone, checked against the current AMSAT lists and SatNOGS.
- World map with the satellite, the area that hears it and its path for 100 minutes, from the map stored in the application.
- Passes are rows; touching one draws it on the sky chart. A pass already in progress is listed with its real start.
- Without a position the page asks for it with one button. Alerts, position and the satellite list are folded cards.
- QO-100 has its own view, calculates while typing and has buttons for the beacons and the emergency frequency.
- Fixed: opened from a pass notification, the page kept the frequency of the satellite used before.
- Fixed: the elevation could not be calculated for a satellite exactly overhead, because of rounding.
- Weather follows the position of the phone while the application is open, anywhere in the world. The built-in Săcele / Constanța place is gone; another place is chosen from the towns of the stored map or typed. The phone's position is used only after a separate agreement and is rounded to about 1 km.
- APRS code: filled in from the callsign after the owner confirms that it is theirs, and remembered encrypted. The code of one callsign no longer follows another. The internet area is around the phone instead of a fixed region.
- SDR diagnosis: multiples of the stick's 28.8 MHz oscillator are no longer taken for reception, and a missing FM station leads to "check the antenna". The report names the frequency of each peak.
- Log: received APRS packets and their positions are left out, and "Indisponibil" as a value is no longer listed as a problem.
- Weather and remote stations name the field that is wrong and what is expected. "Alege locul" works while a forecast is loading.
- Checked with tests and simulated screens only.

## [0.50.0] — 2026-12-26 (build 55)
- New Receptoare / Decodoare page. The twelve signals are a list with icons, grouped, each with a plain description and how it sounds, instead of a drop-down of abbreviations.
- One button listens and then decodes by itself; pressing it again stops early and decodes what was heard. It stays at the bottom of the screen with progress, source and level. An imported file is also decoded at once.
- The result opens at the top: image with save, or text with copy. When nothing is found, the page says what the recording shows (too quiet, distorted, too short) and what usually helps.
- "Decodează din nou" uses the same recording after changing the signal or the settings.
- Buttons tune the SDR receiver of the app to usual frequencies for a signal. A receiver that is already running is proposed as the source.
- Corrections, tones and speeds are under "Reglaje", shown only for signals that have them. The chosen signal is remembered.
- Checked with tests and simulated screens only.

## [0.49.0] — 2026-12-26 (build 54)
- New home page: date, local time and UTC, the weather across the page, and eight large modules with their live line instead of a description. The remaining modules open from one card. On a simulated phone the page went from 4157 to 1586 dp.
- The user's order, dragging and "Aranjează" are kept; the first eight modules are the large ones. The weather has a fixed place above them.
- A row at the top shows a running SDR receiver, APRS tracker or MeshCore connection; the receiver can be stopped from it.
- The Radio and Instrumente menus are lists grouped by purpose, with distinct icons. Rețea and IoT use the same rows.
- The session status and the official RoLink page can be folded, and the choice is remembered.
- Checked with tests and simulated screens only.
- Build: the Kotlin compiler has 3 GB; with 1.5 GB the GitHub build of both variants ran out of memory.

## [0.48.0] — 2026-12-26 (build 53)
- New APRS page with five tabs: map, stations, messages, contacts and settings. It opens on the map, which reaches both edges of the screen; on DeX and in landscape the map stays beside the lists. All earlier functions are kept, the rare ones under "Avansat".
- One button starts and stops the background tracker. When it starts, the user chooses between sending the position and listening only. The passcode is asked for only when it is needed.
- "Trimite acum" and the message button make the missing connection, then continue by themselves up to the confirmation. Radio transmission is still confirmed every time.
- Touching a station opens a card under the map: distance and direction, speed or temperature, internet or radio, and buttons to write, follow and see its track.
- Messages are conversations, with the state of each message, a character counter and an unread counter. An unconfirmed message is sent again by touching it. Letters with marks are replaced, because APRS carries plain ASCII.
- A message repeated by its sender is no longer treated as a new one.
- Settings show the way APRS is used, then rows with their current value. Streets on the map can be turned off again.
- Course and speed are read from uncompressed positions; they were missing before.
- Checked with tests and simulated screens only; not yet with a radio or on the owner's phone.

## [0.47.1] — 2026-12-26 (build 52)
- Fixed: HackRF received almost nothing after an update or restart. The gain chosen by hand was not remembered and returned to 16 + 20 dB, which leaves ordinary stations under the last bit of its converter.
- HackRF gain is now automatic (LNA and VGA) and can be switched to manual at "Sensibilitate". Manual values are remembered.
- The input amplifier of HackRF (about 11 dB) can be switched on for weak signals, after a warning. It is off at every start of the app; more than -5 dBm can damage the input.
- The SDR diagnostics sets the gain separately for each tested band.
- "Sari la cel mai puternic semnal" on the listening tab. A low manual gain is explained in the status line.
- The log records the gain used and the reason for each reconnection.
- Checked with simulated signals only.

## [0.47.0] — 2026-12-26 (build 51)
- New SDR screen: the graph fills the page from edge to edge, with the frequency, one start/stop button, mode, bands and sound always under it. Settings are in six tabs; touching the open tab gives the whole screen to the graph. On DeX and in landscape the settings stay beside the graph. All earlier functions are kept.
- One button starts the receiver that is plugged in (HackRF or RTL-SDR); another source can be chosen. The sample rate is corrected by itself when the receiver cannot use it.
- Changing the frequency, band, mode, gain or decoder no longer restarts the receiver. The graph can be dragged from band to band, and the waterfall slides along instead of being erased. Before, every move outside the band closed the receiver and opened it again.
- The usual mode is chosen on entering a band (FM broadcast, air band, 2 m, 70 cm, short waves and others), and the button "Benzi" jumps to them. A touch lands on the nearest channel. Both can be turned off.
- Graph: shaded part that is heard, automatic colours and scale, twice finer lines, 12 pictures a second, round frequency marks. The fixed line in the middle of a HackRF band is hidden on the picture only.
- Signal bar with the squelch threshold, "Reglează acum" for the squelch, sliders for the gain, and one plain sentence that says why nothing is heard. The technical values are in a folded card.
- Presets for APRS, aircraft, ships and sensors start reception in one tap, with the results under them. FT8, WSPR, CW and radiosonde pages tune the receiver without leaving the page.
- The RTL-SDR native library was rebuilt for live tuning and gain.
- MeshCore: a lost first command after connecting is asked again twice. A Wi-Fi name hidden by a missing permission is no longer written to the log as a problem. The SDR diagnostics log line names the findings to check.
- Fixed: the signed app was still named "Radio & IoT 0.13 Test" on the phone and in the installer. It is now "Radio & IoT".
- Checked with simulated receivers only; not yet on the owner's HackRF and RTL-SDR.

## [0.46.0] — 2026-12-26 (build 50)
- Every map now opens on a built-in base map: coast, borders, counties, rivers, main roads and towns, detailed for Europe. It needs no internet and no consent. Data: Natural Earth, public domain. OpenStreetMap streets come over it when allowed.
- Maps: missing details are asked again by themselves after 4, 15 and 60 seconds, a coarser tile fills the gap meanwhile, and the reason is shown and written to the log. Before, a failed tile returned only after the map was moved. A new button enlarges the map in its card.
- All cards can be folded by touching the title, and one button folds or opens the whole page. The state is remembered for each page.
- Antenna lengths: delta loop, quad, inverted V and 5/8 wave, with height and matching. The conductor is chosen from a list, or the factor is typed in. Metal hardly changes the length; insulation does.
- Conversions: power and level with S units, frequency and wavelength, decibels, antenna gain, SWR, lengths, AWG, speed, temperature, pressure.
- APRS: shortcuts to map, stations, messages and callsign book under the title; the recipient shows whether it was heard recently.
- Callsign search, from APRS and from the search button of the app: APRS, RoLink, the QSO log and the ANCOM list; WSPR reports only on request. A callsign can be kept in the book and followed, with at most one alert per half hour. Followed callsigns are added to the APRS server filter.

## [0.45.0] — 2026-12-26 (build 49)
- New page "Diagnostic SDR": recognises a receiver or TV tuner connected by USB, tells what it can receive and what is worth improving. 44 RTL2832U sticks, HackRF, Airspy, SDRplay, LimeSDR, bladeRF, PlutoSDR, USRP, FUNcube, HydraSDR; TV sticks with other chips are explained too. A model or chip can also be chosen by hand.
- Plugging in a known receiver while the app is open shows what it is and offers the test, on any page.
- Old sticks: the known tuner of 35 models is compared with the measured one, because the same model was sold with different chips. TV tuners that the RTL-SDR driver cannot use (TUA9001, MT2266, MT2063, MAX3543, MxL5007T, TDA18272) are named. Mirics sticks such as Hauppauge WinTV 133559 LF are recognised as SDR capable.
- RTL-SDR test: tuner type, EEPROM read twice with a 256-byte backup, PLL lock from 25 to 1750 MHz (2200 MHz for the E4000) and again when warm, lost USB data, gain control, reception on FM and the usual bands. Not every tuner reports its lock; this is stated.
- HackRF test: board, firmware compared with the official version, stored self-test, USB stream with the board's own shortfall counter, reception from 7 MHz to 2.44 GHz. The newest version is asked from GitHub only on request.
- The tests only receive: no EEPROM or firmware write, antenna power stays off. Levels are relative (dBFS). Report as text; the serial number is shortened. Not yet tried on real receivers.
- RTL-SDR reception now accepts the older tuners E4000, FC0012, FC0013, FC2580 and R828D sticks other than Blog V4; they were refused before. The native library was rebuilt.
- Fixed: every stick with an R820T was shown as "V3". The tuner and the name stored in the stick are shown instead.
- Fixed: saving the mobile signal report as PDF did not work in 0.44.0, because the code scanner used the same request number.

## [0.44.0] — 2026-12-25 (build 48)
- New page "Coduri QR": reads QR, Data Matrix, Aztec, EAN, UPC, Code 128 and Code 39 with the camera or from a picture, and creates QR codes for text, Wi-Fi and MeshCore. Works without internet and without Google Play services.
- New permission: camera, approved by the owner. It is asked at the first scan; reading from a picture works without it. Frames are neither stored nor sent.
- MeshCore: share your node, a contact or a channel as a QR code, and add scanned ones to the node after confirmation. The format is the official one, https://github.com/meshcore-dev/MeshCore/blob/main/docs/qr_codes.md. The optional region of a channel is shown but not applied.
- Inventory: "Scanează eticheta" fills a new device from its label; a MAC address on the label is recognised.
- Links show their real host before opening. Two-step sign-in codes are recognised, not shown and not stored.
- Library: ZXing core 3.5.3 (Apache-2.0).

## [0.43.0] — 2026-12-25 (build 47)
- Repeaters: list or map with the same filters. Stations at one place share a marker; touching it opens the station, with listening in SDR. Positions are rounded to about 1 km.
- Radiosondes: Meteomodem M10, M10+, M20 and Graw DFM-06/09/17 are decoded next to RS41, and the type is recognised automatically. DFM has no complete checksum, so two consistent seconds are required before a position is shown.
- Radiosondes: landing estimate during descent, from the fall speed and the wind measured by the sonde itself. It assumes terrain at 200 m and can be wrong by several kilometres.
- Radiosondes: track export as GPX with altitude, time and the estimated landing place.
- Frame layouts from https://github.com/rs1729/RS; the decoders were written for this application, no code or recordings were copied.

## [0.42.0] — 2026-12-25 (build 46)
- Morse (CW): new decoder that finds the tone and the speed by itself, live from the SDR and from the microphone or a file. Tone and speed can still be typed in for weak signals. It follows one station, the strongest.
- Radiosondes: Vaisala RS41 decoder (position, altitude, speeds, temperature, battery) with error correction, a new "Radiosonde" page with map and track, and a search through 400–406 MHz. Other radiosonde types are not decoded; humidity and pressure are not calculated.
- FT8/FT4: several decoding passes with subtraction of the stations already decoded, signal report in dB, and callsigns restored from their hash. The native library was rebuilt.
- New page "FT8, WSPR și CW": stations heard with signal, distance and direction, sorting, CQ filter, and band presets. Presets never start reception.
- SDR: an incompatible live decoder is switched off with a message instead of blocking the start of reception.
- Fixed: the last row of buttons was hidden when it was not full, on every page that uses the shared button grid.
- RS41 frame layout from https://github.com/bazjo/RS41_Decoding and https://github.com/rs1729/RS; the decoder was written for this application, no code or recordings were copied.

## [0.41.0] — 2026-12-25 (build 45)
- Weather sensors by radio: native decoder for common 433.92 and 868.3 MHz sensors (Ecowitt / Fine Offset / Misol, WH1080, Bresser 3CH, 5-in-1 and 6-in-1, Oregon Scientific 2.1/3, LaCrosse TX141, inFactory, Prologue, Nexus, Rubicson) from HackRF or RTL-SDR. Receive only.
- Each message says whether its checksum was correct. Sensors without a strong checksum are marked, because a wrong reading is possible.
- Neighbours' sensors are heard too: a radio sensor enters the weather readings only after "Este al meu".
- Home Assistant in Meteo: friendly names, the conditions of weather.* entities, and a list to choose which sensors appear. Without a choice every sensor appears, as before.
- SDR: presets for sensors on 433.92 and 868.3 MHz replace "OOK 433.92"; the receiver is tuned beside the wanted channel to avoid its own spike in the middle. The generic 24-bit OOK decoder is unchanged.
- The decoder was written for this application from protocol descriptions of the rtl_433 project (https://github.com/merbanan/rtl_433); no code or recordings were copied.

## [0.40.0] — 2026-12-25 (build 44)
- Mobile network: the title shows the SIM operator, with the operator announced by the cell on its own line. Sharing between operators is described as likely, because Android does not confirm it.
- SDR: switching between spectrum and audio modes no longer stops reception; saved memories appear on the graph and move the band when needed; the received CTCSS tone is shown and the loudspeaker can be limited to one tone.
- MeshCore: optional background connection with a permanent notification, reconnection and message alerts while the screen is off. Off by default.
- APRS: the tracker can use the internet and the radio at the same time, each side with its own retries. Radio transmission still needs its confirmation.
- APRS: the passcode can be kept on the phone, encrypted with the Android Keystore, only when ticked. It is tied to the callsign and left out of backups and logs.
- APRS: reception reports for the ISS radios, read from AMSAT with their age. They are not the official ARISS status, which stays one button away.
- Amateur tools: 236 repeaters and beacons from the ANCOM list dated 2026-12-21, by distance, band, type or search, with expired authorisations hidden at first; IARU Region 1 band plan from 160 m to 70 cm; CTCSS table.
- The repeater list leaves out licence holders and rounds positions to about 1 km. It contains no CTCSS tones and does not show whether a station is on the air.

## [0.39.0] — 2026-12-24 (build 43)
- "Raport hardware" in Diagnostic telefon: a read-only, shareable list of the phone's interfaces: built-in radio application, internal serial ports, audio, Wi-Fi, Bluetooth, NFC, GPS, sensors, cameras and USB. No root and no new permission.
- For the Blackview XPLORE 1 it checks the package and ports documented by the XPLORE-Open-Radio project. Ports are not opened, system files are not written and nothing is transmitted.
- Serial numbers, IMEI, accounts and complete MAC addresses are left out.

## [0.38.0] — 2026-12-24 (build 42)
- APRS: radio search by name with likely radios first; up to three connection attempts; link steps and reasons in the beta log. Data for the RT-950 Pro is written without response, 20 bytes at a time with a pause, as the Ferrite tools do.
- APRS: "Trimite beacon acum" on the first card. It says exactly what is missing, offers to solve it, then shows callsign, position and path before a single confirmation. Radio transmission still needs that confirmation in each session.
- APRS: path chosen from a list with explanations, or written by the user. The route follows the choice phone / radio instead of returning to the internet. The passcode stays in memory until the application closes and is not stored.
- APRS: a network TNC no longer defaults to a local address; a refused connection is explained.
- SDR: the band moves by dragging the graph, with buttons (one band or 10 MHz) or by entering any frequency while receiving; the receiver restarts around the new centre. Not available with the external RTL driver.
- Settings: sections for station, radio, appearance, alerts, permissions and backup. Callsign, SSID, locator, PPM corrections and APRS path are entered once and shared by the modules.
- Notes: a button in the header of every page; each note or problem can be deleted separately.
- "Închide" on the home page (in the header on wide screens) and in Settings ends the application completely: SDR, APRS tracker, connections and process. It asks first, warns about a transmission or write in progress, and says that weather and satellite alerts stay scheduled.
- Fixed: the 2.4 GHz measurement stopped at the first rejected USB transfer; it now resumes, up to three restarts in a row.
- Fixed: blocked internet is no longer logged while the application is in the background; the external SDR driver message names the working alternatives.

## [0.37.0] — 2026-12-24 (build 41)
- Bluetooth page: Bluetooth Classic discovery beside BLE, with the announced class (headset, phone, keyboard…), and "Classic", "BLE" or both on every row.
- "Ale mele": devices paired with this phone, marked connected, near, not answering or not checked. The check runs only on request, one device at a time; a radio link is the proof, not the cached service list.
- Drones: Remote ID over Bluetooth and Wi-Fi beacons, with identifier, type, position, height, speed, pilot or take-off position, distance and map.
- NFC, read only: card family, text, links, tag capacity. Links open after confirmation; the password of a stored Wi-Fi network is not shown. New permission: NFC.
- 2.4 GHz occupancy with HackRF (receive only): airtime per MHz, Wi-Fi channel areas, BLE advertising channels, narrow and wide signals.
- GPS page: hint of possible jamming from a sudden drop of satellite signal and receiver gain, only while the page is open.
- The RF Analyzer has six pages. No new scan was tried on real hardware.

## [0.36.1] — 2026-12-24 (build 40)
- Beta log: problems of the installed version are grouped at the top of the log screen, with their number and time; events and technical errors stay below.
- After each start the log explains how the earlier process ended, as reported by Android 11+: crash, native crash, not responding, lack of memory, closed by the user, update.
- A screen frozen for more than two seconds is noted with the place in the code; slow screens, foreground/background changes, internet changes, permission answers and low memory are noted too.
- Failure messages shown on the screen or as a toast are noted automatically, except in MeshCore, where conversations may be shown and only connection states are logged.
- MeshCore: connection steps, time to answer, model and firmware, Bluetooth codes, commands without an answer. No node names, keys, messages or positions.
- Online SDR and RoLink pages: page, server and certificate errors, load time, page script errors. SDR: measured flow after 8 seconds and every five minutes, and the media volume.
- Phone check (internet, storage, battery, notifications, location, Bluetooth, microphone, volume, WebView); it contacts nobody.
- "Semnalează o problemă" puts the owner's words in the log; the report is shared, copied or saved only by the owner.
- Positions, MAC, IP and e-mail addresses are shortened in the log, besides credentials.
- Fixed: a web receiver page stopped by Android for lack of memory no longer closes the whole application.
- The application is marked BETA under its name.

## [0.36.0] — 2026-12-23 (build 39)
- APRS map: round button that centres on you, at once on the known position and again when the GPS gives a new one. It does not change the coordinates of a fixed station.
- APRS text in UTF-8 is read correctly ("°" no longer appears as "Â°"); packet bytes stay unchanged for the iGate.
- APRS station sheet: temperature, wind with direction, gusts, pressure, humidity and rain in plain words; altitude, announced frequency, distance; the raw packet under "Detalii tehnice". Weather objects near an airport carry its name (OurAirports, public domain; Romania plus the larger airports of 15 other countries).
- Fixed: weather readings of objects were stored under the sender, mixing different places; snow after a position was read as wind.
- Back returns along the visited screens, with their scroll position, and first closes the APRS settings or MeshCore pages.
- SDR online: the receiver opens on the whole screen with one row of small buttons (back, size, rotate, reload, list); the sound continues in the list.
- MeshCore Companion rebuilt: conversations with delivery state, contacts, channels (topic and private), map, node settings, sensors, announcements. Conversations are kept in the phone. Two nodes at the same time are still possible.
- MeshCore: the phone position can be written to a node without GPS and announced locally or in the whole network, sent as a message, or updated automatically while the screen is open. Precision is selectable; it can be hidden again.
- Every MeshCore transmission is confirmed until the owner chooses otherwise for that connection. Connecting only reads.
- MeshCore fixes: hop count with longer path hashes; the frequency was shown with the wrong unit.

## [0.35.1] — 2026-12-23 (build 38)
- HF, "Ce bandă merge acum": the query and the band codes were checked against the real wspr.live server and work.
- Fixed: the band advised for Europe was chosen by median distance, so a band with few links could win over the busiest one. It is now the band with most links under 3000 km.
- Fixed: a single very weak reception could set the longest distance. Long distances now count only when heard twice or clearly (at least -20 dB).
- Checked from the development environment, not on a physical phone. See BACKLOG-v0.35.1.md.

## [0.35.0] — 2026-12-23 (build 37)
- Decoders: the list of audio inputs has readable names, updates when a device is connected or removed and recommends USB. New sources: the SDR receiver, a Bluetooth radio, sound from the local network (UDP) and an audio address. The two phone microphones can be compared.
- Decoders: "Importă audio" accepts any format the phone can read. The recording time has a permanent label in seconds, quick buttons and a value proposed for the chosen signal; the other fields keep their labels too.
- Alerts: weather warnings (storm, wind, frost, rain, heat) checked in the background about every hour, and APRS message alerts. Each alert can sound, only be shown, or be off; night hours can be silent.
- Network and Bluetooth: devices not seen before are marked "NOU"; own devices come first, Bluetooth then by estimated distance. A device can be named and kept after a scan. The network to scan is chosen by name, with the phone's own hotspot marked. Devices behind a computer can be listed from a pasted ARP table.
- Mobile: explains why another operator's name can appear, lists nearby 2G/3G/4G/5G cells, shows more values, compares places and networks for an LTE router and exports a report (PDF, CSV). The position is included only if chosen.
- APRS: the first choice on the screen is phone only, Radtel radio or another radio/TNC, with a line saying whether radio is used. Buttons use plain words and settings have explanations. Choosing never starts a transmission.
- Radio page: cards show live information. HF: bands that are open now, from WSPR reports at wspr.live, only after consent; only the four-character locator square is sent.
- New normal Android permission: MODIFY_AUDIO_SETTINGS, for sound from a Bluetooth radio.
- Not verified on a physical phone, radio or mobile network. The wspr.live query was not checked against the real server at the time of this entry. See BACKLOG-v0.35.md.

## [0.34.0] — 2026-12-22 (build 36)
- Fixed, from the owner's log: the application closed whenever an APRS message was received, because Android rejects a pattern that desktop Java accepts. Present since v0.6. A test now checks every pattern in the source for this mistake.
- Network: new address sweep. In a simulated network with 254 addresses the search took 7 s in two rounds, against 43 s for the previous method, and also showed a device that ignores every connection. Identification continues while the search runs. Times on a real phone were not measured.
- Network: devices are asked directly for their name when the router does not pass group questions; added Tuya, Xiaomi miIO and WiZ recognition, many product names, and the router as name server. Unknown devices get a plain explanation. No passwords are tried.
- Network screen: three pages (devices, this phone, administration), scan first, compact cards that open on tap, options folded. Permission for the same network and place is asked once.
- Bluetooth LE: more product families, KISS TNC service, chip maker from fixed addresses, and values from Ruuvi, Govee H5072/H5075, Aranet4, SwitchBot Meter and ATC/pvvx sensors. Compact cards with signal words.
- Wi-Fi: live signal of the current connection, channel advice for 2.4, 5 and 6 GHz, access points grouped by network, security warnings, router-reported clients and channel use when announced.
- Address sweep: when one device answers on an open and a refused port at the same moment, the open port is always kept. The first signed build stopped on this in the JVM tests (run 51142320746); no signed APK was produced from it. The app checks one port per round, so its device list was not affected.
- Not verified on a physical phone or on the owner's network. See BACKLOG-v0.34.md.

## [0.33.0] — 2026-12-22 (build 35)
- Fixed, reported by the owner: the RoLink card said "on air" for a node that had only come online. Now only a row marked TALK or red counts; the card says who is on air (in red), or that nobody is and who was last. When the stream is lost the card says it is reconnecting instead of keeping an old transmission.
- Fixed: with a VPN active the network card showed the VPN address as the phone's. The card and the network screen now show "IP telefon" from the real network, and the VPN address separately.
- RF Analyzer, 4G / 5G: signal meter in dBm with a word (weak to excellent), graph of the last 3 minutes, explanations of quality, band, estimated antenna distance and neighbour cells. Reads by itself every 5 seconds while open. Values the modem does not report are left out; the raw numbers are under "Date tehnice".
- The 4G / 5G tab says that the location permission is needed and why, instead of only waiting.
- Signal limits are common guidance, not a standard. Not verified on a physical phone. See BACKLOG-v0.33.md.

## [0.32.0] — 2026-12-22 (build 34)
- APRS: guided setup in five steps (use, callsign and SSID, symbol and comment, position, summary), shown when no callsign is set and available again from the settings. Example callsigns are refused. Nothing is saved before the last step, and the setup never starts transmission, tracker or publishing. The passcode is not stored.
- APRS: a position given in the setup is kept between sessions; the internet server is asked for the region around it, rounded to a tenth of a degree.
- APRS: ISS pass card with the next passes, live azimuth, elevation and 437.825 MHz Doppler, pass alert, packets really repeated by the ISS (proof in the path), and a link to the official ARISS status. The active ISS frequency is not assumed.
- Not verified on a physical phone or with a real ISS pass. See BACKLOG-v0.32.md.

## [0.31.0] — 2026-12-22 (build 33)
- Satellites: pass alerts at the exact minute when "Alarme și mementouri" is allowed for the app; the screen says whether the time is exact and opens the Android setting. Without it the alert stays approximate. Alerts are restored after a phone restart.
- New Android permissions, approved by the owner: SCHEDULE_EXACT_ALARM (the user can refuse or withdraw it) and RECEIVE_BOOT_COMPLETED. Both are used only for pass alerts.
- APRS: export of the own GPS track as GPX 1.1 (segments, UTC times) and of the messages as CSV. The own track keeps its times for 7 days, up to 5000 points. A track recorded by v0.30 has no times and cannot be exported.
- Not verified on a physical phone. See BACKLOG-v0.31.md.

## [0.30.0] — 2026-12-22 (build 32)
- APRS: stations, observed tracks, the own GPS track of the tracker and messages are kept between sessions, in one local file. Stations and tracks expire after 7 days, messages after 30. The history can be switched off or erased and is not included in backups. A gap of more than two hours starts a new track. Restored entries never cause a transmission; an ACK received later still confirms an older message.
- APRS: own drawings for the common symbols on the map and in the station list, course arrow for moving stations, dimmed after one hour of silence. Other symbols show their character. The own symbol can be picked from a list. More symbol names.
- Satellites: notification before a pass of chosen satellites (up to 10), with minimum elevation, lead time and night pause. Calculated on the phone, also with the app closed. No new permission: Android may delay the alert, and after a phone restart the app must be opened once.
- Not verified on a physical phone. See BACKLOG-v0.30.md.

## [0.29.0] — 2026-12-22 (build 31)
- Satellites: linear transponders with one tuning control. The uplink follows the receiver, reversed on inverting transponders, with the correct sideband and Doppler on both directions. Passbands for RS-44, AO-7 (mode B), AO-73, FO-29 and JO-97 are included; others come from SatNOGS or manual entry. FM, AM and an uplink outside the passband are refused. Transmission is never started from this screen.
- Satellites: the locator is taken from GPS and the CelesTrak list is downloaded when the screen is opened (at most once a day, two hours between attempts). Both can be switched off; typing a locator switches GPS off. Recent imported satellites are kept, and frequencies are remembered per satellite.
- APRS: the background tracker can use a KISS TNC (Bluetooth LE, SPP, USB, TCP) instead of the internet, with GPS, adaptive interval and reconnection. Transmitting needs a confirmation for every session, a reconnection never causes a beacon by itself, and a beacon is shown as confirmed only when a digipeater repeats it. The TNC address is not included in backups.
- Not verified with a physical TNC or a real satellite. See BACKLOG-v0.29.md.

## [0.28.0] — 2026-12-22 (build 30)
- HackRF frequency correction in PPM with decimals, applied to reception, the transmitter and the bench test. Guided calibration against a known carrier, also usable for RTL-SDR (whole PPM). An invalid value blocks transmission.
- Satellites: Doppler correction runs inside the receiver without restarting the decoders and continues with the screen closed. During transmission it is recalculated continuously; the band guard covers the whole offset range.
- WSPR reception: live after every two-minute interval, or from a capture or WAV file. Shows callsign, locator, power, SNR, frequency, drift and distance. Compound callsigns are decoded; hashed ones appear as <...>. Nothing is uploaded.
- Contact log: every contact can be edited; fields unknown to the app are kept and duplicates are refused.
- Not verified on physical radios. See BACKLOG-v0.28.md.

## [0.27.0] — 2026-12-22 (build 29)
- Home: module cards first, each with a live line where data exists; "Starea sesiunii" is a separate card below. New default card order; a saved order is kept.
- Weather refreshes by itself while Home or Weather is open, after the one-time MET agreement and never before the expiry time announced by MET. No refresh while the app is closed.
- RoLink card: node transmitting now, or the last one with its time, from the event stream of the official page (one connection, only while Home is visible).
- Network scan: ports probed in parallel, second slower pass for silent addresses, own DNS-SD type enumeration and reverse mDNS names, public identity pages (Samsung TV, Google Cast, Roku, Sonos, Hue, WLED), TLS certificate names, more web signatures, services in plain words. No logins are attempted.
- Bundled model table: about 12,000 phone, Apple and Xiaomi sensor identifiers to product names.
- BLE scan: 30 s, extended advertising, merged packets, Apple Continuity, AirTag/Find My, SmartTag, Tile, Find Hub, MiBeacon, SwitchBot, Microsoft, Meshtastic; summary by type; optional one-time read of the public model name.
- Wi-Fi: access point maker and model (WPS element or address block), generation, security in plain words. Cells: technology and operator.
- SDR Online: searchable receiver list from receiverbook.de with area, coverage, type, distance, favorites and start frequency.
- Not verified on physical devices. See BACKLOG-v0.27.md.

## [0.26.0] — 2026-12-22 (build 28)
- New HackRF transmitter module, requested by the owner for antenna use: microphone voice (FM with CTCSS, USB, LSB, AM), CW, APRS, SSTV (9 modes), FT8, FT4, WSPR, RTTY, PSK31, WAV, DTMF, tone and tuning carrier; TX gain 0–47 dB, internal RF amplifier, hold or latched PTT.
- TX safeguards: amateur bands only including occupied bandwidth, beacon frequencies excluded, callsign required, confirmation valid for 10 minutes, time limit, stop on leaving the screen, every start logged. No jamming, replay or simulation of other services.
- New satellite module: SGP4 passes, live azimuth/elevation, Doppler tracking of the SDR, CelesTrak or file import, SatNOGS frequencies, QO-100 pointing and frequency conversion.
- New HF module: NCDXF/IARU beacon clock, grey line, common frequencies, NOAA bulletin on request.
- New EmComm module: numbered written messages, net log with CSV export, TCP client for a VARA modem running on a computer. VARA itself is proprietary and not included.
- Settings: backup and restore without passwords, tokens, network addresses or device inventory. SDR: CTCSS detection.
- Fixed SSTV reception: the picture start was estimated up to 10 ms early, which broke Robot 36, Robot 72 and Martin M2.
- CI: a failed UI check or an application crash now prints its reason in the emulator job log.
- Not verified on physical radios. See BACKLOG-v0.26.md.

## [0.25.0] — 2026-12-22 (build 27)
- Diagnostics copy now includes every stored event (previously the last 400 lines) and can be saved as a file.
- The final SDR state (flow, lost IQ, reconnects, RF level, audio) is logged when reception stops.
- HackRF bench TX: result and refusal reasons are shown next to the button and logged; the test signal is an FM 1 kHz tone. RF level and duration are unchanged.
- SDR: audio modes change without restarting reception; named frequency memories; PortaPack hint.
- New Amateur radio tools module: local QSO log with ADIF import/export, Maidenhead locator, distance and bearing, power/SWR/antenna/link calculators, UTC clock.
- Diagnostice: contoarele zero din testele USB nu mai declanșează alarme false. Erorile din același mesaj rămân vizibile.
- Diagnostic SDR: test USB progresiv opțional pentru RTL-SDR și HackRF, cu debit măsurat pe treaptă și marcarea continuității necunoscute.
- CI: the emulator log dump after the smoke tests is retried once if adb drops the connection; the test assertions are unchanged.
- Not verified on physical radios. See BACKLOG-v0.25.md.

## [0.24.0] — 2026-12-22 (build 26)
- Fixed the event log screen, copy and share: v0.22.1 and v0.23.0 returned the log file path instead of its events.
- Rebuilt SDR screen: large tappable frequency, channel steps, one-tap modes, level at the tuned frequency, taller spectrum/waterfall, fixed Player/Stop controls, folded advanced tools, mouse wheel and arrow keys.
- Rebuilt APRS screen: map and status first, settings on their own page, full-screen map with a station sheet or side panel, search and filters, observed tracks, station details.
- The embedded map requests OpenStreetMap tiles only after consent.
- No function removed. Not verified on physical radios. See BACKLOG-v0.24.md.

## [0.23.0] — 2026-12-22 (build 25)
- New Settings screen: three accents (mint default, amber, electric blue), five themes (dark, light, OLED, automatic, DeX/monitor) and interface size stored separately for phone and monitor.
- DeX theme is selected automatically on a monitor. Wide windows use multi-column cards, a collapsible side menu, denser dashboard and Ctrl shortcuts.
- Module search, clearer button hierarchy, theme-aware charts and spectrum. No feature removed.
- JVM contrast/layout tests and an extended emulator smoke test. Not verified on a physical DeX setup. See BACKLOG-v0.23.md.

## [0.22.1] — 2026-12-22 (build 24)
- Fixed the v0.22 SDR regression: the IQ block pool was sized by queue length (0–49 bytes) instead of the receiver block size, which stopped reception with "Failed requirement". Regression test added.
- Receiver errors now name the failed value and code location.
- Added a local event log (USB, SDR, MQTT, APRS-IS, navigation, errors) in Diagnostics with copy, on-demand share and clear. Credentials are redacted before writing. Nothing is sent automatically.
- Version text in the app is read from the installed package.
- Not verified on physical SDR hardware. See BACKLOG-v0.22.1.md.

## [0.22.0] — 2026-12-21 (build 23)
- Persistent editable device profile (name/type/URL/location/favorite), migration from v0.21, MAC conflict guard and RoLink/SVXLink recognition improvements.
- Historical tests and limitations: TEST-RESULTS-v0.22.txt and BACKLOG-v0.22.md.
- All available release archives v0.1–v0.22, including v0.7.1 and separate variants, synchronized to GitHub. Some early source snapshots are unavailable; original historical APKs are unchanged.

## Earlier versions
See README.md, root BACKLOG-v0.18.md through BACKLOG-v0.21.md, TEST-RESULTS-v*.txt and versions/README.md. Historical work is retained rather than reconstructed.
