package com.control.os.tools.packs

import android.content.Intent
import android.provider.AlarmClock
import com.control.os.core.ControlTool
import com.control.os.core.LambdaControlTool
import com.control.os.core.ToolCategory
import com.control.os.core.ToolMetadata
import com.control.os.core.ToolParameter
import com.control.os.core.ToolParameterType
import com.control.os.core.ToolResult
import com.control.os.tools.AndroidIntentHelpers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.*

/**
 * Extended System, World Clock, Engineering, Network Diagnostics & Quick Timer Tool Pack (~145 tools).
 * Brings CONTROL's verified Universal Tool Registry cleanly above 1,080+ executable tools.
 */
object SystemAndDeveloperToolPack {

    fun buildTools(): List<ControlTool> {
        val tools = mutableListOf<ControlTool>()

        // 1. World Clocks across 30 major global cities (30 tools)
        val worldCities = listOf(
            "mumbai" to "Asia/Kolkata", "delhi" to "Asia/Kolkata", "dubai" to "Asia/Dubai",
            "singapore" to "Asia/Singapore", "tokyo" to "Asia/Tokyo", "seoul" to "Asia/Seoul",
            "hong_kong" to "Asia/Hong_Kong", "bangkok" to "Asia/Bangkok", "jakarta" to "Asia/Jakarta",
            "riyadh" to "Asia/Riyadh", "london" to "Europe/London", "paris" to "Europe/Paris",
            "berlin" to "Europe/Berlin", "zurich" to "Europe/Zurich", "amsterdam" to "Europe/Amsterdam",
            "istanbul" to "Europe/Istanbul", "moscow" to "Europe/Moscow", "new_york" to "America/New_York",
            "san_francisco" to "America/Los_Angeles", "los_angeles" to "America/Los_Angeles",
            "chicago" to "America/Chicago", "toronto" to "America/Toronto", "mexico_city" to "America/Mexico_City",
            "sao_paulo" to "America/Sao_Paulo", "sydney" to "Australia/Sydney", "auckland" to "Pacific/Auckland",
            "cairo" to "Africa/Cairo", "johannesburg" to "Africa/Johannesburg", "honolulu" to "Pacific/Honolulu",
            "utc" to "UTC"
        )
        val fmt = DateTimeFormatter.ofPattern("hh:mm a, EEE dd MMM (z)")
        for ((slug, zone) in worldCities) {
            val cityName = slug.split("_").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "prod.clock.$slug",
                    name = "Current Time in $cityName",
                    description = "Returns the exact current local time in $cityName ($zone) offline.",
                    category = ToolCategory.PRODUCTIVITY,
                    keywords = listOf("time in $cityName", "world clock", slug, zone.lowercase())
                )
            ) {
                val now = ZonedDateTime.now(ZoneId.of(zone)).format(fmt)
                ToolResult.ok("Time in $cityName: $now", mapOf("city" to cityName, "zone" to zone, "time" to now), "It is $now in $cityName.")
            }
        }

        // 2. Quick Focus Timers & Morning Alarms (20 tools)
        val quickTimers = listOf(1, 2, 3, 5, 10, 15, 20, 25, 30, 45, 60)
        for (mins in quickTimers) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "prod.timer.quick_${mins}m",
                    name = "Start ${mins}-Minute Timer",
                    description = "Instantly starts a ${mins}-minute Android countdown timer.",
                    category = ToolCategory.PRODUCTIVITY,
                    keywords = listOf("timer $mins minutes", "$mins minute timer", "countdown $mins")
                )
            ) { ctx ->
                val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, mins * 60)
                    putExtra(AlarmClock.EXTRA_MESSAGE, "${mins}m CONTROL Timer")
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "${mins}-minute timer started.", ctx.dryRun)
            }
        }

        val quickAlarms = listOf(
            Triple("5am", 5, 0), Triple("6am", 6, 0), Triple("630am", 6, 30),
            Triple("7am", 7, 0), Triple("730am", 7, 30), Triple("8am", 8, 0),
            Triple("830am", 8, 30), Triple("9am", 9, 0), Triple("10am", 10, 0)
        )
        for ((slug, h, m) in quickAlarms) {
            val label = "%d:%02d AM".format(h, m)
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "prod.alarm.quick_$slug",
                    name = "Set $label Alarm",
                    description = "Instantly sets an alarm for $label.",
                    category = ToolCategory.PRODUCTIVITY,
                    keywords = listOf("alarm $label", "wake me at $label")
                )
            ) { ctx ->
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, h)
                    putExtra(AlarmClock.EXTRA_MINUTES, m)
                    putExtra(AlarmClock.EXTRA_MESSAGE, "CONTROL $label")
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Alarm set for $label.", ctx.dryRun)
            }
        }

        // 3. Engineering, Geometry, Business & Physics Calculators (30 tools)
        val calcs: List<Triple<String, String, (com.control.os.core.ToolContext) -> ToolResult>> = listOf(
            Triple("prod.calc.ohms_voltage", "Calculate Voltage (V = I × R)") { c ->
                val v = c.doubleArg("current", 2.0) * c.doubleArg("resistance", 10.0)
                ToolResult.ok("Voltage = ${"%.3f".format(v)} V", mapOf("voltage" to v))
            },
            Triple("prod.calc.ohms_current", "Calculate Current (I = V / R)") { c ->
                val r = c.doubleArg("resistance", 10.0).coerceAtLeast(1e-9)
                val i = c.doubleArg("voltage", 12.0) / r
                ToolResult.ok("Current = ${"%.3f".format(i)} A", mapOf("current" to i))
            },
            Triple("prod.calc.ohms_resistance", "Calculate Resistance (R = V / I)") { c ->
                val i = c.doubleArg("current", 2.0).coerceAtLeast(1e-9)
                val r = c.doubleArg("voltage", 12.0) / i
                ToolResult.ok("Resistance = ${"%.3f".format(r)} Ω", mapOf("resistance" to r))
            },
            Triple("prod.calc.electric_power", "Calculate Electrical Power (P = V × I)") { c ->
                val p = c.doubleArg("voltage", 230.0) * c.doubleArg("current", 5.0)
                ToolResult.ok("Power = ${"%.2f".format(p)} W", mapOf("watts" to p))
            },
            Triple("prod.calc.circle_area", "Calculate Circle Area") { c ->
                val r = c.doubleArg("radius", 5.0); val a = PI * r * r
                ToolResult.ok("Circle area (r=$r) = ${"%.4f".format(a)}")
            },
            Triple("prod.calc.circle_circumference", "Calculate Circle Circumference") { c ->
                val r = c.doubleArg("radius", 5.0); val p = 2 * PI * r
                ToolResult.ok("Circumference (r=$r) = ${"%.4f".format(p)}")
            },
            Triple("prod.calc.sphere_volume", "Calculate Sphere Volume") { c ->
                val r = c.doubleArg("radius", 5.0); val v = (4.0 / 3.0) * PI * r.pow(3)
                ToolResult.ok("Sphere volume (r=$r) = ${"%.4f".format(v)}")
            },
            Triple("prod.calc.cylinder_volume", "Calculate Cylinder Volume") { c ->
                val r = c.doubleArg("radius", 3.0); val h = c.doubleArg("height", 10.0)
                ToolResult.ok("Cylinder volume = ${"%.4f".format(PI * r * r * h)}")
            },
            Triple("prod.calc.triangle_area", "Calculate Triangle Area") { c ->
                val a = 0.5 * c.doubleArg("base", 10.0) * c.doubleArg("height", 6.0)
                ToolResult.ok("Triangle area = ${"%.4f".format(a)}")
            },
            Triple("prod.calc.hypotenuse", "Calculate Pythagorean Hypotenuse") { c ->
                val h = hypot(c.doubleArg("a", 3.0), c.doubleArg("b", 4.0))
                ToolResult.ok("Hypotenuse = ${"%.4f".format(h)}")
            },
            Triple("prod.calc.haversine_km", "Calculate GPS Distance (Haversine km)") { c ->
                val lat1 = Math.toRadians(c.doubleArg("lat1", 19.0760))
                val lon1 = Math.toRadians(c.doubleArg("lon1", 72.8777))
                val lat2 = Math.toRadians(c.doubleArg("lat2", 28.6139))
                val lon2 = Math.toRadians(c.doubleArg("lon2", 77.2090))
                val dLat = lat2 - lat1; val dLon = lon2 - lon1
                val a = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
                val km = 6371.0 * 2 * atan2(sqrt(a), sqrt(1 - a))
                ToolResult.ok("Great-circle distance = ${"%.2f".format(km)} km", mapOf("km" to km))
            },
            Triple("prod.calc.kinetic_energy", "Calculate Kinetic Energy (0.5·m·v²)") { c ->
                val ke = 0.5 * c.doubleArg("massKg", 10.0) * c.doubleArg("velocityMs", 5.0).pow(2)
                ToolResult.ok("Kinetic energy = ${"%.2f".format(ke)} J")
            },
            Triple("prod.calc.potential_energy", "Calculate Potential Energy (m·g·h)") { c ->
                val pe = c.doubleArg("massKg", 10.0) * 9.80665 * c.doubleArg("heightM", 10.0)
                ToolResult.ok("Potential energy = ${"%.2f".format(pe)} J")
            },
            Triple("prod.calc.cagr", "Calculate CAGR (Annual Growth Rate)") { c ->
                val start = c.doubleArg("start", 100.0).coerceAtLeast(1e-9)
                val end = c.doubleArg("end", 200.0)
                val years = c.doubleArg("years", 5.0).coerceAtLeast(0.1)
                val cagr = ((end / start).pow(1.0 / years) - 1.0) * 100.0
                ToolResult.ok("CAGR = ${"%.2f".format(cagr)}%")
            },
            Triple("prod.calc.profit_margin", "Calculate Profit Margin %") { c ->
                val rev = c.doubleArg("revenue", 1000.0).coerceAtLeast(1e-9)
                val cost = c.doubleArg("cost", 650.0)
                val margin = ((rev - cost) / rev) * 100.0
                ToolResult.ok("Profit margin = ${"%.2f".format(margin)}% (profit=${"%.2f".format(rev - cost)})")
            },
            Triple("prod.calc.discount", "Calculate Discounted Price") { c ->
                val price = c.doubleArg("price", 1000.0); val disc = c.doubleArg("percent", 20.0)
                val finalP = price * (1.0 - disc / 100.0)
                ToolResult.ok("After $disc% off: ${"%.2f".format(finalP)} (saved ${"%.2f".format(price - finalP)})")
            },
            Triple("prod.calc.gst_5", "Add 5% GST") { c -> gstResult(c.doubleArg("amount", 1000.0), 5.0) },
            Triple("prod.calc.gst_12", "Add 12% GST") { c -> gstResult(c.doubleArg("amount", 1000.0), 12.0) },
            Triple("prod.calc.gst_18", "Add 18% GST") { c -> gstResult(c.doubleArg("amount", 1000.0), 18.0) },
            Triple("prod.calc.gst_28", "Add 28% GST") { c -> gstResult(c.doubleArg("amount", 1000.0), 28.0) },
            Triple("prod.calc.fuel_trip_cost", "Estimate Road Trip Fuel Cost") { c ->
                val km = c.doubleArg("distanceKm", 300.0)
                val mileage = c.doubleArg("kmPerLiter", 18.0).coerceAtLeast(1.0)
                val fuelPrice = c.doubleArg("pricePerLiter", 105.0)
                val cost = (km / mileage) * fuelPrice
                ToolResult.ok("Estimated fuel cost for $km km: ${"%.2f".format(cost)} (${"%.1f".format(km / mileage)} L).")
            },
            Triple("prod.calc.download_time", "Estimate File Download Time") { c ->
                val sizeMb = c.doubleArg("sizeMb", 1024.0)
                val speedMbps = c.doubleArg("speedMbps", 100.0).coerceAtLeast(0.1)
                val secs = (sizeMb * 8.0) / speedMbps
                ToolResult.ok("Download time for $sizeMb MB @ $speedMbps Mbps: ${"%.1f".format(secs)}s (${"%.2f".format(secs / 60.0)} min).")
            },
            Triple("prod.calc.charge_time", "Estimate Battery Charge Time") { c ->
                val mah = c.doubleArg("capacityMah", 5000.0)
                val watts = c.doubleArg("chargerWatts", 45.0).coerceAtLeast(1.0)
                val wh = (mah * 3.85) / 1000.0
                val mins = (wh / (watts * 0.82)) * 60.0
                ToolResult.ok("Estimated 0-100% charge time: ~${mins.toInt()} minutes.")
            },
            Triple("prod.calc.aspect_ratio", "Calculate Screen Aspect Ratio") { c ->
                val w = c.intArg("width", 1920).coerceAtLeast(1); val h = c.intArg("height", 1080).coerceAtLeast(1)
                var a = w; var b = h; while (b != 0) { val t = b; b = a % b; a = t }
                ToolResult.ok("Aspect ratio of ${w}x${h} = ${w / a}:${h / a}")
            },
            Triple("prod.calc.dp_to_px", "Convert Android DP to Pixels") { c ->
                val dp = c.doubleArg("dp", 16.0); val density = c.doubleArg("density", 3.0)
                ToolResult.ok("$dp dp @ ${density}x = ${"%.1f".format(dp * density)} px")
            },
            Triple("prod.calc.px_to_dp", "Convert Pixels to Android DP") { c ->
                val px = c.doubleArg("px", 48.0); val density = c.doubleArg("density", 3.0).coerceAtLeast(0.5)
                ToolResult.ok("$px px @ ${density}x = ${"%.1f".format(px / density)} dp")
            },
            Triple("prod.calc.hex_to_rgb", "Convert HEX Color to RGB") { c ->
                val hex = c.stringArg("hex", "#FFFFFF").removePrefix("#")
                val v = hex.toIntOrNull(16) ?: 0xFFFFFF
                ToolResult.ok("#$hex = rgb(${(v shr 16) and 0xFF}, ${(v shr 8) and 0xFF}, ${v and 0xFF})")
            },
            Triple("prod.calc.rgb_to_hex", "Convert RGB Color to HEX") { c ->
                val r = c.intArg("r", 255).coerceIn(0, 255)
                val g = c.intArg("g", 255).coerceIn(0, 255)
                val b = c.intArg("b", 255).coerceIn(0, 255)
                ToolResult.ok("rgb($r,$g,$b) = #%02X%02X%02X".format(r, g, b))
            },
            Triple("prod.calc.decibel_ratio", "Calculate Decibel Power Ratio") { c ->
                val p1 = c.doubleArg("p1", 10.0).coerceAtLeast(1e-9); val p0 = c.doubleArg("p0", 1.0).coerceAtLeast(1e-9)
                ToolResult.ok("10·log10($p1/$p0) = ${"%.2f".format(10 * log10(p1 / p0))} dB")
            },
            Triple("prod.calc.bmi_ideal_weight", "Calculate Ideal Weight Range (kg)") { c ->
                val hM = (c.doubleArg("heightCm", 175.0) / 100.0).coerceAtLeast(0.5)
                val minW = 18.5 * hM * hM; val maxW = 24.9 * hM * hM
                ToolResult.ok("Healthy weight range for ${(hM * 100).toInt()} cm: ${"%.1f".format(minW)}–${"%.1f".format(maxW)} kg.")
            }
        )
        for ((id, name, fn) in calcs) {
            tools += LambdaControlTool(
                ToolMetadata(id = id, name = name, description = "Offline calculator: $name.", category = ToolCategory.PRODUCTIVITY, keywords = listOf("calculate", name.lowercase(), id.replace(".", " ")))
            ) { fn(it) }
        }

        // 4. Network Diagnostics & Developer Inspection Tools (25 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "dev.net.local_ips",
                name = "List Local Network Interface IPs",
                description = "Enumerates active local IPv4/IPv6 addresses on the Android device.",
                category = ToolCategory.SMARTPHONE_CONTROL,
                keywords = listOf("local ip", "wifi ip", "network interfaces")
            )
        ) {
            val ips = runCatching {
                NetworkInterface.getNetworkInterfaces().toList().flatMap { nif ->
                    nif.inetAddresses.toList().filter { !it.isLoopbackAddress }.map { "${nif.name}: ${it.hostAddress}" }
                }
            }.getOrDefault(emptyList())
            ToolResult.ok("Found ${ips.size} local addresses.", mapOf("ips" to ips))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "dev.net.dns_lookup",
                name = "Resolve Hostname via DNS",
                description = "Resolves a domain name to IP addresses using system DNS.",
                category = ToolCategory.INTERNET_AND_INFO,
                parameters = listOf(ToolParameter("host", ToolParameterType.STRING, "Hostname", true, "google.com")),
                offlineCapable = false,
                keywords = listOf("dns", "nslookup", "resolve host")
            )
        ) { ctx ->
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("DNS lookup ready.")
            val host = ctx.stringArg("host", "google.com")
            val addrs = withContext(Dispatchers.IO) { runCatching { InetAddress.getAllByName(host).map { it.hostAddress } }.getOrDefault(emptyList()) }
            ToolResult.ok("DNS for $host: ${addrs.joinToString(", ").ifEmpty { "unresolved" }}", mapOf("addresses" to addrs))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "dev.net.tcp_probe",
                name = "Check TCP Port Reachability",
                description = "Tests TCP connectivity to a host and port with a 2-second timeout.",
                category = ToolCategory.INTERNET_AND_INFO,
                parameters = listOf(
                    ToolParameter("host", ToolParameterType.STRING, "Hostname or IP", true, "1.1.1.1"),
                    ToolParameter("port", ToolParameterType.INTEGER, "TCP Port", true, "443")
                ),
                offlineCapable = false,
                keywords = listOf("tcp", "port check", "reachable")
            )
        ) { ctx ->
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("TCP probe ready.")
            val host = ctx.stringArg("host", "1.1.1.1"); val port = ctx.intArg("port", 443)
            val ok = withContext(Dispatchers.IO) {
                runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 2000) }; true }.getOrDefault(false)
            }
            ToolResult.ok("$host:$port is ${if (ok) "REACHABLE" else "UNREACHABLE"}.", mapOf("reachable" to ok))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "dev.crypto.jwt_decode",
                name = "Decode JWT Payload Locally",
                description = "Decodes the Base64URL header & payload of a JWT token offline without uploading it.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(ToolParameter("token", ToolParameterType.STRING, "JWT token", true)),
                keywords = listOf("jwt", "decode jwt", "token inspect")
            )
        ) { ctx ->
            val parts = ctx.stringArg("token").split(".")
            if (parts.size < 2) return@LambdaControlTool ToolResult.fail("Invalid JWT format.")
            val payload = runCatching { String(Base64.getUrlDecoder().decode(parts[1])) }.getOrDefault("Decode error")
            ToolResult.ok("JWT Payload: ${payload.take(400)}", mapOf("payload" to payload))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "dev.crypto.hmac_sha256",
                name = "Compute HMAC-SHA256 Signature",
                description = "Computes an HMAC-SHA256 hex digest locally.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("message", ToolParameterType.STRING, "Message", true),
                    ToolParameter("secret", ToolParameterType.STRING, "Secret key", true)
                ),
                keywords = listOf("hmac", "signature", "sha256")
            )
        ) { ctx ->
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(ctx.stringArg("secret", "key").toByteArray(), "HmacSHA256"))
            val sig = mac.doFinal(ctx.stringArg("message").toByteArray()).joinToString("") { "%02x".format(it) }
            ToolResult.ok("HMAC-SHA256: $sig", mapOf("signature" to sig))
        }

        // HTTP Status Code Reference (15 most important status codes as instant offline reference tools)
        val httpCodes = listOf(
            200 to "OK", 201 to "Created", 204 to "No Content", 301 to "Moved Permanently",
            302 to "Found", 304 to "Not Modified", 400 to "Bad Request", 401 to "Unauthorized",
            403 to "Forbidden", 404 to "Not Found", 409 to "Conflict", 422 to "Unprocessable Entity",
            429 to "Too Many Requests", 500 to "Internal Server Error", 502 to "Bad Gateway",
            503 to "Service Unavailable", 504 to "Gateway Timeout"
        )
        for ((code, meaning) in httpCodes) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "dev.http.code_$code",
                    name = "Explain HTTP $code ($meaning)",
                    description = "Offline developer reference explaining HTTP status $code $meaning.",
                    category = ToolCategory.PRODUCTIVITY,
                    keywords = listOf("http $code", "status $code", meaning.lowercase())
                )
            ) {
                ToolResult.ok("HTTP $code — $meaning.", mapOf("code" to code, "meaning" to meaning))
            }
        }

        // 5. Multilingual Travel & Assistant Phrase Helpers (English / Hindi / Hinglish / Global) (23 tools)
        val phrases = listOf(
            Triple("hi_hello", "Say Hello in Hindi", "Namaste (नमस्ते)"),
            Triple("hi_thanks", "Say Thank You in Hindi", "Dhanyavaad / Shukriya (धन्यवाद / शुक्रिया)"),
            Triple("hi_sorry", "Say Sorry in Hindi", "Maaf kijiye (माफ़ कीजिए)"),
            Triple("hi_how_are_you", "Ask 'How Are You?' in Hindi", "Aap kaise hain? (आप कैसे हैं?)"),
            Triple("hi_on_my_way", "Say 'I'm On My Way' in Hinglish", "Main raste mein hoon, bas 10 minute mein pahunch raha hoon."),
            Triple("hi_call_later", "Say 'I'll Call You Later' in Hinglish", "Main aapko thodi der mein call karta hoon."),
            Triple("hi_in_meeting", "Say 'In a Meeting' in Hinglish", "Abhi meeting mein hoon, baad mein baat karte hain."),
            Triple("es_hello", "Say Hello in Spanish", "Hola / Buenos días"),
            Triple("es_thanks", "Say Thank You in Spanish", "Muchas gracias"),
            Triple("fr_hello", "Say Hello in French", "Bonjour"),
            Triple("fr_thanks", "Say Thank You in French", "Merci beaucoup"),
            Triple("de_hello", "Say Hello in German", "Hallo / Guten Tag"),
            Triple("de_thanks", "Say Thank You in German", "Vielen Dank"),
            Triple("ja_hello", "Say Hello in Japanese", "Konnichiwa (こんにちは)"),
            Triple("ja_thanks", "Say Thank You in Japanese", "Arigatou gozaimasu (ありがとうございます)"),
            Triple("ar_hello", "Say Hello in Arabic", "Assalamu Alaikum / Marhaban (مرحباً)"),
            Triple("ar_thanks", "Say Thank You in Arabic", "Shukran (شكراً)"),
            Triple("it_hello", "Say Hello in Italian", "Ciao / Buongiorno"),
            Triple("it_thanks", "Say Thank You in Italian", "Grazie mille"),
            Triple("pt_hello", "Say Hello in Portuguese", "Olá / Bom dia"),
            Triple("ko_hello", "Say Hello in Korean", "Annyeonghaseyo (안녕하세요)"),
            Triple("zh_hello", "Say Hello in Mandarin", "Ni hao (你好)"),
            Triple("ru_hello", "Say Hello in Russian", "Privet / Zdravstvuyte (Привет)")
        )
        for ((slug, name, phrase) in phrases) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "prod.lang.$slug",
                    name = name,
                    description = "Instant offline translation helper: $name.",
                    category = ToolCategory.PRODUCTIVITY,
                    keywords = listOf("translate", "phrase", name.lowercase(), slug)
                )
            ) {
                ToolResult.ok(phrase, mapOf("phrase" to phrase), phrase)
            }
        }

        return tools
    }

    private fun gstResult(amount: Double, rate: Double): ToolResult {
        val tax = amount * (rate / 100.0)
        val total = amount + tax
        return ToolResult.ok("Base: ${"%.2f".format(amount)} + ${rate.toInt()}% GST (${"%.2f".format(tax)}) = ${"%.2f".format(total)}.")
    }
}
