package ro.radioiot.control
fun main(){
    val raw="""{"properties":{"meta":{"updated_at":"2026-12-21T00:00:00Z","units":{"air_temperature":"celsius"}},"timeseries":[
      {"time":"2026-12-21T05:00:00Z","data":{"instant":{"details":{"air_temperature":3.5,"relative_humidity":88.0,"air_pressure_at_sea_level":1017.8,"wind_speed":4.0,"wind_from_direction":180.0,"cloud_area_fraction":60.0}},"next_1_hours":{"summary":{"symbol_code":"partlycloudy_day"},"details":{"precipitation_amount":0.2}},"next_6_hours":{"summary":{"symbol_code":"rain"},"details":{"precipitation_amount":4.0}}}},
      {"time":"2026-12-21T06:00:00Z","data":{"instant":{"details":{"air_temperature":4.1}},"next_6_hours":{"summary":{"symbol_code":"rain"},"details":{"precipitation_amount":2.5,"probability_of_precipitation":70.0}}}},
      {"time":"2026-12-21T12:00:00Z","data":{"instant":{"details":{"air_temperature":7.0}}}}
    ]}}"""
    val d=MetParser.parse(raw)
    check(d.points.size==3&&d.points[0].temp==3.5&&d.points[0].precipHours==1&&d.points[0].precipitation==.2)
    check(d.points[0].gust==null&&d.points[0].probability==null)
    check(d.points[1].precipHours==6&&d.points[1].precipitation==2.5&&d.points[1].probability==70.0)
    check(d.points[2].precipHours==0&&d.points[2].precipitation==null)
    check(runCatching{MetParser.parse(raw.replace("celsius","fahrenheit"))}.isFailure)
    val ec=EcowittRead.parse("""{"common_list":[{"id":"0x02","val":"2.2","unit":"C"},{"id":"0x07","val":"85%","unit":"%"},{"id":"0x08","val":"1010","unit":"hPa"},{"id":"0x09","val":"1017","unit":"hPa"},{"id":"0x0B","val":"4","unit":"m/s"}]}""","stație test")
    check(ec.size==5&&ec.any{it.id.contains("absolută")&&it.value==1010.0}&&ec.any{it.id.contains("nivelul mării")&&it.value==1017.0})
    val router=RouterRead.parseJson("""{"dhcp_leases":[{"ipaddr":"192.168.1.241","hostname":"Galaxy-S","macaddr":"4E:21:92:69:4D:06"},{"ipaddr":"8.8.8.8","hostname":"ignore","macaddr":"00:00:00:00:00:01"}]}""",setOf("192.168.1.241"))
    check(router.size==1&&router[0].hostName=="Galaxy-S")
    println("MET JSON (1 h/6 h, absent values, invalid units), Ecowitt and router JSON: OK")
}
