# Simulare acoperire

Modulul folosește [Radio Propagation Lab](https://github.com/YO4VLS/radio-propagation-lab) 0.1.63-dev. Sursele sunt în `propagation/`, la commitul din `propagation/UPSTREAM.json`.

## Cum se folosește
1. Radio → Simulare acoperire → „Deschide harta”, sau atinge un repetor apropiat. Din Hartă radio: alege stația → „Simulează acoperirea”.
2. Pune repetorul pe amplasamentul real cu „Mută repetorul”. Pozițiile ANCOM sunt rotunjite la circa 1 km.
3. Completează puterea, înălțimea antenei, câștigul, cablul și receptorul. Câmpurile goale nu primesc valori presupuse. Exemplele se aplică numai la atingere și rămân marcate „Exemplu, nu datele repetorului” lângă rezultat, până scrii valorile reale.
4. Alege raza, până la 80 km, și apasă „Calculează acoperirea”. Atinge un loc pentru nivel și profil.

## Legenda
| Treaptă | Peste pragul receptorului | La −120 dBm |
|---|---|---|
| Excelent | 20 dB sau mai mult | peste −100 dBm |
| Bun | 15–20 dB | −105 … −100 dBm |
| Mediu | 8–15 dB | −112 … −105 dBm |
| Slab | 0–8 dB | −120 … −112 dBm |

Sub prag harta rămâne necolorată. Treptele sunt o convenție a ecranului, nu un standard. Pierderea cablului vine din fișa producătorului; conectorii se adaugă manual.

## Ce spune rezultatul și ce nu
- Este o estimare cu modelul [NTIA ITM](https://github.com/NTIA/itm), 20–2000 MHz în acest ecran, peste 1 km de emițător. Nu este o măsurătoare.
- Relieful [Copernicus GLO-90](https://dataspace.copernicus.eu/explore-data/data-collections/copernicus-contributing-missions/collections-description/COP-DEM) este un model al suprafeței, la circa 90 m: cuprinde parțial clădiri și pădure. În afara României trebuie importate dale HGT.
- Implicit se calculează numai ieșirea repetorului. Cu „ambele sensuri”, harta arată marja cea mai mică dintre ieșire și intrare.
- O celulă are 1% din rază: 300 m la 30 km, 800 m la 80 km. Primul kilometru nu se calculează.
- În largul Mării Negre, unde setul [Copernicus nu are dale](https://copernicus-dem-90m.s3.amazonaws.com/readme.html), cota este 0.

## Date și rețea
Calculul este local. Harta OpenStreetMap online pornește numai după acord, separat de cea din APRS. Fișierele simulatorului sunt în `files/rpl_*` și nu intră în copia de siguranță a setărilor.

## Verificat și neverificat
Cei cinci vectori NTIA dau rezultatul oficial, la ±0,1 dB, pe Linux x86_64, ARM64 și ARMv7 (ultimele două prin emularea procesorului). Nu s-a probat pe un telefon real, pe DeX sau față de recepții reale. Ecranul simulatorului este numai în română.
