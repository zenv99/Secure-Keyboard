#!/usr/bin/env python3
"""Fail closed if source privacy declarations or backup exclusions regress."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ANDROID = "{http://schemas.android.com/apk/res/android}"
TOOLS = "{http://schemas.android.com/tools}"
REMOVED_ONLY = {
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
}
LEGACY_DOMAINS = {"root", "file", "database", "sharedpref", "external"}
MODERN_DOMAINS = LEGACY_DOMAINS | {
    "device_root", "device_file", "device_database", "device_sharedpref",
}

def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)

manifest_path = ROOT / "app/src/main/AndroidManifest.xml"
manifest = ET.parse(manifest_path).getroot()
app = manifest.find("application")
if app is None:
    fail("application element missing")
if app.get(ANDROID + "allowBackup") != "false":
    fail("android:allowBackup must be false")
if app.get(ANDROID + "fullBackupContent") != "@xml/backup_rules":
    fail("legacy fullBackupContent rules not attached")
if app.get(ANDROID + "dataExtractionRules") != "@xml/data_extraction_rules":
    fail("Android 12+ dataExtractionRules not attached")
for permission in manifest.findall("uses-permission"):
    name = permission.get(ANDROID + "name")
    removed = permission.get(TOOLS + "node") == "remove"
    if name == "android.permission.INTERNET":
        fail("INTERNET permission declared in source manifest")
    if name in REMOVED_ONLY and not removed:
        fail(f"{name} must not be requested")
    if removed and name not in REMOVED_ONLY:
        fail(f"tools:node=remove is only for location permissions, not {name}")

legacy_path = ROOT / "app/src/main/res/xml/backup_rules.xml"
legacy = ET.parse(legacy_path).getroot()
if legacy.tag != "full-backup-content":
    fail("unexpected legacy backup rules root")
legacy_excluded = {
    item.get("domain") for item in legacy.findall("exclude")
    if item.get("path") == "."
}
if not LEGACY_DOMAINS.issubset(legacy_excluded):
    fail(f"legacy backup exclusions incomplete: {sorted(LEGACY_DOMAINS - legacy_excluded)}")

modern_path = ROOT / "app/src/main/res/xml/data_extraction_rules.xml"
modern = ET.parse(modern_path).getroot()
if modern.tag != "data-extraction-rules":
    fail("unexpected data extraction rules root")
for section_name in ("cloud-backup", "device-transfer"):
    section = modern.find(section_name)
    if section is None:
        fail(f"{section_name} section missing")
    excluded = {
        item.get("domain") for item in section.findall("exclude")
        if item.get("path") == "."
    }
    if not MODERN_DOMAINS.issubset(excluded):
        fail(f"{section_name} exclusions incomplete: {sorted(MODERN_DOMAINS - excluded)}")

# Permissions that may appear in source manifests. Anything else fails the build.
# RECORD_AUDIO is used only while the dictation button is held (see AsrService).
# VIBRATE is optional keypress haptics. The default is off.
# Location must not be granted. A uses-permission with tools:node="remove" is how a
# library merge is stripped, and that is the only form allowed for those names.
ALLOWED_PERMISSIONS = {
    "android.permission.RECORD_AUDIO",
    "android.permission.VIBRATE",
}
# Exported components. A new exported component must be added here on purpose.
# Services must also carry an android:permission.
ALLOWED_EXPORTED = {
    "LatinIME": "android.permission.BIND_INPUT_METHOD",
    "helium314.keyboard.latin.LatinIME": "android.permission.BIND_INPUT_METHOD",
    ".spellcheck.AndroidSpellCheckerService": "android.permission.BIND_TEXT_SERVICE",
    "helium314.keyboard.latin.spellcheck.AndroidSpellCheckerService": "android.permission.BIND_TEXT_SERVICE",
    "helium314.keyboard.settings.SettingsActivity": None,  # launcher
    "helium314.keyboard.settings.SettingsActivity2": None,  # open a .dict the user picked
    ".spellcheck.SpellCheckerSettingsActivity": None,  # system spell-checker settings
    "helium314.keyboard.latin.spellcheck.SpellCheckerSettingsActivity": None,
    "SystemBroadcastReceiver": None,  # protected system broadcasts only
    "helium314.keyboard.latin.SystemBroadcastReceiver": None,
}

def local_name(value: str) -> str:
    return value or ""

manifests = [manifest_path, ROOT / "asr/src/main/AndroidManifest.xml"]
for path in manifests:
    if not path.is_file():
        continue
    tree = ET.parse(path).getroot()
    for permission in tree.findall("uses-permission"):
        name = permission.get(ANDROID + "name")
        removed = permission.get(TOOLS + "node") == "remove"
        if name == "android.permission.INTERNET":
            fail(f"INTERNET permission declared in {path}")
        if name in REMOVED_ONLY:
            if not removed:
                fail(f"{name} in {path} must not be requested")
            continue
        if removed:
            fail(f"tools:node=remove is only for location permissions, not {name} in {path}")
        if name not in ALLOWED_PERMISSIONS:
            fail(f"permission {name} in {path} is not on the allowlist")
    for tag in ("activity", "service", "receiver", "provider"):
        for element in tree.iter(tag):
            if element.get(ANDROID + "exported") != "true":
                continue
            name = element.get(ANDROID + "name")
            if name not in ALLOWED_EXPORTED:
                fail(f"exported {tag} {name} in {path} is not on the allowlist")
            required_permission = ALLOWED_EXPORTED[name]
            if required_permission and element.get(ANDROID + "permission") != required_permission:
                fail(f"exported {tag} {name} must require {required_permission}")

# The keyboard's own code must open no network connection. The Google Play build links the Play
# Billing library, which brings INTERNET for itself; this keeps the app and voice sources clean.
import re
NETWORK_APIS = re.compile(
    r"java\.net\.(URL|Socket|ServerSocket|DatagramSocket|HttpURLConnection|InetSocketAddress)\b"
    r"|javax\.net\.|\bHttpsURLConnection\b|\bHttpURLConnection\b|\bokhttp3?\b|\bretrofit2?\b"
    r"|\bandroid\.net\.http\b|\bopenConnection\s*\(|\bnew\s+(URL|Socket|DatagramSocket)\s*\("
)
for source_root in (ROOT / "app/src/main", ROOT / "asr/src/main"):
    for path in sorted(list(source_root.rglob("*.kt")) + list(source_root.rglob("*.java"))):
        text = path.read_text(encoding="utf-8", errors="replace")
        match = NETWORK_APIS.search(text)
        if match:
            fail(f"network API {match.group(0)} used in {path.relative_to(ROOT)}")

secret_suffixes = {".jks", ".keystore", ".p12", ".key"}
for path in ROOT.rglob("*"):
    if "third_party" in path.parts or "build" in path.parts or ".git" in path.parts:
        continue
    if path.suffix.lower() in secret_suffixes:
        fail(f"secret-looking file in the tree: {path.relative_to(ROOT)}")

print("PASS: source manifest declares no INTERNET permission and disables backup/device transfer")
print("PASS: permissions and exported components match the allowlist; no keystore is committed")
print("PASS: app and voice sources use no network API")
