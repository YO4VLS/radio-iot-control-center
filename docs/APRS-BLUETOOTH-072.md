# APRS prin Bluetooth, 0.72

## Codurile de deconectare

| Cod | Semnificație | Sursa |
|---|---|---|
| 8 | Legătura radio s-a pierdut (timeout de supraveghere). La o citire sau scriere GATT, același număr înseamnă autorizare insuficientă. | [Zephyr, hci_types.h](https://github.com/zephyrproject-rtos/zephyr/blob/main/include/zephyr/bluetooth/hci_types.h), [ESP-IDF, gatt_api.h](https://github.com/espressif/esp-idf/blob/master/components/bt/host/bluedroid/stack/include/stack/gatt_api.h), [Nordic, GattError](https://github.com/NordicSemiconductor/Android-BLE-Library/blob/main/ble/src/main/java/no/nordicsemi/android/ble/error/GattError.java) |
| 19 | Închisă de cealaltă parte, adică de stație | aceleași |
| 22 | Închisă de partea locală, adică de telefon. Aplicația spunea greșit că a închis-o stația. | aceleași |
| 34 | Fără răspuns la protocolul de legătură | ESP-IDF, Nordic |
| 62 | Legătura nu s-a stabilit | aceleași |
| 147 | `GATT_CONNECTION_TIMEOUT`: dispozitivul nu a fost găsit la timp. Constantă din SDK 35; Nordic notează „Android 15”. | `android.jar` SDK 35, Nordic |

## Reapariția stației

Trackerul alternează o încercare directă de 15 secunde cu o așteptare Android (`autoConnect`) de 1, 2, 4, apoi 5 minute. În așteptare, telefonul se conectează singur când aude stația. Un pas care se termină imediat este urmat de o pauză de 15 secunde.

Nordic avertizează că `autoConnect` merge mai slab pe telefoane vechi și eșuează la dispozitivele neasociate cu adresă privată variabilă ([ConnectRequest](https://github.com/NordicSemiconductor/Android-BLE-Library/blob/main/ble/src/main/java/no/nordicsemi/android/ble/ConnectRequest.java)). De aceea încercările directe continuă.

Conexiunea pornită manual din pagina APRS rămâne la trei încercări. După reconectare, trackerul trimite din nou poziția numai dacă emisia a fost permisă la pornirea sesiunii, ca înainte.

## Semnalul

Se citește la 15 secunde, cât timp stația este conectată. Pragurile (puternic de la −65, bun de la −80, slab de la −90 dBm) sunt orientative, alese pentru aplicație, nu preluate dintr-un standard. Jurnalul păstrează prima valoare și scăderile clare.

## Probe rămase, pe echipament

1. Tracker pornit numai pentru recepție, cu RT-950 Pro. Notează semnalul lângă stație și la 10 m.
2. Oprește stația 30 de secunde, apoi pornește-o. Notează timpul până la reconectare. Repetă cu 5 și 20 de minute, cu ecranul stins.
3. Depărtează-te până se pierde legătura, apoi revino. Notează codul din jurnal.
4. Oprește și pornește Bluetooth-ul telefonului.
5. Repetă pașii 1–4 cu firmware-ul Ferrite.
