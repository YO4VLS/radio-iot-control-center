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

## Probă pe aparate reale
1. „Stație Radtel” → „Pornește urmărirea” → „Trimite poziția”. Telefonul are internet.
2. Sub hartă apare „Radio: aștept confirmarea serverului”, apoi iGate-ul sau „neconfirmat de server” după un minut.
3. Compară cu pagina pachetelor brute de pe aprs.fi.
4. Repetă cu datele mobile oprite: trebuie să scrie că nu s-a putut verifica.
