# Probe fizice pentru 0.77.0

Codul a trecut testele JVM și emulatoarele. Pașii de mai jos nu au fost făcuți pe aparate reale. [Probele 0.76.0](PROBE-076.md) rămân valabile.

## Înainte
1. Fă o copie de siguranță din aplicație și instalează APK-ul semnat peste versiunea existentă.
2. Dacă Android refuză instalarea, nu dezinstala. Păstrează mesajul.
3. În Diagnostice trebuie să scrie 0.77.0.

## 1. Simulare acoperire
1. Alege un repetor cunoscut, mută-l pe locul real, scrie înălțimea și puterea, apoi calculează. Notează durata.
2. Atinge 3–4 locuri unde știi cum se aude și compară. [Detalii](COVERAGE-076.md)

## 2. APRS
1. Lipește un link aprs.fi în „Caută indicativ”, cu urmărirea prin internet pornită. Stația trebuie să apară la următorul ei pachet, fără reconectare.
2. Scrie un indicativ fără număr, cu cheia aprs.fi pusă. Compară lista cu „Other SSIDs” de pe aprs.fi.
3. Urmărește o stație mobilă câteva ore, cu o pauză de peste două ore. Traseul vechi rămâne, iar linia se întrerupe.
4. Schimbă „Traseu arătat” din fișa stației.
