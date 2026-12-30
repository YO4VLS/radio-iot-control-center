# Probe fizice pentru 0.75.0

Codul a trecut testele JVM cu stații simulate. Niciun pas de mai jos nu a fost făcut încă pe aparate reale și nu s-a făcut nicio emisie. Notează modelul stației, firmware-ul, cablul sau interfața, viteza CAT și ora, apoi trimite jurnalul din Diagnostice. Verifică înainte să nu conțină date personale.

[Probele 0.74.0](PROBE-074.md) și [0.73.0](PROBE-073.md) rămân valabile. **Prima rămâne recepția RTL-SDR V4 de 30 de minute.**

Protocoalele, sursele și limitele sunt în [RIG-STATE-075.md](RIG-STATE-075.md).

## Înainte
1. Fă o copie de siguranță din aplicație și instalează APK-ul semnat peste versiunea existentă.
2. Dacă Android refuză instalarea, nu dezinstala. Păstrează mesajul.
3. Oprește VOX pe stație.

## 1. Starea, fără nicio comandă
1. FT-857: cablu CAT, viteza din meniul stației, „Urmărește starea”. Rotește butonul de frecvență, schimbă modul și compară nivelul cu acul.
2. X6100: portul „Automat”. Dacă nu răspunde, încearcă „Primul port” și notează care a mers.
3. Ambele stații deodată, prin rigctld, pe două porturi.
4. Oprește și pornește stația. Valorile trebuie să dispară și să revină singure.

## 2. Frecvența și modul
1. Bifează acordul, trimite o frecvență și un mod, apoi compară cu ecranul stației.
2. Încearcă „− Pas” și „+ Pas” și fiecare mod din listă.
3. Oprește urmărirea și pornește-o din nou: acordul trebuie să fie retras.

## 3. Sunetul prin USB
1. „Ascultă prin cablul USB”, cu volumul telefonului mic. Încearcă difuzorul, căștile cu fir și Bluetooth.
2. Conectează și deconectează căștile în timpul redării. Dacă traseul nu mai este sigur, redarea trebuie să se oprească.

## 4. PTT — ultimul, numai pe sarcină artificială
Putere minimă, TOT activ, tu lângă stație, cu mâna aproape de butonul ei de pornire.
1. Fără acord, butonul nu trebuie să facă nimic.
2. O apăsare scurtă, apoi una de 10 secunde. După ridicarea degetului, stația trebuie să treacă imediat pe recepție.
3. Ține apăsat și treci în altă aplicație. Emisia trebuie să se oprească.
4. Prin rigctld, întrerupe rețeaua câteva secunde în timpul emisiei. Trebuie să apară avertismentul roșu; după reconectare, stația trebuie oprită singură.
5. **Oprește proba** dacă stația rămâne pe emisie în alt caz decât cel de la pasul 4 și trimite-mi jurnalul.
