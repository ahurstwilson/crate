"""Builds TESTING.md and the PDF checklist from testing_data.py.
Usage: python3 -I make_testing.py <data dir> <out md> <out pdf>"""
import sys, importlib.util
from xml.sax.saxutils import escape

data_dir, out_md, out_pdf = sys.argv[1:4]
spec = importlib.util.spec_from_file_location("testing_data", f"{data_dir}/testing_data.py")
D = importlib.util.module_from_spec(spec); spec.loader.exec_module(D)

# ---------------------------------------------------------------- markdown
md = [f"# Crate test checklist", "",
      f"Every test round in one place, with what a pass looks like. Made {D.DATE} for {D.VERSION}. "
      "The PDF version is `docs/Crate test checklist.pdf` (rebuilt from the same list). "
      "Keep this up to date: when a round is done, change its status; when something is built, add its round.", ""]
md += ["## How to use it", ""] + [f"- {x}" for x in D.INTRO] + [""]
md += ["## All rounds", "", "| Round | What | Needs | Time | Status |", "|---|---|---|---|---|"]
for r in D.ROUNDS:
    md.append(f"| {r[0]} | {r[1]} | {r[3]} | {r[4]} | {r[5]} |")
md.append("")
for sid, sname, sdesc in D.SECTIONS:
    md += [f"## {sid}. {sname}", "", sdesc, ""]
    for rid, title, sec, needs, mins, status, there, steps in D.ROUNDS:
        if sec != sid: continue
        md += [f"### {rid}. {title}", "", f"**Needs:** {needs} · **Time:** about {mins} · **Status:** {status}", "",
               f"**Getting there:** {there}", "", "| # | What to do | What should happen |", "|---|---|---|"]
        for i, (do, exp) in enumerate(steps, 1):
            md.append(f"| {i} | {do.replace('|', '/')} | {exp.replace('|', '/')} |")
        md.append("")
md += ["## Other things to remember", ""] + [f"- {x}" for x in D.STILL_OPEN] + [""]
open(out_md, "w").write("\n".join(md))

# ---------------------------------------------------------------- PDF
from reportlab.lib.pagesizes import A4
from reportlab.lib.units import mm
from reportlab.lib import colors
from reportlab.lib.styles import ParagraphStyle
from reportlab.platypus import (BaseDocTemplate, PageTemplate, Frame, Paragraph, Spacer, Table, TableStyle,
                                PageBreak, KeepTogether, CondPageBreak)
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont

pdfmetrics.registerFont(TTFont("Sans", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"))
pdfmetrics.registerFont(TTFont("Sans-Bold", "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"))
from reportlab.lib.fonts import addMapping
addMapping("Sans", 0, 0, "Sans"); addMapping("Sans", 1, 0, "Sans-Bold")

INK = colors.HexColor("#1c1b19"); SOFT = colors.HexColor("#5b5851"); LINE = colors.HexColor("#c9c4b9")
RED = colors.HexColor("#e5432d"); TINT = colors.HexColor("#f2f0eb"); HEAD = colors.HexColor("#e4e1da")

def st(name, size, lead=None, bold=False, color=INK, **kw):
    return ParagraphStyle(name, fontName="Sans-Bold" if bold else "Sans", fontSize=size, leading=lead or size * 1.3, textColor=color, **kw)

TITLE = st("t", 26, 30, True); SUB = st("s", 11, 15, color=SOFT)
H1 = st("h1", 17, 21, True, spaceBefore=4, spaceAfter=4); H2 = st("h2", 13, 16, True, spaceAfter=2)
BODY = st("b", 9.5, 13); SMALL = st("sm", 8.2, 10.6); SMALLB = st("smb", 8.2, 10.6, True)
META = st("m", 8.5, 11.5, color=SOFT); CELL = st("c", 8.2, 10.5); CELLH = st("ch", 8, 10, True, color=SOFT)

def P(t, s=BODY): return Paragraph(escape(t), s)

W, H = A4
M = 15 * mm
def footer(c, doc):
    c.saveState()
    c.setFont("Sans", 7.5); c.setFillColor(SOFT)
    c.drawString(M, 9 * mm, f"Crate test checklist · {D.VERSION} · {D.DATE}")
    c.drawRightString(W - M, 9 * mm, f"Page {doc.page}")
    c.setFillColor(RED); c.rect(M, H - 9 * mm, 18 * mm, 1.6 * mm, stroke=0, fill=1)
    c.restoreState()

doc = BaseDocTemplate(out_pdf, pagesize=A4, leftMargin=M, rightMargin=M, topMargin=14 * mm, bottomMargin=15 * mm,
                      title="Crate test checklist", author="Crate", subject=f"Test rounds for {D.VERSION}")
doc.addPageTemplates([PageTemplate(id="p", frames=[Frame(M, 15 * mm, W - 2 * M, H - 29 * mm, id="f")], onPage=footer)])
usable = W - 2 * M

story = [Spacer(1, 6 * mm), P("Crate test checklist", TITLE), Spacer(1, 2 * mm),
         P(f"Every test round, with what a pass looks like · {D.VERSION} · {D.DATE}", SUB), Spacer(1, 7 * mm),
         P("How to use it", H2)]
for x in D.INTRO:
    story.append(Paragraph("•&nbsp;&nbsp;" + escape(x), ParagraphStyle("bl", parent=BODY, leftIndent=10, firstLineIndent=-8, spaceAfter=3)))
story += [Spacer(1, 5 * mm), P("All rounds", H2), Spacer(1, 1 * mm)]

rows = [[P(h, CELLH) for h in ["Round", "What", "Needs", "Time", "Status now", "Done"]]]
for sid, sname, _ in D.SECTIONS:
    rows.append([Paragraph(f"<b>{sid}. {escape(sname)}</b>", SMALL), "", "", "", "", ""])
    for r in D.ROUNDS:
        if r[2] != sid: continue
        rows.append([P(r[0], SMALLB), P(r[1], SMALL), P(r[3], SMALL), P(r[4], SMALL), P(r[5], SMALL), P("☐", st("bx", 13))])
t = Table(rows, colWidths=[15 * mm, 44 * mm, 44 * mm, 15 * mm, 49 * mm, usable - 167 * mm], repeatRows=1)
ts = [("VALIGN", (0, 0), (-1, -1), "TOP"), ("LINEBELOW", (0, 0), (-1, -1), 0.4, LINE),
      ("BACKGROUND", (0, 0), (-1, 0), HEAD), ("TOPPADDING", (0, 0), (-1, -1), 3), ("BOTTOMPADDING", (0, 0), (-1, -1), 3)]
for i, row in enumerate(rows):
    if i and row[1] == "":
        ts += [("SPAN", (0, i), (-1, i)), ("BACKGROUND", (0, i), (-1, i), TINT)]
t.setStyle(TableStyle(ts)); story.append(t)

BOX = st("box", 8.2, 13)
for sid, sname, sdesc in D.SECTIONS:
    story += [PageBreak(), P(f"{sid}. {sname}", H1), P(sdesc, META), Spacer(1, 3 * mm)]
    first = True
    for rid, title, sec, needs, mins, status, there, steps in D.ROUNDS:
        if sec != sid: continue
        if not first: story.append(CondPageBreak(70 * mm))
        first = False
        head = [P(f"{rid}. {title}", H2),
                Paragraph(f"<b>Needs:</b> {escape(needs)} &nbsp;·&nbsp; <b>Time:</b> about {escape(mins)}", META),
                Paragraph(f"<b>Status now:</b> {escape(status)}", META), Spacer(1, 2 * mm)]
        g = Table([[Paragraph(f"<b>Getting there:</b> {escape(there)}", SMALL)]], colWidths=[usable])
        g.setStyle(TableStyle([("BACKGROUND", (0, 0), (-1, -1), TINT), ("BOX", (0, 0), (-1, -1), 0.4, LINE),
                               ("LEFTPADDING", (0, 0), (-1, -1), 6), ("TOPPADDING", (0, 0), (-1, -1), 5), ("BOTTOMPADDING", (0, 0), (-1, -1), 5)]))
        head += [g, Spacer(1, 2 * mm)]
        rows = [[P(h, CELLH) for h in ["#", "What to do", "What should happen", "Result", "Notes"]]]
        for i, (do, exp) in enumerate(steps, 1):
            rows.append([P(str(i), SMALLB), P(do, CELL), P(exp, CELL), Paragraph("☐ Pass<br/>☐ Fail<br/>☐ Skip", BOX), ""])
        tw = [8 * mm, 56 * mm, 58 * mm, 17 * mm, usable - 139 * mm]
        t = Table(rows, colWidths=tw, repeatRows=1)
        t.setStyle(TableStyle([("VALIGN", (0, 0), (-1, -1), "TOP"), ("GRID", (0, 0), (-1, -1), 0.4, LINE),
                               ("BACKGROUND", (0, 0), (-1, 0), HEAD), ("TOPPADDING", (0, 0), (-1, -1), 3), ("LEFTPADDING", (0, 0), (0, -1), 3), ("RIGHTPADDING", (0, 0), (0, -1), 1),
                               ("BOTTOMPADDING", (0, 0), (-1, -1), 4)]))
        story += [KeepTogether(head + [Table([[""]], colWidths=[usable], rowHeights=[0.1])]), t, Spacer(1, 7 * mm)]

story += [PageBreak(), P("Notes", H1), P("Anything confusing, wrong or missing, and ideas.", META), Spacer(1, 4 * mm)]
lines = Table([[""] for _ in range(26)], colWidths=[usable], rowHeights=[9 * mm] * 26)
lines.setStyle(TableStyle([("LINEBELOW", (0, 0), (-1, -1), 0.4, LINE)]))
story += [lines, Spacer(1, 6 * mm), P("Other things to remember", H2)]
for x in D.STILL_OPEN:
    story.append(Paragraph("•&nbsp;&nbsp;" + escape(x), ParagraphStyle("bl2", parent=BODY, leftIndent=10, firstLineIndent=-8, spaceAfter=3)))
doc.build(story)
print("ok")
