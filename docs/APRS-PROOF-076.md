# Confirmarea pachetelor APRS (0.76)

## Cum funcționează
- La urmărirea cu trimiterea poziției, aplicația deschide o a doua conexiune APRS-IS, numai pentru citire (`pass -1`, filtru `b/INDICATIV`).
- Un server nu trimite un pachet înapoi pe conexiunea de pe care a venit, de aceea este nevoie de a doua conexiune.
- Un pachet este confirmat numai dacă indicativul, textul și calea (radio sau internet) se potrivesc cu cel trimis, în cel mult 10 minute.
- Calea arată digipeaterele folosite și iGate-ul de după marcajul `qA?`. Pachetele cu `TCPIP`/`TCPXX`, `qAC`, `qAU` și `qAX` sunt de internet.

## Limite
- Serverul păstrează numai prima copie a unui pachet timp de circa 30 de secunde ([aprsc, dupecheck.c](https://github.com/hessu/aprsc/blob/main/src/dupecheck.c)). Se vede un singur iGate, chiar dacă au auzit mai multe.
- „Neconfirmat” nu dovedește că emisia nu a fost auzită.
- Repetoarele de voce nu raportează ce aud; pentru ele nu există confirmare.
- Pachetele emise din pagina de emisie HackRF și balizele trimise de stație singură nu sunt urmărite.

## Jurnalul „Cât de departe ajung”
- Emisie: distanța este până la prima stație care a auzit pachetul (iGate sau digipeater), după poziția pe care o anunță ea. APRS-IS nu are istoric, deci poziția poate veni la următoarea ei baliză.
- Un digipeater care nu își scrie indicativul (`WIDE1*`) nu primește distanță și nu contează la record.
- Recepție: numai pachete fără digipeater, cu poziția expeditorului. Baloanele și aeronavele apar în listă, dar nu la record. Peste 3000 km poziția este considerată greșită.
- Cel mult 1000 de poziții trimise și 500 de stații, un an, în `aprs/reach.json`. Urmează setarea de păstrare a istoricului APRS.

## Harta de acoperire
- APRS → Setări → „Harta de acoperire”. Pătrate de 0,5, 1, 2 sau 5 km, după locul din care ai emis.
- ✓ auzit: cel puțin jumătate dintre poziții au fost primite de un iGate sau un digipeater; ~ uneori: mai puține; ✕ neauzit: cel puțin 3 poziții, niciuna primită; ? una sau două poziții fără răspuns. Fără pătrat: netestat. Pragurile sunt reguli ale aplicației.
- Emisiile făcute fără internet pe telefon nu intră ca „neauzit”, pentru că nu pot fi verificate.
- Pozițiile care ies din lista de 1000 se adună pe pătrate de 0,5 km și antene (cel mult 5000), un an. La mărimile mai mari ele contează după mijlocul pătratului mic.
- „Neauzit” nu dovedește lipsa acoperirii: pachetele se pot ciocni, iar iGate-ul poate fi oprit.

## Compararea antenelor și a puterilor
- Profilul (antenă și putere) este scris de utilizator; aplicația nu îl măsoară și nu schimbă nimic în stație.
- O pereche are două poziții vecine, trimise cu profiluri diferite, la cel mult 20 de minute și 200 m. Fiecare poziție intră într-o singură pereche.
- Contează numai perechile în care a ajuns una singură. Testul exact McNemar trebuie să dea sub 1%, deci cel puțin 8 astfel de perechi. Pragul este strict pentru că rezultatul se vede după fiecare emisie.
- Rata fiecărui profil are intervalul Wilson de 95%. Ratele a două profiluri nu se compară direct, pentru că au fost obținute în locuri diferite.
- Rezultatul este valabil pentru locul, ora și iGate-urile din probă. APRS-IS nu transmite nivelul semnalului.

## Istoricul propagării
- Pentru fiecare oră cu recepție directă se păstrează numărul de stații și cea mai îndepărtată (cel mult 2000 de ore, un an). Baloanele și aeronavele nu intră.
- „Normal”: distanța depășită numai într-o oră din 20, pe o rază de 20 km, în ultimele 30 de zile, fără ultimele 24 de ore. Cere 20 de ore în 5 zile diferite.
- „Neobișnuit”: cel puțin 1,5 × normalul și cel puțin 30 km peste el. Pragurile sunt alegerea aplicației și trebuie verificate pe date reale.
- O deschidere se anunță o singură dată la 6 ore, sau din nou dacă apare o legătură cu 25% mai lungă. Implicit, anunțul este fără sunet.
- Nu dovedește propagare troposferică: altitudinea, antena și pozițiile greșite dau același semn.

## Probă pe aparate reale
1. „Stație Radtel” → „Pornește urmărirea” → „Trimite poziția”. Telefonul are internet.
2. Sub hartă apare „Radio: aștept confirmarea serverului”, apoi iGate-ul sau „neconfirmat de server” după un minut.
3. Compară cu pagina pachetelor brute de pe aprs.fi.
4. Repetă cu datele mobile oprite: trebuie să scrie că nu s-a putut verifica.
