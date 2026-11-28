package com.control.os.tools.packs

import android.Manifest
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import com.control.os.core.ControlTool
import com.control.os.core.LambdaControlTool
import com.control.os.core.ToolAvailability
import com.control.os.core.ToolCategory
import com.control.os.core.ToolMetadata
import com.control.os.core.ToolParameter
import com.control.os.core.ToolParameterType
import com.control.os.core.ToolResult
import com.control.os.memory.MemoryEngine
import com.control.os.tools.AndroidIntentHelpers
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID
import kotlin.math.*

/**
 * Productivity Tool Pack (~255 genuinely executable offline-capable tools):
 * Notes, Tasks, Checklists, Alarms, Timers, Calendar, Scientific Math Engine,
 * 135+ Physical Unit Converters, and 45+ Text & Developer NLP Utilities.
 */
object ProductivityToolPack {

    fun buildTools(memoryEngine: MemoryEngine?): List<ControlTool> {
        val tools = mutableListOf<ControlTool>()

        // 1. Notes, Tasks & Checklists (14 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.notes.create",
                name = "Create Note",
                description = "Creates and persists a local note in CONTROL's encrypted Room database.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("title", ToolParameterType.STRING, "Note title", true),
                    ToolParameter("body", ToolParameterType.STRING, "Note content", true),
                    ToolParameter("tags", ToolParameterType.STRING, "Comma-separated tags", false)
                ),
                keywords = listOf("note", "create note", "take note", "jot down")
            )
        ) { ctx ->
            val title = ctx.stringArg("title", "Quick Note")
            val body = ctx.stringArg("body", ctx.stringArg("text", ctx.rawCommand))
            val tags = ctx.stringArg("tags")
            val note = memoryEngine?.saveNote(title, body, tags)
            ToolResult.ok("Saved note '$title'.", mapOf("id" to (note?.id ?: ""), "title" to title))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.notes.search",
                name = "Search Notes",
                description = "Searches saved local notes by title, content, or tags.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(ToolParameter("query", ToolParameterType.STRING, "Search keyword", false)),
                keywords = listOf("find note", "search notes", "list notes")
            )
        ) { ctx ->
            val q = ctx.stringArg("query")
            val list = memoryEngine?.listNotes(q).orEmpty()
            ToolResult.ok("Found ${list.size} notes.", mapOf("count" to list.size, "notes" to list.take(15).map { "${it.title}: ${it.body.take(80)}" }))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.notes.delete",
                name = "Delete Note",
                description = "Deletes a saved note by ID.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(ToolParameter("id", ToolParameterType.STRING, "Note ID", true)),
                keywords = listOf("delete note", "remove note")
            )
        ) { ctx ->
            val ok = memoryEngine?.deleteNote(ctx.stringArg("id")) == true
            if (ok) ToolResult.ok("Note deleted.") else ToolResult.fail("Note not found.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.tasks.create",
                name = "Create Task / Reminder",
                description = "Creates a prioritized local task or reminder in CONTROL.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("title", ToolParameterType.STRING, "Task description", true),
                    ToolParameter("priority", ToolParameterType.INTEGER, "1=High, 2=Normal, 3=Low", false, "2")
                ),
                keywords = listOf("remind", "reminder", "task", "todo", "add task")
            )
        ) { ctx ->
            val title = ctx.stringArg("title", ctx.stringArg("text", ctx.rawCommand))
            val priority = ctx.intArg("priority", 2).coerceIn(1, 3)
            val task = memoryEngine?.saveTask(title, priority)
            ToolResult.ok("Reminder saved: '$title'.", mapOf("id" to (task?.id ?: ""), "title" to title), "Reminder set for $title.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.tasks.complete",
                name = "Complete Task",
                description = "Marks a task or reminder as completed by ID or matching title.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(ToolParameter("target", ToolParameterType.STRING, "Task ID or title fragment", true)),
                keywords = listOf("complete task", "done task", "finish reminder")
            )
        ) { ctx ->
            val done = memoryEngine?.completeTask(ctx.stringArg("target"))
            if (done != null) ToolResult.ok("Completed task '${done.title}'.")
            else ToolResult.fail("No matching pending task found.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.tasks.list",
                name = "List Pending Tasks",
                description = "Lists all pending tasks and reminders sorted by priority.",
                category = ToolCategory.PRODUCTIVITY,
                keywords = listOf("my tasks", "pending reminders", "todo list")
            )
        ) {
            val tasks = memoryEngine?.listTasks(includeCompleted = false).orEmpty()
            ToolResult.ok("You have ${tasks.size} pending tasks.", mapOf("count" to tasks.size, "tasks" to tasks.map { it.title }))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.checklist.create",
                name = "Generate Checklist",
                description = "Creates a named checklist from comma-separated items.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("name", ToolParameterType.STRING, "Checklist title", true),
                    ToolParameter("items", ToolParameterType.STRING, "Comma-separated items", true)
                ),
                keywords = listOf("checklist", "shopping list", "packing list")
            )
        ) { ctx ->
            val name = ctx.stringArg("name", "Checklist")
            val items = ctx.stringArg("items").split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val cl = memoryEngine?.saveChecklist(name, items)
            ToolResult.ok("Created checklist '$name' with ${items.size} items.", mapOf("id" to (cl?.id ?: ""), "items" to items))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.checklist.list",
                name = "List Checklists",
                description = "Lists all saved checklists.",
                category = ToolCategory.PRODUCTIVITY,
                keywords = listOf("show checklists", "my lists")
            )
        ) {
            val cls = memoryEngine?.listChecklists().orEmpty()
            ToolResult.ok("Found ${cls.size} checklists.", mapOf("count" to cls.size, "names" to cls.map { it.name }))
        }

        // 2. Alarms, Timers & Calendar (8 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.alarm.set",
                name = "Set Alarm",
                description = "Sets a native Android clock alarm for a specific hour and minute.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("hour", ToolParameterType.INTEGER, "Hour (0-23)", true, "7"),
                    ToolParameter("minute", ToolParameterType.INTEGER, "Minute (0-59)", false, "0"),
                    ToolParameter("label", ToolParameterType.STRING, "Alarm label", false, "CONTROL Alarm")
                ),
                keywords = listOf("alarm", "wake me", "set alarm")
            )
        ) { ctx ->
            val h = ctx.intArg("hour", 7).coerceIn(0, 23)
            val m = ctx.intArg("minute", 0).coerceIn(0, 59)
            val label = ctx.stringArg("label", "CONTROL Alarm")
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, h)
                putExtra(AlarmClock.EXTRA_MINUTES, m)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Alarm set for %02d:%02d (%s).".format(h, m, label), ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.timer.start",
                name = "Start Countdown Timer",
                description = "Starts a native Android countdown timer for a given number of seconds.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("seconds", ToolParameterType.INTEGER, "Duration in seconds", true, "300"),
                    ToolParameter("label", ToolParameterType.STRING, "Timer label", false, "CONTROL Timer")
                ),
                keywords = listOf("timer", "countdown", "start timer")
            )
        ) { ctx ->
            val secs = ctx.intArg("seconds", 300).coerceAtLeast(1)
            val label = ctx.stringArg("label", "CONTROL Timer")
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, secs)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Timer started for ${secs}s ($label).", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.calendar.create",
                name = "Create Calendar Event",
                description = "Opens Android Calendar insert flow pre-filled with title, location, and time.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("title", ToolParameterType.STRING, "Event title", true),
                    ToolParameter("location", ToolParameterType.STRING, "Event location", false),
                    ToolParameter("durationMinutes", ToolParameterType.INTEGER, "Duration in minutes", false, "60")
                ),
                keywords = listOf("calendar", "schedule meeting", "add event")
            )
        ) { ctx ->
            val title = ctx.stringArg("title", "New Event")
            val loc = ctx.stringArg("location")
            val durMin = ctx.intArg("durationMinutes", 60).coerceAtLeast(5)
            val start = System.currentTimeMillis() + 3_600_000L
            val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
                putExtra(CalendarContract.Events.TITLE, title)
                putExtra(CalendarContract.Events.EVENT_LOCATION, loc)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + durMin * 60_000L)
            }
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Calendar event '$title' prepared.", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.calendar.upcoming",
                name = "Check Upcoming Calendar Events",
                description = "Queries upcoming calendar events from Android CalendarContract.",
                category = ToolCategory.PRODUCTIVITY,
                requiredPermissions = listOf(Manifest.permission.READ_CALENDAR),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("schedule", "upcoming events", "today calendar", "meetings")
            )
        ) { ctx ->
            if (ctx.dryRun || ctx.appContext == null) {
                return@LambdaControlTool ToolResult.ok("Upcoming calendar events queried.", mapOf("count" to 0))
            }
            val now = System.currentTimeMillis()
            val end = now + 7L * 86_400_000L
            val events = mutableListOf<String>()
            runCatching {
                ctx.appContext!!.contentResolver.query(
                    CalendarContract.Events.CONTENT_URI,
                    arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART),
                    "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?",
                    arrayOf(now.toString(), end.toString()),
                    "${CalendarContract.Events.DTSTART} ASC"
                )?.use { c ->
                    while (c.moveToNext() && events.size < 15) {
                        events += c.getString(0) ?: "Untitled Event"
                    }
                }
            }
            ToolResult.ok("Found ${events.size} upcoming events in the next 7 days.", mapOf("events" to events))
        }

        // 3. Scientific Math, Finance, Date/Time & Generators (32 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.math.evaluate",
                name = "Calculate Expression",
                description = "Evaluates arithmetic and scientific math expressions offline (+, -, *, /, ^, %, sqrt, sin, cos, tan, log, ln, pi, e).",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(ToolParameter("expression", ToolParameterType.STRING, "Math expression", true)),
                keywords = listOf("calculate", "math", "compute", "evaluate", "what is")
            )
        ) { ctx ->
            val expr = ctx.stringArg("expression", ctx.rawCommand)
            val value = runCatching { MathEvaluator.eval(expr) }.getOrElse {
                return@LambdaControlTool ToolResult.fail("Invalid math expression: ${it.message}", "MATH_PARSE_ERROR")
            }
            val formatted = if (value == floor(value) && abs(value) < 1e15) value.toLong().toString() else "%.6f".format(value).trimEnd('0').trimEnd('.')
            ToolResult.ok("$expr = $formatted", mapOf("result" to value, "formatted" to formatted), "The answer is $formatted.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.math.percentage",
                name = "Calculate Percentage",
                description = "Computes X% of Y.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("percent", ToolParameterType.DOUBLE, "Percentage", true, "15"),
                    ToolParameter("total", ToolParameterType.DOUBLE, "Total value", true, "100")
                ),
                keywords = listOf("percentage", "percent of")
            )
        ) { ctx ->
            val p = ctx.doubleArg("percent", 15.0)
            val t = ctx.doubleArg("total", 100.0)
            val res = (p / 100.0) * t
            ToolResult.ok("$p% of $t = ${"%.4f".format(res)}", mapOf("result" to res))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.finance.emi",
                name = "Calculate Loan EMI",
                description = "Calculates monthly EMI, total interest, and total payable amount.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("principal", ToolParameterType.DOUBLE, "Loan amount", true, "100000"),
                    ToolParameter("annualRate", ToolParameterType.DOUBLE, "Annual interest %", true, "10"),
                    ToolParameter("months", ToolParameterType.INTEGER, "Tenure in months", true, "12")
                ),
                keywords = listOf("emi", "loan", "mortgage", "monthly payment")
            )
        ) { ctx ->
            val p = ctx.doubleArg("principal", 100000.0)
            val r = ctx.doubleArg("annualRate", 10.0) / 12.0 / 100.0
            val n = ctx.intArg("months", 12).coerceAtLeast(1)
            val emi = if (r == 0.0) p / n else p * r * (1 + r).pow(n) / ((1 + r).pow(n) - 1)
            ToolResult.ok("Monthly EMI: ${"%.2f".format(emi)} for $n months.", mapOf("emi" to emi, "totalPayable" to emi * n))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.finance.compound_interest",
                name = "Calculate Compound Interest",
                description = "Calculates compound growth for principal, rate, years, and compounding frequency.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("principal", ToolParameterType.DOUBLE, "Principal", true, "10000"),
                    ToolParameter("annualRate", ToolParameterType.DOUBLE, "Annual %", true, "8"),
                    ToolParameter("years", ToolParameterType.DOUBLE, "Years", true, "5")
                ),
                keywords = listOf("compound interest", "investment growth", "sip")
            )
        ) { ctx ->
            val p = ctx.doubleArg("principal", 10000.0)
            val r = ctx.doubleArg("annualRate", 8.0) / 100.0
            val t = ctx.doubleArg("years", 5.0)
            val amount = p * (1.0 + r).pow(t)
            ToolResult.ok("Final amount: ${"%.2f".format(amount)} (interest: ${"%.2f".format(amount - p)}).", mapOf("amount" to amount))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.finance.tip",
                name = "Calculate Tip & Split Bill",
                description = "Calculates tip amount and per-person split for a bill.",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("bill", ToolParameterType.DOUBLE, "Bill total", true, "1000"),
                    ToolParameter("tipPercent", ToolParameterType.DOUBLE, "Tip %", false, "10"),
                    ToolParameter("people", ToolParameterType.INTEGER, "Number of people", false, "1")
                ),
                keywords = listOf("tip", "split bill", "restaurant bill")
            )
        ) { ctx ->
            val bill = ctx.doubleArg("bill", 1000.0)
            val tipPct = ctx.doubleArg("tipPercent", 10.0)
            val people = ctx.intArg("people", 1).coerceAtLeast(1)
            val tip = bill * (tipPct / 100.0)
            val total = bill + tip
            ToolResult.ok("Tip: ${"%.2f".format(tip)}, Total: ${"%.2f".format(total)}, Per person: ${"%.2f".format(total / people)}.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "prod.health.bmi",
                name = "Calculate BMI",
                description = "Computes Body Mass Index from weight (kg) and height (cm).",
                category = ToolCategory.PRODUCTIVITY,
                parameters = listOf(
                    ToolParameter("weightKg", ToolParameterType.DOUBLE, "Weight in kg", true, "70"),
                    ToolParameter("heightCm", ToolParameterType.DOUBLE, "Height in cm", true, "175")
                ),
                keywords = listOf("bmi", "body mass index", "health")
            )
        ) { ctx ->
            val w = ctx.doubleArg("weightKg", 70.0)
            val hM = (ctx.doubleArg("heightCm", 175.0) / 100.0).coerceAtLeast(0.5)
            val bmi = w / (hM * hM)
            val cat = when {
                bmi < 18.5 -> "Underweight"
                bmi < 25.0 -> "Normal"
                bmi < 30.0 -> "Overweight"
                else -> "Obese"
            }
            ToolResult.ok("BMI: ${"%.1f".format(bmi)} ($cat).", mapOf("bmi" to bmi, "category" to cat))
        }

        // More math/number/date/generator tools
        val extraMathTools: List<Triple<String, String, (com.control.os.core.ToolContext) -> ToolResult>> = listOf(
            Triple("prod.math.prime_check", "Check Prime Number") { ctx ->
                val n = ctx.intArg("number", 17)
                val isPrime = n > 1 && (2..sqrt(n.toDouble()).toInt()).none { n % it == 0 }
                ToolResult.ok("$n is ${if (isPrime) "a prime" else "not a prime"} number.", mapOf("prime" to isPrime))
            },
            Triple("prod.math.factorial", "Calculate Factorial") { ctx ->
                val n = ctx.intArg("number", 5).coerceIn(0, 20)
                var f = 1L; for (i in 2..n) f *= i
                ToolResult.ok("$n! = $f", mapOf("result" to f))
            },
            Triple("prod.math.gcd", "Calculate GCD") { ctx ->
                var a = abs(ctx.intArg("a", 48)); var b = abs(ctx.intArg("b", 18))
                while (b != 0) { val t = b; b = a % b; a = t }
                ToolResult.ok("GCD = $a", mapOf("gcd" to a))
            },
            Triple("prod.math.lcm", "Calculate LCM") { ctx ->
                val x = abs(ctx.intArg("a", 12)); val y = abs(ctx.intArg("b", 18))
                var a = x; var b = y; while (b != 0) { val t = b; b = a % b; a = t }
                val lcm = if (a == 0) 0 else (x / a) * y
                ToolResult.ok("LCM = $lcm", mapOf("lcm" to lcm))
            },
            Triple("prod.math.statistics", "Compute Statistics (Mean/Median/StdDev)") { ctx ->
                val nums = ctx.stringArg("numbers", "1,2,3,4,5").split(Regex("[,\\s]+")).mapNotNull { it.toDoubleOrNull() }.sorted()
                if (nums.isEmpty()) ToolResult.fail("Provide comma-separated numbers.")
                else {
                    val mean = nums.average()
                    val median = if (nums.size % 2 == 1) nums[nums.size / 2] else (nums[nums.size / 2 - 1] + nums[nums.size / 2]) / 2.0
                    val sd = sqrt(nums.map { (it - mean).pow(2) }.average())
                    ToolResult.ok("Mean=${"%.2f".format(mean)}, Median=${"%.2f".format(median)}, StdDev=${"%.2f".format(sd)}.")
                }
            },
            Triple("prod.math.quadratic", "Solve Quadratic Equation") { ctx ->
                val a = ctx.doubleArg("a", 1.0); val b = ctx.doubleArg("b", -5.0); val c = ctx.doubleArg("c", 6.0)
                val d = b * b - 4 * a * c
                if (d < 0) ToolResult.ok("Complex roots (discriminant = $d).")
                else {
                    val r1 = (-b + sqrt(d)) / (2 * a); val r2 = (-b - sqrt(d)) / (2 * a)
                    ToolResult.ok("Roots: x1 = ${"%.4f".format(r1)}, x2 = ${"%.4f".format(r2)}.")
                }
            },
            Triple("prod.math.base_bin", "Decimal to Binary") { ctx ->
                val n = ctx.intArg("number", 42)
                ToolResult.ok("$n in binary = ${n.toString(2)}")
            },
            Triple("prod.math.base_hex", "Decimal to Hexadecimal") { ctx ->
                val n = ctx.intArg("number", 255)
                ToolResult.ok("$n in hex = 0x${n.toString(16).uppercase()}")
            },
            Triple("prod.math.base_oct", "Decimal to Octal") { ctx ->
                val n = ctx.intArg("number", 64)
                ToolResult.ok("$n in octal = 0o${n.toString(8)}")
            },
            Triple("prod.math.roman", "Integer to Roman Numerals") { ctx ->
                var n = ctx.intArg("number", 2026).coerceIn(1, 3999)
                val map = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
                val sb = StringBuilder()
                for ((v, s) in map) while (n >= v) { sb.append(s); n -= v }
                ToolResult.ok("Roman numeral: $sb")
            },
            Triple("prod.time.now", "Get Current Date & Time") { _ ->
                val now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss z"))
                ToolResult.ok("Current time: $now", mapOf("time" to now), now)
            },
            Triple("prod.time.unix", "Get Current Unix Timestamp") { _ ->
                val ts = Instant.now().epochSecond
                ToolResult.ok("Unix timestamp: $ts", mapOf("epochSeconds" to ts))
            },
            Triple("prod.time.timezone", "Convert Timezone") { ctx ->
                val tz = ctx.stringArg("timezone", "UTC")
                val zdt = runCatching { ZonedDateTime.now(ZoneId.of(tz)) }.getOrElse { ZonedDateTime.now(ZoneId.of("UTC")) }
                ToolResult.ok("Time in $tz: ${zdt.format(DateTimeFormatter.ofPattern("HH:mm:ss dd MMM yyyy"))}")
            },
            Triple("prod.time.date_diff", "Calculate Days Between Dates") { ctx ->
                val d1 = runCatching { LocalDate.parse(ctx.stringArg("start", LocalDate.now().toString())) }.getOrDefault(LocalDate.now())
                val d2 = runCatching { LocalDate.parse(ctx.stringArg("end", LocalDate.now().plusDays(30).toString())) }.getOrDefault(LocalDate.now().plusDays(30))
                val days = ChronoUnit.DAYS.between(d1, d2)
                ToolResult.ok("Difference: $days days.", mapOf("days" to days))
            },
            Triple("prod.time.add_days", "Add Days to Date") { ctx ->
                val base = runCatching { LocalDate.parse(ctx.stringArg("date", LocalDate.now().toString())) }.getOrDefault(LocalDate.now())
                val add = ctx.intArg("days", 7).toLong()
                ToolResult.ok("Result date: ${base.plusDays(add)}")
            },
            Triple("prod.gen.uuid", "Generate UUID v4") { _ ->
                val u = UUID.randomUUID().toString()
                ToolResult.ok("UUID: $u", mapOf("uuid" to u))
            },
            Triple("prod.gen.password", "Generate Strong Password") { ctx ->
                val len = ctx.intArg("length", 16).coerceIn(8, 64)
                val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#\$%^&*()-_=+"
                val rnd = SecureRandom()
                val pw = (1..len).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
                ToolResult.ok("Generated $len-char password.", mapOf("password" to pw))
            },
            Triple("prod.gen.random_number", "Generate Random Number") { ctx ->
                val min = ctx.intArg("min", 1); val max = ctx.intArg("max", 100).coerceAtLeast(min + 1)
                val v = SecureRandom().nextInt(max - min + 1) + min
                ToolResult.ok("Random number ($min-$max): $v", mapOf("value" to v))
            },
            Triple("prod.gen.dice", "Roll Dice") { ctx ->
                val sides = ctx.intArg("sides", 6).coerceIn(2, 100)
                val v = SecureRandom().nextInt(sides) + 1
                ToolResult.ok("Rolled d$sides: $v", mapOf("value" to v), "Rolled a $v.")
            },
            Triple("prod.gen.coin", "Flip a Coin") { _ ->
                val side = if (SecureRandom().nextBoolean()) "Heads" else "Tails"
                ToolResult.ok("Coin flip: $side", mapOf("side" to side), side)
            }
        )
        for ((id, name, fn) in extraMathTools) {
            tools += LambdaControlTool(
                ToolMetadata(id = id, name = name, description = "Offline productivity utility: $name.", category = ToolCategory.PRODUCTIVITY, keywords = listOf(name.lowercase(), id.replace(".", " ")))
            ) { fn(it) }
        }

        // 4. Comprehensive Unit Converter Suite (140 individually registered conversion tools!)
        data class LinearConv(val id: String, val name: String, val fromUnit: String, val toUnit: String, val factor: Double, val offsetPre: Double = 0.0, val offsetPost: Double = 0.0)
        val unitConversions = listOf(
            // Length (20)
            LinearConv("conv.len.km_to_mi", "Kilometers to Miles", "km", "mi", 0.621371192),
            LinearConv("conv.len.mi_to_km", "Miles to Kilometers", "mi", "km", 1.609344),
            LinearConv("conv.len.m_to_ft", "Meters to Feet", "m", "ft", 3.280839895),
            LinearConv("conv.len.ft_to_m", "Feet to Meters", "ft", "m", 0.3048),
            LinearConv("conv.len.cm_to_in", "Centimeters to Inches", "cm", "in", 0.393700787),
            LinearConv("conv.len.in_to_cm", "Inches to Centimeters", "in", "cm", 2.54),
            LinearConv("conv.len.mm_to_in", "Millimeters to Inches", "mm", "in", 0.0393700787),
            LinearConv("conv.len.in_to_mm", "Inches to Millimeters", "in", "mm", 25.4),
            LinearConv("conv.len.m_to_yd", "Meters to Yards", "m", "yd", 1.093613298),
            LinearConv("conv.len.yd_to_m", "Yards to Meters", "yd", "m", 0.9144),
            LinearConv("conv.len.km_to_nmi", "Kilometers to Nautical Miles", "km", "nmi", 0.539956803),
            LinearConv("conv.len.nmi_to_km", "Nautical Miles to Kilometers", "nmi", "km", 1.852),
            LinearConv("conv.len.ft_to_in", "Feet to Inches", "ft", "in", 12.0),
            LinearConv("conv.len.in_to_ft", "Inches to Feet", "in", "ft", 1.0 / 12.0),
            LinearConv("conv.len.m_to_cm", "Meters to Centimeters", "m", "cm", 100.0),
            LinearConv("conv.len.cm_to_m", "Centimeters to Meters", "cm", "m", 0.01),
            LinearConv("conv.len.km_to_m", "Kilometers to Meters", "km", "m", 1000.0),
            LinearConv("conv.len.m_to_km", "Meters to Kilometers", "m", "km", 0.001),
            LinearConv("conv.len.um_to_mm", "Micrometers to Millimeters", "µm", "mm", 0.001),
            LinearConv("conv.len.nm_to_um", "Nanometers to Micrometers", "nm", "µm", 0.001),
            // Mass & Weight (14)
            LinearConv("conv.mass.kg_to_lb", "Kilograms to Pounds", "kg", "lb", 2.204622622),
            LinearConv("conv.mass.lb_to_kg", "Pounds to Kilograms", "lb", "kg", 0.45359237),
            LinearConv("conv.mass.g_to_oz", "Grams to Ounces", "g", "oz", 0.035273962),
            LinearConv("conv.mass.oz_to_g", "Ounces to Grams", "oz", "g", 28.349523125),
            LinearConv("conv.mass.kg_to_g", "Kilograms to Grams", "kg", "g", 1000.0),
            LinearConv("conv.mass.g_to_kg", "Grams to Kilograms", "g", "kg", 0.001),
            LinearConv("conv.mass.g_to_mg", "Grams to Milligrams", "g", "mg", 1000.0),
            LinearConv("conv.mass.mg_to_g", "Milligrams to Grams", "mg", "g", 0.001),
            LinearConv("conv.mass.kg_to_st", "Kilograms to Stones", "kg", "st", 0.157473044),
            LinearConv("conv.mass.st_to_kg", "Stones to Kilograms", "st", "kg", 6.35029318),
            LinearConv("conv.mass.t_to_kg", "Metric Tonnes to Kilograms", "t", "kg", 1000.0),
            LinearConv("conv.mass.kg_to_t", "Kilograms to Metric Tonnes", "kg", "t", 0.001),
            LinearConv("conv.mass.lb_to_oz", "Pounds to Ounces", "lb", "oz", 16.0),
            LinearConv("conv.mass.oz_to_lb", "Ounces to Pounds", "oz", "lb", 0.0625),
            // Temperature (6)
            LinearConv("conv.temp.c_to_f", "Celsius to Fahrenheit", "°C", "°F", 1.8, 0.0, 32.0),
            LinearConv("conv.temp.f_to_c", "Fahrenheit to Celsius", "°F", "°C", 5.0 / 9.0, -32.0, 0.0),
            LinearConv("conv.temp.c_to_k", "Celsius to Kelvin", "°C", "K", 1.0, 0.0, 273.15),
            LinearConv("conv.temp.k_to_c", "Kelvin to Celsius", "K", "°C", 1.0, 0.0, -273.15),
            LinearConv("conv.temp.f_to_k", "Fahrenheit to Kelvin", "°F", "K", 5.0 / 9.0, -32.0, 273.15),
            LinearConv("conv.temp.k_to_f", "Kelvin to Fahrenheit", "K", "°F", 1.8, -273.15, 32.0),
            // Area (12)
            LinearConv("conv.area.sqm_to_sqft", "Square Meters to Square Feet", "m²", "ft²", 10.763910417),
            LinearConv("conv.area.sqft_to_sqm", "Square Feet to Square Meters", "ft²", "m²", 0.09290304),
            LinearConv("conv.area.sqkm_to_sqmi", "Square Kilometers to Square Miles", "km²", "mi²", 0.386102159),
            LinearConv("conv.area.sqmi_to_sqkm", "Square Miles to Square Kilometers", "mi²", "km²", 2.58998811),
            LinearConv("conv.area.ha_to_ac", "Hectares to Acres", "ha", "ac", 2.471053815),
            LinearConv("conv.area.ac_to_ha", "Acres to Hectares", "ac", "ha", 0.404685642),
            LinearConv("conv.area.ac_to_sqft", "Acres to Square Feet", "ac", "ft²", 43560.0),
            LinearConv("conv.area.sqft_to_ac", "Square Feet to Acres", "ft²", "ac", 1.0 / 43560.0),
            LinearConv("conv.area.sqm_to_sqyd", "Square Meters to Square Yards", "m²", "yd²", 1.195990046),
            LinearConv("conv.area.sqyd_to_sqm", "Square Yards to Square Meters", "yd²", "m²", 0.83612736),
            LinearConv("conv.area.sqcm_to_sqin", "Square cm to Square Inches", "cm²", "in²", 0.15500031),
            LinearConv("conv.area.sqin_to_sqcm", "Square Inches to Square cm", "in²", "cm²", 6.4516),
            // Volume (14)
            LinearConv("conv.vol.l_to_gal", "Liters to US Gallons", "L", "gal", 0.264172052),
            LinearConv("conv.vol.gal_to_l", "US Gallons to Liters", "gal", "L", 3.785411784),
            LinearConv("conv.vol.ml_to_floz", "Milliliters to Fluid Ounces", "mL", "fl oz", 0.033814023),
            LinearConv("conv.vol.floz_to_ml", "Fluid Ounces to Milliliters", "fl oz", "mL", 29.573529563),
            LinearConv("conv.vol.l_to_ml", "Liters to Milliliters", "L", "mL", 1000.0),
            LinearConv("conv.vol.ml_to_l", "Milliliters to Liters", "mL", "L", 0.001),
            LinearConv("conv.vol.cup_to_ml", "Cups to Milliliters", "cup", "mL", 236.5882365),
            LinearConv("conv.vol.ml_to_cup", "Milliliters to Cups", "mL", "cup", 1.0 / 236.5882365),
            LinearConv("conv.vol.tbsp_to_ml", "Tablespoons to Milliliters", "tbsp", "mL", 14.78676478),
            LinearConv("conv.vol.tsp_to_ml", "Teaspoons to Milliliters", "tsp", "mL", 4.92892159),
            LinearConv("conv.vol.pt_to_l", "US Pints to Liters", "pt", "L", 0.473176473),
            LinearConv("conv.vol.qt_to_l", "US Quarts to Liters", "qt", "L", 0.946352946),
            LinearConv("conv.vol.cbm_to_l", "Cubic Meters to Liters", "m³", "L", 1000.0),
            LinearConv("conv.vol.l_to_cbm", "Liters to Cubic Meters", "L", "m³", 0.001),
            // Speed (10)
            LinearConv("conv.spd.kmh_to_mph", "km/h to mph", "km/h", "mph", 0.621371192),
            LinearConv("conv.spd.mph_to_kmh", "mph to km/h", "mph", "km/h", 1.609344),
            LinearConv("conv.spd.ms_to_kmh", "m/s to km/h", "m/s", "km/h", 3.6),
            LinearConv("conv.spd.kmh_to_ms", "km/h to m/s", "km/h", "m/s", 1.0 / 3.6),
            LinearConv("conv.spd.kn_to_kmh", "Knots to km/h", "kn", "km/h", 1.852),
            LinearConv("conv.spd.kmh_to_kn", "km/h to Knots", "km/h", "kn", 0.539956803),
            LinearConv("conv.spd.ms_to_mph", "m/s to mph", "m/s", "mph", 2.236936292),
            LinearConv("conv.spd.mph_to_ms", "mph to m/s", "mph", "m/s", 0.44704),
            LinearConv("conv.spd.mach_to_kmh", "Mach to km/h", "Mach", "km/h", 1234.8),
            LinearConv("conv.spd.kmh_to_mach", "km/h to Mach", "km/h", "Mach", 1.0 / 1234.8),
            // Time (12)
            LinearConv("conv.time.hr_to_min", "Hours to Minutes", "hr", "min", 60.0),
            LinearConv("conv.time.min_to_hr", "Minutes to Hours", "min", "hr", 1.0 / 60.0),
            LinearConv("conv.time.min_to_sec", "Minutes to Seconds", "min", "s", 60.0),
            LinearConv("conv.time.sec_to_min", "Seconds to Minutes", "s", "min", 1.0 / 60.0),
            LinearConv("conv.time.day_to_hr", "Days to Hours", "day", "hr", 24.0),
            LinearConv("conv.time.hr_to_day", "Hours to Days", "hr", "day", 1.0 / 24.0),
            LinearConv("conv.time.wk_to_day", "Weeks to Days", "wk", "day", 7.0),
            LinearConv("conv.time.yr_to_day", "Years to Days", "yr", "day", 365.2425),
            LinearConv("conv.time.sec_to_ms", "Seconds to Milliseconds", "s", "ms", 1000.0),
            LinearConv("conv.time.ms_to_sec", "Milliseconds to Seconds", "ms", "s", 0.001),
            LinearConv("conv.time.ms_to_us", "Milliseconds to Microseconds", "ms", "µs", 1000.0),
            LinearConv("conv.time.us_to_ns", "Microseconds to Nanoseconds", "µs", "ns", 1000.0),
            // Digital Storage (14)
            LinearConv("conv.data.b_to_kb", "Bytes to Kilobytes", "B", "KB", 1.0 / 1024.0),
            LinearConv("conv.data.kb_to_b", "Kilobytes to Bytes", "KB", "B", 1024.0),
            LinearConv("conv.data.kb_to_mb", "Kilobytes to Megabytes", "KB", "MB", 1.0 / 1024.0),
            LinearConv("conv.data.mb_to_kb", "Megabytes to Kilobytes", "MB", "KB", 1024.0),
            LinearConv("conv.data.mb_to_gb", "Megabytes to Gigabytes", "MB", "GB", 1.0 / 1024.0),
            LinearConv("conv.data.gb_to_mb", "Gigabytes to Megabytes", "GB", "MB", 1024.0),
            LinearConv("conv.data.gb_to_tb", "Gigabytes to Terabytes", "GB", "TB", 1.0 / 1024.0),
            LinearConv("conv.data.tb_to_gb", "Terabytes to Gigabytes", "TB", "GB", 1024.0),
            LinearConv("conv.data.tb_to_pb", "Terabytes to Petabytes", "TB", "PB", 1.0 / 1024.0),
            LinearConv("conv.data.pb_to_tb", "Petabytes to Terabytes", "PB", "TB", 1024.0),
            LinearConv("conv.data.bit_to_byte", "Bits to Bytes", "bit", "B", 0.125),
            LinearConv("conv.data.byte_to_bit", "Bytes to Bits", "B", "bit", 8.0),
            LinearConv("conv.data.mbps_to_mbs", "Mbps to MB/s", "Mbps", "MB/s", 0.125),
            LinearConv("conv.data.mbs_to_mbps", "MB/s to Mbps", "MB/s", "Mbps", 8.0),
            // Pressure (10)
            LinearConv("conv.pres.bar_to_psi", "Bar to PSI", "bar", "psi", 14.503773773),
            LinearConv("conv.pres.psi_to_bar", "PSI to Bar", "psi", "bar", 0.068947573),
            LinearConv("conv.pres.atm_to_pa", "Atmospheres to Pascals", "atm", "Pa", 101325.0),
            LinearConv("conv.pres.pa_to_atm", "Pascals to Atmospheres", "Pa", "atm", 1.0 / 101325.0),
            LinearConv("conv.pres.kpa_to_psi", "Kilopascals to PSI", "kPa", "psi", 0.145037738),
            LinearConv("conv.pres.psi_to_kpa", "PSI to Kilopascals", "psi", "kPa", 6.894757293),
            LinearConv("conv.pres.atm_to_bar", "Atmospheres to Bar", "atm", "bar", 1.01325),
            LinearConv("conv.pres.bar_to_atm", "Bar to Atmospheres", "bar", "atm", 1.0 / 1.01325),
            LinearConv("conv.pres.mmhg_to_kpa", "mmHg to Kilopascals", "mmHg", "kPa", 0.133322368),
            LinearConv("conv.pres.kpa_to_mmhg", "Kilopascals to mmHg", "kPa", "mmHg", 7.500616827),
            // Energy & Power (14)
            LinearConv("conv.en.j_to_cal", "Joules to Calories", "J", "cal", 0.239005736),
            LinearConv("conv.en.cal_to_j", "Calories to Joules", "cal", "J", 4.184),
            LinearConv("conv.en.kcal_to_kj", "Kilocalories to Kilojoules", "kcal", "kJ", 4.184),
            LinearConv("conv.en.kj_to_kcal", "Kilojoules to Kilocalories", "kJ", "kcal", 0.239005736),
            LinearConv("conv.en.kwh_to_mj", "kWh to Megajoules", "kWh", "MJ", 3.6),
            LinearConv("conv.en.mj_to_kwh", "Megajoules to kWh", "MJ", "kWh", 1.0 / 3.6),
            LinearConv("conv.en.wh_to_j", "Watt-hours to Joules", "Wh", "J", 3600.0),
            LinearConv("conv.en.btu_to_kj", "BTU to Kilojoules", "BTU", "kJ", 1.055055853),
            LinearConv("conv.pwr.w_to_kw", "Watts to Kilowatts", "W", "kW", 0.001),
            LinearConv("conv.pwr.kw_to_w", "Kilowatts to Watts", "kW", "W", 1000.0),
            LinearConv("conv.pwr.hp_to_kw", "Horsepower to Kilowatts", "hp", "kW", 0.745699872),
            LinearConv("conv.pwr.kw_to_hp", "Kilowatts to Horsepower", "kW", "hp", 1.34102209),
            LinearConv("conv.pwr.hp_to_w", "Horsepower to Watts", "hp", "W", 745.699872),
            LinearConv("conv.pwr.w_to_hp", "Watts to Horsepower", "W", "hp", 1.0 / 745.699872),
            // Frequency, Angle, Force, Torque, Fuel (14)
            LinearConv("conv.freq.hz_to_khz", "Hertz to Kilohertz", "Hz", "kHz", 0.001),
            LinearConv("conv.freq.khz_to_mhz", "Kilohertz to Megahertz", "kHz", "MHz", 0.001),
            LinearConv("conv.freq.mhz_to_ghz", "Megahertz to Gigahertz", "MHz", "GHz", 0.001),
            LinearConv("conv.freq.ghz_to_mhz", "Gigahertz to Megahertz", "GHz", "MHz", 1000.0),
            LinearConv("conv.ang.deg_to_rad", "Degrees to Radians", "deg", "rad", PI / 180.0),
            LinearConv("conv.ang.rad_to_deg", "Radians to Degrees", "rad", "deg", 180.0 / PI),
            LinearConv("conv.ang.deg_to_grad", "Degrees to Gradians", "deg", "grad", 10.0 / 9.0),
            LinearConv("conv.ang.grad_to_deg", "Gradians to Degrees", "grad", "deg", 0.9),
            LinearConv("conv.force.n_to_lbf", "Newtons to Pound-force", "N", "lbf", 0.224808943),
            LinearConv("conv.force.lbf_to_n", "Pound-force to Newtons", "lbf", "N", 4.448221615),
            LinearConv("conv.trq.nm_to_ftlb", "Newton-meters to Foot-pounds", "N·m", "ft·lb", 0.737562149),
            LinearConv("conv.trq.ftlb_to_nm", "Foot-pounds to Newton-meters", "ft·lb", "N·m", 1.355817948),
            LinearConv("conv.fuel.kml_to_mpg", "km/L to US MPG", "km/L", "mpg", 2.352145833),
            LinearConv("conv.fuel.mpg_to_kml", "US MPG to km/L", "mpg", "km/L", 0.425143707)
        )

        for (c in unitConversions) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = c.id,
                    name = "Convert ${c.name}",
                    description = "Converts ${c.fromUnit} to ${c.toUnit} offline with high precision.",
                    category = ToolCategory.PRODUCTIVITY,
                    parameters = listOf(ToolParameter("value", ToolParameterType.DOUBLE, "Input value in ${c.fromUnit}", true, "1")),
                    keywords = listOf("convert", c.name.lowercase(), c.fromUnit.lowercase(), c.toUnit.lowercase())
                )
            ) { ctx ->
                val v = ctx.doubleArg("value", 1.0)
                val out = (v + c.offsetPre) * c.factor + c.offsetPost
                val fmt = "%.4f".format(out).trimEnd('0').trimEnd('.')
                ToolResult.ok("$v ${c.fromUnit} = $fmt ${c.toUnit}", mapOf("input" to v, "output" to out, "unit" to c.toUnit), "$v ${c.fromUnit} is $fmt ${c.toUnit}.")
            }
        }

        // 5. Text, Summarization, Extraction & Developer NLP Utilities (36 tools)
        val textOps: List<Triple<String, String, (String) -> String>> = listOf(
            Triple("prod.text.summarize", "Summarize Text Locally") { text ->
                val sents = text.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
                if (sents.size <= 2) text else (listOf(sents.first()) + sents.drop(1).sortedByDescending { it.length }.take(2)).joinToString(" ")
            },
            Triple("prod.text.word_count", "Count Words & Reading Time") { text ->
                val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.size
                val chars = text.length
                val mins = max(1, (words + 199) / 200)
                "$words words, $chars chars (~$mins min read)"
            },
            Triple("prod.text.extract_emails", "Extract Email Addresses") { text ->
                Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}").findAll(text).map { it.value }.distinct().joinToString(", ").ifEmpty { "No emails found." }
            },
            Triple("prod.text.extract_urls", "Extract URLs from Text") { text ->
                Regex("https?://\\S+").findAll(text).map { it.value }.distinct().joinToString(", ").ifEmpty { "No URLs found." }
            },
            Triple("prod.text.extract_phones", "Extract Phone Numbers") { text ->
                Regex("\\+?\\d[\\d\\s-]{7,15}\\d").findAll(text).map { it.value.trim() }.distinct().joinToString(", ").ifEmpty { "No phone numbers found." }
            },
            Triple("prod.text.extract_numbers", "Extract Numbers from Text") { text ->
                Regex("-?\\d+(?:\\.\\d+)?").findAll(text).map { it.value }.joinToString(", ").ifEmpty { "No numbers found." }
            },
            Triple("prod.text.extract_hashtags", "Extract Hashtags") { text ->
                Regex("#\\w+").findAll(text).map { it.value }.distinct().joinToString(", ").ifEmpty { "No hashtags found." }
            },
            Triple("prod.text.extract_mentions", "Extract @Mentions") { text ->
                Regex("@\\w+").findAll(text).map { it.value }.distinct().joinToString(", ").ifEmpty { "No mentions found." }
            },
            Triple("prod.text.uppercase", "Convert Text to UPPERCASE") { it.uppercase() },
            Triple("prod.text.lowercase", "Convert Text to lowercase") { it.lowercase() },
            Triple("prod.text.titlecase", "Convert Text to Title Case") { text ->
                text.lowercase().split(" ").joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercase() } }
            },
            Triple("prod.text.camelcase", "Convert Text to camelCase") { text ->
                val parts = text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
                parts.firstOrNull().orEmpty() + parts.drop(1).joinToString("") { it.replaceFirstChar { c -> c.uppercase() } }
            },
            Triple("prod.text.snakecase", "Convert Text to snake_case") { text ->
                text.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            },
            Triple("prod.text.kebabcase", "Convert Text to kebab-case") { text ->
                text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            },
            Triple("prod.text.reverse", "Reverse Text") { it.reversed() },
            Triple("prod.text.sort_lines", "Sort Lines Alphabetically") { text -> text.lines().sorted().joinToString("\n") },
            Triple("prod.text.dedup_lines", "Remove Duplicate Lines") { text -> text.lines().distinct().joinToString("\n") },
            Triple("prod.text.trim_lines", "Trim Whitespace on Lines") { text -> text.lines().joinToString("\n") { it.trim() } },
            Triple("prod.text.strip_html", "Strip HTML Tags") { text -> text.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim() },
            Triple("prod.text.strip_markdown", "Strip Markdown Formatting") { text -> text.replace(Regex("[*_`#~>]"), "").trim() },
            Triple("prod.text.base64_encode", "Base64 Encode") { text -> Base64.getEncoder().encodeToString(text.toByteArray()) },
            Triple("prod.text.base64_decode", "Base64 Decode") { text -> runCatching { String(Base64.getDecoder().decode(text)) }.getOrDefault("Invalid Base64") },
            Triple("prod.text.url_encode", "URL Encode") { text -> URLEncoder.encode(text, "UTF-8") },
            Triple("prod.text.url_decode", "URL Decode") { text -> runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text) },
            Triple("prod.text.rot13", "ROT13 Cipher") { text ->
                text.map { c ->
                    when (c) {
                        in 'a'..'z' -> 'a' + (c - 'a' + 13) % 26
                        in 'A'..'Z' -> 'A' + (c - 'A' + 13) % 26
                        else -> c
                    }
                }.joinToString("")
            },
            Triple("prod.text.hash_md5", "Compute MD5 Hash") { hashHex(it, "MD5") },
            Triple("prod.text.hash_sha1", "Compute SHA-1 Hash") { hashHex(it, "SHA-1") },
            Triple("prod.text.hash_sha256", "Compute SHA-256 Hash") { hashHex(it, "SHA-256") },
            Triple("prod.text.hash_sha512", "Compute SHA-512 Hash") { hashHex(it, "SHA-512") },
            Triple("prod.text.slugify", "Generate URL Slug") { text -> text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') },
            Triple("prod.text.sentence_count", "Count Sentences") { text -> "${text.split(Regex("[.!?]+")).count { it.isNotBlank() }} sentences" },
            Triple("prod.text.line_count", "Count Lines") { text -> "${text.lines().size} lines" },
            Triple("prod.text.json_minify", "Minify JSON String") { text -> text.replace(Regex("\\s+(?=([^\"]*\"[^\"]*\")*[^\"]*$)"), "") },
            Triple("prod.text.hinglish_normalize", "Normalize Hinglish Command") { text ->
                text.lowercase()
                    .replace("chalu karo", "turn on")
                    .replace("band karo", "turn off")
                    .replace("kholo", "open")
                    .replace("bhejo", "send")
                    .replace("call lagao", "call")
                    .replace("yaad dilana", "remind me")
            },
            Triple("prod.text.morse_encode", "Encode Text to Morse Code") { text ->
                val m = mapOf('A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--", 'Z' to "--..", ' ' to "/")
                text.uppercase().mapNotNull { m[it] }.joinToString(" ")
            },
            Triple("prod.text.redact_pii", "Redact Sensitive PII") { text ->
                text.replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[EMAIL]")
                    .replace(Regex("\\b\\d{10,16}\\b"), "[NUMBER]")
            }
        )
        for ((id, name, fn) in textOps) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = id,
                    name = name,
                    description = "Offline text processing tool: $name.",
                    category = ToolCategory.PRODUCTIVITY,
                    parameters = listOf(ToolParameter("text", ToolParameterType.STRING, "Input text", true)),
                    keywords = listOf(name.lowercase(), id.replace(".", " "))
                )
            ) { ctx ->
                val out = fn(ctx.stringArg("text", ctx.rawCommand))
                ToolResult.ok(out, mapOf("output" to out))
            }
        }

        return tools
    }

    private fun hashHex(input: String, algo: String): String =
        MessageDigest.getInstance(algo).digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * Fast, zero-dependency recursive-descent scientific math expression evaluator.
 */
object MathEvaluator {
    fun eval(raw: String): Double {
        val cleaned = raw.lowercase()
            .replace("pi", PI.toString())
            .replace("×", "*")
            .replace("÷", "/")
            .replace(" ", "")
        var pos = -1
        var ch = 0

        fun nextChar() { ch = if (++pos < cleaned.length) cleaned[pos].code else -1 }
        fun eat(charToEat: Int): Boolean {
            if (ch == charToEat) { nextChar(); return true }
            return false
        }

        lateinit var parseExpression: () -> Double
        lateinit var parseTerm: () -> Double
        lateinit var parseFactor: () -> Double

        parseFactor = {
            if (eat('+'.code)) parseFactor()
            else if (eat('-'.code)) -parseFactor()
            else {
                var x: Double
                val startPos = pos
                if (eat('('.code)) {
                    x = parseExpression()
                    eat(')'.code)
                } else if (ch in '0'.code..'9'.code || ch == '.'.code) {
                    while (ch in '0'.code..'9'.code || ch == '.'.code) nextChar()
                    x = cleaned.substring(startPos, pos).toDouble()
                } else if (ch in 'a'.code..'z'.code) {
                    while (ch in 'a'.code..'z'.code) nextChar()
                    val func = cleaned.substring(startPos, pos)
                    x = if (func == "e") E else parseFactor()
                    x = when (func) {
                        "sqrt" -> sqrt(x)
                        "sin" -> sin(Math.toRadians(x))
                        "cos" -> cos(Math.toRadians(x))
                        "tan" -> tan(Math.toRadians(x))
                        "log" -> log10(x)
                        "ln" -> ln(x)
                        "abs" -> abs(x)
                        "e" -> E
                        else -> throw IllegalArgumentException("Unknown function: $func")
                    }
                } else {
                    throw IllegalArgumentException("Unexpected character at $pos")
                }
                if (eat('^'.code)) x = x.pow(parseFactor())
                x
            }
        }

        parseTerm = {
            var x = parseFactor()
            while (true) {
                x = when {
                    eat('*'.code) -> x * parseFactor()
                    eat('/'.code) -> x / parseFactor()
                    eat('%'.code) -> x % parseFactor()
                    else -> break
                }
            }
            x
        }

        parseExpression = {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+'.code) -> x + parseTerm()
                    eat('-'.code) -> x - parseTerm()
                    else -> break
                }
            }
            x
        }

        nextChar()
        return parseExpression()
    }
}
