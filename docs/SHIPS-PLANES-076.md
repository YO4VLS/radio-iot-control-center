# Nave și avioane (AIS și ADS-B)

Pagina „Nave și avioane” arată ce aude receptorul propriu. Nu cere nimic de pe internet, nu emite și nu păstrează lista după închiderea aplicației.

## Ce se decodează
- **AIS:** tipurile 1, 2, 3, 4, 5, 9, 14, 18, 19, 21, 24 și 27. Celelalte arată numai cine a transmis.
- **Canale AIS:** 161,975 și 162,025 MHz deodată, dacă lățimea receptorului le cuprinde pe amândouă. Al doilea canal este prelucrat pe firul decodoarelor; dacă telefonul nu ține pasul, blocurile lui pot fi sărite.
- **ADS-B:** indicativ, categorie, altitudine, poziție, viteză, drum, urcare, cod transponder, stare de urgență, altitudine și cap alese pe pilotul automat.
- Se acceptă numai mesaje cu suma de control corectă. Nu se corectează erori.

## Pozițiile avioanelor
Un avion își transmite poziția în două jumătăți, pară și impară. Prima poziție cere ambele jumătăți în cel mult 10 secunde. Apoi ajunge un singur mesaj, raportat la ultima poziție cunoscută. O deplasare imposibilă șterge poziția și calculul începe din nou. Un avion auzit prima dată la sol are nevoie de locul receptorului.

## Limite
- Altitudinea codată Gillham și înălțimea GNSS sunt numai semnalate.
- Numele, destinația, dimensiunile și starea navei sunt introduse de oameni și pot fi greșite.
- Țara vine din numărul MMSI. Sunt folosite numai codurile pe care coincid două tabele publice (pyais și OpenCPN).
- Nu este echipament de navigație și nu servește la evitarea coliziunilor.

## Surse
- AIS: [descrierea protocolului AIVDM din proiectul gpsd](https://gpsd.gitlab.io/gpsd/AIVDM.html), care urmează ITU-R M.1371.
- ADS-B: mesajele publice de probă și valorile așteptate din [pyModeS](https://github.com/junzis/pyModeS).
- Mesaje AIS de probă: [pyais](https://github.com/M0r13n/pyais).
Codul este scris separat; din aceste proiecte s-au folosit numai descrierea și exemplele.

## Verificat și neverificat
Verificat pe calculator: mesajele publice, perechile de poziții, expirarea, alarmele și recepția unui semnal AIS sintetic la 50 kHz de canalul principal. **Neverificat cu semnale reale.**

## Probă
1. Antenă pentru 1090 MHz la fereastră sau afară, pagina „Nave și avioane” → Avioane → „Ascultă avioanele”.
2. Compară două avioane cu o hartă publică: indicativ, altitudine, poziție.
3. Aproape de Dunăre sau de mare: Nave → „Ascultă navele”. Verifică dacă în fișe apar ambele canale.
