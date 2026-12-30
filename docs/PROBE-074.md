# Probe fizice pentru 0.74.0

Codul a trecut testele JVM; panoul, filele, ecranul complet și schimbarea unei taste sunt încercate și pe emulatoarele API 35 și 37, la 1280 dp. Niciun pas de mai jos nu a fost făcut încă pe aparate reale. Notează modelul, versiunea Android, rezoluția monitorului și ora, apoi trimite jurnalul din Diagnostice. Verifică înainte să nu conțină date personale.

[Probele 0.73.0](PROBE-073.md) rămân valabile. **Prima rămâne recepția RTL-SDR V4 de 30 de minute**; fă-o fără panou alăturat, ca rezultatul să se poată compara.

## Înainte
1. Fă o copie de siguranță din aplicație și instalează APK-ul semnat peste versiunea existentă.
2. Dacă Android refuză instalarea, nu dezinstala. Păstrează mesajul.

## Panoul alăturat (DeX, tabletă orizontală)
Apare de la 896 dp lățime rămasă lângă meniu. Pe telefon nu există.
1. Butonul „Panou alăturat” sau Ctrl + D. Deschide MQTT, apoi alt modul, până la patru file. Completează un câmp, treci pe altă filă și revino: textul trebuie să rămână.
2. Trage bara dintre pagină și panou cu mouse-ul și cu degetul, apoi schimbă pagina. Panoul trebuie să rămână la fel.
3. Încearcă cele cinci spații de lucru. Niciunul nu trebuie să pornească o conexiune, recepția sau emisia.
4. Ecran complet cu butonul din antet și cu F11; ieși cu Înapoi, Esc și F11.
5. Repetă la 1920×1080 și 2560×1440, cu DeX prin cablu și wireless.

## APRS, hartă și mesh alături
1. Pornește recepția SDR cu decodarea APRS, cu pagina APRS închisă și panoul APRS deschis. Stațiile trebuie să apară în panou, iar după deschiderea paginii APRS să nu fie dublate.
2. Pornește urmărirea APRS fără emisie și verifică starea din panou.
3. Conectează un nod MeshCore din panou, prin Bluetooth, apoi prin USB. Nodul nu trebuie să se conecteze singur la deschiderea panoului.
4. Cu panoul MeshCore în spatele altei file, primește un mesaj: trebuie să vină notificarea.
5. Harta radio din panou: cere locația telefonului și importă un fișier.

## Fișiere trase
1. Din My Files, trage pe rând un WAV, un CSV de locuri și un ADIF. Aplicația trebuie să întrebe unde le deschide.
2. Lasă un fișier peste un câmp de text. Conținutul lui nu trebuie să apară în câmp.
3. Trage un fișier necunoscut, de exemplu un PDF. Așteptat: mesaj cu tipurile primite.
4. Lista de sateliți și planul de canale înlocuiesc datele de acum. Fă întâi copia de siguranță.
5. **Nu** scrie un firmware numai ca să probezi tragerea. Ea doar citește și verifică fișierul.

## Tastatură
1. F1, atinge o comandă și pune altă tastă. Tasta veche nu trebuie să mai răspundă.
2. Adaugă o scurtătură pentru un modul și una cu Shift pentru un spațiu de lucru, apoi închide și redeschide aplicația.
3. Într-un câmp de text, Ctrl + A, C, V, X și Z trebuie să lucreze ca de obicei.
