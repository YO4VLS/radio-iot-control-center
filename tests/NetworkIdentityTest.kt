package ro.radioiot.control

import java.io.*
import java.util.zip.GZIPOutputStream
import java.net.ServerSocket
import kotlin.concurrent.thread

fun main(){
    val ip="192.168.1.20";val host=FoundHost(ip,"TCP",listOf(22,80,445,3389))
    fun evidence(name:String,src:String="mDNS",detail:String="._smb._tcp",model:String="")=ServiceEvidence(ip,src,name,detail,model=model)
    fun profile(vararg ev:ServiceEvidence)=DeviceDiscovery.profile(host,ev.toList())
    check(profile(evidence("DESKTOP-ABCD","NetBIOS")).kind.startsWith("Calculator Windows"))
    check(profile(evidence("PC-FLORIN","DNS PTR")).kind.contains("Calculator"))
    check(profile(evidence("SM-A566B","mDNS","._http._tcp")).kind.contains("Telefon Samsung"))
    check(profile(evidence("SM-X710")).kind.contains("Tabletă Samsung"))
    check(profile(evidence("iPhone-ul lui Florin")).kind.contains("iPhone"))
    check(profile(evidence("iPad13,4")).kind.contains("iPad"))
    check(profile(evidence("MacBook Pro")).kind.contains("Mac"))
    check(profile(evidence("Living Room",detail="._androidtvremote2._tcp")).kind.contains("Android TV"))
    check(profile(evidence("generic",detail="._adb-tls-connect._tcp")).kind=="Dispozitiv Android")
    check(profile(evidence("WPSD")).kind.contains("WPSD"))
    check(profile(evidence("wpsd.local","DNS PTR")).kind.contains("WPSD"))
    check(profile(evidence("rolink")).kind.contains("RoLink"))
    check(profile(evidence("SVXLink-YO")).kind.contains("SVXLink"))
    check(profile(evidence("WIRES-X")).kind.contains("WIRES-X"))
    check(profile(evidence("meshcore-cnd")).kind.contains("MeshCore"))
    check(profile(ServiceEvidence(ip,"SSH","SSH-2.0-OpenSSH_for_Windows_9.5","")).kind.contains("Windows"))
    check(!DeviceDiscovery.profile(FoundHost(ip,"TCP",listOf(445)),emptyList()).kind.contains("Windows"))
    check(!profile(evidence("Samsung TV")).kind.contains("Telefon"))
    check(!profile(evidence("Apple","mDNS",model="")).kind.contains("iPhone"))
    check(!profile(evidence("WPSD-backup")).kind.contains("WPSD"))
    val roHtml="""<meta name="description" content="RoLinkX Dashboard" /><title>RoLinkX Dashboard - rolink</title>"""
    val ro=DeviceDiscovery.radioWebEvidence(ip,80,"http://$ip/",roHtml)!!
    check(profile(ro).kind=="Nod radio RoLink / SVXLink"&&profile(ro).confidence=="Ridicată")
    val wHtml="""<h1>WPSD (M17 Edition) Dashboard for YO0TEST</h1><a href="/admin/update.php">WPSD Update</a><table><tr><td>DMR ID</td><td>1234567</td></tr><tr><td>DMR CC</td><td>1</td></tr></table>"""
    val w=DeviceDiscovery.radioWebEvidence(ip,80,"http://$ip/",wHtml)!!
    check(profile(w).kind=="Nod radio digital DMR / WPSD")
    check(DeviceDiscovery.radioWebEvidence(ip,80,"http://$ip/","<title>RoLinkX Dashboard</title>")==null)
    check(DeviceDiscovery.radioWebEvidence(ip,80,"http://$ip/","<p>WPSD documentation</p>")==null)
    // Local MAC validation and longest-prefix lookup.
    val data=ByteArrayOutputStream()
    GZIPOutputStream(data).use{it.write("001122\tVendor MA-L\n0011223\tVendor MA-M\n001122345\tVendor MA-S\n".toByteArray())}
    val db=MacVendorTable.read(ByteArrayInputStream(data.toByteArray()))
    check(db.lookup("00:11:22:34:56:78")=="Vendor MA-S")
    check(db.lookup("00:11:22:3f:56:78")=="Vendor MA-M")
    check(db.lookup("00:11:22:44:56:78")=="Vendor MA-L")
    check(db.lookup("02:11:22:34:56:78")==null)
    check(NetworkIdentity.mac("01:11:22:33:44:55")==null&&NetworkIdentity.mac("00:00:00:00:00:00")==null)
    val actual=MacVendorTable.read(File("app/src/main/assets/ieee_mac_vendors.tsv.gz").inputStream())
    check(actual.size==54860&&actual.lookup("00:00:0C:00:00:01")?.contains("Cisco",true)==true)
    val arp=NetworkIdentity.arpRows(sequenceOf("IP address HW type Flags HW address Mask Device","192.168.1.20 0x1 0x2 00:11:22:33:44:55 * wlan0","192.168.1.21 0x1 0x0 00:00:00:00:00:00 * wlan0"))
    check(arp.size==1&&arp[0].mac=="00:11:22:33:44:55")
    val macProfile=profile(arp[0],ServiceEvidence(ip,"MAC/OUI","Vendor","",mac=arp[0].mac))
    check(macProfile.mac==arp[0].mac&&macProfile.macVendor=="Vendor")
    check(profile(arp[0],arp[0].copy(mac="00:11:22:33:44:56")).mac.isBlank())
    // RFC1002 NBSTAT response with compressed answer owner and two names.
    val tx=0x4567
    val question=NetworkIdentity.nbQuery(tx)
    val out=ByteArrayOutputStream();val d=DataOutputStream(out)
    d.writeShort(tx);d.writeShort(0x8500);d.writeShort(1);d.writeShort(1);d.writeShort(0);d.writeShort(0)
    d.write(question,12,question.size-12);d.writeShort(0xc00c);d.writeShort(0x21);d.writeShort(1);d.writeInt(0);d.writeShort(1+18*2+46)
    d.writeByte(2);d.write("DESKTOP-TEST".padEnd(15).toByteArray());d.writeByte(0);d.writeShort(0x0400)
    d.write("WORKGROUP".padEnd(15).toByteArray());d.writeByte(0);d.writeShort(0x8400)
    d.write(byteArrayOf(0,0x11,0x22,0x33,0x44,0x55));d.write(ByteArray(40))
    val nb=out.toByteArray()
    val parsed=NetworkIdentity.parseNbstat(ip,nb,tx)!!
    check(parsed.hostName=="DESKTOP-TEST"&&parsed.mac=="00:11:22:33:44:55"&&parsed.detail.contains("WORKGROUP"))
    check(NetworkIdentity.parseNbstat(ip,nb,tx+1)==null)
    check(NetworkIdentity.parseNbstat(ip,nb.copyOf(nb.size-2),tx)==null)
    // Same compressed owner for an exact private PTR question.
    val ptrQ=NetworkIdentity.ptrQuery(ip,tx)
    val po=ByteArrayOutputStream();val pd=DataOutputStream(po)
    pd.writeShort(tx);pd.writeShort(0x8180);pd.writeShort(1);pd.writeShort(1);pd.writeShort(0);pd.writeShort(0)
    pd.write(ptrQ,12,ptrQ.size-12);pd.writeShort(0xc00c);pd.writeShort(12);pd.writeShort(1);pd.writeInt(30)
    val labels=byteArrayOf(6)+"rolink".toByteArray()+byteArrayOf(5)+"local".toByteArray()+byteArrayOf(0)
    pd.writeShort(labels.size);pd.write(labels)
    val ptr=NetworkIdentity.parsePtr(ip,po.toByteArray(),tx)!!
    check(ptr.hostName=="rolink.local"&&DeviceDiscovery.profile(host,listOf(ptr)).kind.contains("RoLink"))
    check(NetworkIdentity.parsePtr("192.168.1.99",po.toByteArray(),tx)==null)
    val loop=po.toByteArray().also{it[12]=0xc0.toByte();it[13]=12}
    check(NetworkIdentity.parsePtr(ip,loop,tx)==null)
    // Imported PC inventory is associated with its host, not independent LAN devices.
    val fixture="""RADIOIOT-HOSTS/1
HOST	192.168.1.20	DESKTOP-TEST	Microsoft Windows 11	00:11:22:33:44:55	Mini PC
USB	192.168.1.20	Yaesu HRI-200	1234:5678	Yaesu
USB	192.168.1.20	CP2102	10C4:EA60	Silicon Labs
APP	192.168.1.20	WiresX
USB	192.168.1.21	Digirig	1234:0001	Unknown"""
    val imported=HostInventory.parse(fixture,setOf(ip))
    val imp=DeviceDiscovery.profile(host,imported)
    check(imp.kind.contains("Windows")&&imp.peripherals.contains("Yaesu HRI-200")&&imp.radioApps.contains("WiresX"))
    check(imp.peripherals.any{it.contains("nu identifică singur Digirig")}&&imp.peripherals.none{it=="Digirig"})
    val router=HostInventory.parseRouter("ip,mac,hostname\n192.168.1.20,00:11:22:33:44:55,\"iPhone, test\"\n8.8.8.8,00:11:22:33:44:99,Other",setOf(ip))
    check(router.size==1&&router[0].hostName=="iPhone, test")
    check(HostInventory.usbHint("USB PnP Sound Device","","").isEmpty())
    println("PASS: LAN identity, WPSD/RoLink, Windows/phones, 54860 OUI entries, NetBIOS/PTR parsing, safe inventory imports")
}
