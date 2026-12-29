# Test progresiv al debitului USB

În Diagnostic SDR, butonul „Testează progresiv debitul USB” pornește numai la cerere. Testul general rămâne separat. Oprește întâi recepția, emisia și alte aplicații care folosesc dispozitivul.

| Receptor | Trepte MS/s | Indicator |
|---|---|---|
| RTL-SDR | 1,024 / 2,048 / 2,4 / 2,56 / 2,88 / 3,2 | Contorul de test RTL2832U și codul de retur al transferului nativ |
| HackRF One sau PortaPack în mod HackRF, ID 1D50:6089 | 8 / 10 / 12,5 / 16 / 20 | Debit RX la 98 MHz și diferența num_shortfalls din GET_M0_STATE, dacă API USB este cel puțin 0x0106 |

Fiecare treaptă solicită circa 5 secunde. Pentru RTL se exclud primele patru transferuri ale contorului. Oprirea poate aștepta sfârșitul probei native. Limitele de 4 secunde utile și ±3% din rata cerută sunt criterii de diagnostic ale aplicației. Treapta contează ca stabilă doar cu debit în interval, contor disponibil și zero întreruperi observate. Se oprește la prima eroare de transport, pierdere observată, durată insuficientă sau abatere de debit. Lipsa contorului permite testarea debitului la treapta următoare, dar exclude confirmarea stabilității. Contoarele nu surprind toate pierderile posibile.

Proba scurtă nu măsoară calitatea RF, stabilitatea audio sau limita absolută a receptorului. Nu schimbă rata salvată. Repetă de trei ori cu același cablu, apoi cu hub alimentat și alt cablu, modificând o singură condiție. Notează modelul, firmware-ul, telefonul, Android și rezultatul pe treaptă. Pentru verificarea alimentării este necesar un instrument extern. Verifică separat permisiunea refuzată, scoaterea dispozitivului și anularea. Reconectarea necesită un test nou. Confirmă rata aleasă printr-o [sesiune RX prelungită](SDR-PCM-071.md).

## Referințe

- [HackRF — rate de eșantionare](https://hackrf.readthedocs.io/en/latest/sampling_rate.html). Producătorul recomandă evitarea ratelor sub 8 MS/s.
- [libhackrf — cererea 41 și versiunea USB](https://github.com/greatscottgadgets/hackrf/blob/main/host/libhackrf/src/hackrf.c) și [structura hackrf_m0_state](https://github.com/greatscottgadgets/hackrf/blob/main/host/libhackrf/src/hackrf.h).
- [Osmocom librtlsdr — rtlsdr_set_sample_rate](https://github.com/osmocom/rtl-sdr/blob/master/src/librtlsdr.c) și implementarea locală native/driver/rtl_android.c.
