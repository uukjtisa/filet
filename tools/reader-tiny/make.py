"""Writes app/src/main/assets/readers/filet-tiny.js: the smallest document of each Office kind.

A reader page that is made ready before it is needed opens one of these, so that the engine has read,
laid out and drawn something once and its fonts are loaded. Nobody ever sees them.

    python tools/reader-tiny/make.py
"""
import base64
import io
import pathlib
import zipfile

HEAD = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
O = "http://schemas.openxmlformats.org/"
REL = O + "officeDocument/2006/relationships"
TYPE = "application/vnd.openxmlformats-officedocument."


def pack(parts, main, kinds):
    types = "".join(f'<Override PartName="/{n}" ContentType="{TYPE}{t}+xml"/>' for n, t in kinds.items())
    files = {
        "[Content_Types].xml": f'<Types xmlns="{O}package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>{types}</Types>',
        "_rels/.rels": rels({"officeDocument": main}),
        **parts,
    }
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for name, text in files.items():
            z.writestr(zipfile.ZipInfo(name, (2020, 1, 1, 0, 0, 0)), HEAD + text, zipfile.ZIP_DEFLATED)
    return base64.b64encode(out.getvalue()).decode()


def rels(to):
    return f'<Relationships xmlns="{O}package/2006/relationships">' + "".join(f'<Relationship Id="rId{i}" Type="{REL}/{k.split("#")[0]}" Target="{t}"/>' for i, (k, t) in enumerate(to.items(), 1)) + "</Relationships>"


def word():
    def run(text, font, more=""):
        return f'<w:r><w:rPr><w:rFonts w:ascii="{font}" w:hAnsi="{font}"/>{more}<w:sz w:val="22"/></w:rPr><w:t xml:space="preserve">{text}</w:t></w:r>'
    said = "The rain barrels are filled first, and used first. "
    par = "<w:p>" + run(said * 2, "Calibri") + run(said, "Calibri", "<w:b/>") + run(said, "Cambria") + run(said, "Cambria", "<w:b/>") + "</w:p>"
    cell = "<w:tc><w:tcPr><w:tcW w:w=\"2000\" w:type=\"dxa\"/></w:tcPr><w:p>" + run("12", "Calibri") + "</w:p></w:tc>"
    table = '<w:tbl><w:tblPr><w:tblW w:w="4000" w:type="dxa"/></w:tblPr><w:tblGrid><w:gridCol w:w="2000"/><w:gridCol w:w="2000"/></w:tblGrid>' + ("<w:tr>" + cell * 2 + "</w:tr>") * 2 + "</w:tbl>"
    body = par * 3 + table + par + '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr>'
    return pack({"word/document.xml": f'<w:document xmlns:w="{O}wordprocessingml/2006/main"><w:body>{body}</w:body></w:document>'}, "word/document.xml", {"word/document.xml": "wordprocessingml.document.main"})


def sheet():
    m = f'xmlns="{O}spreadsheetml/2006/main" xmlns:r="{REL}"'
    rows = "".join(f'<row r="{r}"><c r="A{r}" t="inlineStr"><is><t>Beans</t></is></c><c r="B{r}" s="1"><v>{r * 1200.5}</v></c><c r="C{r}" s="2"><v>{46000 + r}</v></c></row>' for r in range(1, 9))
    return pack({
        "xl/workbook.xml": f'<workbook {m}><sheets><sheet name="A" sheetId="1" r:id="rId1"/></sheets></workbook>',
        "xl/_rels/workbook.xml.rels": rels({"worksheet": "worksheets/sheet1.xml", "styles": "styles.xml"}),
        "xl/worksheets/sheet1.xml": f"<worksheet {m}><sheetData>{rows}</sheetData></worksheet>",
        "xl/styles.xml": f'<styleSheet {m}><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="1"><fill><patternFill patternType="none"/></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="3"><xf/><xf numFmtId="4" fontId="1" applyNumberFormat="1" applyFont="1"/><xf numFmtId="14" applyNumberFormat="1"/></cellXfs></styleSheet>',
    }, "xl/workbook.xml", {"xl/workbook.xml": "spreadsheetml.sheet.main", "xl/worksheets/sheet1.xml": "spreadsheetml.worksheet", "xl/styles.xml": "spreadsheetml.styles"})


OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/assets/readers/filet-tiny.js"
OUT.write_text(
    "// The smallest document of each kind, opened once by a page that is made ready early. Written by tools/reader-tiny/make.py.\n"
    "const bytes = s => Uint8Array.from(atob(s), c => c.charCodeAt(0)).buffer\n"
    f"export const tinyWord = () => bytes('{word()}')\n"
    f"export const tinySheet = () => bytes('{sheet()}')\n", encoding="utf8", newline="\n")
print(OUT.name, OUT.stat().st_size)
