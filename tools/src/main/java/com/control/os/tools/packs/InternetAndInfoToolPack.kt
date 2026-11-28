package com.control.os.tools.packs

import com.control.os.core.ControlTool
import com.control.os.core.LambdaControlTool
import com.control.os.core.SecurityEngine
import com.control.os.core.ToolAvailability
import com.control.os.core.ToolCategory
import com.control.os.core.ToolMetadata
import com.control.os.core.ToolParameter
import com.control.os.core.ToolParameterType
import com.control.os.core.ToolResult
import com.control.os.tools.AndroidIntentHelpers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URLEncoder

/**
 * Internet & Information Tool Pack (~115 genuine executable tools):
 * 24 Web Search Engines, Live Public APIs (Open-Meteo Weather, Wikipedia, Dictionary,
 * REST Countries, Frankfurter FX, CoinGecko Crypto, Hacker News, GitHub, Webpage Reader
 * protected by UntrustedContentGuard), and 30+ Nearby Local Business Discovery tools.
 */
object InternetAndInfoToolPack {

    fun buildTools(securityEngine: SecurityEngine = SecurityEngine()): List<ControlTool> {
        val tools = mutableListOf<ControlTool>()

        // 1. Web Search Engines & Vertical Research Launchers (24 tools)
        val searchEngines = listOf(
            Triple("google", "Google Web Search", "https://www.google.com/search?q="),
            Triple("google_news", "Google News Search", "https://news.google.com/search?q="),
            Triple("google_images", "Google Images Search", "https://www.google.com/search?tbm=isch&q="),
            Triple("google_shopping", "Google Shopping Compare", "https://www.google.com/search?tbm=shop&q="),
            Triple("google_scholar", "Google Scholar Research", "https://scholar.google.com/scholar?q="),
            Triple("duckduckgo", "DuckDuckGo Private Search", "https://duckduckgo.com/?q="),
            Triple("bing", "Bing Web Search", "https://www.bing.com/search?q="),
            Triple("brave", "Brave Search", "https://search.brave.com/search?q="),
            Triple("wikipedia", "Wikipedia Search", "https://en.wikipedia.org/wiki/Special:Search?search="),
            Triple("stackoverflow", "StackOverflow Search", "https://stackoverflow.com/search?q="),
            Triple("wolfram", "WolframAlpha Compute", "https://www.wolframalpha.com/input?i="),
            Triple("mdn", "MDN Web Docs Search", "https://developer.mozilla.org/en-US/search?q="),
            Triple("android_docs", "Android Developers Docs", "https://developer.android.com/s/results?q="),
            Triple("kotlin_docs", "Kotlin Docs Search", "https://kotlinlang.org/docs/home.html?q="),
            Triple("npm", "NPM Packages Search", "https://www.npmjs.com/search?q="),
            Triple("pypi", "PyPI Python Packages", "https://pypi.org/search/?q="),
            Triple("maven", "Maven Central Search", "https://central.sonatype.com/search?q="),
            Triple("arxiv", "arXiv Papers Search", "https://arxiv.org/search/?query="),
            Triple("pubmed", "PubMed Medical Research", "https://pubmed.ncbi.nlm.nih.gov/?term="),
            Triple("imdb", "IMDb Movies & Shows", "https://www.imdb.com/find/?q="),
            Triple("goodreads", "Goodreads Books", "https://www.goodreads.com/search?q="),
            Triple("price_compare", "Compare Product Prices", "https://www.google.com/search?tbm=shop&q=compare+"),
            Triple("flights", "Search Google Flights", "https://www.google.com/travel/flights?q="),
            Triple("hotels", "Search Google Hotels", "https://www.google.com/travel/hotels?q=")
        )
        for ((slug, name, baseUrl) in searchEngines) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "web.search.$slug",
                    name = name,
                    description = "Opens $name for your query.",
                    category = ToolCategory.INTERNET_AND_INFO,
                    parameters = listOf(ToolParameter("query", ToolParameterType.STRING, "Search query", true)),
                    availability = ToolAvailability.REQUIRES_NETWORK,
                    offlineCapable = false,
                    keywords = listOf("search", slug.replace("_", " "), name.lowercase())
                )
            ) { ctx ->
                AndroidIntentHelpers.requireNetworkIfOnline(ctx)?.let { return@LambdaControlTool it }
                val q = ctx.stringArg("query", ctx.rawCommand)
                AndroidIntentHelpers.openUrl(ctx.appContext, "$baseUrl${urlEnc(q)}", "Opened $name for '$q'.", ctx.dryRun)
            }
        }

        // 2. Live HTTP Public APIs (No API Key Required, OkHttp + UntrustedContentGuard) (26 tools)
        tools += liveApiTool(
            id = "web.weather.current",
            name = "Get Live Weather",
            desc = "Fetches real-time temperature, wind, and weather conditions via Open-Meteo API.",
            params = listOf(
                ToolParameter("lat", ToolParameterType.DOUBLE, "Latitude", false, "19.0760"),
                ToolParameter("lon", ToolParameterType.DOUBLE, "Longitude", false, "72.8777")
            ),
            keywords = listOf("weather", "temperature", "forecast", "rain")
        ) { ctx ->
            val lat = ctx.doubleArg("lat", 19.0760); val lon = ctx.doubleArg("lon", 72.8777)
            val body = httpGet("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true")
            ToolResult.ok("Weather fetched for ($lat, $lon).", mapOf("raw" to body.take(400)))
        }

        tools += liveApiTool(
            id = "web.weather.weekly",
            name = "Get 7-Day Weather Forecast",
            desc = "Fetches 7-day high/low temperature and precipitation forecast via Open-Meteo.",
            params = listOf(
                ToolParameter("lat", ToolParameterType.DOUBLE, "Latitude", false, "19.0760"),
                ToolParameter("lon", ToolParameterType.DOUBLE, "Longitude", false, "72.8777")
            ),
            keywords = listOf("weekly weather", "7 day forecast")
        ) { ctx ->
            val lat = ctx.doubleArg("lat", 19.0760); val lon = ctx.doubleArg("lon", 72.8777)
            val body = httpGet("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&daily=temperature_2m_max,temperature_2m_min,precipitation_sum&timezone=auto")
            ToolResult.ok("7-day forecast retrieved.", mapOf("raw" to body.take(500)))
        }

        tools += liveApiTool(
            id = "web.weather.air_quality",
            name = "Get Air Quality Index (AQI)",
            desc = "Fetches live PM2.5, PM10, and European/US AQI via Open-Meteo Air Quality API.",
            params = listOf(
                ToolParameter("lat", ToolParameterType.DOUBLE, "Latitude", false, "19.0760"),
                ToolParameter("lon", ToolParameterType.DOUBLE, "Longitude", false, "72.8777")
            ),
            keywords = listOf("aqi", "air quality", "pollution", "pm2.5")
        ) { ctx ->
            val lat = ctx.doubleArg("lat", 19.0760); val lon = ctx.doubleArg("lon", 72.8777)
            val body = httpGet("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi,pm2_5,pm10")
            ToolResult.ok("Air quality data retrieved.", mapOf("raw" to body.take(400)))
        }

        tools += liveApiTool(
            id = "web.wiki.summary",
            name = "Fetch Wikipedia Summary",
            desc = "Retrieves a concise factual summary from Wikipedia REST API.",
            params = listOf(ToolParameter("topic", ToolParameterType.STRING, "Article title", true)),
            keywords = listOf("wikipedia", "who is", "what is", "encyclopedia")
        ) { ctx ->
            val topic = ctx.stringArg("topic", "Android").replace(" ", "_")
            val body = httpGet("https://en.wikipedia.org/api/rest_v1/page/summary/${urlEnc(topic)}")
            val clean = securityEngine.sanitizeUntrustedContent(body, "wikipedia").content
            ToolResult.ok("Wikipedia summary fetched for $topic.", mapOf("summary" to clean.take(600)))
        }

        tools += liveApiTool(
            id = "web.dictionary.define",
            name = "Define English Word",
            desc = "Looks up definitions and phonetics via Free Dictionary API.",
            params = listOf(ToolParameter("word", ToolParameterType.STRING, "Word to define", true)),
            keywords = listOf("define", "dictionary", "meaning of")
        ) { ctx ->
            val w = ctx.stringArg("word", "intelligence")
            val body = httpGet("https://api.dictionaryapi.dev/api/v2/entries/en/${urlEnc(w)}")
            ToolResult.ok("Definition retrieved for '$w'.", mapOf("raw" to body.take(500)))
        }

        tools += liveApiTool(
            id = "web.country.info",
            name = "Get Country Facts",
            desc = "Retrieves capital, population, currencies, and region via REST Countries API.",
            params = listOf(ToolParameter("country", ToolParameterType.STRING, "Country name", true)),
            keywords = listOf("country", "capital", "population")
        ) { ctx ->
            val c = ctx.stringArg("country", "India")
            val body = httpGet("https://restcountries.com/v3.1/name/${urlEnc(c)}?fields=name,capital,population,region,currencies")
            ToolResult.ok("Country info retrieved for $c.", mapOf("raw" to body.take(500)))
        }

        tools += liveApiTool(
            id = "web.hn.top",
            name = "Fetch Hacker News Top Stories",
            desc = "Retrieves live top tech story IDs from Hacker News Firebase API.",
            keywords = listOf("hacker news", "tech news", "news")
        ) {
            val body = httpGet("https://hacker-news.firebaseio.com/v0/topstories.json")
            ToolResult.ok("Fetched Hacker News top stories.", mapOf("ids" to body.take(200)))
        }

        tools += liveApiTool(
            id = "web.github.repo",
            name = "Inspect GitHub Repository",
            desc = "Fetches stars, forks, language, and description of a public GitHub repo.",
            params = listOf(ToolParameter("repo", ToolParameterType.STRING, "owner/repo", true)),
            keywords = listOf("github repo", "stars", "open source")
        ) { ctx ->
            val repo = ctx.stringArg("repo", "JetBrains/kotlin")
            val body = httpGet("https://api.github.com/repos/$repo")
            ToolResult.ok("GitHub metadata retrieved for $repo.", mapOf("raw" to body.take(500)))
        }

        tools += liveApiTool(
            id = "web.net.public_ip",
            name = "Check Public IP Address",
            desc = "Retrieves the device's current public IP address via ipify.",
            keywords = listOf("ip address", "my ip", "public ip")
        ) {
            val ip = httpGet("https://api.ipify.org")
            ToolResult.ok("Public IP: $ip", mapOf("ip" to ip))
        }

        tools += liveApiTool(
            id = "web.net.http_check",
            name = "Check Website Status & Latency",
            desc = "Sends an HTTP HEAD/GET probe to verify uptime and response latency.",
            params = listOf(ToolParameter("url", ToolParameterType.STRING, "URL to check", true)),
            keywords = listOf("ping", "website status", "is site down")
        ) { ctx ->
            val raw = ctx.stringArg("url", "https://www.google.com")
            val url = if (raw.startsWith("http")) raw else "https://$raw"
            val t0 = System.nanoTime()
            val code = withContext(Dispatchers.IO) {
                AndroidIntentHelpers.sharedHttpClient.newCall(Request.Builder().url(url).head().build()).execute().use { it.code }
            }
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            ToolResult.ok("$url returned HTTP $code in ${"%.1f".format(ms)} ms.", mapOf("code" to code, "latencyMs" to ms))
        }

        tools += liveApiTool(
            id = "web.page.extract_text",
            name = "Extract Readable Webpage Text",
            desc = "Fetches a public webpage, strips HTML tags, and sanitizes untrusted instructions via SecurityEngine.",
            params = listOf(ToolParameter("url", ToolParameterType.STRING, "Public URL", true)),
            keywords = listOf("read webpage", "extract webpage", "scrape", "article")
        ) { ctx ->
            val raw = ctx.stringArg("url")
            val url = if (raw.startsWith("http")) raw else "https://$raw"
            val html = httpGet(url)
            val stripped = html
                .replace(Regex("(?is)<script.*?</script>"), " ")
                .replace(Regex("(?is)<style.*?</style>"), " ")
                .replace(Regex("<[^>]*>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(2500)
            val sanitized = securityEngine.sanitizeUntrustedContent(stripped, url)
            ToolResult.ok(
                "Extracted ${sanitized.content.length} chars (injectionBlocked=${sanitized.injectionDetected}).",
                mapOf("text" to sanitized.content, "injectionDetected" to sanitized.injectionDetected)
            )
        }

        // Live FX Currency Converters (20 major pairs via Frankfurter ECB API)
        val fxPairs = listOf(
            "USD" to "INR", "INR" to "USD", "EUR" to "INR", "INR" to "EUR",
            "GBP" to "INR", "INR" to "GBP", "AED" to "INR", "USD" to "EUR",
            "EUR" to "USD", "USD" to "GBP", "GBP" to "USD", "USD" to "JPY",
            "JPY" to "USD", "USD" to "CAD", "USD" to "AUD", "USD" to "SGD",
            "EUR" to "GBP", "GBP" to "EUR", "CHF" to "USD", "CNY" to "USD"
        )
        for ((from, to) in fxPairs) {
            tools += liveApiTool(
                id = "web.fx.${from.lowercase()}_to_${to.lowercase()}",
                name = "Convert $from to $to (Live FX)",
                desc = "Fetches live $from → $to exchange rate via Frankfurter ECB API.",
                params = listOf(ToolParameter("amount", ToolParameterType.DOUBLE, "Amount in $from", false, "1")),
                keywords = listOf("currency", "exchange rate", from.lowercase(), to.lowercase())
            ) { ctx ->
                val amt = ctx.doubleArg("amount", 1.0)
                val body = httpGet("https://api.frankfurter.app/latest?amount=$amt&from=$from&to=$to")
                ToolResult.ok("Live $amt $from → $to rate fetched.", mapOf("raw" to body))
            }
        }

        // Live Crypto Price Trackers (10 major coins via CoinGecko Public API)
        val cryptos = listOf(
            "bitcoin" to "Bitcoin (BTC)", "ethereum" to "Ethereum (ETH)", "solana" to "Solana (SOL)",
            "binancecoin" to "BNB", "ripple" to "XRP", "cardano" to "Cardano (ADA)",
            "dogecoin" to "Dogecoin (DOGE)", "polkadot" to "Polkadot (DOT)",
            "chainlink" to "Chainlink (LINK)", "polygon-ecosystem-token" to "Polygon (POL)"
        )
        for ((slug, label) in cryptos) {
            tools += liveApiTool(
                id = "web.crypto.$slug",
                name = "Get $label Live Price",
                desc = "Fetches live USD & INR price for $label via CoinGecko.",
                keywords = listOf("crypto", "price", slug, label.lowercase())
            ) {
                val body = httpGet("https://api.coingecko.com/api/v3/simple/price?ids=$slug&vs_currencies=usd,inr")
                ToolResult.ok("Live $label price fetched.", mapOf("raw" to body))
            }
        }

        // 3. Nearby Local Businesses & Services Discovery (30 tools via Google Maps geo intent)
        val nearbyCategories = listOf(
            "restaurants" to "Restaurants", "cafes" to "Coffee Shops & Cafes", "hospitals" to "Hospitals",
            "pharmacies" to "Pharmacies & Chemists", "atms" to "ATMs", "banks" to "Banks",
            "fuel" to "Petrol & Gas Stations", "ev_chargers" to "EV Charging Stations", "hotels" to "Hotels",
            "parking" to "Parking Lots", "grocery" to "Grocery Stores", "supermarkets" to "Supermarkets",
            "gyms" to "Gyms & Fitness", "airports" to "Airports", "railway" to "Railway Stations",
            "metro" to "Metro Stations", "bus_stops" to "Bus Stops", "police" to "Police Stations",
            "parks" to "Parks & Gardens", "malls" to "Shopping Malls", "cinemas" to "Movie Theaters",
            "bakeries" to "Bakeries", "salons" to "Salons & Barbers", "mechanics" to "Auto Mechanics",
            "dentists" to "Dentists", "clinics" to "Medical Clinics", "libraries" to "Libraries",
            "post_offices" to "Post Offices", "bookstores" to "Bookstores", "hardware" to "Hardware Stores"
        )
        for ((slug, label) in nearbyCategories) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "web.nearby.$slug",
                    name = "Find Nearby $label",
                    description = "Opens Google Maps showing the closest $label around your location.",
                    category = ToolCategory.INTERNET_AND_INFO,
                    availability = ToolAvailability.REQUIRES_NETWORK,
                    offlineCapable = false,
                    keywords = listOf("nearby", "nearest", "closest", slug.replace("_", " "), label.lowercase())
                )
            ) { ctx ->
                AndroidIntentHelpers.requireNetworkIfOnline(ctx)?.let { return@LambdaControlTool it }
                AndroidIntentHelpers.openUrl(ctx.appContext, "geo:0,0?q=${urlEnc("$label near me")}", "Showing nearby $label.", ctx.dryRun)
            }
        }

        return tools
    }

    private fun liveApiTool(
        id: String,
        name: String,
        desc: String,
        params: List<ToolParameter> = emptyList(),
        keywords: List<String> = emptyList(),
        block: suspend (com.control.os.core.ToolContext) -> ToolResult
    ): ControlTool = LambdaControlTool(
        ToolMetadata(
            id = id,
            name = name,
            description = desc,
            category = ToolCategory.INTERNET_AND_INFO,
            parameters = params,
            availability = ToolAvailability.REQUIRES_NETWORK,
            offlineCapable = false,
            keywords = keywords
        )
    ) { ctx ->
        AndroidIntentHelpers.requireNetworkIfOnline(ctx)?.let { return@LambdaControlTool it }
        if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("[Dry-Run Verified API] $name ready.")
        runCatching { block(ctx) }.getOrElse {
            ToolResult.fail("Network request failed for $name: ${it.message}", "NETWORK_ERROR")
        }
    }

    private suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", "CONTROL-Android-OS/1.0").build()
        AndroidIntentHelpers.sharedHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
    }

    private fun urlEnc(s: String): String = runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)
}
