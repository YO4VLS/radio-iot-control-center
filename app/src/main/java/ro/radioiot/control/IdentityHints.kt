package ro.radioiot.control

import java.util.Locale

data class TypeHint(val kind:String,val reason:String,val confidence:String="Medie",val model:String="")

/** Explicit product names or published device categories are evidence, not authentication. */
object IdentityHints {
    fun tapo(value:String):TypeHint?{
        val s=value.lowercase(Locale.ROOT)
        val match=Regex("""(?<![a-z0-9])(?:tapo[- _]*)?((?:t(?:100|110|300|310|315)|s(?:200b|200d|210|220|500|505)|p(?:100|105|110|115|125|135|210|300|304|400|410)|h(?:100|110|200|500)|d(?:210|230|235)|c(?:100|110|120|200|210|211|220|225|230|320|325|400|410|420|425|460|465|500|510|520|530|545|560)|l(?:430|510|520|530|535|610|630|900|920|930))[a-z]{0,3})(?![a-z0-9])""").find(s)?.groupValues?.get(1)?:return null
        val kind=when {
            match.startsWith("t100")->"Senzor de mișcare"
            match.startsWith("t110")->"Senzor de contact ușă / fereastră"
            match.startsWith("t300")->"Senzor de scurgeri de apă"
            match.startsWith("t310")||match.startsWith("t315")->"Senzor temperatură și umiditate"
            match.startsWith("s200")->"Buton inteligent"
            match.startsWith("s")->"Întrerupător inteligent"
            match.startsWith("p300")||match.startsWith("p304")->"Multipriză inteligentă"
            match.startsWith("p")->"Priză inteligentă"
            match.startsWith("h")->"Hub smart home"
            match.startsWith("d")->"Sonerie video"
            match.startsWith("c")->"Cameră IP"
            else->"Iluminat inteligent"
        }
        val model=match.uppercase(Locale.ROOT)
        return TypeHint(kind,"Model TP-Link Tapo $model","Medie",model)
    }
    fun shelly(value:String):TypeHint?{
        val s=value.lowercase(Locale.ROOT)
        val compact=s.replace(Regex("[^a-z0-9]"),"")
        val kind=when{
            "doorwindow" in compact||"shdw" in compact||"shellybludw" in compact->"Senzor de contact ușă / fereastră"
            "motion" in compact->"Senzor de mișcare"
            "flood" in compact||"shwt" in compact->"Senzor de scurgeri de apă"
            "smoke" in compact||"shsm" in compact->"Detector de fum"
            "shellyht" in compact||"shellybluht" in compact||"plusht" in compact||"htg3" in compact||"htg4" in compact||"shht" in compact||Regex("""\b(h&t|ht)\b""").containsMatchIn(s)->"Senzor temperatură și umiditate"
            "button" in compact||"blubtn" in compact||"wallbutton" in compact->"Buton inteligent"
            "trv" in compact->"Robinet termostatic inteligent"
            "plug" in compact||"shplg" in compact||"splug" in compact->"Priză inteligentă"
            "bulb" in compact||"duo" in compact||"rgbw" in compact||"shblb" in compact->"Iluminat inteligent"
            "dimmer" in compact->"Dimmer / iluminat inteligent"
            Regex("""\b(?:em|3em|proem|pro3em|emg[234])\b""").containsMatchIn(s)||"shem" in compact||"she3m" in compact->"Contor energie"
            else->null
        }?:return null
        return TypeHint(kind,"Familie de dispozitiv Shelly")
    }
    fun homeKit(category:Int)=when(category){
        2->"Hub / bridge HomeKit";3->"Ventilator inteligent";4->"Ușă garaj";5->"Iluminat inteligent";6->"Încuietoare inteligentă";7->"Priză inteligentă";8->"Întrerupător inteligent";9->"Termostat";10->"Senzor";11->"Sistem de securitate";12->"Ușă";13->"Fereastră";14->"Jaluzele / rulou";15->"Buton programabil";17->"Cameră IP";18->"Sonerie video";19->"Purificator aer";20->"Încălzire";21->"Răcire";22->"Umidificator";23->"Dezumidificator";28->"Aspersor";29->"Robinet";31->"Televizor";else->null
    }
    fun matter(type:Int)=when(type){
        0x010a,0x010b->"Priză inteligentă"
        0x0100,0x0101,0x010c,0x010d->"Iluminat inteligent"
        0x0103,0x0104,0x0105,0x000f->"Întrerupător / buton inteligent"
        0x0302->"Senzor de temperatură";0x0307->"Senzor de umiditate"
        0x0106->"Senzor de lumină";0x0107->"Senzor de prezență"
        0x0015->"Senzor de contact ușă / fereastră"
        0x0043->"Senzor de scurgeri de apă"
        0x0076->"Detector de fum / CO"
        0x0301->"Termostat";0x000a->"Încuietoare inteligentă"
        0x0202->"Jaluzele / rulou";0x002b->"Ventilator inteligent"
        0x000e->"Hub / bridge Matter";else->null
    }
}
object BleIdentity {
    fun appearance(raw:ByteArray):Int?{
        var i=0
        while(i<raw.size){
            val n=raw[i].toInt() and 255
            if(n==0||i+n>=raw.size)break
            if(n>=3&&(raw[i+1].toInt() and 255)==0x19)return (raw[i+2].toInt() and 255) or ((raw[i+3].toInt() and 255) shl 8)
            i+=n+1
        }
        return null
    }
    fun shortUuid(value:String):Int?=Regex("""^0000([0-9a-f]{4})-0000-1000-8000-00805f9b34fb$""",RegexOption.IGNORE_CASE).matchEntire(value)?.groupValues?.get(1)?.toIntOrNull(16)
    private fun appearanceKind(v:Int):String?=when(v){
        0x03c1->"Tastatură";0x03c2->"Mouse";0x03c3->"Joystick";0x03c4->"Gamepad"
        0x0541->"Senzor de mișcare";0x0542->"Senzor calitate aer";0x0543->"Senzor de temperatură";0x0544->"Senzor de umiditate";0x0545->"Senzor de scurgeri de apă";0x0546->"Detector de fum";0x0547->"Senzor de prezență";0x0548->"Senzor de contact";0x054c->"Contor / senzor de energie"
        0x0781,0x0783->"Priză inteligentă";0x0782->"Multipriză inteligentă";0x0788->"Carcasă de încărcare";0x0789->"Baterie externă"
        0x0941,0x0942,0x0943,0x0944->"Căști Bluetooth"
        else->when(v ushr 6){
            1->"Telefon";2->"Calculator";3->"Ceas / smartwatch";4->"Ceas";5->"Afișaj";6->"Telecomandă";8,9->"Etichetă / tracker";10->"Player multimedia";11->"Scanner coduri";12->"Termometru";13->"Senzor ritm cardiac";14->"Tensiometru";15->"Periferic de intrare";16->"Glucometru";17,18->"Senzor sport";19->"Controler";20->"Echipament de rețea";21->"Senzor";22,31->"Iluminat inteligent";23->"Ventilator";24,25,26,27->"Climatizare";28->"Control acces";30->"Dispozitiv de alimentare";37->"Dispozitiv audio purtabil";39->"Echipament audio-video";else->null
        }
    }
    /** BTHome v2: parse only known, unencrypted, complete objects. Stop on unknown length. */
    private fun bthome(data:ByteArray):TypeHint{
        val generic=TypeHint("Dispozitiv IoT BTHome","Serviciu BTHome (0xFCD2)","Medie")
        if(data.isEmpty()||((data[0].toInt() and 255) ushr 5)!=2||(data[0].toInt() and 1)!=0)return generic
        val ids=mutableSetOf<Int>();var i=1
        while(i<data.size){
            val id=data[i++].toInt() and 255
            val n=when(id){
                0x00,0x01,0x09,0x0f,0x10,0x11,0x15,0x16,0x17,0x18,0x19,0x1a,0x1b,0x1c,0x1d,0x1e,0x1f,0x20,0x21,0x22,0x23,0x24,0x25,0x26,0x27,0x28,0x29,0x2a,0x2b,0x2c,0x2d,0x2e,0x2f,0x3a->1
                0x02,0x03,0x06,0x07,0x08,0x0c,0x0d,0x0e,0x12,0x13,0x14,0x3c,0x45->2
                0x04,0x05,0x0a,0x0b->3
                else->break
            }
            if(i+n>data.size)break
            ids.add(id);i+=n
        }
        val types=mutableListOf<String>()
        if(0x02 in ids||0x45 in ids)types+="temperatură"
        if(0x03 in ids||0x2e in ids)types+="umiditate"
        if(0x21 in ids||0x23 in ids||0x25 in ids)types+="mișcare"
        if(0x1a in ids||0x2d in ids||0x11 in ids)types+="contact"
        if(0x20 in ids||0x14 in ids||0x2f in ids)types+="umezeală / scurgeri"
        if(0x29 in ids)types+="fum"
        if(0x05 in ids)types+="lumină"
        if(0x0a in ids||0x0b in ids)types+="energie / putere"
        if(types.isNotEmpty())return TypeHint("Senzor "+types.joinToString(" / "),"Obiecte BTHome v2 în advertising","Ridicată")
        if(0x3a in ids)return TypeHint("Buton inteligent","Eveniment BTHome","Ridicată")
        if(0x10 in ids)return TypeHint("Dispozitiv cu stare pornit / oprit","Stare BTHome; nu confirmă o priză")
        return generic
    }
    fun classify(name:String,raw:ByteArray,services:Set<Int>,companies:Set<Int>,bthomeData:ByteArray?=null,ibeacon:Boolean=false):TypeHint{
        appearance(raw)?.let{v->appearanceKind(v)?.let{return TypeHint(it,"Bluetooth Appearance 0x%04X".format(v),"Ridicată")}}
        val n=name.lowercase(Locale.ROOT)
        if("tapo" in n||Regex("^(l430c|l510|l530|p110|p100|h110|h100)(?:[-_ ].*)?$").matches(n))IdentityHints.tapo("tapo "+n)?.let{return it}
        if(Regex("^galaxy[- _](a|s|z|m)[0-9].*").matches(n)||Regex("^s[0-9]{2}[- ]fe.*").matches(n))return TypeHint("Telefon Samsung Galaxy (probabil)","Model/nume anunțat, nu dovadă hardware","Medie")
        if("shelly" in n)IdentityHints.shelly(n)?.let{return it}
        val byName=when{
            "galaxy buds" in n||"airpods" in n||"headphone" in n||"earbuds" in n||"headset" in n->"Căști Bluetooth"
            "galaxy watch" in n||"apple watch" in n||"mi band" in n||"smartwatch" in n||"fitbit" in n->"Ceas / brățară smart"
            "lywsd03" in n||"ruuvitag" in n||"thermometer" in n||"h5075" in n->"Senzor temperatură / mediu"
            "meshcore" in n||"meshtastic" in n->"Nod radio LoRa"
            Regex("""\b(keyboard|tastatura|tastatură)\b""").containsMatchIn(n)->"Tastatură"
            Regex("""\b(mouse|maus)\b""").containsMatchIn(n)->"Mouse"
            Regex("""\b(smart[ -]?plug|smart[ -]?socket|priză inteligentă)\b""").containsMatchIn(n)->"Priză inteligentă"
            "motion sensor" in n->"Senzor de mișcare";"contact sensor" in n->"Senzor de contact"
            "temperature sensor" in n||"humidity sensor" in n->"Senzor temperatură / umiditate"
            else->null
        }
        if(byName!=null)return TypeHint(byName,"Nume anunțat prin BLE","Medie")
        if(0xfcd2 in services)return if(bthomeData!=null)bthome(bthomeData) else TypeHint("Dispozitiv IoT BTHome","UUID BTHome")
        if(ibeacon||0xfeaa in services)return TypeHint("Beacon / baliză BLE","Cadru iBeacon / Eddystone","Ridicată")
        val types=linkedMapOf(0x180d to "Senzor ritm cardiac",0x1809 to "Termometru",0x181a to "Senzor de mediu",0x1810 to "Tensiometru",0x1808 to "Glucometru",0x1812 to "Periferic de intrare",0x1816 to "Senzor de ciclism",0x1814 to "Senzor de alergare",0x1822 to "Pulsoximetru",0xfff6 to "Dispozitiv Matter (configurare)")
        types.entries.firstOrNull{it.key in services}?.let{return TypeHint(it.value,"Serviciu Bluetooth 0x%04X".format(it.key),"Ridicată")}
        val vendor=companies.firstNotNullOfOrNull{mapOf(0x004c to "Apple",0x0075 to "Samsung",0x0157 to "Xiaomi",0x0006 to "Microsoft",0x00e0 to "Google")[it]}
        return TypeHint("Tip necunoscut – informații insuficiente",vendor?.let{"Producător anunțat: $it; tip nedeclarat"}?:"Fără tip sau serviciu specific în advertising","Necunoscută")
    }
}

