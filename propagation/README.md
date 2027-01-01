# Simulatorul de acoperire, surse preluate

Codul, relieful și hărțile vin din [radio-propagation-lab](https://github.com/YO4VLS/radio-propagation-lab), la commitul din `UPSTREAM.json`. **Nu se modifică aici:** corecțiile se fac acolo, apoi se preiau.

```sh
python3 tools/sync_propagation.py                       # verifică: nimic schimbat față de commit
python3 tools/sync_propagation.py --from ../radio-propagation-lab   # preia HEAD-ul unei copii fără schimbări locale
```

Legătura cu aplicația este numai în `CoverageHost.kt` (temă, locator, lista de repetoare) și `CoveragePanel.kt`. Licențele și atribuirile sunt în `THIRD_PARTY_NOTICES`, `licenses/`, `itm-native/upstream/LICENSE.md`, `maps/NOTICE.txt` și `offline/`.
