"""Erzeugt die Dateityp-Filter der EditorActivity im AndroidManifest.

Aufruf: python tools/make_intent_filters.py   (schreibt app/src/main/AndroidManifest.xml neu)

Zwei Wege, auf denen Android eine Datei OfficeDrax zuordnet:
  1. über den MIME-Typ, den die öffnende App mitschickt (inkl. veralteter Varianten),
  2. über die Dateiendung im Pfad, falls die App nur einen allgemeinen Typ
     (z. B. application/octet-stream) meldet.
"""
from pathlib import Path

MIMES = [
    # Word
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
    "application/vnd.ms-word.document.macroEnabled.12",
    "application/vnd.ms-word.template.macroEnabled.12",
    "application/msword",
    "application/vnd.ms-word",
    "application/vnd.oasis.opendocument.text",
    "application/rtf",
    "application/x-rtf",
    "text/rtf",
    "text/richtext",
    # Excel
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
    "application/vnd.ms-excel.sheet.macroEnabled.12",
    "application/vnd.ms-excel.template.macroEnabled.12",
    "application/vnd.ms-excel",
    "application/msexcel",
    "application/x-msexcel",
    "application/x-excel",
    "application/vnd.oasis.opendocument.spreadsheet",
    "text/csv",
    "text/comma-separated-values",
    "text/x-comma-separated-values",
    "text/x-csv",
    "application/csv",
    "application/x-csv",
    # PowerPoint
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
    "application/vnd.openxmlformats-officedocument.presentationml.template",
    "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
    "application/vnd.ms-powerpoint.slideshow.macroEnabled.12",
    "application/vnd.ms-powerpoint.template.macroEnabled.12",
    "application/vnd.ms-powerpoint",
    "application/mspowerpoint",
    "application/x-mspowerpoint",
    "application/vnd.oasis.opendocument.presentation",
    # PDF
    "application/pdf",
    "application/x-pdf",
    "application/acrobat",
    "text/pdf",
    # Apple Pages (nur Ansicht)
    "application/vnd.apple.pages",
    "application/x-iwork-pages-sffpages",
]

EXTENSIONS = [
    "docx", "docm", "dotx", "dotm", "doc", "odt", "rtf",
    "xlsx", "xlsm", "xltx", "xltm", "xls", "ods", "csv",
    "pptx", "pptm", "ppsx", "ppsm", "potx", "potm", "ppt", "odp",
    "pdf", "pages",
]

# Für den Standard-App-Dialog: Damit OfficeDrax sehen darf, welche App diese Typen gerade öffnet.
QUERY_MIMES = [
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/pdf",
]

I = "            "


def mime_filter(actions, with_scheme):
    lines = [f'{I[:-4]}<intent-filter android:label="@string/open_with_label">']
    lines += [f'{I}<action android:name="android.intent.action.{a}" />' for a in actions]
    lines.append(f'{I}<category android:name="android.intent.category.DEFAULT" />')
    if with_scheme:
        lines.append(f'{I}<data android:scheme="content" />')
    lines += [f'{I}<data android:mimeType="{m}" />' for m in MIMES]
    lines.append(f'{I[:-4]}</intent-filter>')
    return lines


def extension_filter():
    lines = [f'{I[:-4]}<!-- Allgemeiner Typ (z. B. application/octet-stream): Endung im Pfad entscheidet. -->']
    lines.append(f'{I[:-4]}<intent-filter android:label="@string/open_with_label">')
    lines.append(f'{I}<action android:name="android.intent.action.VIEW" />')
    lines.append(f'{I}<action android:name="android.intent.action.EDIT" />')
    lines.append(f'{I}<category android:name="android.intent.category.DEFAULT" />')
    lines.append(f'{I}<data android:scheme="content" />')
    lines.append(f'{I}<data android:host="*" />')
    lines.append(f'{I}<data android:mimeType="*/*" />')
    for ext in EXTENSIONS:
        for e in (ext, ext.upper()):
            # pathSuffix ab Android 12; pathPattern für ältere Versionen (mehrere Punkte im Pfad).
            lines.append(f'{I}<data android:pathSuffix=".{e}" />')
            for depth in range(4):
                pattern = ".*\\\\." * depth + ".*\\\\." + e
                lines.append(f'{I}<data android:pathPattern="{pattern}" />')
    lines.append(f'{I[:-4]}</intent-filter>')
    return lines


def queries():
    lines = ["    <queries>"]
    for m in QUERY_MIMES:
        lines += [
            "        <intent>",
            '            <action android:name="android.intent.action.VIEW" />',
            f'            <data android:scheme="content" android:mimeType="{m}" />',
            "        </intent>",
        ]
    lines.append("    </queries>")
    return lines


manifest = Path(__file__).resolve().parent.parent / "app/src/main/AndroidManifest.xml"
text = manifest.read_text(encoding="utf-8")

start = text.index('            android:windowSoftInputMode="adjustResize">') + len('            android:windowSoftInputMode="adjustResize">')
end = text.index("        </activity>", start)
filters = ["", *mime_filter(["VIEW", "EDIT"], True), "", *extension_filter(), "", *mime_filter(["SEND"], False), ""]
text = text[:start] + "\n" + "\n".join(filters) + "\n" + text[end:]

q_start = text.find("    <queries>")
if q_start >= 0:
    q_end = text.index("    </queries>", q_start) + len("    </queries>\n")
    text = text[:q_start].rstrip("\n") + "\n" + text[q_end:]
anchor = '    <uses-permission android:name="android.permission.INTERNET" />\n'
head, tail = text.split(anchor, 1)
text = head + anchor + "\n" + "\n".join(queries()) + "\n\n" + tail.lstrip("\n")

manifest.write_text(text, encoding="utf-8")
print("ok:", len(MIMES), "MIME-Typen,", len(EXTENSIONS), "Endungen")
