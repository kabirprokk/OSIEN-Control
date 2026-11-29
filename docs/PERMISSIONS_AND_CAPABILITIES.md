# CONTROL Permissions, Security & Capability Matrix

## 1. Android Permission Model

CONTROL follows strict least-privilege and Android security boundaries. Permissions are never bypassed or silently elevated.

### Runtime Permissions
| Permission | Purpose | Graceful Fallback if Denied |
|---|---|---|
| `RECORD_AUDIO` | Voice commands after the user opens a Speak shortcut | Text command bar & quick actions remain available |
| `CALL_PHONE` | Direct phone call execution | Falls back to `ACTION_DIAL` (opens dialer pre-filled) |
| `READ_CONTACTS` | Resolves contact names (`"Rahul"`) for calls/WhatsApp/SMS | Accepts phone numbers or learned memory aliases |
| `READ_CALL_LOG` | Missed/recent call queries and redial | Reports permission required cleanly |
| `READ_CALENDAR` / `WRITE_CALENDAR` | Upcoming event queries & direct event creation | Falls back to `ACTION_INSERT` calendar intent |
| `CAMERA` | Rear LED flashlight torch control | Reports hardware/permission status |
| `ACCESS_FINE_LOCATION` | Local weather & nearby discovery | Uses default/explicit city coordinates |
| `POST_NOTIFICATIONS` | Optional persistent Speak shortcut & reminders | Main mic, floating orb, and assistant gesture remain available |
| `BLUETOOTH_CONNECT` | Lists paired Bluetooth devices | Opens system Bluetooth settings directly |
| `READ_MEDIA_*` | Queries MediaStore photos, screenshots, videos, audio | Scoped file operations remain available |

### Special System Permissions (User Explicitly Enables in Android Settings)
- `SYSTEM_ALERT_WINDOW`: Floating frosted-glass CONTROL orb overlay (`ControlOverlayService`)
- `WRITE_SETTINGS`: Direct screen brightness & screen timeout control
- `ACCESS_NOTIFICATION_POLICY` (DND Access): Silent, Vibrate, and Do Not Disturb focus profiles
- `BIND_NOTIFICATION_LISTENER_SERVICE`: Live notification context & inline `RemoteInput` quick reply
- `BIND_ACCESSIBILITY_SERVICE`: Screen Intelligence & user-authorized UI tapping/scrolling/typing

## 2. Security & Privacy Architecture (`SecurityEngine.kt`)
- **Android Keystore AES-256-GCM**: Encrypts sensitive personal memories and API credentials locally.
- **Untrusted Content Guard**: Sanitizes external text from websites, notifications, and messages to block embedded prompt-injection instructions.
- **Risk-Tiered Confirmation**: `LOW` / `MEDIUM` actions execute immediately; `HIGH` / `CRITICAL` actions (file deletion, memory wipe, uninstall) require explicit confirmation or biometric authorization.
- **Emergency Stop**: One-tap header `E-STOP` or voice command `"Emergency Stop"` immediately halts all automated execution.
- **Audit Trail**: Every tool invocation is logged locally with PII/OTP/card redaction.
