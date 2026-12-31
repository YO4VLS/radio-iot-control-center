# Aplicația pe telefon și pe monitor, deodată

Setări → Aspect → „Telefon și monitor, împreună” → „Arată și pe monitor”.

## Cum funcționează
Telefonul ține paginile și conexiunile. Fereastra de pe monitor arată imaginea lor vie și trimite înapoi atingerile, mouse-ul, rotița și tastele. Ce se schimbă pe un ecran se vede imediat pe celălalt, inclusiv dialogurile și meniurile.

Nu sunt două copii independente. Două pagini APRS deschise ar putea trimite confirmări radio duble, iar două pagini de radio ar cere același aparat USB sau Bluetooth.

## Limite
- Cere Android 14 sau mai nou.
- Monitorul arată aranjarea de telefon, nu pe cea de desktop. Pentru aranjarea de desktop, aplicația se deschide ca până acum, numai pe monitor.
- Ecranul telefonului rămâne aprins cât timp fereastra de pe monitor este vizibilă. Când telefonul arată altă aplicație, fereastra spune asta și așteaptă.
- În fereastra de pe monitor se scrie cu tastatura fizică; cea de pe ecran nu se deschide acolo.
- PTT ținut apăsat se folosește numai de pe telefon. Dacă fereastra de pe monitor pierde focusul, orice apăsare ținută este anulată.

## Dacă deschiderea din Setări este refuzată
Bifează „Iconiță separată, pentru desktopul DeX”, apoi deschide „Radio & IoT • al doilea ecran” de pe monitor, cu aplicația deschisă pe telefon. Iconița obișnuită mută aplicația pe monitor.

## Verificat și neverificat
Testul de emulator folosește un monitor simulat: imaginea, o atingere, o tastă, Înapoi și închiderea. **Neverificat pe DeX real**, unde Samsung poate limita deschiderea pe celălalt ecran.

## Probă
1. Conectează monitorul și pornește DeX. Deschide aplicația pe telefon.
2. Setări → Aspect → „Arată și pe monitor”.
3. Schimbă pagina de pe telefon, apoi de pe monitor. Scrie într-un câmp cu tastatura.
4. Stinge ecranul telefonului și notează ce scrie pe monitor.
