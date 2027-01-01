# Dezvoltare comună: Claude Code și ChatGPT/Codex

## Configurare
1. Conectează Claude Code Cloud la YO4VLS/radio-iot-control-center; selectează main și pornește o sesiune nouă pentru fiecare sarcină semnificativă.
2. CLAUDE.md importă AGENTS.md: regulile comune se actualizează o singură dată. Cu ChatGPT/Codex folosește repository-ul conectat. Nu copia arhivele istorice în context decât dacă este necesar.
3. Folosește permisiuni normale, Plan Mode pentru schimbări importante și un model cu efort ridicat când lucrezi la protocoale/firmware. Nu folosi bypass permissions. Setările proiectului blochează citirea uzuală a fișierelor de chei; nu reprezintă un seif și nu înlocuiesc gestionarea secretelor.
4. Înainte de modificare: git fetch, git status, git log. Creează o ramură de lucru separată, apoi PR cu descrierea testelor și a limitărilor. Rezolvă conflictele și cere aprobarea proprietarului pentru merge/release.

## Sursa adevărului
- app/build.gradle.kts: versiune, build, applicationId și configurare SDK; nu schimba identitatea preview12 pentru un update.
- README.md / README.ro.md: prezentare; CHANGELOG.md: schimbări noi.
- BACKLOG-v<versiune>.md: toate cerințele (inclusiv restanțe); versiunea 0.x.0 folosește v0.x. Pentru o versiune patch nonzero folosește v0.x.y. Copiază integral backlogul curent înainte de a crea următorul; păstrează listele anterioare.
- versions/: istoric imuabil de APK-uri, surse și liste; manifest.json și SHA256SUMS trebuie să descrie toate fișierele arhivate. Nu regenera arbitrar manifestul pentru a ascunde modificările; adaugă doar intrări noi.
- TEST-RESULTS-v*.txt: rapoarte istorice; nu pretinde că au fost reluate dacă nu au fost.

## Verificare locală
Necesită Python 3, Git, JDK 17, SDK 35/build-tools 35.0.0, NDK 28.2.13676358, CMake 3.22.1, Gradle 8.9 (proiectul nu are Gradle wrapper). NDK și CMake compilează motorul ITM din `propagation/`, surse preluate din radio-propagation-lab: nu se modifică aici, vezi `propagation/README.md`. Scriptul `build-apk-local.sh`, fără Gradle, nu include bibliotecile și nu mai poate construi aplicația curentă.
~~~sh
python3 tools/project_guard.py
python3 -m unittest discover -s tools -p 'test_*.py'
gradle --no-daemon :app:testDebugUnitTest
gradle --no-daemon :app:assembleDebug :app:assemblePreview :app:assembleDebugAndroidTest
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs app/build/outputs/apk/preview/app-preview.apk
~~~
Pentru o ramură cu modificări: python3 tools/project_guard.py --base <SHA-bază> (HEAD trebuie să conțină commitul de verificat). CI compară cu baza PR-ului sau commitul anterior la push. Sunt verificate arhiva, integritatea SHA-256, lipsa numelor de fișiere sensibile, versiunea, prezența backlogului/changelogului și actualizarea lor când se schimbă codul sau configurația aplicației. Nu este un scanner complet pentru secrete și nu testează comportamentul hardware.

Testele existente tests/*Test.kt sunt legate de JUnit/Gradle printr-un adaptor parametrizat; fiecare suită rămâne independentă. CI publică rapoartele JVM și rulează smoke testele Android în emulator pe API 35 și 37, inclusiv telefon și fereastră lată. Eșecurile rămân vizibile. În v0.22, rularea din 21 decembrie 2026 a compilat și semnat APK-urile, dar ambele smoke teste au eșuat la SDR background (Failed requirement); investigare deschisă.

## APK-uri și semnare
- Fiecare push și PR către main declanșează workflow-ul Build Android APK: validare repository, build debug/preview, suite JVM, smoke tests. APK-urile de test sunt disponibile din Actions > rulare > Artifacts; pachetul ci-preview include versiune/build/commit, raport semnătură, sume SHA-256, sursa curentă și listele. Un APK de test poate fi generat chiar dacă un test ulterior eșuează; nu este o versiune stabilă.
- APK preview standard folosește cheia debug temporară a runnerului. Nu se garantează instalarea peste APK-ul vechi. Nu dezinstala aplicația utilizatorului fără backup și permisiune.
- Proprietarul a aprobat o cheie permanentă nouă (22 decembrie 2026), RSA 4096 biți, PKCS12, valabilitate 10.000 de zile. Certificatele publice sunt docs/preview-signing-cert.sha256 (permanent) și docs/legacy-preview-v0.22-cert.sha256 (istoric). Cheia privată originală v0.22 nu a fost recuperată. Nu schimba package ID ro.radioiot.control.preview12.
- În GitHub Settings > Environments > preview-signing sunt configurate cele patru secrete: RADIO_IOT_KEYSTORE_BASE64, RADIO_IOT_KS_PASS, RADIO_IOT_KEY_PASS și RADIO_IOT_KEY_ALIAS. Primul conține keystore-ul PKCS12 codificat base64, NU un hash. Mediul permite doar ramura main. Nu expune, nu imprima și nu adăuga cheia sau parolele în repository, artifacte ori conversații.
- Pe main, Actions > Verify permanent signing key > Run workflow verifică separat că secretele corespund certificatului public și că cheia privată poate semna o cerere de certificat; nu generează APK și nu publică secrete.
- Pe main, Actions > Build Android APK > Run workflow, activează signed_preview. Semnarea rulează numai manual după trecerea tuturor verificărilor, fără secrete în PR-uri. Verifică semnătura contra certificatului permanent. Dacă cheia lipsește ori certificatul nu se potrivește, jobul eșuează; nu generează o cheie nouă automat.
- Prima instalare cu noul certificat necesită backup al setărilor și reinstalare autorizată de proprietar (Android nu permite upgrade între certificate diferite). Pentru actualizările viitoare trebuie păstrate cheia permanentă, același package ID și un versionCode admis. Nu elimina sau modifica APK-ul istoric.
- Jobul semnat produce un artifact descărcabil; nu publică automat un Release public sau un tag. După aprobare, păstrează un APK verificat împreună cu ZIP-ul sursă, BACKLOG, rezultate reale și sume SHA-256 în GitHub Releases sau adaugă în versions/vX.Y/ (fără suprascriere). Actualizează versions/manifest.json, versions/SHA256SUMS și versions/README.md cu noile intrări și rulează guard-ul.
- GitHub Secrets sunt write-only; proprietarul trebuie să aibă un backup offline separat într-un seif de chei, pentru a putea restaura semnarea dacă secretele sunt pierdute. Nu publica parolele sau cheia, nici măcar în arhivele sursă.

## Criteriu de livrare
Pentru fiecare task: PR/commit + ce s-a modificat + teste executate și rezultate + ce rămâne. Pentru release: număr de versiune/build corect, backlog cumulativ, changelog, APK semnat și SHA-256, proveniență sursă, link verificat. Testarea reală pe Samsung/DeX/RTL/HackRF/radio/HA/MeshCore este distinctă de testele simulate.
