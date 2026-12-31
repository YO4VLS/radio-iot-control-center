# Spectru panoramic și scanner DAB (0.76)

## Cum funcționează
- Receptorul se mută din bucată în bucată. Din fiecare se folosesc numai cei 70% din mijloc, unde nivelul este corect.
- Câștigul rămâne fix în timpul scanării, altfel imaginea ar avea trepte: valoarea ta manuală sau, pe automat, 29,7 dB la RTL-SDR și câștigul găsit de aplicație la HackRF.
- Nivelurile sunt dBFS, relative. Nu sunt dBm.
- Scanarea continuă cu altă pagină deschisă sau cu ecranul stins, până o oprești sau schimbi frecvența. La oprire revin frecvența și modul de dinainte.

| Banda | Pași cu RTL-SDR, 2,4 MHz | Pași cu HackRF, 20 MHz |
|---|---|---|
| TV, 470–694 MHz | 134 | 17 |
| DAB, 174–240 MHz | 38, câte unul pe bloc | 5 |

Durata reală a unei treceri apare în pagină. Pe telefon nu a fost măsurată încă.

## Ce înseamnă „canal ocupat”
Un canal apare dacă are lățimea potrivită, este aproape uniform și nivelul scade pe ambele părți. Este recunoaștere după formă, nu decodare:
- un semnal foarte puternic poate crea canale false prin suprasarcină;
- un semnal slab sau cu ecouri puternice poate lipsi;
- numele multiplexului și posturile vin din decodarea DAB, descrisă în `docs/DAB-IDENT-076.md`; imaginea singură nu le poate da.

## Scannerul DAB
- 38 de blocuri, 5A–13F. Cu „Semnale slabe” se strâng zece imagini pe pas și se face media între treceri.
- Un bloc se notează și se anunță după două treceri la rând. Același bloc nu se anunță din nou timp de 6 ore de la ultima auzire.

## Limite de hardware
- DVB-T2 ocupă aproape 8 MHz, iar RTL-SDR dă stabil circa 2,4 MHz. Imaginea TV nu se poate decoda cu el.
- Un bloc DAB are 1,536 MHz și încape în RTL-SDR.

## Probă pe aparat
1. RTL-SDR V4 și antenă pentru UHF: scanează TV o trecere completă. Notează durata și canalele găsite; compară cu un televizor.
2. Scanează DAB cu „Semnale slabe” cel puțin 10 minute, apoi stinge ecranul alte 10 minute.
3. Repetă cu HackRF la 20 MHz.
4. Deschide SDR în timpul scanării și schimbă frecvența: scanarea trebuie să se oprească, iar recepția să rămână unde ai ales.
