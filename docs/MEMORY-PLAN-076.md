# Planul de memorii (0.76)

Editorul din Radio Manager ține canalele în telefon și citește sau scrie CSV CHIRP. **Nu trimite nimic în stație.** Cardul CLONE numai citește. Cardurile vechi pentru CAT și UV-K5 folosesc numai canalul pe care îl alegi, cu aceleași confirmări ca înainte.

## De unde vin regulile
- Coloanele, valorile implicite, tonurile CTCSS, codurile DCS, modurile și pașii: sursa publică CHIRP, `chirp_common.py` și `generic_csv.py`, revizia `6b872c1` ([depozit](https://github.com/kk7ds/chirp)).
- Limitele pe model: driverele CHIRP `ft857.py`, `ft817.py` și `uvk5.py`. **Nu au fost comparate cu manualele producătorilor.** Pentru UV-K5 se folosesc benzile firmware-ului original.
- Codul este scris separat; nu este copiat din CHIRP.

| Model | Canale | Nume | Observații |
|---|---|---|---|
| FT-857 / FT-897 | 1–200 | 8 semne | tonuri diferite la emisie și recepție |
| FT-817 / FT-818 | 1–200 | 8 semne | fără tonuri diferite |
| UV-K5 original | 1–200 | 10 semne | FM, NFM, AM, NAM; fără altă frecvență de emisie |

Radtel RT-950 Pro și Xiegu lipsesc: nu am găsit în CHIRP un driver cu aceste nume.

## Ce trebuie știut
- Dacă puterea lipsește, exportul scrie `50W`, valoarea implicită din CHIRP. La copierea într-un model, verifică puterea.
- Un plan salvat din UV-K5 cu 0.75 sau mai vechi nu are tonurile. Citește din nou stația înainte să îl folosești.
- „Emisia iese din benzile de radioamatori” este un avertisment după tabelul din aplicație. Autorizația ta rămâne regula.
- Se poate anula o singură schimbare, ultima.

## Repetoare din lista ANCOM
„Adaugă repetoare” arată repetoarele FM din jurul tău, cu corecțiile făcute de tine pe Harta radio. Alegi, apoi ele intră în plan pe numere libere; un canal existent nu se schimbă.
- Recepția este ieșirea repetorului, emisia este intrarea lui.
- „După autorizație” pune NFM când lățimea emisiunii din listă este de cel mult 12,5 kHz, altfel FM. Dacă repetorul se aude încet sau distorsionat, alege celălalt mod.
- Cele mai multe tonuri lipsesc din lista ANCOM. Comentariul spune „ton necunoscut”; completează tonul în canal.
- Nu sunt alese singure: cele aflate deja în plan, cele notate de tine ca oprite, cele fără frecvență de intrare și cele cu intrarea și ieșirea aparent inversate.
- „Alege toate” le lasă nealese pe cele de mai sus. Dacă aplicația nu știe unde ești, nimic nu este ales de la început.
- Repetoarele digitale nu apar: lista nu spune rețeaua.

## Citirea din Yaesu (CLONE)
Formatul blocurilor și locul câmpurilor vin din driverele CHIRP `ft817.py`, `ft818.py` și `ft857.py`; manualele Yaesu nu le descriu. Decodarea a fost încercată pe imaginile de probă din CHIRP. Citirea prin cablu a fost încercată **numai cu o stație simulată**.

1. Oprește stația. Leagă cablul: CAT/LINEAR la FT-857/897, ACC la FT-817/818.
2. În Radio Manager alege profilul „CLONE 9600 8N1” și conectează cablul USB.
3. Pornește stația ținând apăsate MODE < și MODE >. Trebuie să apară CLONE MODE.
4. Apasă „Citește memoria”, apoi pe stație tasta **C** la FT-857/897 sau **A** la FT-817/818. Cealaltă tastă pune stația să aștepte date; nu o folosi.
5. Salvează copia BIN când ți se cere. Abia apoi canalele se pot pune în plan.

- Singurul octet trimis de telefon este confirmarea unui bloc întreg (`06`). La o eroare nu se mai confirmă nimic; oprește stația și ia-o de la capăt.
- Modelul se află din lungimea blocurilor: FT-817 și FT-818 cer aceleași apăsări, dar au altă așezare a memoriei.
- Aplicația nu alimentează cablul prin RTS sau DTR, ca să nu pornească emisia la cablurile CAT cu PTT. Un cablu care are nevoie de ele nu va răspunde.
- În plan intră canalele 1–200. VFO, HOME, QMB, limitele de scanare și canalele de 60 m rămân numai în copia BIN.
- La canalele cu frecvențe diferite, coloana Offset ține frecvența de emisie, ca în CHIRP. Modul de emisie diferit nu are loc în CSV.
- UV-K5: tonurile, pasul și puterea sunt citite după CHIRP și după [firmware-ul liber DualTachyon](https://github.com/DualTachyon/uv-k5-firmware). „Frecvențe inversate în stație” apare în comentariu.

## Probă
0. Citește stația de două ori și compară cele două liste cu ecranul stației, pe câteva canale cu ton, decalaj și nume.
1. Exportă în CHIRP de pe PC un plan existent, importă-l în telefon și compară câteva canale cu ton, DCS și decalaj.
2. Creează în telefon un canal nou, exportă planul și deschide-l în CHIRP. Nu trebuie să lipsească niciun rând.
3. Deschide fișierul într-un tabel setat pe română, salvează-l cu punct și virgulă și importă-l din nou.
