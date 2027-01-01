# NAVTEX și hărți meteo (0.76)

Radio → „NAVTEX și hărți meteo”. Numai recepție. Mesajele primite nu se folosesc pentru navigație.

## NAVTEX
- 100 baud, 170 Hz între tonuri, cod CCIR 476. Fiecare caracter este trimis de două ori, la cinci caractere distanță; aplicația adună cele două copii înainte să decidă.
- Centrul tonurilor (±160 Hz) și sensul lor se găsesc singure.
- Un mesaj începe cu `ZCZC` și patru caractere (stația, tipul, numărul) și se termină cu `NNNN`. Un caracter care nu a putut fi citit apare ca `_`.
- Același mesaj, repetat în 72 de ore, este păstrat o singură dată, în copia mai bună.

## WEFAX
- 1500 Hz negru, 2300 Hz alb; pornire la 300 Hz (IOC 576) sau 675 Hz (IOC 288), oprire la 450 Hz; 60, 90, 120 sau 240 de linii pe minut.
- Marginea și diferența de ceas vin din liniile de sincronizare. Harta se salvează singură în „Înregistrări”.
- Dacă ai pierdut începutul, pornești desenul manual și muți marginea din butoane.

## Ce s-a verificat
Numai semnale simulate (`tests/NavtexFaxV76Test.kt`), cu zgomotul măsurat în banda 300–2700 Hz:
- NAVTEX: fără greșeli până la −3 dB; cu tonuri deplasate, sens inversat, ceas diferit și dispariții scurte; lanțul întreg, de la eșantioanele I/Q la mesajul păstrat;
- WEFAX: la 25 și 12 dB, cu 20 Hz abatere, ceas diferit cu 100 ppm, fără ton de pornire și IOC 288;
- un minut de zgomot nu produce nici mesaje, nici hărți.

**Neverificat:** semnale reale, recepția RTL-SDR sub 500 kHz, hărți cu fading.

## Surse și limite
- Constantele au fost confruntate cu decodoarele deschise fldigi și KiwiSDR; nu s-a copiat cod. Recomandările ITU nu au putut fi deschise din mediul de lucru.
- Orele stațiilor NAVTEX sunt calculate din literă. Listele publice se contrazic la Odesa, iar un raport din 2024 arăta Constanța oprită.
- Frecvențele DWD vin din rezultatele de căutare ale fișelor DWD din 2020–2021. Un program actual nu a fost găsit, deci aplicația nu afișează ore.
- HackRF recepționează de la 1 MHz: pentru NAVTEX rămâne doar 4209,5 kHz.
