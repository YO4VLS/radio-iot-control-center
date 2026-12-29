# Închiderea interfeței sau a sesiunilor

Butonul de pornire/oprire din aplicație oferă două acțiuni și Renunță.

- „Închide interfața” cere Android să mute sarcina în fundal. Fereastra poate fi reluată din aplicațiile recente. Recepția din serviciul SDR și trackerul pot continua. Dacă publicarea APRS a fost autorizată și pornită anterior, aceasta poate continua. Operațiile dependente de ecran se supun în continuare ciclului Android. Nu există garanția păstrării procesului de către sistem.
- „Oprește toate activitățile” folosește închiderea completă existentă pentru sesiunile curente. Nu modifică programările persistente sau preferințele de notificare. Android poate reporni procesul pentru alertele și actualizările deja autorizate.

Interfața refuză trecerea în fundal la o emisie HackRF activă. Ambele acțiuni verifică și la apăsare dacă modulele de firmware sau imagini SD lucrează ori există o operație protejată pe disc. Protecțiile nu înlocuiesc gestionarea opririi forțate de către Android.

În CI verificăm cele două comenzi și anularea. În testul cu sursă RTL-TCP simulată verificăm și trecerea în fundal în timpul recepției. Pe telefon și în DeX verifică revenirea, închiderea completă și păstrarea alertelor cu un profil de test fără publicare radio. Nu întrerupe o scriere reală pentru a testa dialogul.
