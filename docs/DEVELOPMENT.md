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
Necesită Python 3, Git, JDK 17, SDK 35/build-tools 35.0.0, Gradle 8.9 (proiectul nu are Gradle wrapper).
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
- Pentru un APK semnat compatibil cu preview-ul v0.22: proprietarul configurează în GitHub Settings > Environments > preview-signing următoarele secrete (preferabil cu protecție de deployment și aprobare, dacă planul le permite): RADIO_IOT_KEYSTORE_BASE64, RADIO_IOT_KS_PASS, RADIO_IOT_KEY_PASS și RADIO_IOT_KEY_ALIAS. Primul secret conține fișierul keystore original codificat base64, NU un hash. Nu trimite cheia prin chat și nu o adăuga în repository.
- Pe main, Actions > Build Android APK > Run workflow, activează signed_preview. Jobul de semnare rulează numai manual după trecerea tuturor verificărilor, fără secrete în PR-uri. Verifică semnătura contra certificatului public în docs/preview-signing-cert.sha256, extras din APK-ul original v0.22. Dacă cheia lipsește ori certificatul nu se potrivește, jobul eșuează; fără schimbarea cheii automate. Compatibilitatea update-ului cere și același package ID și un versionCode admis.
- Jobul semnat produce un artifact descărcabil; nu publică automat un Release public sau un tag. După aprobare, păstrează un APK verificat împreună cu ZIP-ul sursă, BACKLOG, rezultate reale și sume SHA-256 în GitHub Releases sau adaugă în versions/vX.Y/ (fără suprascriere). Actualizează versions/manifest.json, versions/SHA256SUMS și versions/README.md cu noile intrări și rulează guard-ul. Fără cheia originală, utilizează APK-ul arhivat sau un pachet de test separat, fără promisiune de upgrade.

## Criteriu de livrare
Pentru fiecare task: PR/commit + ce s-a modificat + teste executate și rezultate + ce rămâne. Pentru release: număr de versiune/build corect, backlog cumulativ, changelog, APK semnat și SHA-256, proveniență sursă, link verificat. Testarea reală pe Samsung/DeX/RTL/HackRF/radio/HA/MeshCore este distinctă de testele simulate.
