# Diagnostice — Resursele aplicației

Deschide Diagnostice și caută „Resursele aplicației”. Actualizează la cerere înainte și după o sesiune SDR. Nu rulează un serviciu de monitorizare. La fiecare citire se afișează un instantaneu. Butoanele TXT și JSON salvează valorile afișate prin selectorul Android. Fișierul ales este scris numai după confirmare. Se păstrează separat opțiunile pentru jurnalul beta complet, care poate conține text personal.

Schema JSON 1 include buildul, API Android și 12 măsurători cu valoare numerică sau null, unitate și stare. Exportul folosește exclusiv câmpurile prestabilite. Nu citește jurnalul, mesajele, numele echipamentelor, adresele, frecvențele sau locațiile.

- Timpul CPU este cel al procesului. Media estimată împarte timpul CPU la timpul scurs de la pornirea procesului, inclusiv repausul. Poate depăși 100% când lucrează mai multe nuclee. [Android Process](https://developer.android.com/reference/android/os/Process)
- Memoria Java include obiecte încă necolectate. Memoria nativă, grafica și consumul energetic necesită măsurători separate.
- Temperatura este a bateriei. Codul termic al sistemului se citește de la API 29 când este disponibil. Lipsa unui senzor nu este o eroare.
- La recepție SDR raportăm ultimul debit IQ pozitiv din starea serviciului și pierderile din coada acestuia. În lipsa datelor apare indisponibil. Numărul USB include dispozitivele vizibile, fără a solicita deschiderea lor.

De verificat fizic pe API 26, Samsung DeX și Fold: valoarea bateriei, codul termic, datele SDR, anularea selectorului și exportul după rotire. Pe un sistem cu mai mulți furnizori de fișiere verifică și destinațiile fără drept de scriere.
