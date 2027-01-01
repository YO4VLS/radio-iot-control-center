# Identificarea firmware-ului (0.76)

Primul card din pagina Firmware. Numai citește; nu are nicio cale de scriere în aparate.

## Aparate
| Aparat | Ce se citește | Cum |
|---|---|---|
| Nod MeshCore sau Meshtastic | model și versiune | raportate de nod, când este conectat |
| HackRF | modelul plăcii și versiunea | prin USB, la apăsarea butonului |
| UV-K5 | versiunea | întrebarea de versiune, după confirmare |
| Placă ESP | numai cipul | din verificarea plăcii (USB Analyzer), care o repornește |

Stațiile Yaesu și Xiegu nu sunt în listă: comenzile CAT folosite de aplicație nu dau versiunea firmware-ului. Nimic nu se păstrează după închiderea aplicației.

## Fișiere
Recunoaștere după conținut, nu după nume: aplicații și imagini complete ESP, UF2, HackRF, DFU și DfuSe, pachete nRF5x, UV-K5 (împachetat și RAW), Intel HEX, ELF, imagini de card, arhive și pagini web salvate din greșeală.

## Ce înseamnă răspunsul
- **Modelul se potrivește** numai la HackRF și UV-K5, unde fișierul spune modelul.
- **Procesorul se potrivește** nu dovedește că fișierul este pentru placa ta. Un firmware pentru altă placă cu același procesor poate bloca placa.
- **Suma corectă** arată că fișierul este întreg, nu că este autentic.
- Fișierele BTF pentru Radtel și cele criptate rămân necunoscute.

## Verificare
Teste JVM pe fișiere construite după formatele de mai jos și, separat, citirea unor fișiere publicate: UV-K5 2.01.26 și imagini ESP32, ESP32-S2, ESP32-C3. Fișierele reale nu sunt incluse în proiect. Niciun fișier HackRF, UF2, DFU sau nRF real nu a fost încercat. Citirea aparatelor rămâne de probat.

## Surse
- ESP: [esp_app_format.h](https://github.com/espressif/esp-idf/blob/master/components/bootloader_support/include/esp_app_format.h), [esp_app_desc.h](https://github.com/espressif/esp-idf/blob/master/components/esp_app_format/include/esp_app_desc.h)
- UF2: [specificația](https://github.com/microsoft/uf2), [familiile](https://github.com/microsoft/uf2/blob/master/utils/uf2families.json)
- HackRF: [hackrf_spiflash.c](https://github.com/greatscottgadgets/hackrf/blob/main/host/hackrf-tools/src/hackrf_spiflash.c), [firmware_info.h](https://github.com/greatscottgadgets/hackrf/blob/main/firmware/common/firmware_info.h)
- DFU: [dfu_file.c](https://github.com/dsigma/dfu-util/blob/master/src/dfu_file.c)
- nRF: [manifest.py](https://github.com/adafruit/Adafruit_nRF52_nrfutil/blob/master/nordicsemi/dfu/manifest.py)
- UV-K5: [fw-pack.py](https://github.com/egzumer/uv-k5-firmware-custom/blob/main/fw-pack.py) (Apache 2.0; de aici este tabela de mascare)
