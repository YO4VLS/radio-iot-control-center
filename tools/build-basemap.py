#!/usr/bin/env python3
"""Builds app/src/main/assets/basemap.dat from Natural Earth (public domain).

The output must not end in .gz: the Android build would unpack and rename it.
Input: a directory with the GeoJSON files of https://github.com/nvkelso/natural-earth-vector (folder geojson).
Needs shapely. Format, big endian: "RIB1", then features until the end:
  u8 kind, u8 minimum zoom, u32 point count, i32 x, i32 y (Web Mercator, 0..2^30), then zigzag varint deltas;
kind 9 is a label: u8 9, u8 minimum zoom, u8 rank, i32 x, i32 y, u8 length, UTF-8 name.
"""
import gzip, json, math, os, struct, sys
from shapely.geometry import shape, box, LineString
from shapely.ops import linemerge, unary_union
from shapely import make_valid

LAND, LAKE, RIVER, ROAD, HIGHWAY, BORDER, COUNTY, COAST, LABEL = 1, 2, 3, 4, 5, 6, 7, 8, 9
EUROPE = box(-12, 33.5, 46, 72)
NAMES = {"Bucharest": "București", "Alba Lulia": "Alba Iulia", "Rimnicu Vilcea": "Râmnicu Vâlcea", "Sfintu-Gheorghe": "Sfântu Gheorghe",
         "Miercurea Cuic": "Miercurea Ciuc", "Tirgu Mures": "Târgu Mureș", "Piatra-Neamt": "Piatra Neamț", "Chisinau": "Chișinău", "Chișinău": "Chișinău"}
NAMES.update(dict(x.split("=") for x in """Cyprus=Cipru;Palestine=Palestina;Lebanon=Liban;Ethiopia=Etiopia;S. Sudan=Sudanul de Sud;Syria=Siria;France=Franța;South Korea=Coreea de Sud;
North Korea=Coreea de Nord;Morocco=Maroc;W. Sahara=Sahara Occidentală;Dem. Rep. Congo=R.D. Congo;Ukraine=Ucraina;South Africa=Africa de Sud;Kazakhstan=Kazahstan;Tajikistan=Tadjikistan;
Lithuania=Lituania;Russia=Rusia;Czechia=Cehia;Germany=Germania;Latvia=Letonia;Norway=Norvegia;Sweden=Suedia;Finland=Finlanda;
Cambodia=Cambodgia;Luxembourg=Luxemburg;United Arab Emirates=Emiratele Arabe Unite;Belgium=Belgia;North Macedonia=Macedonia de Nord;Azerbaijan=Azerbaidjan;Turkey=Turcia;Spain=Spania;
Kyrgyzstan=Kârgâzstan;Denmark=Danemarca;Libya=Libia;Romania=România;Hungary=Ungaria;Slovakia=Slovacia;Poland=Polonia;Ireland=Irlanda;
United Kingdom=Regatul Unit;Greece=Grecia;Guinea=Guineea;Central African Rep.=Rep. Centrafricană;Eritrea=Eritreea;Iraq=Irak;Italy=Italia;Switzerland=Elveția;
Netherlands=Țările de Jos;Croatia=Croația;Saudi Arabia=Arabia Saudită;Thailand=Thailanda;Chad=Ciad;Kuwait=Kuweit;Mozambique=Mozambic;Montenegro=Muntenegru;
Bosnia and Herz.=Bosnia și Herțegovina;Portugal=Portugalia;Jordan=Iordania;Cameroon=Camerun;Egypt=Egipt;Philippines=Filipine;Japan=Japonia;Iceland=Islanda;
United States of America=Statele Unite;Brazil=Brazilia;Mexico=Mexic;New Zealand=Noua Zeelandă;Greenland=Groenlanda;Belgrade=Belgrad;Kyiv=Kiev;Budapest=Budapesta;
Vienna=Viena;Athens=Atena;Thessaloniki=Salonic;Rome=Roma;Moscow=Moscova;Warsaw=Varșovia;Prague=Praga;Brussels=Bruxelles;
Copenhagen=Copenhaga;Lisbon=Lisabona;London=Londra;Venice=Veneția;Milan=Milano;Odessa=Odesa;Munich=München;Cologne=Köln""".replace("\n", "").split(";")))
src, out = sys.argv[1], sys.argv[2]
def load(n): return json.load(open(os.path.join(src, n + ".json"), encoding="utf-8"))["features"]
def geoms(n, keep=lambda p: True): return [(make_valid(shape(f["geometry"])), {k.lower(): v for k, v in f["properties"].items()}) for f in load(n) if f["geometry"] and keep({k.lower(): v for k, v in f["properties"].items()})]
S = 1 << 30
def xy(lon, lat):
    r = math.radians(max(-85.05, min(85.05, lat)))
    return round((lon + 180) / 360 * (S - 1)), round((1 - math.log(math.tan(r) + 1 / math.cos(r)) / math.pi) / 2 * (S - 1))
def var(n):
    n = n * 2 if n >= 0 else -n * 2 - 1; b = bytearray()
    while n > 127: b.append(n & 127 | 128); n >>= 7
    b.append(n); return bytes(b)
buf = bytearray(b"RIB1"); stats = {}
def write(kind, zoom, coords):
    # Seven bits below one unit are not visible at the closest zoom for this data.
    p = [(x >> 7, y >> 7) for x, y in (xy(*c[:2]) for c in coords)]; q = p[:1]
    for a in p[1:]:
        if a != q[-1]: q.append(a)
    if len(q) < 2: return
    buf.extend(struct.pack(">BBIii", kind, zoom, len(q), *q[0]))
    for a, b in zip(q, q[1:]): buf.extend(var(b[0] - a[0]) + var(b[1] - a[1]))
    s = stats.setdefault(kind, [0, 0]); s[0] += 1; s[1] += len(q)
def parts(g): return list(g.geoms) if hasattr(g, "geoms") else [g]
def lines(kind, zoom, g, eps, piece=2.0):
    for l in parts(g):
        if l.geom_type.startswith("Multi") or l.geom_type == "GeometryCollection": lines(kind, zoom, l, eps, piece); continue
        if l.geom_type == "Polygon": lines(kind, zoom, l.boundary, eps, piece); continue
        if l.geom_type not in ("LineString", "LinearRing") or l.is_empty: continue
        c = list(LineString(l.coords).simplify(eps).coords); part = [c[0]]
        for a in c[1:]:
            part.append(a); xs = [t[0] for t in part]; ys = [t[1] for t in part]
            if max(xs) - min(xs) > piece or max(ys) - min(ys) > piece: write(kind, zoom, part); part = [a]
        if len(part) > 1: write(kind, zoom, part)
def cells(kind, zoom, g, step, eps):
    """Polygons are cut into cells, so only the visible part is ever drawn."""
    g = make_valid(g.simplify(eps)); x0, y0, x1, y1 = g.bounds
    for i in range(math.floor(x0 / step), math.ceil(x1 / step)):
        column = g.intersection(box(i * step, -90, (i + 1) * step, 90))
        if column.is_empty: continue
        for j in range(math.floor(y0 / step), math.ceil(y1 / step)):
            c = column.intersection(box(i * step, j * step, (i + 1) * step, (j + 1) * step))
            for p in parts(c):
                if p.geom_type != "Polygon" or p.is_empty: continue
                ring = list(p.exterior.coords)
                # Holes (inland seas) are joined to the outline by a zero-width cut.
                for h in p.interiors: k = list(h.coords); ring += k + [ring[0]]
                write(kind, zoom, ring)
world = unary_union([g for g, _ in geoms("ne_50m_land")]); near = unary_union([g.intersection(EUROPE) for g, _ in geoms("ne_10m_land")])
far = world.difference(EUROPE)
cells(LAND, 0, far, 15, .02); cells(LAND, 0, near, 3, .004)
def shore(g, eps):
    # The straight edges made by the cut are not a coast.
    lines(COAST, 0, g.boundary.difference(EUROPE.boundary.buffer(.001)), eps, 6)
shore(far, .03); shore(near, .004)
for g, p in geoms("ne_50m_lakes"):
    if not g.intersects(EUROPE): cells(LAKE, min(9, max(3, int(p.get("scalerank") or 0) + 2)), g, 15, .02)
for n in ("ne_10m_lakes", "ne_10m_lakes_europe"):
    for g, p in geoms(n):
        if g.intersects(EUROPE): cells(LAKE, min(10, max(3, int(p.get("scalerank") or 0) + 1)), g, 3, .002)
for g, p in geoms("ne_50m_rivers_lake_centerlines"):
    lines(RIVER, 4 + min(3, int(p.get("scalerank") or 0) // 2), g.difference(EUROPE), .03, 6)
for n in ("ne_10m_rivers_lake_centerlines", "ne_10m_rivers_europe"):
    for g, p in geoms(n): lines(RIVER, min(9, max(4, int(p.get("scalerank") or 0))), g.intersection(EUROPE), .003)
for g, _ in geoms("ne_50m_admin_0_boundary_lines_land"): lines(BORDER, 0, g.difference(EUROPE), .02, 6)
for g, _ in geoms("ne_10m_admin_0_boundary_lines_land"): lines(BORDER, 0, g.intersection(EUROPE), .003)
for g, p in geoms("ne_10m_admin_1_states_provinces_lines", lambda p: p.get("adm0_a3") in ("ROU", "MDA", "BGR", "HUN", "SRB", "UKR") or p.get("adm0_name") in ("Romania", "Moldova", "Bulgaria", "Hungary", "Republic of Serbia", "Ukraine")):
    lines(COUNTY, 7, g, .003)
for kind, test in ((HIGHWAY, lambda p: p.get("type") == "Major Highway" or p.get("expressway")), (ROAD, lambda p: p.get("type") not in ("Major Highway", "Ferry Route", "Ferry, seasonal") and not p.get("expressway"))):
    groups = {}
    for g, p in geoms("ne_10m_roads", lambda p: p.get("continent") == "Europe" and test(p)):
        if g.intersects(EUROPE): groups.setdefault(min(9, max(6 if kind == HIGHWAY else 7, int(p["scalerank"]) + 1)), []).append(g)
    for z, l in groups.items():
        flat = [x for g in l for x in parts(g) if x.geom_type == "LineString"]; lines(kind, z, linemerge(flat), .003)
labels = 0
def label(zoom, rank, lon, lat, name):
    global labels
    n = name.encode()[:80].decode("utf-8", "ignore").encode(); buf.extend(struct.pack(">BBBiiB", LABEL, zoom, rank, *(v >> 7 for v in xy(lon, lat)), len(n)) + n); labels += 1
for _, p in geoms("ne_10m_admin_0_countries"):
    if p.get("label_x") is not None and (p.get("min_label") or 9) < 7: label(max(2, math.floor(p["min_label"])), 0, p["label_x"], p["label_y"], NAMES.get(p["name"], p["name"]))
for g, p in geoms("ne_10m_populated_places_simple"):
    here = EUROPE.contains(g); ro = p["adm0_a3"] in ("ROU", "MDA")
    if not here and p["scalerank"] > 6: continue
    z = max(4, round((p.get("min_zoom") or 7) - (1 if ro else 0))); label(min(z, 9), 1 if p.get("adm0cap") else 2 if p["scalerank"] <= 5 else 3, g.x, g.y, NAMES.get(p["name"], p["name"]))
with open(out, "wb") as f: f.write(gzip.compress(bytes(buf), 9, mtime=0))
print(stats, "labels", labels, "raw", len(buf), "gz", os.path.getsize(out))
