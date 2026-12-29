# Consum SDR și diagnostic mesh (etapa 0.72)

## Consum
- Demodulatorul ține starea în variabile locale și citește filtrul dintr-o zonă continuă. `SdrDemodulatorSameV72Test` îl compară cu versiunea din v0.71: aceleași eșantioane, la patru rate și toate modurile.
- Pe un PC, la 2,048 MS/s, timpul de calcul a scăzut cu 11–28%, după mod. **Pe telefon nu este măsurat**; procesorul și compilatorul Android sunt altele.
- Textele de stare se refac de două ori pe secundă. Imaginea spectrului rămâne la 12 cadre pe secundă.
- Proba: aceeași frecvență și rată, 30 de minute, telefon scos de la încărcat, ecran stins. Compară în Diagnostice → Istoric pe sesiuni procesorul și puterea medie. Stickul este alimentat tot din telefon, deci o parte din consum nu poate scădea din aplicație.

## Mesh
Aplicația întreabă numai nodul conectat, cel mult o dată pe minut și numai cu pagina Diagnostice deschisă. Nu emite radio.

| Valoare | Sursa |
|---|---|
| MeshCore: zgomot, timp de emisie, pachete | `CMD_GET_STATS`, protocol 8 sau mai nou: [MyMesh.cpp](https://github.com/meshcore-dev/MeshCore/blob/main/examples/companion_radio/MyMesh.cpp) |
| Meshtastic: canal ocupat, emisie, pachete | `DeviceMetrics`, `LocalStats`: [telemetry.proto](https://github.com/meshtastic/protobufs/blob/master/meshtastic/telemetry.proto) |
| Pragurile 25% și 40% pentru canal | firmware Meshtastic: [airtime.h](https://github.com/meshtastic/firmware/blob/master/src/airtime.h) |

Praguri alese de noi, fără standard: 20% pachete stricate din cel puțin 50, zgomot peste −95 dBm, jumătate din cel puțin 4 mesaje neconfirmate, ceas decalat cu 5 minute, baterie 20%.

Limite: MeshCore nu raportează ocuparea canalului. Timpul lui de emisie este media de la pornire, nu ultima oră, deci nu dovedește respectarea limitei legale.
