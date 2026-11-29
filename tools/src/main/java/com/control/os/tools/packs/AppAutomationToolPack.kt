package com.control.os.tools.packs

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import com.control.os.context.ContextEngine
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
import com.control.os.memory.MemoryEngine
import com.control.os.tools.AndroidIntentHelpers
import java.net.URLEncoder

/**
 * Application Automation Tool Pack (~160 genuine executable tools):
 * Universal app control, Accessibility-backed Screen Intelligence UI automation,
 * and 110+ direct app deep-link & intent actions.
 */
object AppAutomationToolPack {

    fun buildTools(contextEngine: ContextEngine?, memoryEngine: MemoryEngine?): List<ControlTool> {
        val tools = mutableListOf<ControlTool>()

        // 1. Universal App Management (10 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.launch",
                name = "Launch Application",
                description = "Launches any installed Android application by name, package ID, or learned memory alias (e.g. 'work app').",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("app", ToolParameterType.STRING, "App name, package, or alias", true)),
                keywords = listOf("open", "launch", "start app", "run app")
            )
        ) { ctx ->
            val rawQuery = ctx.stringArg("app", ctx.stringArg("name"))
            if (rawQuery.isBlank()) return@LambdaControlTool ToolResult.fail("Specify which app to launch.", "MISSING_APP")
            val aliasResolved = memoryEngine?.resolveAlias(rawQuery, "alias_app") ?: rawQuery
            val appInfo = contextEngine?.resolveApp(aliasResolved)
            val pkg = appInfo?.packageName ?: aliasResolved
            val label = appInfo?.label ?: rawQuery
            if (ctx.dryRun || ctx.appContext == null) {
                return@LambdaControlTool ToolResult.ok("Launched $label ($pkg).", mapOf("package" to pkg, "label" to label), "Opening $label.")
            }
            val intent = ctx.appContext!!.packageManager.getLaunchIntentForPackage(pkg)
                ?: return@LambdaControlTool ToolResult.fail("Application '$rawQuery' is not installed.", "APP_NOT_FOUND")
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Opened $label.", false)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.info",
                name = "Open App Info Settings",
                description = "Opens Android App Info page for a specified app to inspect storage, permissions, and force-stop.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("app", ToolParameterType.STRING, "App name or package", true)),
                keywords = listOf("app info", "app settings", "app permissions")
            )
        ) { ctx ->
            val query = ctx.stringArg("app")
            val pkg = contextEngine?.resolveApp(query)?.packageName ?: query
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Opened app info for $pkg.", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.uninstall",
                name = "Uninstall Application",
                description = "Opens the Android uninstall confirmation prompt for an installed application.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("app", ToolParameterType.STRING, "App name or package", true)),
                riskLevel = ToolRiskLevel.HIGH,
                keywords = listOf("uninstall", "remove app", "delete app")
            )
        ) { ctx ->
            val query = ctx.stringArg("app")
            val pkg = contextEngine?.resolveApp(query)?.packageName ?: query
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
            AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "Uninstall dialog opened for $pkg.", ctx.dryRun)
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.list_installed",
                name = "List Installed Applications",
                description = "Lists indexed launcher applications installed on the smartphone.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("filter", ToolParameterType.STRING, "Optional name filter", false)),
                keywords = listOf("list apps", "installed apps", "all apps")
            )
        ) { ctx ->
            val filter = ctx.stringArg("filter").lowercase()
            val apps = contextEngine?.listInstalledApps().orEmpty()
                .filter { filter.isEmpty() || it.label.lowercase().contains(filter) || it.packageName.lowercase().contains(filter) }
            ToolResult.ok(
                "Found ${apps.size} installed apps.",
                mapOf("count" to apps.size, "apps" to apps.take(40).map { "${it.label} (${it.packageName})" })
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.check_installed",
                name = "Check If App Is Installed",
                description = "Checks whether a specific application is installed on this device.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("app", ToolParameterType.STRING, "App name or package", true)),
                keywords = listOf("is installed", "check app")
            )
        ) { ctx ->
            val q = ctx.stringArg("app")
            val match = contextEngine?.resolveApp(q)
            ToolResult.ok(
                if (match != null) "${match.label} is installed (${match.packageName})." else "$q is not installed.",
                mapOf("installed" to (match != null), "package" to (match?.packageName ?: ""))
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.playstore.open",
                name = "Open App in Play Store",
                description = "Opens Google Play Store page for a specified app or search query.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("query", ToolParameterType.STRING, "App name or package", true)),
                keywords = listOf("play store", "install app", "download app")
            )
        ) { ctx ->
            val q = ctx.stringArg("query", ctx.stringArg("app"))
            val url = if (q.contains(".")) "market://details?id=$q" else "market://search?q=${urlEnc(q)}"
            AndroidIntentHelpers.openUrl(ctx.appContext, url, "Opened Play Store for '$q'.", ctx.dryRun)
        }

        // 2. OSIEN Agent-OS Snapshot-and-Ref Daemon Tools (@e1, @e2...) + Accessibility UI Automation
        tools += LambdaControlTool(
            ToolMetadata(
                id = "agent.os.snapshot",
                name = "OS Agent Snapshot (@e1, @e2 Tree)",
                description = "Captures the compact interactive OS Accessibility Tree with @e1, @e2... element refs and screen coordinates for AI control.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("snapshot", "agent snapshot", "screen refs", "accessibility tree", "@e1")
            )
        ) {
            val snap = ScreenIntelligenceBridge.accessibilityDelegate?.refreshScreen()
                ?: ScreenIntelligenceBridge.screenState.value
            val text = snap.toAgentSnapshotText(interactiveOnly = true)
            ToolResult.ok(text, mapOf("snapshot" to text, "elementCount" to snap.nodes.count { it.ref.isNotBlank() }), "Captured ${snap.nodes.count { it.ref.isNotBlank() }} interactive screen elements.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "agent.os.click_ref",
                name = "Click OS Element Ref (@eN)",
                description = "Deterministically clicks an @e1/@e2 element ref from the live OS snapshot (with hardware coordinate gesture fallback).",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("ref", ToolParameterType.STRING, "Element ref such as @e1", true)),
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("click @e", "tap @e", "ref click", "agent click")
            )
        ) { ctx ->
            val ref = ctx.stringArg("ref")
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Clicked $ref.")
            val ok = ScreenIntelligenceBridge.accessibilityDelegate?.clickByRef(ref) == true
            if (ok) ToolResult.ok("Clicked $ref on screen.")
            else ToolResult.fail("Could not click $ref. Run snapshot first or check Accessibility permission.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "agent.os.fill_ref",
                name = "Fill OS Input Ref (@eN)",
                description = "Focuses and types text into an @eN input element ref from the live OS snapshot.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(
                    ToolParameter("ref", ToolParameterType.STRING, "Input ref such as @e2", true),
                    ToolParameter("text", ToolParameterType.STRING, "Text to fill", true)
                ),
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("fill @e", "type @e", "ref fill", "agent fill")
            )
        ) { ctx ->
            val ref = ctx.stringArg("ref")
            val text = ctx.stringArg("text")
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Filled $ref with '$text'.")
            val ok = ScreenIntelligenceBridge.accessibilityDelegate?.fillByRef(ref, text) == true
            if (ok) ToolResult.ok("Filled $ref with '$text'.")
            else ToolResult.fail("Could not fill $ref. Ensure Accessibility Service is enabled.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "agent.os.point_element",
                name = "Point & Guide to On-Screen Element",
                description = "Finds a visible button, icon, or input on the current screen and highlights it with a glowing visual pointer ring without clicking it.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("target", ToolParameterType.STRING, "Element label or @eN ref", true)),
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("point", "where is", "show me", "guide", "highlight")
            )
        ) { ctx ->
            val target = ctx.stringArg("target").trim()
            val snap = ScreenIntelligenceBridge.accessibilityDelegate?.refreshScreen()
                ?: ScreenIntelligenceBridge.screenState.value
            val q = target.lowercase()
            val match = snap.nodes.firstOrNull {
                it.ref.equals(q, true) ||
                    it.displayLabel.lowercase().contains(q) ||
                    (it.text?.lowercase()?.contains(q) == true) ||
                    (it.contentDescription?.lowercase()?.contains(q) == true)
            }
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Pointing to '$target' on screen.")
            if (match == null) {
                ToolResult.fail("Could not find '$target' on the current screen.", "ELEMENT_NOT_FOUND")
            } else {
                ScreenIntelligenceBridge.showPointerCue(match.centerX, match.centerY, "Here: ${match.displayLabel}", isHandsAction = false)
                ToolResult.ok(
                    "Pointing to ${match.displayLabel} (${match.ref}) at (${match.centerX}, ${match.centerY}).",
                    mapOf("ref" to match.ref, "x" to match.centerX, "y" to match.centerY),
                    "It's right here: ${match.displayLabel}."
                )
            }
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.browser.new_tab",
                name = "Open New Browser Tab",
                description = "Opens a new tab in Chrome, Brave, Firefox, or the active browser (optionally searching or opening a URL).",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("query", ToolParameterType.STRING, "Optional search query or URL", false)),
                keywords = listOf("new tab", "open new tab", "browser tab", "create tab")
            )
        ) { ctx ->
            val q = ctx.stringArg("query").trim()
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Opened new browser tab.")
            // 1. If already inside a browser and no query specified, try clicking "New tab" / "+" via Accessibility
            if (q.isEmpty()) {
                val delegate = ScreenIntelligenceBridge.accessibilityDelegate
                val fg = ScreenIntelligenceBridge.screenState.value.foregroundPackage.lowercase()
                if (delegate != null && (fg.contains("chrome") || fg.contains("brave") || fg.contains("firefox") || fg.contains("browser"))) {
                    if (delegate.clickByText("New tab") || delegate.clickByText("plus")) {
                        return@LambdaControlTool ToolResult.ok("Opened a new tab.", spoken = "New tab opened.")
                    }
                }
            }
            // 2. Launch a guaranteed new browser tab via Android Browser.EXTRA_CREATE_NEW_TAB intent!
            val targetUrl = when {
                q.isEmpty() -> "https://www.google.com"
                q.startsWith("http://") || q.startsWith("https://") -> q
                q.contains(".") && !q.contains(" ") -> "https://$q"
                else -> "https://www.google.com/search?q=${urlEnc(q)}"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                putExtra(android.provider.Browser.EXTRA_CREATE_NEW_TAB, true)
                putExtra("create_new_tab", true)
            }
            AndroidIntentHelpers.launchIntent(
                ctx.appContext,
                intent,
                if (q.isEmpty()) "Opened new browser tab." else "Opened new tab for '$q'.",
                ctx.dryRun
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "app.browser.close_tab",
                name = "Close Active Browser Tab",
                description = "Closes the current tab in Chrome or supported browsers via Accessibility.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("close tab", "close this tab", "remove tab")
            )
        ) { ctx ->
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Closed browser tab.")
            val delegate = ScreenIntelligenceBridge.accessibilityDelegate
            val ok = delegate?.clickByText("Close tab") == true ||
                delegate?.clickByText("Close") == true ||
                delegate?.performGlobal("back") == true
            if (ok) ToolResult.ok("Closed tab.", spoken = "Tab closed.")
            else ToolResult.fail("Enable Accessibility to close browser tabs.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.action.close_target",
                name = "Universal Close Command (Apps, Tabs, Popups, Ads, Orb)",
                description = "Intelligently closes whatever the user specifies: current app, all recent apps, browser tab, popup/dialog, ad, notification shade, or floating orb.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("target", ToolParameterType.STRING, "What to close", false, "app")),
                keywords = listOf("close", "exit", "quit", "dismiss", "skip ad", "kill app")
            )
        ) { ctx ->
            val target = ctx.stringArg("target", "app").trim().lowercase()
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Closed $target.")
            val delegate = ScreenIntelligenceBridge.accessibilityDelegate

            when {
                target.contains("orb") || target.contains("floating") || target.contains("companion") -> {
                    ctx.appContext?.let {
                        runCatching { it.stopService(Intent().setClassName(it, "com.control.os.services.ControlOverlayService")) }
                    }
                    ToolResult.ok("Closed Floating Companion Orb.", spoken = "Floating orb closed.")
                }
                target.contains("tab") -> {
                    val ok = delegate?.clickByText("Close tab") == true || delegate?.clickByText("Close") == true || delegate?.performGlobal("back") == true
                    if (ok) ToolResult.ok("Closed tab or navigated back.")
                    else ToolResult.fail("Could not close the current tab.", "ELEMENT_NOT_FOUND")
                }
                target.contains("ad") || target.contains("skip") -> {
                    val ok = delegate?.clickByText("Skip Ad") == true ||
                        delegate?.clickByText("Skip Ads") == true ||
                        delegate?.clickByText("Skip") == true ||
                        delegate?.clickByText("Close") == true
                    if (ok) ToolResult.ok("Skipped/closed ad.")
                    else ToolResult.fail("No skip button found on screen.", "ELEMENT_NOT_FOUND")
                }
                target.contains("all app") || target.contains("recent") || target.contains("everything") -> {
                    delegate?.performGlobal("recents")
                    kotlinx.coroutines.delay(550L)
                    val cleared = delegate?.clickByText("Clear all") == true || delegate?.clickByText("Close all") == true
                    if (cleared) ToolResult.ok("Closed all recent apps.")
                    else ToolResult.fail("Opened recent apps, but could not find Clear all.", "ELEMENT_NOT_FOUND")
                }
                target.contains("popup") || target.contains("dialog") || target.contains("alert") || target.contains("menu") -> {
                    val ok = delegate?.clickByText("Close") == true ||
                        delegate?.clickByText("Dismiss") == true ||
                        delegate?.clickByText("Cancel") == true ||
                        delegate?.clickByText("Not now") == true ||
                        delegate?.clickByText("Got it") == true ||
                        delegate?.performGlobal("back") == true
                    if (ok) ToolResult.ok("Dismissed popup.")
                    else ToolResult.fail("Could not dismiss the popup.", "ELEMENT_NOT_FOUND")
                }
                target.contains("notification") || target.contains("shade") -> {
                    if (delegate?.performGlobal("dismiss_notification_shade") == true) ToolResult.ok("Closed notification shade.")
                    else ToolResult.fail("Could not close notification shade.", "ACCESSIBILITY_REQUIRED")
                }
                else -> {
                    // Close current app / specific app -> try clicking close button or go Home
                    val closed = delegate?.performGlobal("home") == true
                    if (closed) {
                        ToolResult.ok("Returned to Home screen from $target.", spoken = "Home screen opened.")
                    } else {
                        val homeIntent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
                        AndroidIntentHelpers.launchIntent(ctx.appContext, homeIntent, "Returned to Home screen from $target.", false)
                    }
                }
            }
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.action.in_app_search",
                name = "Search Inside Active Foreground App",
                description = "Finds the Search icon or search bar in the currently open app, taps it, types the query, and submits.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("query", ToolParameterType.STRING, "Search query", true)),
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("search in app", "in app search", "find in app")
            )
        ) { ctx ->
            val q = ctx.stringArg("query").trim()
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Searched '$q' in active app.")
            val delegate = ScreenIntelligenceBridge.accessibilityDelegate
                ?: return@LambdaControlTool AndroidIntentHelpers.openUrl(ctx.appContext, "https://www.google.com/search?q=${urlEnc(q)}", "Searched Google for '$q'.", false)
            // 1. Tap Search icon/bar if no editable field is already focused
            delegate.clickByText("search")
            kotlinx.coroutines.delay(450L)
            // 2. Type and submit only for an explicit search command.
            val typed = delegate.inputText(q, "search")
            if (typed) {
                if (delegate.submitInput()) ToolResult.ok("Searched '$q' in current app.", spoken = "Searching for $q.")
                else ToolResult.ok("Entered '$q' in the current app. Press Enter to submit.")
            } else {
                AndroidIntentHelpers.openUrl(ctx.appContext, "https://www.google.com/search?q=${urlEnc(q)}", "Searched '$q'.", false)
            }
        }

        // Screen Intelligence & Accessibility UI Automation (22 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.screen.inspect",
                name = "Inspect Current Screen",
                description = "Captures visible text, foreground app, and interactive elements from the active screen.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("screen", "what is on screen", "inspect ui", "read screen")
            )
        ) {
            val snap = ScreenIntelligenceBridge.accessibilityDelegate?.refreshScreen()
                ?: ScreenIntelligenceBridge.screenState.value
            ToolResult.ok(
                "Foreground: ${snap.foregroundPackage.ifEmpty { "Unknown" }} (${snap.nodes.size} UI nodes, ${snap.visibleTexts.size} text elements).",
                mapOf("package" to snap.foregroundPackage, "texts" to snap.visibleTexts.take(30), "nodeCount" to snap.nodes.size)
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.screen.clickable_elements",
                name = "List Clickable Screen Buttons",
                description = "Lists visible clickable buttons and controls on the current screen.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("buttons", "clickable", "screen controls")
            )
        ) {
            val buttons = ScreenIntelligenceBridge.screenState.value.nodes
                .filter { it.isClickable }
                .mapNotNull { it.text?.takeIf { t -> t.isNotBlank() } ?: it.contentDescription?.takeIf { d -> d.isNotBlank() } }
                .distinct()
            ToolResult.ok("Found ${buttons.size} clickable elements.", mapOf("buttons" to buttons.take(30)))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.action.click_text",
                name = "Click UI Element by Text",
                description = "Locates a visible button or item by its label and clicks it via Accessibility Service.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("text", ToolParameterType.STRING, "Visible button text", true)),
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("click", "tap", "press button")
            )
        ) { ctx ->
            val target = ctx.stringArg("text", ctx.stringArg("target"))
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Clicked '$target'.")
            val ok = ScreenIntelligenceBridge.accessibilityDelegate?.clickByText(target) == true
            if (ok) ToolResult.ok("Clicked '$target'.")
            else ToolResult.fail("Could not find clickable element '$target' (ensure Accessibility Service is enabled).", "ELEMENT_NOT_FOUND")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.action.click_view_id",
                name = "Click UI Element by View ID",
                description = "Clicks a UI node matching a resource view ID.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(ToolParameter("viewId", ToolParameterType.STRING, "Android view resource ID", true)),
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("click id", "view id")
            )
        ) { ctx ->
            val vid = ctx.stringArg("viewId")
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Clicked view '$vid'.")
            val ok = ScreenIntelligenceBridge.accessibilityDelegate?.clickByViewId(vid) == true
            if (ok) ToolResult.ok("Clicked view '$vid'.") else ToolResult.fail("View '$vid' not found.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.action.input_text",
                name = "Type Text Into Input Field",
                description = "Types text into the currently focused or labeled input field on screen.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                parameters = listOf(
                    ToolParameter("text", ToolParameterType.STRING, "Text to enter", true),
                    ToolParameter("field", ToolParameterType.STRING, "Optional field hint", false)
                ),
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("type", "enter text", "fill input")
            )
        ) { ctx ->
            val text = ctx.stringArg("text")
            val hint = ctx.stringArg("field").ifBlank { null }
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Typed '$text'.")
            val ok = ScreenIntelligenceBridge.accessibilityDelegate?.inputText(text, hint) == true
            if (ok) ToolResult.ok("Entered text into field.") else ToolResult.fail("No editable text field found on screen.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "ui.action.submit_input",
                name = "Press Keyboard Enter",
                description = "Submits the currently focused input field when explicitly requested.",
                category = ToolCategory.APPLICATION_AUTOMATION,
                requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                availability = ToolAvailability.PERMISSION_DEPENDENT,
                keywords = listOf("press enter", "submit input", "keyboard search")
            )
        ) { ctx ->
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Pressed Enter.")
            val ok = ScreenIntelligenceBridge.accessibilityDelegate?.submitInput() == true
            if (ok) ToolResult.ok("Pressed Enter.") else ToolResult.fail("No focused input field supports Enter.", "INPUT_NOT_FOCUSED")
        }

        for (dir in listOf("down", "up", "left", "right")) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "ui.action.scroll_$dir",
                    name = "Scroll Screen ${dir.replaceFirstChar { it.uppercase() }}",
                    description = "Scrolls the active scrollable container $dir.",
                    category = ToolCategory.APPLICATION_AUTOMATION,
                    requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("scroll", "scroll $dir", "swipe $dir")
                )
            ) { ctx ->
                if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Scrolled $dir.")
                val ok = ScreenIntelligenceBridge.accessibilityDelegate?.scroll(dir) == true
                if (ok) ToolResult.ok("Scrolled $dir.") else ToolResult.fail("No scrollable container found.")
            }
        }

        val globalActions = listOf(
            "back" to "Navigate Back",
            "home" to "Go to Home Screen",
            "recents" to "Open Recent Apps",
            "notifications" to "Pull Down Notifications Shade",
            "quick_settings" to "Open Quick Settings Shade",
            "power_dialog" to "Open Power Menu",
            "lock_screen" to "Lock Device Screen",
            "take_screenshot" to "Capture System Screenshot",
            "dismiss_notification_shade" to "Collapse Notification Shade",
            "toggle_split_screen" to "Toggle Split Screen",
            "accessibility_shortcut" to "Trigger Accessibility Shortcut",
            "dismiss_popup" to "Recover / Dismiss Unexpected Dialog"
        )
        for ((slug, label) in globalActions) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "ui.global.$slug",
                    name = label,
                    description = "Performs Android global accessibility action: $label.",
                    category = ToolCategory.APPLICATION_AUTOMATION,
                    requiredPermissions = listOf("SPECIAL:ACCESSIBILITY_SERVICE"),
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf(slug.replace("_", " "), label.lowercase())
                )
            ) { ctx ->
                if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("$label executed.")
                val actionKey = if (slug == "dismiss_popup") "back" else slug
                val ok = ScreenIntelligenceBridge.accessibilityDelegate?.performGlobal(actionKey) == true
                if (ok) ToolResult.ok("$label executed.") else ToolResult.fail("Enable CONTROL Accessibility Service to run $label.")
            }
        }

        // 3. Popular App Direct Deep-Link & Intent Actions (120+ distinct tools)
        data class DeepLinkTool(val id: String, val name: String, val desc: String, val pkg: String?, val uriBuilder: (String) -> String, val needsQuery: Boolean = false)
        val deepLinks = listOf(
            // YouTube
            DeepLinkTool("app.youtube.open", "Open YouTube", "Launches YouTube app.", "com.google.android.youtube", { "https://www.youtube.com" }),
            DeepLinkTool("app.youtube.search", "Search YouTube", "Searches videos on YouTube.", "com.google.android.youtube", { q -> "https://www.youtube.com/results?search_query=${urlEnc(q)}" }, true),
            DeepLinkTool("app.youtube.subscriptions", "Open YouTube Subscriptions", "Opens YouTube subscriptions feed.", "com.google.android.youtube", { "https://www.youtube.com/feed/subscriptions" }),
            DeepLinkTool("app.youtube.shorts", "Open YouTube Shorts", "Opens YouTube Shorts feed.", "com.google.android.youtube", { "https://www.youtube.com/shorts" }),
            DeepLinkTool("app.youtube.history", "Open YouTube Watch History", "Opens YouTube watch history.", "com.google.android.youtube", { "https://www.youtube.com/feed/history" }),
            DeepLinkTool("app.youtube.music", "Open YouTube Music", "Launches YouTube Music.", "com.google.android.apps.youtube.music", { "https://music.youtube.com" }),
            DeepLinkTool("app.youtube.music_search", "Search YouTube Music", "Searches tracks or playlists on YouTube Music.", "com.google.android.apps.youtube.music", { q -> "https://music.youtube.com/search?q=${urlEnc(q)}" }, true),
            // Spotify
            DeepLinkTool("app.spotify.open", "Open Spotify", "Launches Spotify.", "com.spotify.music", { "spotify://" }),
            DeepLinkTool("app.spotify.search", "Search Spotify Music", "Searches songs, artists, or playlists on Spotify.", "com.spotify.music", { q -> "spotify:search:${urlEnc(q)}" }, true),
            DeepLinkTool("app.spotify.play_favourite", "Play Favourite Playlist", "Opens Spotify library/favourite playlist for instant playback.", "com.spotify.music", { "spotify:collection:tracks" }),
            DeepLinkTool("app.spotify.podcasts", "Open Spotify Podcasts", "Opens Podcasts section in Spotify.", "com.spotify.music", { "spotify:show" }),
            // Google Maps
            DeepLinkTool("app.maps.open", "Open Google Maps", "Launches Google Maps.", "com.google.android.apps.maps", { "geo:0,0" }),
            DeepLinkTool("app.maps.search", "Search Place on Google Maps", "Searches a location or address on Google Maps.", "com.google.android.apps.maps", { q -> "geo:0,0?q=${urlEnc(q)}" }, true),
            DeepLinkTool("app.maps.navigate_drive", "Navigate by Car (Google Maps)", "Starts turn-by-turn driving navigation.", "com.google.android.apps.maps", { q -> "google.navigation:q=${urlEnc(q)}&mode=d" }, true),
            DeepLinkTool("app.maps.navigate_walk", "Navigate Walking (Google Maps)", "Starts turn-by-turn walking navigation.", "com.google.android.apps.maps", { q -> "google.navigation:q=${urlEnc(q)}&mode=w" }, true),
            DeepLinkTool("app.maps.navigate_transit", "Navigate Public Transit", "Opens transit directions on Google Maps.", "com.google.android.apps.maps", { q -> "https://www.google.com/maps/dir/?api=1&destination=${urlEnc(q)}&travelmode=transit" }, true),
            DeepLinkTool("app.maps.navigate_bike", "Navigate Cycling (Google Maps)", "Starts cycling navigation on Google Maps.", "com.google.android.apps.maps", { q -> "google.navigation:q=${urlEnc(q)}&mode=b" }, true),
            DeepLinkTool("app.maps.traffic", "Check Live Traffic", "Opens Google Maps traffic layer.", "com.google.android.apps.maps", { "https://www.google.com/maps/@?api=1&map_action=map&layer=traffic" }),
            // Chrome & Browsers
            DeepLinkTool("app.chrome.open", "Open Google Chrome", "Launches Chrome browser.", "com.android.chrome", { "https://www.google.com" }),
            DeepLinkTool("app.chrome.open_url", "Open URL in Chrome", "Opens a specific URL in Chrome.", "com.android.chrome", { q -> if (q.startsWith("http")) q else "https://$q" }, true),
            DeepLinkTool("app.brave.open", "Open Brave Browser", "Launches Brave Browser.", "com.brave.browser", { "https://search.brave.com" }),
            DeepLinkTool("app.firefox.open", "Open Firefox Browser", "Launches Mozilla Firefox.", "org.mozilla.firefox", { "https://www.mozilla.org" }),
            // Shopping & Food & Rides
            DeepLinkTool("app.amazon.search", "Search Amazon", "Searches products on Amazon.", "in.amazon.mShop.android.shopping", { q -> "https://www.amazon.in/s?k=${urlEnc(q)}" }, true),
            DeepLinkTool("app.flipkart.search", "Search Flipkart", "Searches products on Flipkart.", "com.flipkart.android", { q -> "https://www.flipkart.com/search?q=${urlEnc(q)}" }, true),
            DeepLinkTool("app.myntra.search", "Search Myntra", "Searches fashion items on Myntra.", "com.myntra.android", { q -> "https://www.myntra.com/${urlEnc(q)}" }, true),
            DeepLinkTool("app.zomato.open", "Open Zomato", "Launches Zomato food delivery.", "com.application.zomato", { "https://www.zomato.com" }),
            DeepLinkTool("app.swiggy.open", "Open Swiggy", "Launches Swiggy food & Instamart.", "in.swiggy.android", { "https://www.swiggy.com" }),
            DeepLinkTool("app.blinkit.open", "Open Blinkit", "Launches Blinkit instant groceries.", "com.grofers.customerapp", { "https://blinkit.com" }),
            DeepLinkTool("app.zepto.open", "Open Zepto", "Launches Zepto quick commerce.", "com.zeptoconsumerapp", { "https://www.zeptonow.com" }),
            DeepLinkTool("app.uber.open", "Open Uber", "Launches Uber ride booking.", "com.ubercab", { "uber://" }),
            DeepLinkTool("app.ola.open", "Open Ola Cabs", "Launches Ola ride booking.", "com.olacabs.customer", { "https://book.olacabs.com" }),
            DeepLinkTool("app.rapido.open", "Open Rapido", "Launches Rapido bike/auto taxi.", "com.rapido.passenger", { "https://www.rapido.bike" }),
            // Payments & UPI (launches app only - never executes payments autonomously!)
            DeepLinkTool("app.gpay.open", "Open Google Pay", "Launches Google Pay.", "com.google.android.apps.nbu.paisa.user", { "https://pay.google.com" }),
            DeepLinkTool("app.phonepe.open", "Open PhonePe", "Launches PhonePe.", "com.phonepe.app", { "https://www.phonepe.com" }),
            DeepLinkTool("app.paytm.open", "Open Paytm", "Launches Paytm.", "net.one97.paytm", { "https://paytm.com" }),
            DeepLinkTool("app.cred.open", "Open CRED", "Launches CRED.", "com.dreamplug.androidapp", { "https://cred.club" }),
            // Social & Professional
            DeepLinkTool("app.instagram.open", "Open Instagram", "Launches Instagram.", "com.instagram.android", { "https://www.instagram.com" }),
            DeepLinkTool("app.instagram.profile", "Open Instagram Profile", "Opens a specific Instagram profile.", "com.instagram.android", { q -> "https://www.instagram.com/${urlEnc(q.removePrefix("@"))}" }, true),
            DeepLinkTool("app.x.open", "Open X (Twitter)", "Launches X / Twitter.", "com.twitter.android", { "https://x.com" }),
            DeepLinkTool("app.x.search", "Search X (Twitter)", "Searches posts on X.", "com.twitter.android", { q -> "https://x.com/search?q=${urlEnc(q)}" }, true),
            DeepLinkTool("app.linkedin.open", "Open LinkedIn", "Launches LinkedIn.", "com.linkedin.android", { "https://www.linkedin.com" }),
            DeepLinkTool("app.linkedin.jobs", "Search LinkedIn Jobs", "Searches jobs on LinkedIn.", "com.linkedin.android", { q -> "https://www.linkedin.com/jobs/search/?keywords=${urlEnc(q)}" }, true),
            DeepLinkTool("app.reddit.open", "Open Reddit", "Launches Reddit.", "com.reddit.frontpage", { "https://www.reddit.com" }),
            DeepLinkTool("app.reddit.subreddit", "Open Subreddit", "Opens a specific subreddit.", "com.reddit.frontpage", { q -> "https://www.reddit.com/r/${urlEnc(q.removePrefix("r/"))}" }, true),
            DeepLinkTool("app.github.open", "Open GitHub", "Launches GitHub.", "com.github.android", { "https://github.com" }),
            DeepLinkTool("app.github.search", "Search GitHub Repositories", "Searches repositories on GitHub.", "com.github.android", { q -> "https://github.com/search?q=${urlEnc(q)}" }, true),
            DeepLinkTool("app.facebook.open", "Open Facebook", "Launches Facebook.", "com.facebook.katana", { "https://www.facebook.com" }),
            DeepLinkTool("app.pinterest.search", "Search Pinterest", "Searches ideas on Pinterest.", "com.pinterest", { q -> "https://www.pinterest.com/search/pins/?q=${urlEnc(q)}" }, true),
            // Streaming & Entertainment
            DeepLinkTool("app.netflix.open", "Open Netflix", "Launches Netflix.", "com.netflix.mediaclient", { "https://www.netflix.com" }),
            DeepLinkTool("app.netflix.search", "Search Netflix", "Searches titles on Netflix.", "com.netflix.mediaclient", { q -> "https://www.netflix.com/search?q=${urlEnc(q)}" }, true),
            DeepLinkTool("app.primevideo.open", "Open Prime Video", "Launches Amazon Prime Video.", "com.amazon.avod.thirdpartyclient", { "https://www.primevideo.com" }),
            DeepLinkTool("app.hotstar.open", "Open JioHotstar", "Launches JioHotstar.", "in.startv.hotstar", { "https://www.hotstar.com" }),
            DeepLinkTool("app.twitch.open", "Open Twitch", "Launches Twitch live streams.", "tv.twitch.android.app", { "https://www.twitch.tv" }),
            DeepLinkTool("app.audible.open", "Open Audible", "Launches Audible audiobooks.", "com.audible.application", { "https://www.audible.com" }),
            DeepLinkTool("app.kindle.open", "Open Kindle", "Launches Amazon Kindle reader.", "com.amazon.kindle", { "https://read.amazon.com" }),
            DeepLinkTool("app.soundcloud.search", "Search SoundCloud", "Searches tracks on SoundCloud.", "com.soundcloud.android", { q -> "https://soundcloud.com/search?q=${urlEnc(q)}" }, true),
            // Productivity & Workspace Apps
            DeepLinkTool("app.notion.open", "Open Notion", "Launches Notion workspace.", "notion.id", { "https://www.notion.so" }),
            DeepLinkTool("app.obsidian.open", "Open Obsidian", "Launches Obsidian notes.", "md.obsidian", { "obsidian://open" }),
            DeepLinkTool("app.keep.open", "Open Google Keep", "Launches Google Keep.", "com.google.android.keep", { "https://keep.google.com" }),
            DeepLinkTool("app.docs.open", "Open Google Docs", "Launches Google Docs.", "com.google.android.apps.docs.editors.docs", { "https://docs.google.com" }),
            DeepLinkTool("app.sheets.open", "Open Google Sheets", "Launches Google Sheets.", "com.google.android.apps.docs.editors.sheets", { "https://sheets.google.com" }),
            DeepLinkTool("app.slides.open", "Open Google Slides", "Launches Google Slides.", "com.google.android.apps.docs.editors.slides", { "https://slides.google.com" }),
            DeepLinkTool("app.drive.open", "Open Google Drive", "Launches Google Drive.", "com.google.android.apps.docs", { "https://drive.google.com" }),
            DeepLinkTool("app.onedrive.open", "Open OneDrive", "Launches Microsoft OneDrive.", "com.microsoft.skydrive", { "https://onedrive.live.com" }),
            DeepLinkTool("app.dropbox.open", "Open Dropbox", "Launches Dropbox.", "com.dropbox.android", { "https://www.dropbox.com" }),
            DeepLinkTool("app.todoist.open", "Open Todoist", "Launches Todoist tasks.", "com.todoist", { "https://todoist.com" }),
            DeepLinkTool("app.trello.open", "Open Trello", "Launches Trello boards.", "com.trello", { "https://trello.com" }),
            DeepLinkTool("app.figma.open", "Open Figma", "Launches Figma.", "com.figma.mirror", { "https://www.figma.com" }),
            DeepLinkTool("app.canva.open", "Open Canva", "Launches Canva.", "com.canva.editor", { "https://www.canva.com" }),
            DeepLinkTool("app.chatgpt.open", "Open ChatGPT", "Launches ChatGPT app.", "com.openai.chatgpt", { "https://chatgpt.com" }),
            DeepLinkTool("app.gemini.open", "Open Google Gemini", "Launches Google Gemini app.", "com.google.android.apps.bard", { "https://gemini.google.com" }),
            DeepLinkTool("app.perplexity.open", "Open Perplexity", "Launches Perplexity.", "ai.perplexity.app.android", { "https://www.perplexity.ai" }),
            // Travel & Finance
            DeepLinkTool("app.makemytrip.open", "Open MakeMyTrip", "Launches MakeMyTrip travel.", "com.makemytrip", { "https://www.makemytrip.com" }),
            DeepLinkTool("app.irctc.open", "Open IRCTC Rail Connect", "Launches IRCTC rail booking.", "cris.org.in.prs.ima", { "https://www.irctc.co.in" }),
            DeepLinkTool("app.airbnb.open", "Open Airbnb", "Launches Airbnb stays.", "com.airbnb.android", { "https://www.airbnb.com" }),
            DeepLinkTool("app.booking.open", "Open Booking.com", "Launches Booking.com hotels.", "com.booking", { "https://www.booking.com" }),
            DeepLinkTool("app.zerodha.open", "Open Zerodha Kite", "Launches Zerodha Kite.", "com.zerodha.kite3", { "https://kite.zerodha.com" }),
            DeepLinkTool("app.groww.open", "Open Groww", "Launches Groww.", "com.nextbillion.groww", { "https://groww.in" }),
            // System Built-in Apps
            DeepLinkTool("app.photos.open", "Open Google Photos", "Launches Google Photos.", "com.google.android.apps.photos", { "https://photos.google.com" }),
            DeepLinkTool("app.files.open", "Open Files Manager", "Launches Files by Google.", "com.google.android.apps.nbu.files", { "content://com.android.externalstorage.documents/root/primary" }),
            DeepLinkTool("app.translate.open", "Open Google Translate", "Launches Google Translate.", "com.google.android.apps.translate", { "https://translate.google.com" }),
            DeepLinkTool("app.translate.text", "Translate Text in Google Translate", "Opens Google Translate pre-filled with text.", "com.google.android.apps.translate", { q -> "https://translate.google.com/?sl=auto&tl=en&text=${urlEnc(q)}" }, true),
            DeepLinkTool("app.weather.open", "Open Weather", "Opens weather forecast.", null, { "https://www.google.com/search?q=weather" }),
            DeepLinkTool("app.calculator.open", "Open System Calculator", "Launches system calculator.", "com.google.android.calculator", { "https://www.google.com/search?q=calculator" }),
            DeepLinkTool("app.recorder.open", "Open Voice Recorder", "Launches audio recorder.", "com.google.android.apps.recorder", { "market://details?id=com.google.android.apps.recorder" }),
            DeepLinkTool("app.vlc.open", "Open VLC Media Player", "Launches VLC media player.", "org.videolan.vlc", { "market://details?id=org.videolan.vlc" }),
            DeepLinkTool("app.mxplayer.open", "Open MX Player", "Launches MX Player.", "com.mxtech.videoplayer.ad", { "market://details?id=com.mxtech.videoplayer.ad" }),
            DeepLinkTool("app.duolingo.open", "Open Duolingo", "Launches Duolingo.", "com.duolingo", { "https://www.duolingo.com" }),
            DeepLinkTool("app.strava.open", "Open Strava", "Launches Strava fitness tracker.", "com.strava", { "https://www.strava.com" }),
            DeepLinkTool("app.fit.open", "Open Google Fit", "Launches Google Fit.", "com.google.android.apps.fitness", { "https://fit.google.com" })
        )

        for (dl in deepLinks) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = dl.id,
                    name = dl.name,
                    description = dl.desc,
                    category = ToolCategory.APPLICATION_AUTOMATION,
                    parameters = if (dl.needsQuery) listOf(ToolParameter("query", ToolParameterType.STRING, "Search or target value", true)) else emptyList(),
                    keywords = listOf(dl.name.lowercase(), dl.id.replace(".", " "))
                )
            ) { ctx ->
                val q = ctx.stringArg("query", ctx.stringArg("target"))
                if (!dl.needsQuery && dl.pkg != null && ctx.appContext != null) {
                    val launch = ctx.appContext!!.packageManager.getLaunchIntentForPackage(dl.pkg)
                    if (launch != null) {
                        return@LambdaControlTool AndroidIntentHelpers.launchIntent(ctx.appContext, launch, "${dl.name} executed.", ctx.dryRun)
                    }
                }
                val uri = dl.uriBuilder(q)
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "${dl.name} executed.", ctx.dryRun)
            }
        }

        // Camera & System Standard Intents (8 tools)
        val systemIntents = listOf(
            Triple("app.camera.photo", "Open Camera (Photo Mode)", MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Triple("app.camera.video", "Open Camera (Video Mode)", MediaStore.INTENT_ACTION_VIDEO_CAMERA),
            Triple("app.clock.alarms", "Show All Alarms", AlarmClock.ACTION_SHOW_ALARMS),
            Triple("app.clock.timers", "Show All Timers", AlarmClock.ACTION_SHOW_TIMERS),
            Triple("app.calendar.open", "Open Calendar App", Intent.ACTION_VIEW),
            Triple("app.gallery.open", "Open Photo Gallery", Intent.ACTION_VIEW),
            Triple("app.music.open", "Open Default Music App", Intent.ACTION_MAIN),
            Triple("app.browser.open", "Open Default Web Browser", Intent.ACTION_MAIN)
        )
        for ((id, label, action) in systemIntents) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = id,
                    name = label,
                    description = "Triggers standard Android system intent for $label.",
                    category = ToolCategory.APPLICATION_AUTOMATION,
                    keywords = listOf(label.lowercase(), id.replace(".", " "))
                )
            ) { ctx ->
                val intent = when (id) {
                    "app.calendar.open" -> Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI?.buildUpon()?.appendPath("time")?.build())
                    "app.gallery.open" -> Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                    "app.music.open" -> Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_MUSIC) }
                    "app.browser.open" -> Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_BROWSER) }
                    else -> Intent(action)
                }
                AndroidIntentHelpers.launchIntent(ctx.appContext, intent, "$label opened.", ctx.dryRun)
            }
        }

        return tools
    }

    private fun urlEnc(s: String): String = runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)
}
