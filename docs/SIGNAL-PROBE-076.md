# Analizorul de semnale (0.76)

SDR → Decodoare → „Ce semnal este?”. Măsoară circa trei secunde semnalul acordat și spune ce ar putea fi. Nu decodează conținutul, nu emite și nu salvează eșantioanele.

## Ce măsoară
1. **Lățimea și centrul:** banda care conține 99% din putere peste zgomot, din circa 0,8 s de spectru.
2. **Modulația:** din semnalul izolat, timp de până la 2 s: variația amplitudinii, partea de putere din purtătoare, frecvența instantanee și fazele.
3. **Ritmul:** o linie spectrală stabilă la viteza simbolurilor. La FSK se acceptă numai dacă valorile citite o dată pe simbol se strâng în 2 sau 4 grupuri.
4. **Salvele:** durata, repetarea și procentul de timp cu emisie.
5. **Semne sigure:** pilotul de 19 kHz, tonul CTCSS, tonurile AFSK de 1200 și 2200 Hz.

## Cât de sigur este răspunsul
- **foarte probabil:** forma, ritmul și banda se potrivesc;
- **probabil:** două dintre ele;
- **posibil:** doar o ipoteză.

Mai multe sisteme au aceeași formă. DMR, C4FM, P25, NXDN și M17 folosesc toate 4FSK la 4800 simboluri/s; numai decodorul le poate deosebi. TETRA este doar numit: aplicația nu ascultă conținutul.

## Ce s-a verificat
Numai semnale simulate, în `tests/SignalProbeV76Test.kt`, la 2,4 MS/s, de regulă la 15–25 dB: purtătoare, AM, NFM cu și fără ton, AFSK, FM stereo, POCSAG, GMSK 9600, FSK 4800, 4FSK continuu și în salve, π/4-DQPSK 18 000, BPSK, 8PSK, OOK, chirp, zgomot larg și lipsa semnalului.

**Neverificat pe semnale reale** și pe HackRF la rate mari.

## Limite
- Pe cele 18 cazuri simulate, răspunsuri corecte: 18 la 18 dB, 16 la 15 dB, 11 la 12 dB și 8 la 10 dB. La semnal slab, datele pot fi luate drept voce FM. Sub 18 dB aplicația avertizează și nu mai spune „foarte probabil”.
- O emisie rară trebuie prinsă în timpul măsurării.
- Două semnale lipite sunt măsurate împreună.
- Lățimea vocii depinde de ce se vorbește în acele secunde.

## Probe
Încearcă pe semnale cunoscute: un post FM, un repetor NFM, APRS pe 144,800, un repetor DMR, un senzor pe 433,92 și un nod LoRa pe 868 MHz. Dacă răspunsul este greșit, trimite jurnalul: conține măsurătorile.
