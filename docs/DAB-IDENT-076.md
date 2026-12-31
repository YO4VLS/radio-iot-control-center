# Identificarea multiplexurilor DAB (0.76)

Aplicația citește canalul de informații (FIC) al unui multiplex DAB sau DAB+: codul și numele lui, posturile, tipul și debitul fiecăruia. **Nu redă sunetul** și nu decodează conținutul posturilor.

## Cum se folosește
Spectru panoramic → DAB:
- „Caută multiplexuri în toată banda” ascultă pe rând cele 38 de blocuri. Nu depinde de forma din imagine.
- Atinge un bloc pe grafic, apoi „Citește posturile de pe …”.
- Scannerul obișnuit citește singur numele blocurilor găsite, cel mult o dată la 10 minute pentru același bloc.

Receptorul are nevoie de cel puțin 2 MHz. RTL-SDR la 2,4 MHz este suficient.

## Cum funcționează
Cod propriu, după ETSI EN 300 401, modul I (singurul folosit în banda III):
1. Reeșantionare la 2,048 MS/s, cu receptorul centrat pe bloc.
2. Simbolul nul dă începutul cadrului; intervalul de gardă dă abaterea fină de frecvență.
3. Simbolul de referință confirmă că este DAB, dă abaterea în kHz întregi (până la ±60 kHz) și prima cale a semnalului.
4. Demodulare π/4-DQPSK, dezîntrețesere în frecvență, Viterbi și CRC.
5. Se folosesc numai cadrele cu cel puțin două blocuri cu CRC corect. Un post apare după ce este anunțat de două ori.

După găsirea cadrului se prelucrează mai puțin de o zecime din eșantioane.

Tabelele de faze și setul de caractere au fost comparate valoare cu valoare cu cele din welle.io. Codul aceluia (GPL) nu a fost copiat.

## Ce s-a verificat
Numai cu un emițător simulat, scris separat în `tests/DabV76Test.kt`: 2,0, 2,048, 2,4 și 8 MS/s, abateri până la 14,3 kHz, semnal/zgomot de la 9 dB, un ecou la 146 µs, zgomot, purtătoare în impulsuri și dispariția semnalului.

**Neverificat pe un semnal real.** Consumul pe telefon nu este măsurat.

## Limite
- Etichetele lungi (FIG 2) nu se citesc. Dacă un multiplex trimite numai FIG 2, apar codurile.
- Debitul posturilor cu protecție inegală (DAB clasic) nu este afișat.
- La Năvodari este posibil să nu existe niciun multiplex recepționabil. Lipsa rezultatelor nu înseamnă singură un defect.

## Probe
1. Antenă de bandă III, câștig manual, RTL-SDR la 2,4 MHz: „Caută multiplexuri în toată banda”. Notează durata.
2. Repetă în alt loc sau în condiții de propagare bună.
3. Dacă apare „prea slab ca să citesc numele”, trimite jurnalul din Diagnostice: conține semnal/zgomot și abaterea.
