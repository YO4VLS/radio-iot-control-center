# Corecții după proba cu 0.75.0

Probă făcută de proprietar pe un telefon Samsung cu Android 17. Cauzele sunt separate după cât de sigure sunt.

| Ce s-a văzut | Cauza | Cât de sigur | Ce s-a schimbat |
|---|---|---|---|
| Formatarea unui card SD a durat 85 s | Două scrieri de 64 KB refuzate; după fiecare, comanda următoare a rămas fără rezultat 36–37 s | Măsurat în jurnal; motivul din cititor nu este cunoscut | Discul pornește cu 32 KB, urcă la 64 KB numai după 64 MB fără probleme, iar prima reluare așteaptă 5 s, nu 30 s |
| Hubul apare ca memorie | Hubul are un cititor de carduri (05E3:0764), care se anunță și fără card | Confirmat: prin el a fost formatat cardul | Apare ca cititor de carduri, cu explicație |
| Heltec V3 nu răspunde pe cablu | Varianta „Companion BLE” din MeshCore 1.19.0 nu include interfața USB | Sursa [platformio.ini](https://github.com/meshcore-dev/MeshCore/blob/companion-v1.19.0/variants/heltec_v3/platformio.ini) și [main.cpp](https://github.com/meshcore-dev/MeshCore/blob/companion-v1.19.0/examples/companion_radio/main.cpp) | Mesaj cu explicația, după 20 s în loc de 60 s |
| Heltec T114 nu este găsit | Telefonul nu a anunțat nicio placă; în jurnal era numai cititorul din hub | Cauza (cablu, hub, placă) este necunoscută | Buton „Identifică placa conectată”; plăcile nRF52840 sunt recunoscute dacă apar |

## Pași de probă
1. USB Analyzer → Stocare: formatează același card, prin același hub. Notează durata.
2. Leagă T114 direct la telefon, cu un cablu de date, apoi USB Analyzer → Verifică o placă → Identifică placa conectată. Dacă nu apare, apasă RESET de două ori repede.
3. MeshCore Companion → USB cu Heltec V3: trebuie să apară explicația despre „Companion BLE”.
