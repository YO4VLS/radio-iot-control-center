package ro.radioiot.control

import kotlin.math.*

/**
 * SGP4/SDP4 for orbits with a period of 225 minutes or more, with the attraction of the Sun and the Moon and the 12 h and 24 h resonances.
 * Kotlin port of the Python library sgp4 2.27 by Brandon Rhodes (MIT License, assets/licenses/sgp4-MIT.txt), itself a port of the code published
 * by D. Vallado, P. Crawford, R. Hujsak and T. S. Kelso with "Revisiting Spacetrack Report #3" (AIAA 2006-6753). The names of the original are kept.
 */
internal class DeepOrbit(o: Orbit) {
    private companion object {
        const val TAU = 2 * PI; const val x2o3 = 2.0 / 3.0; const val RE = 6378.135; const val J2 = .001082616; const val J3OJ2 = -.00000253881 / J2; const val J4 = -.00000165597
        val xke = 60 / sqrt(RE * RE * RE / 398600.8)
        fun pow_(a: Double, b: Double) = a.pow(b)
    }
    private val start = o.epochMs
    private val epoch = o.epochMs / 86400000.0 + 2440587.5 - 2433281.5
    private var a1 = 0.0; private var a10 = 0.0; private var a2 = 0.0; private var a3 = 0.0; private var a4 = 0.0; private var a5 = 0.0; private var a6 = 0.0; private var a7 = 0.0
    private var a8 = 0.0; private var a9 = 0.0; private var ainv2 = 0.0; private var alfdp = 0.0; private var aonv = 0.0; private var argpdot = 0.0; private var argpm = 0.0; private var argpo = 0.0
    private var argpp = 0.0; private var atime = 0.0; private var betasq = 0.0; private var betdp = 0.0; private var bstar = 0.0; private var c1l = 0.0; private var c1ss = 0.0; private var cc = 0.0
    private var cc1 = 0.0; private var cc4 = 0.0; private var cnodm = 0.0; private var cosim = 0.0; private var cosip = 0.0; private var cosisq = 0.0; private var cosomm = 0.0; private var cosop = 0.0
    private var ctem = 0.0; private var d2201 = 0.0; private var d2211 = 0.0; private var d3210 = 0.0; private var d3222 = 0.0; private var d4410 = 0.0; private var d4422 = 0.0; private var d5220 = 0.0
    private var d5232 = 0.0; private var d5421 = 0.0; private var d5433 = 0.0; private var dalf = 0.0; private var day = 0.0; private var dbet = 0.0; private var dedt = 0.0; private var del1 = 0.0
    private var del2 = 0.0; private var del3 = 0.0; private var delt = 0.0; private var didt = 0.0; private var dmdt = 0.0; private var dndt = 0.0; private var dnodt = 0.0; private var domdt = 0.0
    private var e3 = 0.0; private var ecco = 0.0; private var eccsq = 0.0; private var ee2 = 0.0; private var em = 0.0; private var emo = 0.0; private var emsq = 0.0; private var emsqo = 0.0
    private var eoc = 0.0; private var ep = 0.0; private var f2 = 0.0; private var f220 = 0.0; private var f221 = 0.0; private var f3 = 0.0; private var f311 = 0.0; private var f321 = 0.0
    private var f322 = 0.0; private var f330 = 0.0; private var f441 = 0.0; private var f442 = 0.0; private var f522 = 0.0; private var f523 = 0.0; private var f542 = 0.0; private var f543 = 0.0
    private var fasx2 = 0.0; private var fasx4 = 0.0; private var fasx6 = 0.0; private var ft = 0.0; private var g200 = 0.0; private var g201 = 0.0; private var g211 = 0.0; private var g22 = 0.0
    private var g300 = 0.0; private var g310 = 0.0; private var g32 = 0.0; private var g322 = 0.0; private var g410 = 0.0; private var g422 = 0.0; private var g44 = 0.0; private var g52 = 0.0
    private var g520 = 0.0; private var g521 = 0.0; private var g532 = 0.0; private var g533 = 0.0; private var g54 = 0.0; private var gam = 0.0; private var gsto = 0.0; private var inclm = 0.0
    private var inclo = 0.0; private var inclp = 0.0; private var mdot = 0.0; private var mm = 0.0; private var mo = 0.0; private var mp = 0.0; private var nm = 0.0; private var no = 0.0
    private var nodecf = 0.0; private var nodedot = 0.0; private var nodem = 0.0; private var nodeo = 0.0; private var nodep = 0.0; private var np = 0.0; private var pe = 0.0; private var peo = 0.0
    private var pgh = 0.0; private var pgho = 0.0; private var ph = 0.0; private var pho = 0.0; private var pinc = 0.0; private var pinco = 0.0; private var pl = 0.0; private var plo = 0.0
    private var q22 = 0.0; private var q31 = 0.0; private var q33 = 0.0; private var root22 = 0.0; private var root32 = 0.0; private var root44 = 0.0; private var root52 = 0.0; private var root54 = 0.0
    private var rptim = 0.0; private var rtemsq = 0.0; private var s1 = 0.0; private var s2 = 0.0; private var s3 = 0.0; private var s4 = 0.0; private var s5 = 0.0; private var s6 = 0.0
    private var s7 = 0.0; private var se2 = 0.0; private var se3 = 0.0; private var sel = 0.0; private var ses = 0.0; private var sgh2 = 0.0; private var sgh3 = 0.0; private var sgh4 = 0.0
    private var sghl = 0.0; private var sghs = 0.0; private var sgs = 0.0; private var sh2 = 0.0; private var sh3 = 0.0; private var shll = 0.0; private var shs = 0.0; private var si2 = 0.0
    private var si3 = 0.0; private var sil = 0.0; private var sini2 = 0.0; private var sinim = 0.0; private var sinip = 0.0; private var sinomm = 0.0; private var sinop = 0.0; private var sinzf = 0.0
    private var sis = 0.0; private var sl2 = 0.0; private var sl3 = 0.0; private var sl4 = 0.0; private var sll = 0.0; private var sls = 0.0; private var snodm = 0.0; private var ss1 = 0.0
    private var ss2 = 0.0; private var ss3 = 0.0; private var ss4 = 0.0; private var ss5 = 0.0; private var ss6 = 0.0; private var ss7 = 0.0; private var stem = 0.0; private var step2 = 0.0
    private var stepn = 0.0; private var stepp = 0.0; private var sz1 = 0.0; private var sz11 = 0.0; private var sz12 = 0.0; private var sz13 = 0.0; private var sz2 = 0.0; private var sz21 = 0.0
    private var sz22 = 0.0; private var sz23 = 0.0; private var sz3 = 0.0; private var sz31 = 0.0; private var sz32 = 0.0; private var sz33 = 0.0; private var t = 0.0; private var t2cof = 0.0
    private var tc = 0.0; private var temp = 0.0; private var temp1 = 0.0; private var theta = 0.0; private var x1 = 0.0; private var x2 = 0.0; private var x2li = 0.0; private var x2omi = 0.0
    private var x3 = 0.0; private var x4 = 0.0; private var x5 = 0.0; private var x6 = 0.0; private var x7 = 0.0; private var x8 = 0.0; private var xfact = 0.0; private var xgh2 = 0.0
    private var xgh3 = 0.0; private var xgh4 = 0.0; private var xh2 = 0.0; private var xh3 = 0.0; private var xi2 = 0.0; private var xi3 = 0.0; private var xl = 0.0; private var xl2 = 0.0
    private var xl3 = 0.0; private var xl4 = 0.0; private var xlamo = 0.0; private var xldot = 0.0; private var xli = 0.0; private var xls = 0.0; private var xnddt = 0.0; private var xndt = 0.0
    private var xni = 0.0; private var xno2 = 0.0; private var xnodce = 0.0; private var xnoh = 0.0; private var xnoi = 0.0; private var xomi = 0.0; private var xpidot = 0.0; private var z1 = 0.0
    private var z11 = 0.0; private var z12 = 0.0; private var z13 = 0.0; private var z2 = 0.0; private var z21 = 0.0; private var z22 = 0.0; private var z23 = 0.0; private var z3 = 0.0
    private var z31 = 0.0; private var z32 = 0.0; private var z33 = 0.0; private var zcosg = 0.0; private var zcosgl = 0.0; private var zcosgs = 0.0; private var zcosh = 0.0; private var zcoshl = 0.0
    private var zcosi = 0.0; private var zcosil = 0.0; private var zcosis = 0.0; private var zel = 0.0; private var zes = 0.0; private var zf = 0.0; private var zm = 0.0; private var zmol = 0.0
    private var zmos = 0.0; private var znl = 0.0; private var zns = 0.0; private var zsing = 0.0; private var zsingl = 0.0; private var zsings = 0.0; private var zsinh = 0.0; private var zsinhl = 0.0
    private var zsini = 0.0; private var zsinil = 0.0; private var zsinis = 0.0; private var zx = 0.0; private var zy = 0.0
    private var irez = 0; private var iretn = 0

    init {
        bstar = o.bstar; ecco = o.ecc; inclo = Math.toRadians(o.incl); argpo = Math.toRadians(o.perigee); nodeo = Math.toRadians(o.raan); mo = Math.toRadians(o.anomaly)
        eccsq = ecco * ecco; val omeosq = 1 - eccsq; val rteosq = sqrt(omeosq); val cosio = cos(inclo); val sinio = sin(inclo); val cosio2 = cosio * cosio
        val kozai = o.motion * TAU / 1440; val ak = (xke / kozai).pow(x2o3); val d1 = .75 * J2 * (3 * cosio2 - 1) / (rteosq * omeosq); var del = d1 / (ak * ak)
        val adel = ak * (1 - del * del - del * (1.0 / 3 + 134 * del * del / 81)); del = d1 / (adel * adel); no = kozai / (1 + del)
        val ao = (xke / no).pow(x2o3); val con42 = 1 - 5 * cosio2; val con41 = -con42 - cosio2 - cosio2; val posq = (ao * omeosq).pow(2); val rp = ao * (1 - ecco)
        val u = (epoch + 2433281.5 - 2451545.0) / 36525; gsto = Math.toRadians((-6.2e-6 * u * u * u + .093104 * u * u + (876600.0 * 3600 + 8640184.812866) * u + 67310.54841) / 240).mod(TAU)
        val perige = (rp - 1) * RE; var sfour = 78 / RE + 1; var qzms24 = (42 / RE).pow(4)
        if (perige < 156) { sfour = if (perige < 98) 20.0 else perige - 78; qzms24 = ((120 - sfour) / RE).pow(4); sfour = sfour / RE + 1 }
        val pinvsq = 1 / posq; val tsi = 1 / (ao - sfour); val eta = ao * ecco * tsi; val etasq = eta * eta; val eeta = ecco * eta; val psisq = abs(1 - etasq); val coef = qzms24 * tsi.pow(4); val coef1 = coef / psisq.pow(3.5)
        val cc2 = coef1 * no * (ao * (1 + 1.5 * etasq + eeta * (4 + etasq)) + .375 * J2 * tsi / psisq * con41 * (8 + 3 * etasq * (8 + etasq))); cc1 = bstar * cc2; val x1mth2 = 1 - cosio2
        cc4 = 2 * no * coef1 * ao * omeosq * (eta * (2 + .5 * etasq) + ecco * (.5 + 2 * etasq) - J2 * tsi / (ao * psisq) * (-3 * con41 * (1 - 2 * eeta + etasq * (1.5 - .5 * eeta)) + .75 * x1mth2 * (2 * etasq - eeta * (1 + etasq)) * cos(2 * argpo)))
        val cosio4 = cosio2 * cosio2; val p1 = 1.5 * J2 * pinvsq * no; val p2 = .5 * p1 * J2 * pinvsq; val p3 = -.46875 * J4 * pinvsq * pinvsq * no
        mdot = no + .5 * p1 * rteosq * con41 + .0625 * p2 * rteosq * (13 - 78 * cosio2 + 137 * cosio4)
        argpdot = -.5 * p1 * con42 + .0625 * p2 * (7 - 114 * cosio2 + 395 * cosio4) + p3 * (3 - 36 * cosio2 + 49 * cosio4)
        val xhdot1 = -p1 * cosio; nodedot = xhdot1 + (.5 * p2 * (4 - 19 * cosio2) + 2 * p3 * (3 - 7 * cosio2)) * cosio; xpidot = argpdot + nodedot; nodecf = 3.5 * omeosq * xhdot1 * cc1; t2cof = 1.5 * cc1
        t = 0.0; tc = 0.0; ep = ecco; argpp = argpo; inclp = inclo; nodep = nodeo; np = no; dscom()
        argpm = 0.0; nodem = 0.0; mm = 0.0; inclm = inclo; dsinit()
    }

    /** Position in km, true equator / mean equinox frame. The fields are work space, so only one thread at a time. */
    @Synchronized fun position(atMs: Long): DoubleArray {
        t = (atMs - start) / 60000.0; tc = t; mm = mo + mdot * t; argpm = argpo + argpdot * t; nodem = nodeo + nodedot * t + nodecf * t * t; em = ecco; inclm = inclo; nm = no; atime = 0.0
        dspace(); require(nm > 0) { "Elemente orbitale prea vechi" }
        val am = (xke / nm).pow(x2o3) * (1 - cc1 * t).pow(2); em -= bstar * cc4 * t; require(em < 1 && em >= -.001) { "Elemente orbitale prea vechi" }; em = max(em, 1e-6)
        mm += no * t2cof * t * t; val xlm = mm + argpm + nodem; nodem = nodem.rem(TAU); argpm = argpm.mod(TAU); mm = (xlm.mod(TAU) - argpm - nodem).mod(TAU)
        ep = em; inclp = inclm; argpp = argpm; nodep = nodem; mp = mm; dpper()
        if (inclp < 0) { inclp = -inclp; nodep += PI; argpp -= PI }; require(ep in 0.0..1.0) { "Elemente orbitale prea vechi" }
        val s = sin(inclp); val c = cos(inclp); val ay = -.5 * J3OJ2 * s; val lc = -.25 * J3OJ2 * s * (3 + 5 * c) / (if (abs(c + 1) > 1.5e-12) 1 + c else 1.5e-12)
        val axnl = ep * cos(argpp); var w = 1 / (am * (1 - ep * ep)); val aynl = ep * sin(argpp) + w * ay; val u = (mp + argpp + w * lc * axnl).mod(TAU)
        var eo = u; for (k in 1..10) { val step = (u - aynl * cos(eo) + axnl * sin(eo) - eo) / (1 - cos(eo) * axnl - sin(eo) * aynl); eo += step.coerceIn(-.95, .95); if (abs(step) < 1e-12) break }
        val se = sin(eo); val ce = cos(eo); val ec = axnl * ce + aynl * se; val es = axnl * se - aynl * ce; val el2 = axnl * axnl + aynl * aynl; val p = am * (1 - el2); require(p >= 0) { "Elemente orbitale prea vechi" }
        val rl = am * (1 - ec); val betal = sqrt(1 - el2); w = es / (1 + betal); val su = am / rl * (se - aynl - axnl * w); val cu = am / rl * (ce - axnl + aynl * w); val s2 = 2 * cu * su; val c2 = 1 - 2 * su * su
        val q1 = .5 * J2 / p; val q2 = q1 / p; val cc = c * c; val r = rl * (1 - 1.5 * q2 * betal * (3 * cc - 1)) + .5 * q1 * (1 - cc) * c2; require(r > 1) { "Satelitul a reintrat în atmosferă conform elementelor" }
        val a = atan2(su, cu) - .25 * q2 * (7 * cc - 1) * s2; val node = nodep + 1.5 * q2 * c * s2; val i = inclp + 1.5 * q2 * c * s * c2; val x = -sin(node) * cos(i); val y = cos(node) * cos(i)
        return doubleArrayOf((x * sin(a) + cos(node) * cos(a)) * r * RE, (y * sin(a) + sin(node) * cos(a)) * r * RE, sin(i) * sin(a) * r * RE)
    }

    private fun dpper() {
        zns = 1.19459e-05
        zes = 0.01675
        znl = 0.00015835218
        zel = 0.0549
        zm = zmos + zns * t
        zf = zm + 2.0 * zes * sin(zm)
        sinzf = sin(zf)
        f2 = 0.5 * sinzf * sinzf - 0.25
        f3 = (-0.5) * sinzf * cos(zf)
        ses = se2 * f2 + se3 * f3
        sis = si2 * f2 + si3 * f3
        sls = sl2 * f2 + sl3 * f3 + sl4 * sinzf
        sghs = sgh2 * f2 + sgh3 * f3 + sgh4 * sinzf
        shs = sh2 * f2 + sh3 * f3
        zm = zmol + znl * t
        zf = zm + 2.0 * zel * sin(zm)
        sinzf = sin(zf)
        f2 = 0.5 * sinzf * sinzf - 0.25
        f3 = (-0.5) * sinzf * cos(zf)
        sel = ee2 * f2 + e3 * f3
        sil = xi2 * f2 + xi3 * f3
        sll = xl2 * f2 + xl3 * f3 + xl4 * sinzf
        sghl = xgh2 * f2 + xgh3 * f3 + xgh4 * sinzf
        shll = xh2 * f2 + xh3 * f3
        pe = ses + sel
        pinc = sis + sil
        pl = sls + sll
        pgh = sghs + sghl
        ph = shs + shll
        pe = pe - peo
        pinc = pinc - pinco
        pl = pl - plo
        pgh = pgh - pgho
        ph = ph - pho
        inclp = inclp + pinc
        ep = ep + pe
        sinip = sin(inclp)
        cosip = cos(inclp)
        if (inclp >= 0.2) {
            ph /= sinip
            pgh -= cosip * ph
            argpp += pgh
            nodep += ph
            mp += pl
        } else {
            sinop = sin(nodep)
            cosop = cos(nodep)
            alfdp = sinip * sinop
            betdp = sinip * cosop
            dalf = ph * cosop + pinc * cosip * sinop
            dbet = (-ph) * sinop + pinc * cosip * cosop
            alfdp = alfdp + dalf
            betdp = betdp + dbet
            nodep = (if (nodep >= 0.0) nodep.mod(TAU) else -(-nodep).mod(TAU))
            xls = mp + argpp + pl + pgh + (cosip - pinc * sinip) * nodep
            xnoh = nodep
            nodep = atan2(alfdp, betdp)
            if (abs(xnoh - nodep) > PI) {
                if (nodep < xnoh) {
                    nodep = nodep + TAU
                } else {
                    nodep = nodep - TAU
                }
            }
            mp += pl
            argpp = xls - mp - cosip * nodep
        }
    }
    private fun dscom() {
        zes = 0.01675
        zel = 0.0549
        c1ss = 2.9864797e-06
        c1l = 4.7968065e-07
        zsinis = 0.39785416
        zcosis = 0.91744867
        zcosgs = 0.1945905
        zsings = -0.98088458
        nm = np
        em = ep
        snodm = sin(nodep)
        cnodm = cos(nodep)
        sinomm = sin(argpp)
        cosomm = cos(argpp)
        sinim = sin(inclp)
        cosim = cos(inclp)
        emsq = em * em
        betasq = 1.0 - emsq
        rtemsq = sqrt(betasq)
        peo = 0.0
        pinco = 0.0
        plo = 0.0
        pgho = 0.0
        pho = 0.0
        day = epoch + 18261.5 + tc / 1440.0
        xnodce = (4.523602 - 0.00092422029 * day).mod(TAU)
        stem = sin(xnodce)
        ctem = cos(xnodce)
        zcosil = 0.91375164 - 0.03568096 * ctem
        zsinil = sqrt(1.0 - zcosil * zcosil)
        zsinhl = 0.089683511 * stem / zsinil
        zcoshl = sqrt(1.0 - zsinhl * zsinhl)
        gam = 5.8351514 + 0.001944368 * day
        zx = 0.39785416 * stem / zsinil
        zy = zcoshl * ctem + 0.91744867 * zsinhl * stem
        zx = atan2(zx, zy)
        zx = gam + zx - xnodce
        zcosgl = cos(zx)
        zsingl = sin(zx)
        zcosg = zcosgs
        zsing = zsings
        zcosi = zcosis
        zsini = zsinis
        zcosh = cnodm
        zsinh = snodm
        cc = c1ss
        xnoi = 1.0 / nm
        for (lsflg in 1..2) {
            a1 = zcosg * zcosh + zsing * zcosi * zsinh
            a3 = (-zsing) * zcosh + zcosg * zcosi * zsinh
            a7 = (-zcosg) * zsinh + zsing * zcosi * zcosh
            a8 = zsing * zsini
            a9 = zsing * zsinh + zcosg * zcosi * zcosh
            a10 = zcosg * zsini
            a2 = cosim * a7 + sinim * a8
            a4 = cosim * a9 + sinim * a10
            a5 = (-sinim) * a7 + cosim * a8
            a6 = (-sinim) * a9 + cosim * a10
            x1 = a1 * cosomm + a2 * sinomm
            x2 = a3 * cosomm + a4 * sinomm
            x3 = (-a1) * sinomm + a2 * cosomm
            x4 = (-a3) * sinomm + a4 * cosomm
            x5 = a5 * sinomm
            x6 = a6 * sinomm
            x7 = a5 * cosomm
            x8 = a6 * cosomm
            z31 = 12.0 * x1 * x1 - 3.0 * x3 * x3
            z32 = 24.0 * x1 * x2 - 6.0 * x3 * x4
            z33 = 12.0 * x2 * x2 - 3.0 * x4 * x4
            z1 = 3.0 * (a1 * a1 + a2 * a2) + z31 * emsq
            z2 = 6.0 * (a1 * a3 + a2 * a4) + z32 * emsq
            z3 = 3.0 * (a3 * a3 + a4 * a4) + z33 * emsq
            z11 = (-6.0) * a1 * a5 + emsq * ((-24.0) * x1 * x7 - 6.0 * x3 * x5)
            z12 = (-6.0) * (a1 * a6 + a3 * a5) + emsq * ((-24.0) * (x2 * x7 + x1 * x8) - 6.0 * (x3 * x6 + x4 * x5))
            z13 = (-6.0) * a3 * a6 + emsq * ((-24.0) * x2 * x8 - 6.0 * x4 * x6)
            z21 = 6.0 * a2 * a5 + emsq * (24.0 * x1 * x5 - 6.0 * x3 * x7)
            z22 = 6.0 * (a4 * a5 + a2 * a6) + emsq * (24.0 * (x2 * x5 + x1 * x6) - 6.0 * (x4 * x7 + x3 * x8))
            z23 = 6.0 * a4 * a6 + emsq * (24.0 * x2 * x6 - 6.0 * x4 * x8)
            z1 = z1 + z1 + betasq * z31
            z2 = z2 + z2 + betasq * z32
            z3 = z3 + z3 + betasq * z33
            s3 = cc * xnoi
            s2 = (-0.5) * s3 / rtemsq
            s4 = s3 * rtemsq
            s1 = (-15.0) * em * s4
            s5 = x1 * x3 + x2 * x4
            s6 = x2 * x3 + x1 * x4
            s7 = x2 * x4 - x1 * x3
            if (lsflg == 1) {
                ss1 = s1
                ss2 = s2
                ss3 = s3
                ss4 = s4
                ss5 = s5
                ss6 = s6
                ss7 = s7
                sz1 = z1
                sz2 = z2
                sz3 = z3
                sz11 = z11
                sz12 = z12
                sz13 = z13
                sz21 = z21
                sz22 = z22
                sz23 = z23
                sz31 = z31
                sz32 = z32
                sz33 = z33
                zcosg = zcosgl
                zsing = zsingl
                zcosi = zcosil
                zsini = zsinil
                zcosh = zcoshl * cnodm + zsinhl * snodm
                zsinh = snodm * zcoshl - cnodm * zsinhl
                cc = c1l
            }
        }
        zmol = (4.7199672 + 0.2299715 * day - gam).mod(TAU)
        zmos = (6.2565837 + 0.017201977 * day).mod(TAU)
        se2 = 2.0 * ss1 * ss6
        se3 = 2.0 * ss1 * ss7
        si2 = 2.0 * ss2 * sz12
        si3 = 2.0 * ss2 * (sz13 - sz11)
        sl2 = (-2.0) * ss3 * sz2
        sl3 = (-2.0) * ss3 * (sz3 - sz1)
        sl4 = (-2.0) * ss3 * (-21.0 - 9.0 * emsq) * zes
        sgh2 = 2.0 * ss4 * sz32
        sgh3 = 2.0 * ss4 * (sz33 - sz31)
        sgh4 = (-18.0) * ss4 * zes
        sh2 = (-2.0) * ss2 * sz22
        sh3 = (-2.0) * ss2 * (sz23 - sz21)
        ee2 = 2.0 * s1 * s6
        e3 = 2.0 * s1 * s7
        xi2 = 2.0 * s2 * z12
        xi3 = 2.0 * s2 * (z13 - z11)
        xl2 = (-2.0) * s3 * z2
        xl3 = (-2.0) * s3 * (z3 - z1)
        xl4 = (-2.0) * s3 * (-21.0 - 9.0 * emsq) * zel
        xgh2 = 2.0 * s4 * z32
        xgh3 = 2.0 * s4 * (z33 - z31)
        xgh4 = (-18.0) * s4 * zel
        xh2 = (-2.0) * s2 * z22
        xh3 = (-2.0) * s2 * (z23 - z21)
    }
    private fun dsinit() {
        q22 = 1.7891679e-06
        q31 = 2.1460748e-06
        q33 = 2.2123015e-07
        root22 = 1.7891679e-06
        root44 = 7.3636953e-09
        root54 = 2.1765803e-09
        rptim = 0.0043752690880113
        root32 = 3.7393792e-07
        root52 = 1.1428639e-07
        znl = 0.00015835218
        zns = 1.19459e-05
        irez = 0
        if (0.0034906585 < nm && nm < 0.0052359877) {
            irez = 1
        }
        if (0.00826 <= nm && nm <= 0.00924 && em >= 0.5) {
            irez = 2
        }
        ses = ss1 * zns * ss5
        sis = ss2 * zns * (sz11 + sz13)
        sls = (-zns) * ss3 * (sz1 + sz3 - 14.0 - 6.0 * emsq)
        sghs = ss4 * zns * (sz31 + sz33 - 6.0)
        shs = (-zns) * ss2 * (sz21 + sz23)
        if (inclm < 0.052359877 || inclm > PI - 0.052359877) {
            shs = 0.0
        }
        if (sinim != 0.0) {
            shs = shs / sinim
        }
        sgs = sghs - cosim * shs
        dedt = ses + s1 * znl * s5
        didt = sis + s2 * znl * (z11 + z13)
        dmdt = sls - znl * s3 * (z1 + z3 - 14.0 - 6.0 * emsq)
        sghl = s4 * znl * (z31 + z33 - 6.0)
        shll = (-znl) * s2 * (z21 + z23)
        if (inclm < 0.052359877 || inclm > PI - 0.052359877) {
            shll = 0.0
        }
        domdt = sgs + sghl
        dnodt = shs
        if (sinim != 0.0) {
            domdt = domdt - cosim / sinim * shll
            dnodt = dnodt + shll / sinim
        }
        dndt = 0.0
        theta = (gsto + tc * rptim).mod(TAU)
        em = em + dedt * t
        inclm = inclm + didt * t
        argpm = argpm + domdt * t
        nodem = nodem + dnodt * t
        mm = mm + dmdt * t
        if (irez != 0) {
            aonv = pow_(nm / xke, x2o3)
            if (irez == 2) {
                cosisq = cosim * cosim
                emo = em
                em = ecco
                emsqo = emsq
                emsq = eccsq
                eoc = em * emsq
                g201 = -0.306 - (em - 0.64) * 0.44
                if (em <= 0.65) {
                    g211 = 3.616 - 13.247 * em + 16.29 * emsq
                    g310 = -19.302 + 117.39 * em - 228.419 * emsq + 156.591 * eoc
                    g322 = -18.9068 + 109.7927 * em - 214.6334 * emsq + 146.5816 * eoc
                    g410 = -41.122 + 242.694 * em - 471.094 * emsq + 313.953 * eoc
                    g422 = -146.407 + 841.88 * em - 1629.014 * emsq + 1083.435 * eoc
                    g520 = -532.114 + 3017.977 * em - 5740.032 * emsq + 3708.276 * eoc
                } else {
                    g211 = -72.099 + 331.819 * em - 508.738 * emsq + 266.724 * eoc
                    g310 = -346.844 + 1582.851 * em - 2415.925 * emsq + 1246.113 * eoc
                    g322 = -342.585 + 1554.908 * em - 2366.899 * emsq + 1215.972 * eoc
                    g410 = -1052.797 + 4758.686 * em - 7193.992 * emsq + 3651.957 * eoc
                    g422 = -3581.69 + 16178.11 * em - 24462.77 * emsq + 12422.52 * eoc
                    if (em > 0.715) {
                        g520 = -5149.66 + 29936.92 * em - 54087.36 * emsq + 31324.56 * eoc
                    } else {
                        g520 = 1464.74 - 4664.75 * em + 3763.64 * emsq
                    }
                }
                if (em < 0.7) {
                    g533 = -919.2277 + 4988.61 * em - 9064.77 * emsq + 5542.21 * eoc
                    g521 = -822.71072 + 4568.6173 * em - 8491.4146 * emsq + 5337.524 * eoc
                    g532 = -853.666 + 4690.25 * em - 8624.77 * emsq + 5341.4 * eoc
                } else {
                    g533 = -37995.78 + 161616.52 * em - 229838.2 * emsq + 109377.94 * eoc
                    g521 = -51752.104 + 218913.95 * em - 309468.16 * emsq + 146349.42 * eoc
                    g532 = -40023.88 + 170470.89 * em - 242699.48 * emsq + 115605.82 * eoc
                }
                sini2 = sinim * sinim
                f220 = 0.75 * (1.0 + 2.0 * cosim + cosisq)
                f221 = 1.5 * sini2
                f321 = 1.875 * sinim * (1.0 - 2.0 * cosim - 3.0 * cosisq)
                f322 = (-1.875) * sinim * (1.0 + 2.0 * cosim - 3.0 * cosisq)
                f441 = 35.0 * sini2 * f220
                f442 = 39.375 * sini2 * sini2
                f522 = 9.84375 * sinim * (sini2 * (1.0 - 2.0 * cosim - 5.0 * cosisq) + 0.33333333 * (-2.0 + 4.0 * cosim + 6.0 * cosisq))
                f523 = sinim * (4.92187512 * sini2 * (-2.0 - 4.0 * cosim + 10.0 * cosisq) + 6.56250012 * (1.0 + 2.0 * cosim - 3.0 * cosisq))
                f542 = 29.53125 * sinim * (2.0 - 8.0 * cosim + cosisq * (-12.0 + 8.0 * cosim + 10.0 * cosisq))
                f543 = 29.53125 * sinim * (-2.0 - 8.0 * cosim + cosisq * (12.0 + 8.0 * cosim - 10.0 * cosisq))
                xno2 = nm * nm
                ainv2 = aonv * aonv
                temp1 = 3.0 * xno2 * ainv2
                temp = temp1 * root22
                d2201 = temp * f220 * g201
                d2211 = temp * f221 * g211
                temp1 = temp1 * aonv
                temp = temp1 * root32
                d3210 = temp * f321 * g310
                d3222 = temp * f322 * g322
                temp1 = temp1 * aonv
                temp = 2.0 * temp1 * root44
                d4410 = temp * f441 * g410
                d4422 = temp * f442 * g422
                temp1 = temp1 * aonv
                temp = temp1 * root52
                d5220 = temp * f522 * g520
                d5232 = temp * f523 * g532
                temp = 2.0 * temp1 * root54
                d5421 = temp * f542 * g521
                d5433 = temp * f543 * g533
                xlamo = (mo + nodeo + nodeo - theta - theta).mod(TAU)
                xfact = mdot + dmdt + 2.0 * (nodedot + dnodt - rptim) - no
                em = emo
                emsq = emsqo
            }
            if (irez == 1) {
                g200 = 1.0 + emsq * (-2.5 + 0.8125 * emsq)
                g310 = 1.0 + 2.0 * emsq
                g300 = 1.0 + emsq * (-6.0 + 6.60937 * emsq)
                f220 = 0.75 * (1.0 + cosim) * (1.0 + cosim)
                f311 = 0.9375 * sinim * sinim * (1.0 + 3.0 * cosim) - 0.75 * (1.0 + cosim)
                f330 = 1.0 + cosim
                f330 = 1.875 * f330 * f330 * f330
                del1 = 3.0 * nm * nm * aonv * aonv
                del2 = 2.0 * del1 * f220 * g200 * q22
                del3 = 3.0 * del1 * f330 * g300 * q33 * aonv
                del1 = del1 * f311 * g310 * q31 * aonv
                xlamo = (mo + nodeo + argpo - theta).mod(TAU)
                xfact = mdot + xpidot - rptim + dmdt + domdt + dnodt - no
            }
            xli = xlamo
            xni = no
            atime = 0.0
            nm = no + dndt
        }
    }
    private fun dspace() {
        fasx2 = 0.13130908
        fasx4 = 2.8843198
        fasx6 = 0.37448087
        g22 = 5.7686396
        g32 = 0.95240898
        g44 = 1.8014998
        g52 = 1.050833
        g54 = 4.4108898
        rptim = 0.0043752690880113
        stepp = 720.0
        stepn = -720.0
        step2 = 259200.0
        dndt = 0.0
        theta = (gsto + tc * rptim).mod(TAU)
        em = em + dedt * t
        inclm = inclm + didt * t
        argpm = argpm + domdt * t
        nodem = nodem + dnodt * t
        mm = mm + dmdt * t
        ft = 0.0
        if (irez != 0) {
            if (atime == 0.0 || t * atime <= 0.0 || abs(t) < abs(atime)) {
                atime = 0.0
                xni = no
                xli = xlamo
            }
            if (t > 0.0) {
                delt = stepp
            } else {
                delt = stepn
            }
            iretn = 381
            while (iretn == 381) {
                if (irez != 2) {
                    xndt = del1 * sin(xli - fasx2) + del2 * sin(2.0 * (xli - fasx4)) + del3 * sin(3.0 * (xli - fasx6))
                    xldot = xni + xfact
                    xnddt = del1 * cos(xli - fasx2) + 2.0 * del2 * cos(2.0 * (xli - fasx4)) + 3.0 * del3 * cos(3.0 * (xli - fasx6))
                    xnddt = xnddt * xldot
                } else {
                    xomi = argpo + argpdot * atime
                    x2omi = xomi + xomi
                    x2li = xli + xli
                    xndt = d2201 * sin(x2omi + xli - g22) + d2211 * sin(xli - g22) + d3210 * sin(xomi + xli - g32) + d3222 * sin(-xomi + xli - g32) + d4410 * sin(x2omi + x2li - g44) + d4422 * sin(x2li - g44) + d5220 * sin(xomi + xli - g52) + d5232 * sin(-xomi + xli - g52) + d5421 * sin(xomi + x2li - g54) + d5433 * sin(-xomi + x2li - g54)
                    xldot = xni + xfact
                    xnddt = d2201 * cos(x2omi + xli - g22) + d2211 * cos(xli - g22) + d3210 * cos(xomi + xli - g32) + d3222 * cos(-xomi + xli - g32) + d5220 * cos(xomi + xli - g52) + d5232 * cos(-xomi + xli - g52) + 2.0 * (d4410 * cos(x2omi + x2li - g44) + d4422 * cos(x2li - g44) + d5421 * cos(xomi + x2li - g54) + d5433 * cos(-xomi + x2li - g54))
                    xnddt = xnddt * xldot
                }
                if (abs(t - atime) >= stepp) {
                    iretn = 381
                } else {
                    ft = t - atime
                    iretn = 0
                }
                if (iretn == 381) {
                    xli = xli + xldot * delt + xndt * step2
                    xni = xni + xndt * delt + xnddt * step2
                    atime = atime + delt
                }
            }
            nm = xni + xndt * ft + xnddt * ft * ft * 0.5
            xl = xli + xldot * ft + xndt * ft * ft * 0.5
            if (irez != 1) {
                mm = xl - 2.0 * nodem + 2.0 * theta
                dndt = nm - no
            } else {
                mm = xl - nodem - argpm + theta
                dndt = nm - no
            }
            nm = no + dndt
        }
    }
}

