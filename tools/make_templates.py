"""Erzeugt die leeren Vorlagen fuer "Neu erstellen" (DOCX/XLSX).

Aufruf: python make_templates.py <zielordner>
Benoetigt: python-docx, openpyxl. Die PPTX-Vorlage stammt aus dem
OnlyOffice-Themenordner (sdkjs/slide/themes/src/01_blank.pptx).
"""
import sys
from pathlib import Path

from docx import Document
from docx.enum.text import WD_LINE_SPACING
from docx.oxml.ns import qn
from docx.shared import Cm, Pt
from openpyxl import Workbook

out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
out.mkdir(parents=True, exist_ok=True)

# --- Word: A4, deutsche Standardraender, Calibri 11 -----------------------
doc = Document()
for section in doc.sections:
    section.page_width = Cm(21.0)
    section.page_height = Cm(29.7)
    section.top_margin = Cm(2.5)
    section.bottom_margin = Cm(2.0)
    section.left_margin = Cm(2.5)
    section.right_margin = Cm(2.5)
    section.header_distance = Cm(1.25)
    section.footer_distance = Cm(1.25)

normal = doc.styles["Normal"]
normal.font.name = "Calibri"
normal.font.size = Pt(11)
rpr = normal.element.get_or_add_rPr()
fonts = rpr.find(qn("w:rFonts"))
if fonts is None:
    fonts = rpr.makeelement(qn("w:rFonts"), {})
    rpr.append(fonts)
for attr in ("w:ascii", "w:hAnsi", "w:cs", "w:eastAsia"):
    fonts.set(qn(attr), "Calibri")
lang = rpr.makeelement(qn("w:lang"), {qn("w:val"): "de-DE"})
rpr.append(lang)
pf = normal.paragraph_format
pf.space_after = Pt(8)
pf.line_spacing_rule = WD_LINE_SPACING.MULTIPLE
pf.line_spacing = 1.08
doc.core_properties.author = ""
doc.core_properties.title = ""
doc.core_properties.comments = ""
doc.save(out / "blank.docx")

# --- Excel: eine Tabelle "Tabelle1" ---------------------------------------
wb = Workbook()
wb.active.title = "Tabelle1"
wb.properties.creator = ""
wb.save(out / "blank.xlsx")
print("ok", sorted(p.name for p in out.iterdir()))
