package ro.radioiot.control

import java.util.Locale

/**
 * Country of a callsign, from its prefix. Based on the international call sign series (ITU Radio Regulations, Appendix 42)
 * and on the prefixes in use for islands and territories. It tells where the callsign was issued or, for "F/YO1ABC", from where it is used.
 */
object CallCountry {
    // Country code or name = prefixes. One pair of brackets holds letters or digits; the longest prefix wins.
    private val table = """
AF=YA T6;AL=ZA;DZ=7R 7[T-Y];AD=C3;AO=D[23];AG=V2;AR=A[YZ] L[2-9] L[O-W];AM=EK;AU=AX VK V[HIJLMNZ];AT=OE;AZ=4[JK];BS=C6;BH=A9;BD=S[23];BB=8P;BY=E[UVW];BE=O[N-T];BZ=V3;BJ=TY;BT=A5
BO=CP;BA=E7;BW=A2 8O;BR=P[P-Y] Z[V-Z];BN=V8;BG=LZ;BF=XT;BI=9U;KH=XU;CM=TJ;CA=C[F-K] C[YZ] V[A-G] VO VX VY X[J-O];CV=D4;CF=TL;TD=TT;CL=3G C[A-E] X[QR];CN=B 3[H-U] X[S];CO=H[JK] 5[JK];KM=D6;CG=TN
CD=9[O-T];CR=T[EI];CI=TU;HR=9A;CU=C[LMO] T4;CY=5B C4 H2 P3;CZ=O[KL];DK=5[PQ] O[UVWZ] X[P];DJ=J2 L2X;DM=J7;DO=HI;EC=H[CD];EG=SU 6[AB];SV=HU YS;GQ=3C;ER=E3;EE=ES;SZ=3DA;ET=ET 9[EF];FJ=3D[N-Z] 3D2;FI=O[F-J]
FR=F H[WXY] T[HMOPQVWX];GA=TR;GM=C5;GE=4L;DE=D[A-R] Y[2-9];GH=9G;GR=J4 S[V-Z];GD=J3;GT=T[DG];GN=3X;GW=J5;GY=8R;HT=HH 4V;HN=H[QR];HK=VR;HU=H[AG];IS=TF;IN=A[TUVW] V[UTVW] 8[TUVWXY];ID=J[Z] P[KLMNO] Y[B-H] 7[A-I] 8[A-I]
IR=E[PQ] 9[BCD];IQ=HN YI;IE=E[IJ];IL=4[XZ];IT=I;JM=6Y;JP=J[A-S] 7[J-N] 8[JKLMN];JO=JY;KZ=U[N-Q];KE=5[YZ];KI=T3;KP=P[5-9] HM;KR=H[L] D[ST789] 6[KLMN];XK=Z6;KW=9K;KG=EX;LA=XW;LV=YL;LB=OD;LS=7P;LR=A8 D5 EL 5[LM] 6[Z];LY=5A;LI=HB0 HE0
LT=LY;LU=LX;MK=Z3;MG=5[RS] 6X;MW=7Q;MY=9[MW];MV=8Q;ML=TZ;MT=9H;MH=V7;MR=5T;MU=3B;MX=X[A-I] 4[ABC] 6[DEFGHIJ];FM=V6;MD=ER;MC=3A;MN=J[TUV];ME=4O;MA=CN 5[CDEFG];MZ=C[89];MM=X[YZ];NA=V5;NR=C2;NP=9N;NL=P[A-I];NZ=Z[KLM];NI=YN HT H[67]
NE=5U;NG=5[NO];NO=J[WX] L[A-N] 3Y;OM=A4;PK=A[P-S] 6[P-S];PW=T8;PS=E4;PA=H[OP389] 3[EF];PG=P2;PY=ZP;PE=O[ABC] 4T;PH=D[U-Z] 4[D-I];PL=HF S[N-R] 3Z;PT=C[QRSTU];QA=A7;RO=Y[O-R];RU=R U[A-I] U[0-4] U[6-9];RW=9X;KN=V4;LC=J6;VC=J8;WS=5W;SM=T7;ST=S9;SA=HZ 7Z 8Z
SN=6[VW];RS=Y[TU];SC=S7;SL=9L;SG=9V S6;SK=OM;SI=S5;SB=H4;SO=T5 6O;ZA=S8 Z[RSTU];ES=A[MNO] E[A-H];LK=4[PQRS];SD=S[ST] 6[TU];SS=Z8;SR=PZ;SE=S[A-M] 7S 8S;CH=HB HE;SY=YK 6C;TW=B[M-Q] B[U-X];TJ=EY;TZ=5[HI];TH=HS E2;TL=4W;TG=5V;TO=A3;TT=9[YZ];TN=3V TS;TR=T[ABC] YM
TM=EZ;TV=T2;UG=5X;UA=E[MNO] U[R-Z] U5;AE=A6;UY=C[VWX];UZ=U[JKLM];VU=YJ;VA=HV;VE=Y[VWXY] 4M;VN=3W XV;YE=7O;ZM=9[IJ];ZW=Z2;EH=S0
SUA=K N W A[A-K];Anglia=G M 2;Scoția=GM GS MM MS 2M;Țara Galilor=GW GC MW MC 2W;Irlanda de Nord=GI GN MI MN 2I;Insula Man=GD GT MD MT 2D;Guernsey=GU GP MU MP 2U;Jersey=GJ GH MJ MH 2J
Alaska=[AKNW]L;Hawaii=[AKNW]H6 [AKNW]H7;Porto Rico=[KNW]P3 [KNW]P4;Insulele Virgine Americane=[KNW]P2;Guam=[AKNW]H2;Insulele Mariane de Nord=[AKNW]H0;Samoa Americană=[AKNW]H8;Insula Wake=[AKNW]H9;Insula Midway=[AKNW]H4;Atolul Johnston=[AKNW]H3;Insula Navassa=[KNW]P1;Insula Desecheo=[KNW]P5;Insulele Palmyra și Jarvis=[AKNW]H5;Insulele Baker și Howland=[AKNW]H1
Insulele Canare=E[A-H]8 A[MNO]8;Insulele Baleare=E[A-H]6 A[MNO]6;Ceuta și Melilla=E[A-H]9 A[MNO]9;Azore=CU C[QRST]8;Madeira=C[QRST]3 C[QRST]9;Sardinia=IS0 IM0 IS;Corsica=TK;Creta=SV9 SW9 SX9 SY9 SZ9 J49;Dodecanez=SV5 SW5 SX5 SY5 SZ5 J45;Insulele Åland=O[F-J]0;Insulele Feroe=OY OW;Groenlanda=OX XP;Svalbard=JW;Jan Mayen=JX;Insula Bouvet sau Peter I=3Y
Kaliningrad=[UR]A2;Guadelupa=FG;Martinica=FM;Guyana Franceză=FY;Réunion=FR;Mayotte=FH;Noua Caledonie=FK;Polinezia Franceză=FO;Wallis și Futuna=FW;Saint Pierre și Miquelon=FP;Saint Barthélemy=FJ;Saint Martin=FS;Teritoriile australe franceze=FT;Franța, peste mări=TO TX
Aruba=P4;Curaçao=PJ2;Bonaire=PJ4;Saba și Sint Eustatius=PJ5 PJ6;Sint Maarten=PJ7 PJ0 PJ8;Insula Paștelui și alte insule chiliene=CE0 CA0 CB0 CC0 CD0 XQ0 XR0;Insulele Galápagos=HC8 HD8;San Andrés sau Malpelo=HK0 HJ0 5J0 5K0;Insula Cocos (Costa Rica)=TI9 TE9;Insula Aves=YV0 YX0
Gibraltar=ZB ZG;Baze britanice din Cipru=ZC4;Sfânta Elena=ZD7;Insula Ascension=ZD8;Tristan da Cunha=ZD9;Insulele Cayman=ZF;Anguilla=VP2E;Montserrat=VP2M;Insulele Virgine Britanice=VP2V;Insulele Turks și Caicos=VP5 VQ5;Insulele Pitcairn=VP6;Insulele Falkland sau Antarctica=VP8 VP0;Bermuda=VP9;Insulele Chagos=VQ9
Niue=E6;Insulele Cook=E5;Tokelau=ZK3;Insulele Chatham=ZL7;Insulele Kermadec=ZL8;Insulele subantarctice neozeelandeze=ZL9;Insula Norfolk=VK9N;Insula Crăciunului=VK9X;Insulele Cocos (Keeling)=VK9C;Insula Lord Howe=VK9L;Insula Willis=VK9W;Recifele Mellish=VK9M;Antarctica=CE9 KC4A KC4U VK0 RI1A
Insulele Andaman=VU4;Insulele Lakshadweep=VU7;Macao=XX9;Insulele Pratas=BV9P;Recifele Scarborough=BS7H;Insulele japoneze Ogasawara sau Minami Torishima=JD1;Insula Sable=CY0;Insula St. Paul=CY9;Insulele Prince Edward=ZS8;Annobón=3C0;Insula Rodrigues=3B9;Agaléga și Saint Brandon=3B6 3B7
Ordinul de Malta=1A;Națiunile Unite=4U 4Y C7;Fernando de Noronha=PP0F PY0F PQ0F PR0F PS0F PT0F PU0F PV0F PW0F PX0F ZV0F ZW0F ZX0F ZY0F ZZ0F
"""
    private val classes = Regex("""([^\[]*)\[([^]]+)](.*)""")
    private fun expand(s: String): List<String> { val (a, set, z) = classes.matchEntire(s)?.destructured ?: return listOf(s); val l = ArrayList<Char>(); var i = 0
        while (i < set.length) { if (i + 2 < set.length && set[i + 1] == '-') { for (c in set[i]..set[i + 2]) l += c; i += 3 } else l += set[i++] }; return l.map { "$a$it$z" } }
    private val prefixes: Map<String, String> by lazy { HashMap<String, String>().apply { table.trim().split('\n', ';').forEach { e -> val (name, list) = e.split('=', limit = 2); list.split(' ').forEach { p -> expand(p).forEach { put(it, name) } } } } }
    private val romanian get() = Tr.locale; private val code = Regex("[A-Z]{2}")
    private fun title(s: String) = if (!code.matches(s)) s else when (s) { "HK" -> "Hong Kong"; "PS" -> "Palestina"; "CG" -> "Congo"; "CD" -> "R. D. Congo"; "MM" -> "Myanmar"; "MD" -> "Moldova"; "VA" -> "Vatican"; else -> Locale("", s).getDisplayCountry(romanian) }
    /** Parts after a stroke that say how a station works, not where. */
    private val habits = setOf("P", "M", "QRP", "QRPP", "A", "B", "R", "LH", "LGT", "J", "N", "T", "PM")
    private val whole = Regex("(?=.*[0-9])(?=.*[A-Z])[A-Z0-9]{3,}")

    private fun find(s: String): String? { for (n in minOf(4, s.length) downTo 1) prefixes[s.take(n)]?.let { return it }; return null }
    /** Two-letter code or name as written in the table; used by the tests. */
    internal fun entry(text: String): String? {
        val parts = text.trim().uppercase(Locale.ROOT).removeSurrounding("<", ">").substringBefore('-').split('/').filter { it.isNotEmpty() }; if (parts.isEmpty() || parts.any { p -> p.any { it !in 'A'..'Z' && it !in '0'..'9' } }) return null
        if (parts.size > 1 && parts.last() == "MM") return "pe mare"; if (parts.size > 1 && parts.last() == "AM") return "în aer"
        val calls = parts.filter { whole.matches(it) }; val base = calls.maxByOrNull { it.length } ?: return null
        val other = parts.filter { it !== base && it !in habits }
        // "YO4ABC/7": only the digit of the district changes.
        val digit = other.singleOrNull { it.length == 1 && it[0].isDigit() }; if (digit != null) { val at = base.indexOfLast { it.isDigit() }; return find(base.substring(0, at) + digit + base.substring(at + 1)) }
        val place = other.firstOrNull { it.length <= 5 }?.let { find(it) }; if (place != null) return place
        if (Regex("[RU][A-Z]?2[FK][A-Z]*").matches(base)) return "Kaliningrad"
        // Guantanamo has two letters after KG4; with one or three it is an ordinary call of the United States.
        if (Regex("KG4[A-Z]{2}").matches(base)) return "Guantánamo"
        return find(base)
    }
    /** Name in Romanian, or empty when the prefix is not known. */
    fun of(call: String): String = entry(call)?.let(::title).orEmpty()
}
