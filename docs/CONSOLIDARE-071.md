# Consolidare pentru 0.71.0

Bază 76a4d7b, 0.70.0 (75). Backlogul v0.70 rămâne cumulativ. Starea se aplică numai lucrării menționate. „Implementat” indică sursa, „testat automat” cere un test identificabil, „validat fizic” cere model, firmware, versiune, durată și rezultat reproductibil. „Limitat” indică dependențe, „incompatibil” cere dovezi explicite. Restul este planificat.

## 0. Inventar parțial

12 ramuri, 53 PR-uri dintre care 49 integrate. 246 fișiere Kotlin în app, 86 suite *Test.kt. [CI main](https://github.com/YO4VLS/radio-iot-control-center/actions/runs/52373877841) reușit. Vârfurile PR #21, #22, #42 au CI istoric reușit. Nu am găsit rulare pull_request pentru vârful ramurii #1. Rezultatele vechi nu acoperă portarea. Lipsesc auditul tuturor rulărilor și regresiile complete.

- #42 (82096c8, documentație pe 0.59) rămâne specificație. A01 → 3, A02 → 2/13, A03 → 4, A04 → 5, A05 → 9, A06 → 8, A07 → 7, A08 → 10. Păstrăm navigarea și limba din 0.69, playerul online, QO-100 și mesajul pentru permisiunea USB din 0.70. Mutarea dialogului sistemului în DeX este limitată de Android.
- #1 (0650f6e) are deja echivalente în main pentru navigare, smoke și loturi NSD. De retestat pe API 37 cu închidere în timpul descoperirii, înainte de orice portare. Păstrăm loturile suplimentare din main.
- #21 (e91f47f) și #22 (a048752) pornesc de la 0.39. Portare separată în etapa 12, fără suprascriere MainActivity, SmokeInstrumentation sau backlog.

## Ordine și criterii de verificare

1. USB implementat parțial. DiskOperation separă anularea de scriere și ștergere. Politica testată automat local în 24 de verificări JVM extrase din UsbStorageV66Test. De testat în CI pe imagini RAM, apoi pe telefon cu suport sacrificabil autorizat. Verifică refuzul ieșirii în timpul scrierii, anularea testului de capacitate, finalizarea flush și lipsa reluării la reconectare. Repetă cu stick, SSD, SD și adaptor. Planificate SDR, diagnostic pe rate, KISS, decodoare și meteo.
2. Planificat raport pe sesiune, măsurat/estimat/indisponibil, export anonimizat TXT și JSON, teste de clasificare și confidențialitate.
3. Planificat player și stare independentă de Activity, teste de rotire, recreare, Fold și DeX.
4. Planificat arbitraj USB, serial, BLE/SPP și rețea, teste de concurență și reconectare fără reluarea scrierilor.
5. Planificat spațiu de lucru DeX și accesibilitate, test cu tastatură, mouse și TalkBack.
6. Planificat CAT documentat și server opțional, verificare RX întâi, PTT manual cu watchdog numai cu acord.
7. Planificat import CHIRP, backup și readback, refuz firmware incompatibil.
8. Planificat gateway dual 433/868 dezactivat implicit, simulare bucle și redacție mesaje.
9. Planificat RoLink prin API autorizat, test TLS și fallback WebView.
10. Planificat NanoVNA/tinySA, comparație cu capturi de referință și export.
11. Planificat OAuth și inventar IoT, teste separate de autentificare și entități la ambele locații.
12. Planificat BlackviewLabCore și BlackviewRadioLab cu BlackviewLabTest, diagnostic pasiv și export SAF. Separat SitePlan, SiteStore, SitePanel, SitePlanView și SitePlanV40Test, verificare scară, PDF și restaurare.
13. Planificat audit permisiuni, secrete, TLS, backup, consum și licențe.
14. Planificat JVM, nativ, API 26/30/33/34/35/37 după disponibilitate și matrice fizică separată. APK CI temporar, fără publicare sau integrare automată.
