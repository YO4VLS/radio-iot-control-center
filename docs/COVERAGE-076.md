# Simulare acoperire

Modulul folosește [Radio Propagation Lab](https://github.com/YO4VLS/radio-propagation-lab) 0.1.64-dev. Sursele sunt în `propagation/`, la commitul din `propagation/UPSTREAM.json`.

## Cum se folosește
1. Radio → Simulare acoperire → „Deschide harta”, sau atinge un repetor apropiat. Din Hartă radio: alege stația → „Simulează acoperirea”.
2. Pune repetorul pe amplasamentul real cu „Mută repetorul”. Pozițiile ANCOM sunt rotunjite la circa 1 km.
3. Scrie frecvența și înălțimea antenei; puterea ajută. Apasă „Calculează acoperirea”. Raza se alege singură, până la 150 km.
4. Atinge un loc: vezi nivelul, obstacolul principal și cum se schimbă semnalul pe acea direcție.
5. „Avansat” deschide antena, cablul, receptorul, intrarea repetorului, raza și mediul. Completează doar ce știi.

Ce lipsește este enumerat lângă rezultat: câștigul și cablul se lasă deoparte, receptorul de reper este la 1,5 m, fără câștig, iar fără putere se folosesc 10 W. Exemplele se aplică numai la atingere și rămân marcate „Exemplu, nu datele repetorului”.

## Legenda
| Treaptă | Peste pragul receptorului | La −120 dBm |
|---|---|---|
| Foarte puternic | 47 dB sau mai mult | peste −73 dBm (S9+20) |
| Puternic | 27–47 dB | −93 … −73 dBm (S9) |
| Mediu | 15–27 dB | −105 … −93 dBm (S7) |
| Slab | 7–15 dB | −113 … −105 dBm |
| La limită | 0–7 dB | −120 … −113 dBm |

Sub prag harta rămâne necolorată. Reperele S sunt cele IARU Regiunea 1 peste 30 MHz; numele treptelor sunt ale ecranului. „Bate bine până la” este distanța până la care e acoperită cel puțin 70% din suprafață.

## Ce spune rezultatul și ce nu
- Este o estimare cu modelul [NTIA ITM](https://github.com/NTIA/itm), 20–2000 MHz în acest ecran, peste 1 km de emițător. Nu este o măsurătoare.
- Relieful [Copernicus GLO-90](https://dataspace.copernicus.eu/explore-data/data-collections/copernicus-contributing-missions/collections-description/COP-DEM) este un model al suprafeței, la circa 90 m: cuprinde parțial clădiri și pădure. În afara României trebuie importate dale HGT.
- Implicit se calculează numai ieșirea repetorului. Cu „ambele sensuri”, harta arată marja cea mai mică dintre ieșire și intrare.
- O celulă are 1% din rază: 300 m la 30 km, 1,5 km la 150 km. Primul kilometru nu se calculează.
- În largul Mării Negre, unde setul [Copernicus nu are dale](https://copernicus-dem-90m.s3.amazonaws.com/readme.html), cota este 0.

## Date și rețea
Calculul este local. Harta OpenStreetMap online pornește numai după acord, separat de cea din APRS. Fișierele simulatorului sunt în `files/rpl_*` și nu intră în copia de siguranță a setărilor.

## Verificat și neverificat
Cei cinci vectori NTIA dau rezultatul oficial, la ±0,1 dB, pe Linux x86_64, ARM64 și ARMv7 (ultimele două prin emularea procesorului). Nu s-a probat pe un telefon real, pe DeX sau față de recepții reale. Ecranul simulatorului este numai în română.
