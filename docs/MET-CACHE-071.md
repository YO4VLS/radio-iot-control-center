# Prognoză și expirarea cache-ului

[MET Norway](https://api.met.no/doc/TermsOfService) cere respectarea orei Expires și folosirea If-Modified-Since când serverul a dat Last-Modified. La primirea unei prognoze sau reconfirmări păstrăm termenul cel mai târziu dintre Expires, max-age și minimul local de 15 minute. La 429 sau 503 respectăm Retry-After în secunde sau dată HTTP, cu pauză minimă de 10 minute și 15 minute în lipsa unei valori valide.

Pe pagina Meteo verificăm o dată pe minut termenul prognozei afișate. În fundal păstrăm verificarea Android la circa 30 minute pentru schimbarea poziției, conform preferințelor existente. Cu un cache valabil pentru locul curent jobul citește fișierul local fără să interpreteze toate punctele orare. Android poate amâna prima verificare după expirare. Alertele păstrează programarea separată.

Verificare manuală: alege un QTH, notează ora expirării, reia pagina, apoi schimbă QTH-ul și repetă cu urmărirea poziției autorizată. Controlează jurnalul și traficul fără a publica adrese sau coordonate. Verifică accesul offline, revocarea acordului, schimbarea orei telefonului și revenirea din Doze. Un răspuns în curs poate ajunge după retragerea acordului. Verificăm din nou locul și acordul înaintea salvării.
