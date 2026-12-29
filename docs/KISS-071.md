# APRS și KISS — verificări pentru 0.71

Trackerul folosește un singur planificator pentru BLE, SPP, TCP și USB. După închiderea unei sesiuni funcționale așteaptă minimum 5 secunde. După încercări nereușite așteaptă minimum 15, 30, 60 și apoi 120 secunde de la observarea eșecului. Verificarea se face periodic sau la actualizarea poziției. Conexiunile BLE independente din ecran și din controlul stației păstrează politica anterioară.

Un beacon acceptat în coadă poate fi pierdut înainte de scriere. Pentru BLE, succesul ultimului fragment indică rezultatul local [onCharacteristicWrite](https://developer.android.com/reference/android/bluetooth/BluetoothGattCallback#onCharacteristicWrite(android.bluetooth.BluetoothGatt,%20android.bluetooth.BluetoothGattCharacteristic,%20int)). În modul fără răspuns nu dovedește primirea la stație. Pentru USB se urmărește finalizarea transferului, iar pentru SPP și TCP scrierea și golirea fluxului. Niciuna nu confirmă RF. O repetare auzită rămâne un eveniment separat.

## Probe necesare

1. Cu publicarea dezactivată, conectează pe rând fiecare transport. Urmărește întreruperea, indisponibilitatea prelungită și revenirea. Notează modelul, firmware-ul, codul Android și timpii fără identificatori personali.
2. Verifică absența încercărilor simultane, întârzierile minime și oprirea reconectărilor după închiderea trackerului. Compară cu o sesiune APRS-IS simultană.
3. Cu un simulator fără radio verifică fragmentarea la 20 de octeți, refuzul scrierii și întreruperea după primul fragment. Nu trebuie să apară succes local la eroare sau repetare RF simulată ca rezultat fizic.
4. Pe echipament real orice probă TX necesită autorizare separată. Codurile 8 și 147 nu stabilesc singure cauza. Compatibilitatea Ferrite, comportamentul la reapariție și RSSI rămân de verificat.
