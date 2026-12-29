"""Static tripwire for the disposable prototype, not a substitute for device tests.

Run from any directory with Python 3. Update only when the approved scope changes.
"""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "android"
NS = "{http://schemas.android.com/apk/res/android}"
manifest = ET.parse(ANDROID / "app/src/main/AndroidManifest.xml").getroot()
TOOLS = "{http://schemas.android.com/tools}"
asked = manifest.findall("uses-permission")
permissions = {node.attrib[NS + "name"] for node in asked if node.attrib.get(TOOLS + "node") != "remove"}
assert permissions == {
    "android.permission.POST_NOTIFICATIONS", "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.USE_BIOMETRIC", "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
}, "Only the evening reminder, limit alerts, app lock and family sharing need permissions; SMS access is out of v1"
application = manifest.find("application")
assert application is not None
assert application.attrib[NS + "allowBackup"] == "false"
assert application.attrib[NS + "usesCleartextTraffic"] == "false"
services = {node.attrib[NS + "name"]: node.attrib.get(NS + "permission") for node in application.findall("service")}
assert services == {
    ".QuickAddTileService": "android.permission.BIND_QUICK_SETTINGS_TILE",
    ".ReminderJob": "android.permission.BIND_JOB_SERVICE",
    ".FamilySyncJob": "android.permission.BIND_JOB_SERVICE",
}, "Unreviewed service"
receivers = {node.attrib[NS + "name"]: node.attrib[NS + "exported"] for node in application.findall("receiver")}
assert receivers == {".QuickAddWidget": "false"}, "Unreviewed receiver"

backup = ET.parse(ANDROID / "app/src/main/res/xml/data_extraction_rules.xml").getroot()
required_domains = {"root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref"}
for section in ("cloud-backup", "device-transfer"):
    exclusions = {(node.attrib["domain"], node.attrib["path"]) for node in backup.findall(f"{section}/exclude")}
    assert all((domain, ".") in exclusions for domain in required_domains), f"Incomplete exclusions: {section}"

# Deliberately conservative source tripwire: no alert reads, raw-data logging, or networking outside one class.
for path in ANDROID.glob("*/src/main/**/*.kt"):
    text = path.read_text(encoding="utf-8")
    # Backups go to a file the user picks. That one class may open it; it must not query any provider.
    if path.name == "BackupFiles.kt":
        text = re.sub(r"\bcontentResolver\.open(In|Out)putStream\(", "", text)
    # Family sharing goes through this one class, which only accepts protected addresses.
    if path.name == "Https.kt":
        assert "as? HttpsURLConnection ?: throw" in text, "Https.kt must refuse anything but HTTPS"
        text = text.replace("import java.net.URL\n", "").replace("URL(url).openConnection()", "")
    for forbidden in (
        r"contentResolver", r"ContentResolver", r"Telephony\.Sms", r"content://sms",
        r"BroadcastReceiver", r"NotificationListenerService", r"WorkManager",
        r"android\.util\.Log", r"\bprintln\s*\(", r"java\.net", r"okhttp", r"openConnection", r"\bSocket\b", r"WebView",
        r"\.fallbackToDestructiveMigration", r"\.allowMainThreadQueries",
    ):
        assert not re.search(forbidden, text), f"Forbidden prototype capability in {path}: {forbidden}"
print("Prototype static boundary checks passed (device validation still required).")
