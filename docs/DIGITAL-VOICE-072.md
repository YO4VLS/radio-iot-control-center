# DMR, C4FM, P25 și TETRA: ce se poate face în aplicație

Cercetare pentru v0.72.0, 29 decembrie 2026. Nu este consultanță juridică. Cercetarea nu a adăugat decodoare; completările ulterioare sunt marcate.

## Concluzie
1. Merită extinse **metadatele**, nu vocea. Vocea se lasă unei aplicații separate.
2. Ordinea recomandată: DMR (completare), C4FM, apoi P25. TETRA rămâne ultimul și numai pentru identificarea celulei.
3. Toate cer IQ sau discriminator. Din sunetul deja filtrat al unei stații nu se pot recupera.

## Cum citești sursele
- **Rezumat**: am văzut numai ce a raportat căutarea; pagina nu s-a putut deschide din rețeaua sesiunii (ETSI, Google Patents, legislație, qsl.net).
- **Cod**: am citit fișierul sursă al proiectului.
- **Opinie**: forum sau autor de proiect.

## Comparație
| Mod | Semnal | Ce există acum | Primul pas posibil | Greutate estimată |
|---|---|---|---|---|
| DMR | 4FSK, 4800 simboluri/s, 12,5 kHz | sincronizare de date, Color Code, tipul de burst, sursă și grup din antet și final (starea la data cercetării) | sincronizarea de voce și LC-ul repetat în timpul vorbirii | mică |
| C4FM / YSF | 4FSK, 4800 simboluri/s | nimic (la data cercetării) | FICH: tip de cadru, mod, grup DG-ID, repetor; apoi indicativele | medie |
| P25 faza 1 | C4FM, 4800 simboluri/s | nimic | NID: codul rețelei (NAC) și tipul cadrului | medie |
| P25 faza 2 | TDMA, alt demodulator | nimic | nerecomandat | mare |
| TETRA | π/4-DQPSK, 25 kHz, 36 kbit/s | nimic | numai burstul de sincronizare | mare |

Greutatea este estimarea noastră. TETRA nu poate folosi discriminatorul FM existent ca atare: are nevoie de un demodulator din IQ.

### DMR
Standardul este ETSI TS 102 361-1; ultima ediție găsită este V2.6.1 din mai 2023 (rezumat, [copia DMR Association](https://www.DMRassociation.org/downloads/standards/ts_10236101v020601p.pdf)). Decodorul actual vede apelul numai dacă prinde antetul sau finalul. Dacă începi recepția la mijlocul vorbirii, grupul nu apare. Aceasta era lipsa cu cel mai mare folos practic.

**Completat ulterior în v0.72:** `DmrVoiceLc.kt` citește LC-ul repetat în vorbire (supercadru de 360 ms), slotul din CACH și numele stației. Formatul a fost comparat cu MMDVMHost, MMDVM și DSD/DSD-FME (cod citit, necopiat); ETSI nu s-a putut deschide. Pragul la semnal slab nu a fost măsurat pe un semnal real: sincronizarea se cere fără nicio eroare.

### C4FM / System Fusion
- Rata de 4800 simboluri/s cu doi biți pe simbol, 9600 bit/s: rezumat, [prezentare CARA](https://cara.wildapricot.org/resources/Documents/Learning%20Conference%202015/Yaesu%20Fusion.pdf) și documentele Yaesu [găzduite la qsl.net](https://qsl.net/kb9mwr/projects/dv/yaesu/).
- Sincronizarea `D471C9634D`: două surse, [gr-ysf](https://hb9uf.github.io/gr-ysf) și [MMDVMHost](https://github.com/g4klx/MMDVMHost) (cod).
- FICH cu Golay (24,12), convoluție 1/2 și CRC: MMDVMHost și DSD-FME (cod citit, necopiat) coincid. DSD-FME declară că a preluat idei din gr-ysf și OP25, deci nu sunt complet independente. Specificația Yaesu nu s-a putut deschide.

**Completat ulterior în v0.72:** `YsfDecoder.kt` citește FICH și indicativele din antet, final și modurile de voce cu date. Cele două proiecte numesc diferit câmpurile de urcare și coborâre ale repetorului, de aceea aplicația nu afișează direcția. La vocea cu rată întreagă, indicativul apare numai din antet sau final. Conținutul mesajelor și al imaginilor nu este afișat.

### P25
- Sincronizarea `5575F5FF77FF` și NID de 64 de biți: [op25-dev](https://lists.osmocom.org/pipermail/op25-dev/2012/000060.html) și MMDVMHost (cod). Standardul TIA-102.BAAA nu a fost consultat.
- Nu am găsit dovezi despre folosirea P25 de către radioamatorii din România, de aceea este după C4FM.

### TETRA
- π/4-DQPSK pe 25 kHz și 36 kbit/s: rezumat, [BAKOM](https://www.bakom.admin.ch/dam/bakom/en/dokumente/faktenblatt_tetra.pdf.download.pdf/factsheet.pdf) și [Rohde & Schwarz](https://scdn.rohde-schwarz.com/ur/pws/dl_downloads/dl_application/application_notes/1ma189/1MA189_7e_TETRA_measurements.pdf). Filtrul și structura burstului din EN 300 392-2 nu au fost verificate.
- Burstul de sincronizare folosește un cod de amestecare cunoscut; restul depinde de țară, rețea și codul de culoare ([lista osmo-tetra](https://lists.osmocom.org/pipermail/tetra/2011-January/000030.html)).
- Vocea folosește ACELP, nu AMBE. Rețelele de urgență și profesionale sunt în afara scopului.

## Vocea: brevete
| Vocoder | Moduri | Ce am găsit |
|---|---|---|
| IMBE | P25 faza 1 | brevetele de bază sunt descrise ca expirate ([Wikipedia](https://en.wikipedia.org/wiki/Multi-Band_Excitation), [GopherTrunk](https://github.com/MattCheramie/GopherTrunk/blob/main/docs/vocoders.md)) |
| AMBE+2 | DMR, YSF, NXDN, P25 faza 2 | SUA: [US8359197](https://patents.google.com/patent/US8359197B2) activ, expirare estimată 20 mai 2028. Europa: [EP1465158](https://patents.google.com/patent/EP1465158B1) apare expirat, 26 martie 2024 |
| ACELP | TETRA | specificat de ETSI; situația brevetelor nu a fost verificată |

- Google precizează că stările afișate sunt presupuneri, nu concluzii juridice. Nu am verificat registrul EPO, OSIM sau alte brevete din familie.
- Proiectul [blip25-vocoder](https://github.com/OpenBLIP25/blip25-vocoder) consideră că orice decodor AMBE+2 compatibil intră sub brevetul american (opinia autorilor).
- [mbelib](https://github.com/szechyjs/mbelib) are licență ISC, dar avertizează că programele compilate pot fi acoperite de brevete. Licența codului nu acordă drepturi asupra brevetelor altora.
- APK-ul se distribuie prin GitHub, inclusiv către SUA. De aceea recomandăm să nu includem AMBE+2, chiar dacă brevetul european a expirat.

## Licențele codului
| Proiect | Licență citită | Folosire |
|---|---|---|
| MMDVMHost | GPL v2 sau ulterioară | referință de protocol |
| mbelib, partea principală din DSD-FME | ISC | permisivă, cu rezerva brevetelor |
| osmo-tetra | AGPL v3 | referință; includerea ar aduce obligații suplimentare |

Decodoarele noi se scriu de la zero după specificații, cu teste pe cadre sintetice. Nu copiem codul acestor proiecte.

## Limite legale
- Art. 302 alin. (2) Cod penal, după [legeaz.net](https://legeaz.net/noul-cod-penal/art-302) (rezumat): interceptarea fără drept a unei comunicări prin orice mijloc electronic se pedepsește cu închisoare de la 6 luni la 3 ani sau cu amendă. Textul oficial trebuie verificat.
- Serviciul de amator este reglementat prin [Decizia ANCOM 245/2017](https://legeaz.net/monitorul-oficial-261-2017/decizie-ancom-245-2017-reglementare-serviciu-radio-amator). Nu am găsit și nu am verificat o prevedere explicită despre recepția modurilor digitale.
- Aplicația rămâne la trafic de radioamatori sau propriu, necriptat, fără chei și fără ocolirea protecției. Capacitatea tehnică de a decoda nu dă dreptul de acces la o rețea.

## Experiența utilizatorilor (opinii)
- Pe [forumul DSD-FME](https://forums.radioreference.com/threads/dsd-fme.438137/page-45), semnalele slabe s-au decodat mai bine prin SDR++ sau SDR# decât direct din RTL-SDR. Calitatea filtrării contează deci mult.
- [DSD-neo](https://github.com/arancormonk/dsd-neo) are aplicație Android 10+ pe arm64; autorul declară DMR, P25, YSF și TETRA, cu RTL-SDR prin USB sau `rtl_tcp`. [Pocket25](https://www.rtl-sdr.com/pocket-25-an-android-p25-phase-1-digital-voice-radio-decoder/) este orientat spre P25; DMR era descris ca netestat. Nu am probat niciuna.

## Alternative pentru voce
1. **Recomandat:** metadate în aplicația noastră, voce într-o aplicație separată, aleasă de utilizator.
2. Hardware sau licență DVSI: calea clară pentru brevete, dar cu cost; prețul nu a fost verificat.
3. AMBE+2 inclus în APK: nerecomandat până la clarificarea brevetelor.

## Pași propuși, fiecare în PR separat
1. DMR: sincronizare de voce și LC-ul din vorbire, cu test pe cadre sintetice. Făcut; lipsește proba pe semnal real.
2. C4FM: FICH și indicative. Făcut pe semnal sintetic; lipsește proba pe semnal real.
3. P25 faza 1: NAC și tipul cadrului. Făcut pe semnal sintetic, în `P25Decoder.kt`; codul corector a fost verificat și după rădăcinile folosite de OP25.
4. TETRA: evaluare separată a demodulatorului IQ, numai pentru burstul de sincronizare.

Fiecare pas cere și o înregistrare IQ reală, proprie sau publică permisă, înainte să fie numit funcțional.
