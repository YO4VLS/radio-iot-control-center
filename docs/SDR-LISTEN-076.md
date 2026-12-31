# Ascultare SDR în 0.76: filtre, stereo, posturi FM

Stare: verificat cu semnale simulate și pe emulator. **Neprobat încă pe un receptor real.**

## Filtrul canalului
- Sunet → Filtru: lățimi gata făcute pentru fiecare mod. „Obișnuit” este filtrul de până acum, neschimbat.
- Pe grafic: mărește cu două degete până apar semnele galbene de pe marginile filtrului, apoi trage de ele. În SSB fiecare margine se mișcă separat; în FM și AM, amândouă odată.
- Alegerea se păstrează pentru fiecare mod. Cu APRS, AIS sau un decodor pornit se folosește filtrul obișnuit, ca decodarea să nu se strice.

| Mod | Obișnuit | Limite |
|---|---|---|
| NFM | 16 kHz | 6–30 kHz |
| WFM | 200 kHz | 80–240 kHz |
| AM | 10 kHz | 3–20 kHz |
| USB, LSB | 250–3050 Hz | 0–6000 Hz, cel puțin 200 Hz |

## Stereo
- Formula este cea din Recomandarea ITU-R BS.450: suma (L+R)/2, diferența (L−R)/2 pe subpurtătoarea de 38 kHz și pilotul de 19 kHz.
- Pilotul trebuie să fie peste zgomot. Între 42 și 28 dB sunetul trece treptat din stereo în mono.
- Separare măsurată în teste, cu semnal simulat curat: peste 27 dB. Receptorul real, antena și ecourile o pot micșora.
- Înregistrările, RDS și decodoarele primesc în continuare suma mono.
- Cere mai mult calcul decât mono; consumul real pe telefon nu a fost măsurat.

## Căutarea posturilor FM
- Benzi → Posturi FM → „Caută posturi”. Receptorul trebuie să fie pornit, cu cel puțin 1 MHz lățime.
- Un post se recunoaște după lățime și după nivelul peste zgomot, pe pași de 100 kHz. Un post slab lângă unul foarte puternic poate lipsi, iar un semnal fals produs de suprasarcină poate apărea.
- „Citește numele” ascultă fiecare post cel mult 7 secunde. Un post fără RDS sau prea slab rămâne fără nume.

## Probă pe aparat
1. RTL-SDR V4, 2 MHz, un post FM puternic, căști: lângă frecvență trebuie să scrie „stereo”.
2. Oprește și pornește „Stereo la posturile FM”: diferența trebuie să se audă, fără întreruperi lungi.
3. „Caută posturi”, apoi „Citește numele”. Compară cu lista de pe un radio obișnuit.
4. SSB în 80 sau 40 m: trage marginea de sus a filtrului sub 2,4 kHz când apare o stație vecină.
