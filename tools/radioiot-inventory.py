#!/usr/bin/env python3
"""Read-only local Linux inventory. User chooses a private IPv4 assigned to an interface.
No server, scanning, elevation, serial numbers, or command lines are exported."""
import argparse, ipaddress, json, os, pathlib, re, subprocess

def cell(s):
    return re.sub(r"[\x00-\x1f\x7f]+", " ", str(s or "")).strip()[:180]
def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--ip", required=True, help="Local LAN IPv4")
    parser.add_argument("--output", default="radioiot-host.tsv")
    a=parser.parse_args()
    ip=ipaddress.IPv4Address(a.ip)
    if not any(ip in ipaddress.ip_network(n) for n in ("10.0.0.0/8","172.16.0.0/12","192.168.0.0/16")): raise SystemExit("Private LAN IPv4 required")
    links=json.loads(subprocess.check_output(["ip","-j","address","show"],text=True,timeout=5))
    matches=[link for link in links if any(info.get("local")==str(ip) for info in link.get("addr_info",[]))]
    if len(matches)!=1: raise SystemExit("IP is not assigned to a single local adapter")
    mac=matches[0].get("address","")
    model=""
    for p in ("/proc/device-tree/model","/sys/class/dmi/id/product_name"):
        try: model=pathlib.Path(p).read_text(errors="replace").strip("\0\n");break
        except OSError: pass
    osname="Linux"
    try:
        for line in pathlib.Path("/etc/os-release").read_text().splitlines():
            if line.startswith("PRETTY_NAME="): osname="Linux / "+line.split("=",1)[1].strip('"');break
    except OSError: pass
    lines=[["RADIOIOT-HOSTS/1"],["HOST",str(ip),os.uname().nodename,osname,mac,model]]
    def read(p):
        try:return p.read_text(errors="replace").strip()
        except OSError:return ""
    for p in sorted(pathlib.Path("/sys/bus/usb/devices").glob("*"))[:120]:
        vid,pid=read(p/"idVendor"),read(p/"idProduct")
        if re.fullmatch(r"[a-fA-F0-9]{4}",vid or "") and re.fullmatch(r"[a-fA-F0-9]{4}",pid or ""):
            lines.append(["USB",str(ip),read(p/"product"),vid+":"+pid,read(p/"manufacturer")])
    known=re.compile(r"^(wires[-_ ]?x.*|wsjt-x|wsjtx|jtdx|fldigi|flrig|rigctld|rotctld|sdrpp|gqrx|direwolf|mmdvmhost|svxlink|rtl_tcp|rtl_433|gridtracker|js8call|satdump|freedv.*|openwebrx|meshtasticd|meshcore|fr24feed|readsb|dump1090.*)$",re.I)
    procs=set()
    for p in pathlib.Path("/proc").glob("[0-9]*/comm"):
        name=read(p)
        if known.fullmatch(name): procs.add(name)
    for name in sorted(procs):lines.append(["APP",str(ip),name])
    out=pathlib.Path(a.output);out.write_text("\n".join("\t".join(cell(x) for x in row) for row in lines)+"\n",encoding="utf-8")
    print(f"Created {out}; import in the Android app. No network listener was started.")
if __name__=="__main__":main()
