#!/usr/bin/env python3
"""
CONTROL Local Wi-Fi OTA Update Server
Run this on your PC — whenever a new APK is built, your phone's CONTROL app
automatically detects the new build and shows an in-app "Update" banner!

Usage:
    python scripts/serve_ota.py
"""
import hashlib
import http.server
import json
import os
import socket
import socketserver
from pathlib import Path

PORT = 8787
PROJECT_ROOT = Path(__file__).resolve().parent.parent
APK_PATH = PROJECT_ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
VERSION_CODE = 4
VERSION_NAME = "1.3.0"
CHANGELOG = "Sentence-completion speech stitching (no mid-sentence cutoff) + OSIEN Agent-OS @e1/@e2 Accessibility Snapshot-Ref Observe-Act-Verify engine."


def get_lan_ip() -> str:
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


def apk_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


class ControlOtaHandler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/version.json"):
            if not APK_PATH.exists():
                self.send_error(404, "APK not built yet. Run ./gradlew :app:assembleDebug")
                return
            lan_ip = get_lan_ip()
            payload = {
                "versionCode": VERSION_CODE,
                "versionName": VERSION_NAME,
                "sha256": apk_sha256(APK_PATH),
                "sizeBytes": APK_PATH.stat().st_size,
                "apkUrl": f"http://{lan_ip}:{PORT}/app-debug.apk",
                "changelog": CHANGELOG,
            }
            data = json.dumps(payload, indent=2).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(data)
        elif self.path.startswith("/app-debug.apk"):
            if not APK_PATH.exists():
                self.send_error(404, "APK not found")
                return
            size = APK_PATH.stat().st_size
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.android.package-archive")
            self.send_header("Content-Length", str(size))
            self.send_header("Content-Disposition", 'attachment; filename="control-update.apk"')
            self.end_headers()
            with APK_PATH.open("rb") as f:
                while True:
                    chunk = f.read(65536)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
        else:
            self.send_error(404, "Use /version.json or /app-debug.apk")


if __name__ == "__main__":
    ip = get_lan_ip()
    print("=" * 60)
    print(f"CONTROL OTA Update Server running on http://{ip}:{PORT}")
    print(f"Manifest URL : http://{ip}:{PORT}/version.json")
    print(f"APK URL      : http://{ip}:{PORT}/app-debug.apk")
    print("=" * 60)
    socketserver.TCPServer.allow_reuse_address = True
    with socketserver.TCPServer(("0.0.0.0", PORT), ControlOtaHandler) as httpd:
        httpd.serve_forever()
