# Planul de memorii (0.76)

Editorul din Radio Manager ține canalele în telefon și citește sau scrie CSV CHIRP. **Nu trimite nimic în stație.** Cardurile vechi pentru CAT și UV-K5 folosesc numai canalul pe care îl alegi, cu aceleași confirmări ca înainte.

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
- Canalele citite din UV-K5 nu au tonurile interpretate. Nu scrie înapoi în stație, prin CHIRP, un plan exportat din această citire: tonurile s-ar pierde.
- „Emisia iese din benzile de radioamatori” este un avertisment după tabelul din aplicație. Autorizația ta rămâne regula.
- Se poate anula o singură schimbare, ultima.

## Probă
1. Exportă în CHIRP de pe PC un plan existent, importă-l în telefon și compară câteva canale cu ton, DCS și decalaj.
2. Creează în telefon un canal nou, exportă planul și deschide-l în CHIRP. Nu trebuie să lipsească niciun rând.
3. Deschide fișierul într-un tabel setat pe română, salvează-l cu punct și virgulă și importă-l din nou.
