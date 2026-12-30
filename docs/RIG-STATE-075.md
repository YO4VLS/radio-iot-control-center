# Controlul stației la distanță (0.75)

Urmărirea stării numai citește. Schimbarea frecvenței și a modului este descrisă mai jos.

Pagina „Stații la distanță” întreabă stația de circa două ori pe secundă și arată ce răspunde. Nu schimbă frecvența sau modul și nu pornește emisia: `AskOnly` lasă spre cablu numai întrebările enumerate mai jos și, separat, setările și PTT-ul descrise în secțiunile lor. Butoanele vechi „Aplică frecvența” și „Aplică modul” din cardul „Control CAT prin Hamlib” rămân separate și schimbă stația numai când le apeși.

**Neverificat pe stații reale.** Testele folosesc stații simulate.

## Ce se întreabă
| Stație | Întrebări | Semnal | SWR în emisie |
|---|---|---|---|
| rigctld | `f`, `m`, `t`, `l STRENGTH`, `l SWR` | dB față de S9, de la Hamlib | raport, de la Hamlib |
| FT-817 / 818 / 857 / 897 | opcode `03`, `E7`, `F7` | 4 biți, S0–S9+60 | nu se afișează |
| FT-991 / 991A | `ID;` `FA;` `MD0;` `TX;` `SM0;` `RM6;` | tabel Hamlib | poziția acului, în % |
| FT-710, FTDX10, FTDX101 | aceleași | poziția acului, în % | poziția acului, în % |
| X6100 | CI-V A4: `03`, `25 00`, `04`, `26 00`, `15 02`, `15 12`, `1C 00` | tabel Hamlib, aproximativ | poziția acului, în % |
| X6200 | aceleași, CI-V A4 | poziția acului, în % | poziția acului, în % |
| G90 | aceleași, CI-V 88, apoi 70 | poziția acului, în % | poziția acului, în % |

## Schimbarea frecvenței și a modului
- Este oprită până bifezi acordul, care ține numai pentru legătura curentă.
- Înainte de trimitere, aplicația citește starea; dacă stația raportează emisie, nu trimite nimic. O stație care nu raportează emisia nu poate fi verificată așa.
- Comanda pleacă o singură dată. După o întrerupere nu se repetă; aplicația spune că nu știe dacă a ajuns.
- După trimitere, starea se recitește și se compară cu ce ai cerut.
- `AskOnly.set` acceptă numai aceste forme; PTT nu trece pe aici, iar puterea și antena nu trec deloc.

| Stație | Frecvență | Mod |
|---|---|---|
| rigctld | `F <Hz>` | `M <mod> 0` |
| FT-817 / 818 / 857 / 897 | opcode `01`, pas de 10 Hz | opcode `07` |
| FT-991 / 991A și celelalte cu text | `FA…;` | `MD0…;` |
| Xiegu | `25 00` dacă stația răspunde la el, altfel `05` | `26 00` cu filtrul păstrat, altfel `06` |

Aplicația nu verifică limitele benzilor de radioamator.

## Sunetul prin cablu
Merge numai dacă stația sau interfața ei (de exemplu Digirig sau SCU-17) are placă de sunet USB pe care Android o vede. Nu am confirmat ce modele Xiegu o au.
- Aplicația cere permisiunea pentru microfon, pentru că Android tratează placa drept microfon. Sunetul nu este înregistrat.
- Ieșirea este aleasă explicit: căști cu fir, Bluetooth, apoi difuzorul; niciodată USB. În primele 0,3 secunde redă liniște și verifică traseul, apoi îl verifică la fiecare 0,1 secunde. O schimbare a traseului poate deci ajunge în stație cel mult pentru un timp foarte scurt.
- **Ține VOX oprit pe stație.** Android poate trimite alte sunete ale telefonului (notificări, muzică) în placa USB; aplicația nu le poate opri.
- Cu aplicația în fundal, Android oprește de obicei sunetul primit de la microfon sau placă.

Corecția Doppler pentru stație este în „Ascultă trecerea”.

## Emisia (PTT)
- Acord separat, cu întrebare, numai pentru legătura curentă.
- Emisia ține cât apeși butonul. Se oprește la ridicarea degetului, la ieșirea din pagină, când fereastra pierde focusul, după 3 minute sau dacă pagina nu mai dă semn timp de o secundă.
- Pornește numai dacă stația raportează că recepționează. O stație care nu raportează emisia este refuzată, pentru că oprirea nu ar putea fi confirmată.
- Oprirea se trimite de până la patru ori și se verifică prin recitire. Dacă nu este confirmată, avertismentul roșu rămâne și nu mai poți porni emisia până la confirmare sau până spui că ai verificat stația.
- **Limită de neocolit:** dacă legătura cade în timpul emisiei, comanda de oprire nu mai ajunge. Aplicația încearcă să se reconecteze și trimite oprirea prima. Dacă Android închide forțat aplicația, nici asta nu se întâmplă. Activează TOT în stație.
- Vocea vine din microfonul stației.

| Stație | Pornire | Oprire | Verificare |
|---|---|---|---|
| rigctld | `T 1` | `T 0` | `t` |
| FT-817 / 818 / 857 / 897 | opcode `08` | opcode `88` | `F7`, bitul 7 |
| FT-991 / 991A și celelalte cu text | `TX1;` | `TX0;` | `TX;` |
| Xiegu | `1C 00 01` | `1C 00 00` | `1C 00` |

### Probă
Numai pe sarcină artificială, cu puterea minimă și TOT activ, lângă stație: apăsare scurtă, apăsare de 10 secunde, schimbarea aplicației cât ții apăsat, apoi, la final, scoaterea cablului de rețea timp de câteva secunde. Ține la îndemână butonul de pornire al stației.

## De unde vin datele
- **Document oficial:** [tabelul CI-V X6200, firmware 1.0.6](https://radioddity.s3.amazonaws.com/2025-06-20_Xiegu_X6200_CI-V_Implementation_of_Firmware_V1.0.6.pdf) — adresa A4, 19200 baud, CAT pe al doilea port serial, `15 02`, `15 12`, `1C 00`, `25`, `26`. Tabelul lui nu cuprinde `03` și `04`, dar `03` apare în exemplu.
- **Implementări independente, nu documente ale producătorului:** [Hamlib](https://github.com/Hamlib/Hamlib) (`ft857.c`, `ft817.c`, `ft991.c`, `newcat.c`, `xiegu.c`) și [flrig](https://github.com/w1hkj/flrig) (`FT857D`, `FT991A`, `X6100`, `Xiegu-G90`). Sunt de acord asupra întrebărilor folosite pentru frecvență și semnal la FT-857, FT-991A și X6100 și asupra adreselor A4 și 88.
- **Neverificat în sursa oficială:** manualele CAT Yaesu și cele X6100 și G90 nu au putut fi deschise la scrierea codului. Bitul de emisie FT-857 vine numai din Hamlib.
- **Presupunere:** X6100 are CAT pe ultimul port serial, ca X6200. Pagina permite alegerea celuilalt port.

## Limite
- Viteza CAT nu se ghicește. La o viteză greșită, o stație Yaesu veche ar putea înțelege altă comandă; pune în aplicație viteza din meniul stației (flrig pornește de la 4800 la FT-857).
- După scoaterea cablului USB, Android poate cere din nou acordul; atunci apasă iar „Urmărește starea”.
- Conexiunea ține cât timp aplicația este deschisă; în fundal Android o poate opri.
- rigctld nu cere parolă: folosește-l numai în rețeaua proprie sau prin Tailscale.
- Doi adaptori USB de același fel nu pot fi deosebiți după reconectare.

## Probă, fără emisie
După pașii 1–4, bifează acordul, trimite o frecvență și un mod din banda în care ascultă stația și compară cu ecranul ei. Încearcă și butoanele „− Pas” și „+ Pas”.

1. FT-857: cablu CAT, 4800 baud, „Urmărește starea”. Rotește butonul de frecvență, schimbă modul și compară acul cu nivelul afișat.
2. X6100: portul „Automat”. Dacă nu răspunde, încearcă „Primul port” și notează care a mers.
3. Ambele stații simultan, prin rigctld, pe două porturi.
4. Oprește și pornește stația sau rețeaua: valorile trebuie să dispară și să revină singure.
5. „Emisie” și SWR se verifică numai dacă emiți tu din stație, pe sarcină artificială.
