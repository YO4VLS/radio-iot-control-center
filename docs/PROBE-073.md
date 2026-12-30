# Probe fizice pentru 0.73.0

Codul a trecut testele JVM și emulatoarele API 35 și 37. Niciun pas de mai jos nu a fost făcut încă pe aparate reale. Notează modelul, versiunea Android și ora, apoi trimite jurnalul din Diagnostice. Verifică înainte să nu conțină date personale.

## Înainte
1. Fă o copie de siguranță din aplicație și instalează APK-ul semnat peste versiunea existentă.
2. Dacă Android refuză instalarea, nu dezinstala. Păstrează mesajul.

## Recepție SDR (prima, cea mai importantă)
1. RTL-SDR V4, 439,075 MHz NFM, 2,048 MS/s, player pornit, telefon scos de la încărcat, 30 de minute; apoi 60 și 120.
2. La final: Diagnostice → „Salvează istoricul”. Compară cu [probele 0.72](SDR-USB-072.md).
3. În timpul recepției schimbă pagina. Bara de jos trebuie să arate frecvența și să oprească sunetul fără să oprească recepția.
4. Redă o înregistrare. Sunetul SDR trebuie să se oprească, iar recepția să continue.

## Un aparat, un singur modul
1. Cu recepția pornită pe HackRF, încearcă emisia sau diagnosticul SDR, fără să emiți. Așteptat: mesaj care spune cine folosește aparatul.
2. Conectează terminalul serial la o placă, apoi deschide Firmware pentru același port. Așteptat: refuz, apoi acces după deconectarea terminalului.
3. Dacă apare „folosit acum de” deși modulul este închis, notează pașii: aparatul nu a fost eliberat.

## Conexiuni în alte pagini
1. Conectează MQTT, DX Cluster și terminalul serial, treci pe altă pagină 5 minute și revino. Mesajele dintre timp trebuie să fie acolo.
2. Atinge sigla: oprește și reconectează MQTT, un nod mesh și receptorul SDR.
3. Pune aplicația în fundal 10 minute și notează ce conexiuni s-au oprit. Android le poate opri; nu au serviciu propriu.

## Home Assistant
1. Autentificare OAuth2 pe fiecare locație, apoi citirea entităților. Repetă cu un token manual.
2. O comandă către un consumator sigur, de exemplu un bec, cu confirmare.
3. Schimbă adresa. Tokenul trebuie să dispară.

## Fold, tabletă și DeX
1. Completează câmpurile din MQTT, apoi rotește, pliază și depliază. Câmpurile trebuie să rămână.
2. Fold deschis: două coloane de carduri. Încearcă și Setări → „Aranjarea paginilor”.
3. Intră și ieși din DeX, cu cablu și wireless. Pagina se poate reface, iar conexiunile deschise numai în ea se pot închide.
4. **Nu** roti, nu plia și nu intra în DeX în timpul unei scrieri reale de firmware doar ca probă. Protecția este testată numai în logică.

## APRS cu Radtel RT-950 Pro
Schimbă urmărirea internet → stație → internet cu ecranul deschis. Emisia cere confirmare și se face numai cu indicativul tău autorizat. Vezi și [reconectarea Bluetooth](APRS-BLUETOOTH-072.md).
