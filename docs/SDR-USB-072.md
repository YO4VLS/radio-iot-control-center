# Flux RTL-SDR continuu, decodoare separate și cauza underrun-urilor (0.72, în lucru)

## Ce am găsit

Raportul beta RTL-SDR V4 (439,075 MHz NFM, 2,048 MS/s) are 33 / 167 / 581 underrun-uri la 5 / 10 / 15 minute, cu „IQ pierdute 0” și fără reconectări.

- **Verificat în cod:** până la 0.71 recepția cerea câte un transfer USB sincron de 16.384 octeți, adică 4 ms la 2,048 MS/s. Între două cereri nu aștepta niciun transfer în controlerul USB. Ce trimite receptorul în acel timp se poate pierde. Contorul „IQ pierdute” vedea doar coada aplicației, deci rămânea zero. Testul din Diagnostic SDR folosea deja transferuri multiple și semnala separat „Întreruperi la citirea simplă”.
- **Calculat, model simplificat:** o diferență de ceas de 50–200 ppm produce cel mult câteva underrun-uri în 15 minute. Numărul raportat cere lipsa a peste 0,5% din eșantioane sau pauze repetate.
- **Presupus, de confirmat pe telefon:** pierderile dintre transferuri sunt cauza principală în cazul raportat. Nu avem o măsurare a fluxului din acea sesiune.
- **Măsurat pe PC (JVM, 2,048 MS/s, numai zgomot):** detectorul ADS-B ocupa circa 71% dintr-un nucleu pe firul care produce și sunetul. OOK, senzorii, DTMF și APRS, sub 2% fiecare. Pe telefon valorile diferă.

## Ce s-a schimbat

- Driverul RTL ține 15 transferuri de 16 KiB în așteptare, ca `rtl_test` și `rtl_tcp`, și un tampon de 2 MiB (circa 0,5 s la 2,048 MS/s). Dacă aplicația întârzie, datele vechi se aruncă, se numără la „IQ pierdute”, iar decodoarele pornesc din nou. Dacă telefonul refuză transferurile multiple, se revine la citirea simplă și starea SDR arată acest lucru.
- APRS, DTMF, ADS-B, OOK și senzorii lucrează pe două fire proprii. Firul audio nu le așteaptă. Dacă nu țin pasul, blocurile sărite apar ca „blocuri nedecodate”. O eroare într-un decodor nu mai oprește recepția. CTCSS (comandă difuzorul), AIS și RDS (în demodulator) rămân pe firul DSP.
- Starea SDR arată „Flux de la receptor”: eșantioanele sosite față de timpul scurs, după 30 de secunde. Peste 500 ppm lipsă înseamnă date pierdute înainte de aplicație. Sub această valoare intră și toleranța cristalelor.
- La underrun apare o cauză probabilă, dedusă din contoare. Este o indicație, nu o dovadă. Contoarele se văd și în jurnal la fiecare 5 minute.

## Probe pe telefon, numai RX

Folosește [procedura de 30/60/120 de minute](SDR-PCM-071.md), cu 0.71 și cu această versiune, același cablu și aceleași setări. Notează „Flux de la receptor”, „IQ pierdute”, underrun și cauza probabilă la 5, 10, 15 minute, apoi la fiecare 15.

1. Rezultat așteptat dacă presupunerea este corectă: flux complet și underrun-uri mult mai puține. Dacă fluxul este complet și underrun-urile rămân, cauza este în redare sau în procesare.
2. Repetă cu hub alimentat și fără hub. Fluxul incomplet în ambele versiuni indică legătura USB.
3. Schimbă de zece ori banda și modul în timpul recepției, apoi scoate stickul. Aplicația trebuie să anunțe deconectarea, fără blocare.
4. Pornește ADS-B la 2,4 MS/s și urmărește „blocuri nedecodate”.

## Rămâne

- HackRF ține acum cereri USB în așteptare (vezi mai jos). Mai trebuie proba pe placă.
- Compensarea diferenței de ceas dintre receptor și telefon, numai dacă probele arată că este necesară.

Surse: [librtlsdr](https://github.com/osmocom/rtl-sdr/blob/master/src/librtlsdr.c), [Android AudioTrack](https://developer.android.com/reference/android/media/AudioTrack#getUnderrunCount()). Teste pe PC, fără hardware: `native/driver/test/run.sh`, `DecoderWorkerV72Test`, `AdsbSpeedV72Test`.

## HackRF

**Verificat în cod:** recepția cerea câte un transfer cu `bulkTransfer`. Între două cereri, placa nu avea unde trimite datele. libhackrf ține patru transferuri de 256 KiB în așteptare ([hackrf.c](https://github.com/greatscottgadgets/hackrf/blob/main/host/libhackrf/src/hackrf.c)).

**Corecția:** `UsbPump` ține în așteptare tot 1 MiB, prin `UsbRequest` ([sursa Android](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/hardware/usb/UsbRequest.java)). Un transfer cuprinde cel mult 8 ms de semnal, dar nu mai puțin de 16 KiB. Android 8.0 și 8.1 acceptă numai 16 KiB pe cerere, deci acolo așteaptă cel mult 512 KiB. Dacă telefonul refuză transferurile mari, le încearcă pe cele mici, apoi revine la citirea veche.

- Se aplică recepției continue și testului de debit. Scanarea HackRF și pagina 2,4 GHz citesc ca înainte: acolo receptorul se mută des și continuitatea nu contează.
- La fiecare 5 secunde aplicația citește contorul propriu al plăcii (firmware cu API USB 1.06 sau mai nou). Starea arată „goluri raportate de placă”. Este numărul de goluri, nu de eșantioane pierdute.
- `UsbPumpV72Test` verifică pe o gazdă USB simulată ordinea datelor, mutarea frecvenței, telefoanele cu puțină memorie USB, deconectarea și închiderea. Nu dovedește comportamentul unui telefon sau al unei plăci reale.

**Proba pe placă, numai recepție:** PortaPack H4 în modul HackRF USB, 15 minute la 8 MS/s, apoi testul de debit până la 20 MS/s. Notează fluxul, golurile raportate de placă și underrun-urile. Repetă cu ecranul stins, apoi scoate cablul în timpul recepției.
