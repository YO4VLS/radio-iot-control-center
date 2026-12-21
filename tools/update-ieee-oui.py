#!/usr/bin/env python3
"""Refresh the bundled public IEEE assignment table without transmitting any LAN data."""
import csv, gzip, hashlib, io, pathlib, urllib.request, re
SOURCES=[("https://standards-oui.ieee.org/oui/oui.csv",6),("https://standards-oui.ieee.org/oui28/mam.csv",7),("https://standards-oui.ieee.org/oui36/oui36.csv",9)]
data={}
for url,n in SOURCES:
    with urllib.request.urlopen(url,timeout=45) as r:
        if not r.url.startswith("https://standards-oui.ieee.org/"): raise RuntimeError("Unexpected redirect")
        raw=r.read(16*1024*1024+1)
    if len(raw)>16*1024*1024:raise RuntimeError("Registry exceeds size limit")
    rows=csv.DictReader(io.StringIO(raw.decode("utf-8-sig")));count=0
    for row in rows:
        k=row["Assignment"].strip().upper();v=" ".join(row["Organization Name"].split())[:250]
        if len(k)==n and re.fullmatch(r"[0-9A-F]+",k) and v:data[k]=v;count+=1
    if count<1000:raise RuntimeError("Unexpectedly small registry")
    print(url,count,hashlib.sha256(raw).hexdigest())
out=pathlib.Path(__file__).resolve().parents[1]/"app/src/main/assets/ieee_mac_vendors.tsv.gz"
temp=out.with_suffix(".tmp")
with temp.open("wb") as fd:
    with gzip.GzipFile(filename="",fileobj=fd,mode="wb",mtime=0) as g:
        g.write(("# IEEE Registration Authority public MA-L/MA-M/MA-S assignments; organization names only.\n"+''.join(f"{k}\t{data[k]}\n" for k in sorted(data))).encode())
temp.replace(out)
print(len(data),"unique assignments")
