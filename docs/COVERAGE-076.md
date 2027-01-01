# Simulare acoperire

Modulul folosește [Radio Propagation Lab](https://github.com/YO4VLS/radio-propagation-lab) 0.1.62-dev. Sursele sunt în `propagation/`, la commitul din `propagation/UPSTREAM.json`.

## Cum se folosește
1. Radio → Simulare acoperire → „Deschide harta”, sau atinge un repetor apropiat. Din Hartă radio: alege stația → „Simulează acoperirea”.
2. Mută TX pe amplasamentul real. Pozițiile ANCOM sunt rotunjite la circa 1 km.
3. Completează puterea, înălțimea antenei, câștigul și datele receptorului. Câmpurile goale nu primesc valori presupuse.
4. „Calculează acoperirea ITM”. Atinge o celulă pentru nivel și profil.

## Ce spune rezultatul și ce nu
- Este o estimare cu modelul [NTIA ITM](https://github.com/NTIA/itm), 20–2000 MHz în acest ecran, peste 1 km de emițător. Nu este o măsurătoare.
- Relieful [Copernicus GLO-90](https://dataspace.copernicus.eu/explore-data/data-collections/copernicus-contributing-missions/collections-description/COP-DEM) este un model al suprafeței, la circa 90 m: cuprinde parțial clădiri și pădure. În afara României trebuie importate dale HGT.
- Intrarea și ieșirea repetorului se calculează separat; harta arată marja cea mai mică dintre ele.

## Date și rețea
Calculul este local. Harta OpenStreetMap online pornește numai după acord, separat de cea din APRS. Fișierele simulatorului sunt în `files/rpl_*` și nu intră în copia de siguranță a setărilor.

## Verificat și neverificat
Cei cinci vectori NTIA dau rezultatul oficial, la ±0,1 dB, pe Linux x86_64, ARM64 și ARMv7 (ultimele două prin emularea procesorului). Nu s-a probat pe un telefon real, pe DeX sau față de recepții reale. Ecranul simulatorului este numai în română.
