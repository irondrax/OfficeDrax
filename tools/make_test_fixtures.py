"""Erzeugt Testdateien mit typischem Office-Inhalt für den Emulator-Test.

Aufruf: python make_test_fixtures.py <zielordner>   (python-docx, openpyxl, python-pptx)
"""
import sys
from pathlib import Path

from docx import Document
from docx.enum.text import WD_BREAK
from docx.shared import Cm, Pt, RGBColor
from openpyxl import Workbook
from openpyxl.styles import Font, PatternFill
from pptx import Presentation
from pptx.util import Inches, Pt as PPt

out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
out.mkdir(parents=True, exist_ok=True)

# --- Word ------------------------------------------------------------------
d = Document()
s = d.sections[0]
s.page_width, s.page_height = Cm(21), Cm(29.7)
s.header.paragraphs[0].text = "OfficeDrax – Kopfzeile"
s.footer.paragraphs[0].text = "Fußzeile · Seite"
d.styles["Normal"].font.name = "Calibri"
d.styles["Normal"].font.size = Pt(11)
d.add_heading("Quartalsbericht 3/2026", level=1)
p = d.add_paragraph("Dieser Absatz enthält ")
p.add_run("fett").bold = True
p.add_run(", ")
p.add_run("kursiv").italic = True
p.add_run(", ")
r = p.add_run("unterstrichen")
r.underline = True
p.add_run(" und ")
r = p.add_run("farbig")
r.font.color.rgb = RGBColor(0xC4, 0x3E, 0x1C)
p.add_run(". Umlaute: äöüÄÖÜß – „Anführungszeichen“ – 1.234,56 €.")
for item in ("Erster Punkt", "Zweiter Punkt", "Dritter Punkt"):
    d.add_paragraph(item, style="List Bullet")
t = d.add_table(rows=4, cols=3)
t.style = "Table Grid"
for i, row in enumerate([("Region", "Umsatz", "Anteil"), ("Nord", "120.000 €", "40 %"),
                         ("Süd", "90.000 €", "30 %"), ("West", "90.000 €", "30 %")]):
    for j, v in enumerate(row):
        t.cell(i, j).text = v
d.add_paragraph("Lorem ipsum dolor sit amet, consectetur adipiscing elit. " * 25)
d.add_paragraph().add_run().add_break(WD_BREAK.PAGE)
d.add_heading("Seite 2", level=2)
para = d.add_paragraph("Times New Roman: Sed ut perspiciatis unde omnis iste natus error. " * 8)
for run in para.runs:
    run.font.name = "Times New Roman"
para = d.add_paragraph("Arial: Nemo enim ipsam voluptatem quia voluptas sit aspernatur. " * 8)
for run in para.runs:
    run.font.name = "Arial"
d.save(out / "sample.docx")

# --- Excel -----------------------------------------------------------------
wb = Workbook()
ws = wb.active
ws.title = "Umsatz"
ws.append(["Monat", "Umsatz", "Kosten", "Gewinn", "Marge"])
for c in ws[1]:
    c.font = Font(bold=True, color="FFFFFF")
    c.fill = PatternFill("solid", fgColor="217346")
for i, m in enumerate(["Januar", "Februar", "März", "April", "Mai", "Juni"], start=2):
    ws.append([m, 10000 + i * 1500, 7000 + i * 800, f"=B{i}-C{i}", f"=D{i}/B{i}"])
    ws[f"E{i}"].number_format = "0.0%"
    for col in "BCD":
        ws[f"{col}{i}"].number_format = '#,##0.00 "€"'
ws.append(["Summe", "=SUM(B2:B7)", "=SUM(C2:C7)", "=SUM(D2:D7)", "=D8/B8"])
ws["E8"].number_format = "0.0%"
for c in ws[8]:
    c.font = Font(bold=True)
ws.column_dimensions["A"].width = 14
for col in "BCDE":
    ws.column_dimensions[col].width = 15
wb.create_sheet("Notizen")["A1"] = "Zweites Blatt"
wb.save(out / "sample.xlsx")

# --- PowerPoint --------------------------------------------------------------
prs = Presentation()
prs.slide_width, prs.slide_height = Inches(13.333), Inches(7.5)
s1 = prs.slides.add_slide(prs.slide_layouts[0])
s1.shapes.title.text = "OfficeDrax Testpräsentation"
s1.placeholders[1].text = "Folie 1 – Titel"
s2 = prs.slides.add_slide(prs.slide_layouts[1])
s2.shapes.title.text = "Agenda"
body = s2.placeholders[1].text_frame
body.text = "Ausgangslage"
for line in ("Ziele für 2027", "Budget & Zeitplan", "Nächste Schritte"):
    body.add_paragraph().text = line
s3 = prs.slides.add_slide(prs.slide_layouts[5])
s3.shapes.title.text = "Zahlen"
tbl = s3.shapes.add_table(3, 3, Inches(1), Inches(2), Inches(8), Inches(2)).table
for i, row in enumerate([("Q1", "Q2", "Q3"), ("10", "12", "15"), ("+5 %", "+20 %", "+25 %")]):
    for j, v in enumerate(row):
        tbl.cell(i, j).text = v
        tbl.cell(i, j).text_frame.paragraphs[0].runs[0].font.size = PPt(20)
prs.save(out / "sample.pptx")
print("ok", sorted(p.name for p in out.iterdir()))
