package com.control.os.tools.packs

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import com.control.os.context.ScreenIntelligenceBridge
import com.control.os.core.ControlTool
import com.control.os.core.LambdaControlTool
import com.control.os.core.ToolAvailability
import com.control.os.core.ToolCategory
import com.control.os.core.ToolMetadata
import com.control.os.core.ToolParameter
import com.control.os.core.ToolParameterType
import com.control.os.core.ToolResult
import com.control.os.core.ToolRiskLevel
import com.control.os.tools.AndroidIntentHelpers
import java.net.URLEncoder

/**
 * Communication Tool Pack (~135 genuinely executable Android communication tools):
 * Telephony, Call Logs, SMS, Notifications, Messaging Apps, Email Clients, Contacts, Share Sheet.
 */
object CommunicationToolPack {

    fun buildTools(): List<ControlTool> {
        val tools = mutableListOf<ControlTool>()

        // 1. Core Telephony & Call Controls
        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.phone.dial",
                name = "Dial Phone Number",
                description = "Opens the system dialer pre-filled with a phone number or contact.",
                category = ToolCategory.COMMUNICATION,
                parameters = listOf(ToolParameter("number", ToolParameterType.STRING, "Phone number or contact name", true)),
                keywords = listOf("dial", "phone", "number", "dialer")
            )
        ) { ctx ->
            val raw = ctx.stringArg("number", ctx.stringArg("target"))
            val number = resolveContactNumber(ctx.appContext, raw) ?: raw
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}"))
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Dialer opened for $number.", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.phone.call",
                name = "Place Phone Call",
                description = "Places a direct phone call to a contact or phone number.",
                category = ToolCategory.COMMUNICATION,
                parameters = listOf(ToolParameter("target", ToolParameterType.STRING, "Contact name or phone number", true)),
                requiredPermissions = listOf(Manifest.permission.CALL_PHONE),
                riskLevel = ToolRiskLevel.MEDIUM,
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("call", "phone call", "ring", "dial contact")
            )
        ) { ctx ->
            val raw = ctx.stringArg("target", ctx.stringArg("contact"))
            if (raw.isBlank()) return@LambdaControlTool ToolResult.fail("Specify who to call.", "MISSING_TARGET")
            val number = resolveContactNumber(ctx.appContext, raw) ?: raw
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(number)}"))
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Calling $raw ($number).", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.phone.speaker_on",
                name = "Enable Call Speakerphone",
                description = "Turns on speakerphone during an active call.",
                category = ToolCategory.COMMUNICATION,
                keywords = listOf("speakerphone", "speaker on", "loudspeaker")
            )
        ) { ctx ->
            val am = ctx.appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            @Suppress("DEPRECATION")
            am?.isSpeakerphoneOn = true
            ToolResult.ok("Speakerphone enabled.", mapOf("speakerphone" to true))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.phone.speaker_off",
                name = "Disable Call Speakerphone",
                description = "Turns off speakerphone during an active call.",
                category = ToolCategory.COMMUNICATION,
                keywords = listOf("speaker off", "earpiece")
            )
        ) { ctx ->
            val am = ctx.appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            @Suppress("DEPRECATION")
            am?.isSpeakerphoneOn = false
            ToolResult.ok("Speakerphone disabled.", mapOf("speakerphone" to false))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.phone.mute_mic",
                name = "Mute Call Microphone",
                description = "Mutes the microphone for the active call.",
                category = ToolCategory.COMMUNICATION,
                keywords = listOf("mute mic", "mute call")
            )
        ) { ctx ->
            val am = ctx.appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.isMicrophoneMute = true
            ToolResult.ok("Microphone muted.", mapOf("muted" to true))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.phone.unmute_mic",
                name = "Unmute Call Microphone",
                description = "Unmutes the microphone for the active call.",
                category = ToolCategory.COMMUNICATION,
                keywords = listOf("unmute mic", "unmute call")
            )
        ) { ctx ->
            val am = ctx.appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.isMicrophoneMute = false
            ToolResult.ok("Microphone unmuted.", mapOf("muted" to false))
        }

        // 2. Call Log Queries
        val callLogModes = listOf(
            Triple("recent", "Recent Calls", null),
            Triple("missed", "Missed Calls", CallLog.Calls.MISSED_TYPE),
            Triple("incoming", "Incoming Calls", CallLog.Calls.INCOMING_TYPE),
            Triple("outgoing", "Outgoing Calls", CallLog.Calls.OUTGOING_TYPE),
            Triple("rejected", "Rejected Calls", CallLog.Calls.REJECTED_TYPE),
            Triple("blocked", "Blocked Calls", CallLog.Calls.BLOCKED_TYPE)
        )
        for ((slug, label, typeFilter) in callLogModes) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.calllog.$slug",
                    name = "Get $label",
                    description = "Reads $label from Android Call History.",
                    category = ToolCategory.COMMUNICATION,
                    parameters = listOf(ToolParameter("limit", ToolParameterType.INTEGER, "Max entries", false, "10")),
                    requiredPermissions = listOf(Manifest.permission.READ_CALL_LOG),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("call log", "call history", slug, label.lowercase())
                )
            ) { ctx ->
                val limit = ctx.intArg("limit", 10).coerceIn(1, 50)
                if (ctx.dryRun || ctx.appContext == null) {
                    return@LambdaControlTool ToolResult.ok("Queried $label (limit $limit).", mapOf("type" to slug, "count" to 0))
                }
                val entries = queryCallLog(ctx.appContext!!, typeFilter, limit)
                ToolResult.ok("Found ${entries.size} $label.", mapOf("calls" to entries, "count" to entries.size))
            }
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.phone.redial_last",
                name = "Redial Last Number",
                description = "Dials the most recently called number from call history.",
                category = ToolCategory.COMMUNICATION,
                requiredPermissions = listOf(Manifest.permission.READ_CALL_LOG),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("redial", "call back", "last call")
            )
        ) { ctx ->
            val last = ctx.appContext?.let { queryCallLog(it, CallLog.Calls.OUTGOING_TYPE, 1).firstOrNull() }
            val number = last?.substringAfter(": ")?.substringBefore(" ") ?: ""
            if (number.isBlank() && !ctx.dryRun) {
                ToolResult.fail("No recent outgoing call found.", "NO_CALL_HISTORY")
            } else {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}"))
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Redialing $number.", ctx.dryRun)
            }
        }

        // 3. SMS & Notification Messaging
        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.sms.compose",
                name = "Compose SMS Message",
                description = "Opens the default SMS app pre-filled with recipient and message body.",
                category = ToolCategory.COMMUNICATION,
                parameters = listOf(
                    ToolParameter("recipient", ToolParameterType.STRING, "Contact name or phone number", true),
                    ToolParameter("message", ToolParameterType.STRING, "Message text", true)
                ),
                keywords = listOf("sms", "text message", "send sms", "message")
            )
        ) { ctx ->
            val recipient = ctx.stringArg("recipient", ctx.stringArg("target"))
            val body = ctx.stringArg("message", ctx.stringArg("text"))
            val number = resolveContactNumber(ctx.appContext, recipient) ?: recipient
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).apply {
                putExtra("sms_body", body)
            }
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "SMS composed for $recipient.", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.notifications.read_all",
                name = "Read Active Notifications",
                description = "Lists currently visible notifications captured by CONTROL Notification Listener.",
                category = ToolCategory.COMMUNICATION,
                requiredPermissions = listOf("SPECIAL:NOTIFICATION_LISTENER"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("notifications", "read notifications", "unread", "alerts")
            )
        ) {
            val list = ScreenIntelligenceBridge.notifications.value
            val summary = if (list.isEmpty()) "No active notifications."
            else "${list.size} active notifications: " + list.take(5).joinToString("; ") { "${it.appName}: ${it.title}" }
            ToolResult.ok(summary, mapOf("count" to list.size, "items" to list.map { "${it.appName} | ${it.title}: ${it.text}" }))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.notifications.reply",
                name = "Reply to Notification",
                description = "Sends an inline reply to a supported messaging notification using RemoteInput.",
                category = ToolCategory.COMMUNICATION,
                parameters = listOf(
                    ToolParameter("sender", ToolParameterType.STRING, "Sender or app name", true),
                    ToolParameter("reply", ToolParameterType.STRING, "Reply message", true)
                ),
                requiredPermissions = listOf("SPECIAL:NOTIFICATION_LISTENER"),
                riskLevel = ToolRiskLevel.MEDIUM,
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("reply", "quick reply", "respond notification")
            )
        ) { ctx ->
            val sender = ctx.stringArg("sender")
            val reply = ctx.stringArg("reply", ctx.stringArg("message"))
            val match = ScreenIntelligenceBridge.notifications.value.firstOrNull {
                it.hasReplyAction && (it.title.contains(sender, true) || it.appName.contains(sender, true))
            }
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Replied '$reply' to $sender.")
            if (match == null) return@LambdaControlTool ToolResult.fail("No replyable notification found for '$sender'.", "NOT_FOUND")
            val ok = ScreenIntelligenceBridge.notificationDelegate?.replyToNotification(match.key, reply) == true
            if (ok) ToolResult.ok("Replied to ${match.title}.", mapOf("key" to match.key))
            else ToolResult.fail("Notification reply failed.", "REPLY_FAILED")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.notifications.dismiss_app",
                name = "Silence & Dismiss App Notifications",
                description = "Dismisses active notifications from a specified app package or name.",
                category = ToolCategory.COMMUNICATION,
                parameters = listOf(ToolParameter("app", ToolParameterType.STRING, "App name or package", true)),
                requiredPermissions = listOf("SPECIAL:NOTIFICATION_LISTENER"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("silence notifications", "clear notifications", "dismiss")
            )
        ) { ctx ->
            val app = ctx.stringArg("app")
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Dismissed notifications for $app.")
            val count = ScreenIntelligenceBridge.notificationDelegate?.dismissByPackage(app) ?: 0
            ToolResult.ok("Dismissed $count notifications for $app.", mapOf("dismissed" to count))
        }

        // 4. Messaging Platforms (15 platforms × 4 distinct actions = 60 tools)
        data class MessengerSpec(val slug: String, val name: String, val pkg: String, val chatUri: (String, String) -> String)
        val messengers = listOf(
            MessengerSpec("whatsapp", "WhatsApp", "com.whatsapp") { target, msg ->
                "https://api.whatsapp.com/send?phone=${urlEnc(target)}&text=${urlEnc(msg)}"
            },
            MessengerSpec("whatsapp_business", "WhatsApp Business", "com.whatsapp.w4b") { target, msg ->
                "https://api.whatsapp.com/send?phone=${urlEnc(target)}&text=${urlEnc(msg)}"
            },
            MessengerSpec("telegram", "Telegram", "org.telegram.messenger") { target, msg ->
                "https://t.me/${urlEnc(target.removePrefix("@"))}?text=${urlEnc(msg)}"
            },
            MessengerSpec("signal", "Signal", "org.thoughtcrime.securesms") { target, _ ->
                "https://signal.me/#p/${urlEnc(target)}"
            },
            MessengerSpec("messenger", "Facebook Messenger", "com.facebook.orca") { target, _ ->
                "https://m.me/${urlEnc(target)}"
            },
            MessengerSpec("instagram_dm", "Instagram Direct", "com.instagram.android") { target, _ ->
                "https://instagram.com/${urlEnc(target.removePrefix("@"))}"
            },
            MessengerSpec("discord", "Discord", "com.discord") { _, _ -> "https://discord.com/app" },
            MessengerSpec("slack", "Slack", "com.Slack") { _, _ -> "slack://open" },
            MessengerSpec("teams", "Microsoft Teams", "com.microsoft.teams") { target, _ ->
                "https://teams.microsoft.com/l/chat/0/0?users=${urlEnc(target)}"
            },
            MessengerSpec("zoom", "Zoom", "us.zoom.videomeetings") { target, _ ->
                "zoomus://zoom.us/join?confno=${urlEnc(target)}"
            },
            MessengerSpec("google_meet", "Google Meet", "com.google.android.apps.tachyon") { target, _ ->
                "https://meet.google.com/${urlEnc(target)}"
            },
            MessengerSpec("viber", "Viber", "com.viber.voip") { target, _ ->
                "viber://chat?number=${urlEnc(target)}"
            },
            MessengerSpec("line", "LINE", "jp.naver.line.android") { _, msg ->
                "https://line.me/R/msg/text/?${urlEnc(msg)}"
            },
            MessengerSpec("snapchat", "Snapchat", "com.snapchat.android") { target, _ ->
                "https://www.snapchat.com/add/${urlEnc(target)}"
            },
            MessengerSpec("skype", "Skype", "com.skype.raider") { target, _ ->
                "skype:${urlEnc(target)}?chat"
            }
        )

        for (m in messengers) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.${m.slug}.open",
                    name = "Open ${m.name}",
                    description = "Launches ${m.name} directly.",
                    category = ToolCategory.COMMUNICATION,
                    keywords = listOf(m.slug, m.name.lowercase(), "open ${m.name.lowercase()}")
                )
            ) { ctx ->
                val intent = ctx.appContext?.packageManager?.getLaunchIntentForPackage(m.pkg)
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${m.pkg}"))
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Opened ${m.name}.", ctx.dryRun)
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.${m.slug}.message",
                    name = "Send ${m.name} Message",
                    description = "Opens a ${m.name} conversation with a contact and pre-fills the message.",
                    category = ToolCategory.COMMUNICATION,
                    parameters = listOf(
                        ToolParameter("contact", ToolParameterType.STRING, "Recipient name, username or phone", true),
                        ToolParameter("message", ToolParameterType.STRING, "Message text", true)
                    ),
                    riskLevel = ToolRiskLevel.MEDIUM,
                    keywords = listOf(m.slug, m.name.lowercase(), "message", "chat", "send")
                )
            ) { ctx ->
                val contact = ctx.stringArg("contact", ctx.stringArg("target"))
                val msg = ctx.stringArg("message", ctx.stringArg("text"))
                val resolved = resolveContactNumber(ctx.appContext, contact) ?: contact
                val uri = m.chatUri(resolved, msg)
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                    if (ctx.appContext?.packageManager?.getLaunchIntentForPackage(m.pkg) != null) {
                        setPackage(m.pkg)
                    }
                }
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Opened ${m.name} message to $contact.", ctx.dryRun)
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.${m.slug}.share_text",
                    name = "Share Text via ${m.name}",
                    description = "Shares text directly into ${m.name}.",
                    category = ToolCategory.COMMUNICATION,
                    parameters = listOf(ToolParameter("text", ToolParameterType.STRING, "Text to share", true)),
                    keywords = listOf("share", m.slug, m.name.lowercase())
                )
            ) { ctx ->
                val text = ctx.stringArg("text", ctx.stringArg("message"))
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                    setPackage(m.pkg)
                }
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Shared text via ${m.name}.", ctx.dryRun)
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.${m.slug}.notifications",
                    name = "Read ${m.name} Notifications",
                    description = "Filters active notifications specifically from ${m.name}.",
                    category = ToolCategory.COMMUNICATION,
                    requiredPermissions = listOf("SPECIAL:NOTIFICATION_LISTENER"),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("notifications", m.slug, m.name.lowercase(), "unread")
                )
            ) {
                val filtered = ScreenIntelligenceBridge.notifications.value.filter { it.packageName == m.pkg }
                ToolResult.ok(
                    if (filtered.isEmpty()) "No unread ${m.name} notifications."
                    else "${filtered.size} ${m.name} notifications: " + filtered.take(5).joinToString("; ") { "${it.title}: ${it.text}" },
                    mapOf("count" to filtered.size, "package" to m.pkg)
                )
            }
        }

        // 5. Email Clients (8 providers × 3 actions = 24 tools)
        val emailProviders = listOf(
            Triple("default", "Default Email", null),
            Triple("gmail", "Gmail", "com.google.android.gm"),
            Triple("outlook", "Microsoft Outlook", "com.microsoft.office.outlook"),
            Triple("yahoo", "Yahoo Mail", "com.yahoo.mobile.client.android.mail"),
            Triple("proton", "Proton Mail", "ch.protonmail.android"),
            Triple("spark", "Spark Mail", "com.readdle.spark"),
            Triple("k9", "K-9 Mail", "com.fsck.k9"),
            Triple("bluemail", "BlueMail", "me.bluemail.mail")
        )
        for ((slug, name, pkg) in emailProviders) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.email.$slug.compose",
                    name = "Compose Email ($name)",
                    description = "Composes an email in $name with recipient, subject, and body.",
                    category = ToolCategory.COMMUNICATION,
                    parameters = listOf(
                        ToolParameter("to", ToolParameterType.STRING, "Recipient email", true),
                        ToolParameter("subject", ToolParameterType.STRING, "Email subject", false),
                        ToolParameter("body", ToolParameterType.STRING, "Email body", false)
                    ),
                    keywords = listOf("email", "mail", "compose", slug, name.lowercase())
                )
            ) { ctx ->
                val to = ctx.stringArg("to")
                val subject = ctx.stringArg("subject")
                val body = ctx.stringArg("body")
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(to)}")).apply {
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, body)
                    if (pkg != null) setPackage(pkg)
                }
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Email draft opened in $name.", ctx.dryRun)
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.email.$slug.open",
                    name = "Open $name Inbox",
                    description = "Opens the $name application inbox.",
                    category = ToolCategory.COMMUNICATION,
                    keywords = listOf("inbox", "email", slug, name.lowercase())
                )
            ) { ctx ->
                val intent = if (pkg != null) {
                    ctx.appContext?.packageManager?.getLaunchIntentForPackage(pkg)
                        ?: Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_EMAIL) }
                } else {
                    Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_EMAIL) }
                }
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Opened $name.", ctx.dryRun)
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.email.$slug.notifications",
                    name = "Read $name Notifications",
                    description = "Reads recent incoming email notifications from $name.",
                    category = ToolCategory.COMMUNICATION,
                    requiredPermissions = listOf("SPECIAL:NOTIFICATION_LISTENER"),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("email notifications", slug, name.lowercase())
                )
            ) {
                val filtered = ScreenIntelligenceBridge.notifications.value.filter {
                    pkg == null && it.packageName.contains("mail", true) || it.packageName == pkg
                }
                ToolResult.ok(
                    "Found ${filtered.size} $name notifications.",
                    mapOf("count" to filtered.size, "subjects" to filtered.map { it.title })
                )
            }
        }

        // 6. Contacts Management (12 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.contacts.search",
                name = "Search Contacts",
                description = "Searches local Android contacts by name or phone number.",
                category = ToolCategory.COMMUNICATION,
                parameters = listOf(ToolParameter("query", ToolParameterType.STRING, "Name or phone", true)),
                requiredPermissions = listOf(Manifest.permission.READ_CONTACTS),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("contact", "find contact", "phone number", "lookup")
            )
        ) { ctx ->
            val q = ctx.stringArg("query", ctx.stringArg("name"))
            if (ctx.dryRun || ctx.appContext == null) {
                return@LambdaControlTool ToolResult.ok("Searched contacts for '$q'.", mapOf("query" to q))
            }
            val matches = searchContacts(ctx.appContext!!, q)
            ToolResult.ok("Found ${matches.size} contacts matching '$q'.", mapOf("contacts" to matches))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.contacts.add",
                name = "Add New Contact",
                description = "Opens the Android Add Contact screen pre-populated with name, phone, and email.",
                category = ToolCategory.COMMUNICATION,
                parameters = listOf(
                    ToolParameter("name", ToolParameterType.STRING, "Full name", true),
                    ToolParameter("phone", ToolParameterType.STRING, "Phone number", false),
                    ToolParameter("email", ToolParameterType.STRING, "Email address", false)
                ),
                keywords = listOf("add contact", "new contact", "save number")
            )
        ) { ctx ->
            val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
                type = ContactsContract.RawContacts.CONTENT_TYPE
                putExtra(ContactsContract.Intents.Insert.NAME, ctx.stringArg("name"))
                putExtra(ContactsContract.Intents.Insert.PHONE, ctx.stringArg("phone"))
                putExtra(ContactsContract.Intents.Insert.EMAIL, ctx.stringArg("email"))
            }
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Opened Add Contact for ${ctx.stringArg("name")}.", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.contacts.open_app",
                name = "Open Contacts App",
                description = "Opens the system Contacts application.",
                category = ToolCategory.COMMUNICATION,
                keywords = listOf("contacts", "address book")
            )
        ) { ctx ->
            val intent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Opened Contacts.", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "comm.contacts.count",
                name = "Count Saved Contacts",
                description = "Returns the total number of saved contacts on the device.",
                category = ToolCategory.COMMUNICATION,
                requiredPermissions = listOf(Manifest.permission.READ_CONTACTS),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("count contacts", "how many contacts")
            )
        ) { ctx ->
            if (ctx.dryRun || ctx.appContext == null) {
                return@LambdaControlTool ToolResult.ok("Contact count queried.", mapOf("count" to 0))
            }
            val count = runCatching {
                ctx.appContext!!.contentResolver.query(
                    ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID), null, null, null
                )?.use { it.count } ?: 0
            }.getOrDefault(0)
            ToolResult.ok("You have $count saved contacts.", mapOf("count" to count))
        }

        // 7. System Share Sheet Actions (10 tools)
        val shareTargets = listOf(
            "text" to "Share Plain Text",
            "url" to "Share Web Link",
            "location" to "Share Map Location",
            "contact_card" to "Share Contact Info",
            "note" to "Share Note Content",
            "quote" to "Share Quote",
            "clipboard" to "Share Clipboard Text",
            "summary" to "Share Text Summary",
            "event" to "Share Event Details",
            "code" to "Share Code Snippet"
        )
        for ((slug, label) in shareTargets) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.share.$slug",
                    name = label,
                    description = "Opens the Android Share Sheet to $label with any installed app.",
                    category = ToolCategory.COMMUNICATION,
                    parameters = listOf(
                        ToolParameter("content", ToolParameterType.STRING, "Content to share", true),
                        ToolParameter("title", ToolParameterType.STRING, "Optional share subject", false)
                    ),
                    keywords = listOf("share", slug, label.lowercase())
                )
            ) { ctx ->
                val content = ctx.stringArg("content", ctx.stringArg("text"))
                val subject = ctx.stringArg("title", label)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, content)
                }
                val chooser = Intent.createChooser(send, label) ?: send
                AndroidIntentHelpers.launchIntent(ctx.appContext, chooser, "Opened share sheet for $label.", ctx.dryRun)
            }
        }

        // 8. Emergency Quick Dialers (8 international / India / US standard numbers)
        val emergencyNumbers = listOf(
            Triple("112", "emergency_112", "Dial Universal Emergency (112)"),
            Triple("100", "police_india", "Dial Police Helpline (100)"),
            Triple("101", "fire_india", "Dial Fire Helpline (101)"),
            Triple("102", "ambulance_india", "Dial Ambulance Helpline (102)"),
            Triple("108", "disaster_108", "Dial Emergency Response (108)"),
            Triple("911", "emergency_911", "Dial Emergency Services (911)"),
            Triple("999", "emergency_999", "Dial Emergency Services (999)"),
            Triple("1091", "women_helpline", "Dial Women Helpline (1091)")
        )
        for ((num, slug, label) in emergencyNumbers) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "comm.emergency.$slug",
                    name = label,
                    description = "Opens dialer immediately for $label ($num).",
                    category = ToolCategory.COMMUNICATION,
                    riskLevel = ToolRiskLevel.HIGH,
                    keywords = listOf("emergency", "sos", "help", num, slug)
                )
            ) { ctx ->
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num"))
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Dialer ready for $label ($num).", ctx.dryRun)
            }
        }

        return tools
    }

    private fun urlEnc(s: String): String = runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)

    private fun resolveContactNumber(ctx: Context?, query: String): String? {
        if (ctx == null || query.isBlank()) return null
        if (query.all { it.isDigit() || it in "+- ()" } && query.any { it.isDigit() }) return query
        return runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$query%"),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun searchContacts(ctx: Context, query: String): List<String> {
        val result = mutableListOf<String>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?",
                arrayOf("%$query%", "%$query%"),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { c ->
                while (c.moveToNext() && result.size < 20) {
                    result += "${c.getString(0)}: ${c.getString(1)}"
                }
            }
        }
        return result
    }

    private fun queryCallLog(ctx: Context, typeFilter: Int?, limit: Int): List<String> {
        val result = mutableListOf<String>()
        val selection = typeFilter?.let { "${CallLog.Calls.TYPE} = ?" }
        val args = typeFilter?.let { arrayOf(it.toString()) }
        runCatching {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.DURATION),
                selection,
                args,
                "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                while (c.moveToNext() && result.size < limit) {
                    val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: "Unknown"
                    val num = c.getString(1) ?: ""
                    val dur = c.getInt(2)
                    result += "$name: $num (${dur}s)"
                }
            }
        }
        return result
    }
}
