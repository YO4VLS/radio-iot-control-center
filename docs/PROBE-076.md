# Probe fizice pentru 0.76.0

Codul a trecut testele JVM, cu semnale și servere simulate, și emulatoarele. Pașii de mai jos nu au fost făcuți pe aparate reale. Notează modelul, antena, frecvența și ora, apoi trimite jurnalul din Diagnostice. Verifică înainte să nu conțină date personale.

[Probele 0.75.0](PROBE-075.md), [0.74.0](PROBE-074.md) și [0.73.0](PROBE-073.md) rămân valabile. **Prima rămâne recepția RTL-SDR V4 de 30 de minute.**

## Înainte
1. Fă o copie de siguranță din aplicație și instalează APK-ul semnat peste versiunea existentă.
2. Dacă Android refuză instalarea, nu dezinstala. Păstrează mesajul.
3. În Diagnostice trebuie să scrie 0.76.0. Apasă „Șterge tot jurnalul”, ca probele să înceapă curat.

## 1. Recepția
1. RTL-SDR V4, 439,075 MHz, 30 de minute, cu ecranul stins o parte din timp. Notează întreruperile.
2. Post FM puternic, în căști: apare „stereo” și se aude diferența. Apoi „Caută posturi” și „Citește numele”. [Pași](SDR-LISTEN-076.md)
3. O notificare și un apel în timpul recepției: sunetul trebuie să revină singur.
4. Spectru panoramic pe banda TV, apoi căutarea multiplexurilor DAB. [Panoramă](SDR-PANORAMA-076.md), [DAB](DAB-IDENT-076.md)
5. „Ce semnal este?” pe semnale pe care le cunoști. [Pași](SIGNAL-PROBE-076.md)
6. NAVTEX pe 518 kHz și o hartă meteo pe unde scurte. [Pași](NAVTEX-WEFAX-076.md)

## 2. Nave și avioane
Compară o navă și un avion cu o hartă publică. Pe DeX, apasă de două ori butonul de mărire a hărții. [Pași](SHIPS-PLANES-076.md)

## 3. APRS
1. „Doar telefonul” → „Pornește urmărirea”: nu trebuie să caute stația.
2. „Stație Radtel”: după poziție apare iGate-ul sau „neconfirmat de server”. Compară cu aprs.fi. [Pași](APRS-PROOF-076.md)
3. Același drum de două ori, în zile diferite, apoi „Harta de acoperire”.
4. Două antene alternate, cel puțin 20 de emisii, cu câte un profil pentru fiecare.

## 4. Memorii
1. FT-857 cu cablul CAT: citește stația de două ori și compară canalele cu ecranul ei. Aplicația nu scrie în stație.
2. UV-K5 original: citire, apoi compară tonurile, pasul și puterea.
3. Exportă planul și deschide-l în CHIRP pe PC; apoi invers. [Pași](MEMORY-PLAN-076.md)

## 5. Firmware, numai citire
1. Conectează un nod mesh și HackRF-ul, apoi deschide Firmware. Compară versiunile cu cele arătate de aparate.
2. Alege un fișier pentru alt aparat: trebuie să scrie „Nu se potrivește”. [Detalii](FIRMWARE-IDENT-076.md)

## 6. QRZ.com
Conectează contul, caută un indicativ, închide aplicația și caută din nou. Nu trebuie să mai ceară parola. [Detalii](QRZ-076.md)

## 7. USB
Formatează cardul de test prin același hub și notează durata. Cardul se șterge. [Pași](PROBE-FIXES-076.md)
