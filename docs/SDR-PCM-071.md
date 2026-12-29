# Recepție continuă și diagnostic PCM

Raport beta RTL-SDR V4 la 439,075 MHz NFM, 2,048 MS/s. Underrun cumulativ la 5/10/15 minute: 33/167/581. IQ pierdute și reconectări zero. Aceste contoare nu identifică singure cauza.

SdrEngine gestionează rezerva de blocuri IQ. SdrPlaybackService separă cititorul IQ de DSP, însă pe DSP se execută și decodoare, înregistrare și calculul spectrului la aproximativ 12 Hz chiar fără afișare. SdrDemodulator produce PCM și poate alimenta AIS/RDS. SdrAudio scrie separat în AudioTrack. PcmPipe reutilizează 14 blocuri (12 în coadă, unul în lucru la fiecare capăt). Se păstrează 48 kHz mono, pragul inițial de 5760 cadre și volumul aplicat exclusiv redării.

## Probe RX, fără emisie

1. Folosește un telefon de test cu instalare separată compatibilă. Nu dezinstala versiunea cu date. Notează modelul, Android, buildul, receptorul, hubul, alimentarea, temperatura disponibilă și ruta audio. Menține aceleași setări RF, squelch, decodoare și antenă pentru referință și candidat.
2. Rulează separat 30 minute cu ecran aprins, 60 minute cu ecran stins între minutele 5 și 55, 120 minute alternând la 15 minute navigarea, rotirea, DeX dacă există și revenirea. Repetă fiecare probă cu baza și candidatul. Notează fiecare recreare a playerului deoarece contoarele se resetează.
3. La start, 5, 10, 15 minute și apoi la fiecare 15 minute, înregistrează IQ pierdute, reconectări, întreruperi auzite, cadre PCM pierdute, underrun, adâncime și maxime. Cu ecran stins citește înainte și după, fără a-l trezi. Marchează intervalele fără date ca indisponibile.
4. Compară diferențele pe minut. Intervalul PCM măsoară timpul între blocurile produse (nominal 20 ms), așteptarea măsoară până la preluare, scrierea măsoară un apel AudioTrack inclusiv blocarea normală. Maximele sunt cumulative, nu latență acustică. Coada este eșantionată, poate rata vârfuri. Verifică pauzele de producție cu coada goală și scrierile lente cu coada plină prin trasare temporală înainte de a atribui cauza. Repetă cu câte un singur decodor schimbat.
5. Oprește proba la supraîncălzire sau deconectare, păstrează rezultatul parțial. Urmărește zero pierderi și întreruperi, fără degradarea semnalului sau a decodărilor. Testul JVM comprimă 30 minute PCM în timp virtual, fără USB, Android sau AudioTrack.

Referințe Android [AudioTrack](https://developer.android.com/reference/android/media/AudioTrack) și [prioritatea audio](https://developer.android.com/reference/android/os/Process#THREAD_PRIORITY_AUDIO).

## Spectru separat de demodulare

SpectrumWorker copiază numai primii 16.384 octeți necesari celor patru FFT. Dacă lucrează deja, se contorizează o afișare omisă. Pierderile IQ și PCM au contoare separate. O imagine terminată se publică la următoarea actualizare a stării și poate avea un interval de afișare întârziere. Căutarea radiosondelor acceptă doar spectrul cu centrul cerut.

Intervalul minim rămâne 80 ms când telefonul este interactiv sau există un decodor LiveMode. Altfel, când Android raportează stare neinteractivă, spectrul și raportarea trec la 500 ms. Pe telefon, compară timpul maxim FFT, afișările omise, underrun și consumul în aceleași condiții. Verifică navigarea, revenirea din standby, DeX și scanarea radiosondelor.
