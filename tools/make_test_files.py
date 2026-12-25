"""Generates the test PDFs. Usage: python make_test_files.py <output folder> <test assets folder>
long.pdf and scan.pdf are slow to make, so existing copies are kept."""
import io
import math
import os
import random
import re
import shutil
import sys
from multiprocessing import Pool

import numpy as np
import pymupdf
from PIL import Image

LOREM = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore. "
A4 = dict(width=595, height=842)
NOT_IN_ASSETS = ("long.pdf", "scan.pdf")


def text_page(doc, title, seed):
    page = doc.new_page(**A4)
    page.insert_text((72, 72), title, fontsize=16, fontname="hebo")
    words = LOREM.split()
    random.Random(seed).shuffle(words)
    page.insert_textbox((72, 100, 523, 780), " ".join(words * 28), fontsize=11)
    return page


def scan_jpeg(n):
    """One page that looks like a scan: text, uneven light and sensor noise."""
    pix = text_page(pymupdf.open(), f"Scanned page {n}", n).get_pixmap(dpi=200)
    image = Image.frombytes("RGB", (pix.width, pix.height), pix.samples).resize((1654, 2339))
    pixels = np.asarray(image, dtype=np.float32) * 0.92
    noise = np.random.default_rng(n).normal(0, 3, pixels.shape[:2])[..., None]
    out = io.BytesIO()
    Image.fromarray(np.clip(pixels + noise, 0, 255).astype(np.uint8)).save(out, "JPEG", quality=80)
    return out.getvalue()


def scan(pages):
    with Pool(min(6, os.cpu_count() or 2)) as pool:
        jpegs = pool.map(scan_jpeg, range(1, pages + 1))
    doc = pymupdf.open()
    for jpeg in jpegs:
        doc.new_page(**A4).insert_image((0, 0, 595, 842), stream=jpeg)
    return doc


def stamped():
    """What scanning apps make: photos with a line of real text under them. On the last page the photo doesn't fill the page."""
    doc = scan(2)
    for page in doc:
        page.insert_text((440, 832), "Scanned with CamScanner", fontsize=11)
    page = doc.new_page(**A4)
    page.insert_image((0, 210, 595, 632), stream=scan_jpeg(3), keep_proportion=False)
    page.insert_text((440, 832), "Scanned with CamScanner", fontsize=11)
    return doc


def simple():
    doc = pymupdf.open()
    page = doc.new_page(**A4)
    page.insert_text((72, 80), "Big Heading", fontsize=24, fontname="hebo")
    page.insert_textbox((72, 110, 523, 190), LOREM * 4, fontsize=11)
    text_page(doc, "Page two", 2)
    text_page(doc, "Page three", 3)
    return doc


def long():
    doc = pymupdf.open()
    for n in range(1, 501):
        text_page(doc, f"Page {n} of 500", n)
    return doc


def book():
    """Contents list, links and words that are awkward to search for."""
    doc = pymupdf.open()
    for n in range(1, 31):
        text_page(doc, f"Book page {n}", n)
    page = doc[0]
    for y, text in ((620, "Go to page 20"), (650, "Visit the website"), (680, "Go to a missing page")):
        page.draw_rect((70, y - 16, 300, y + 6), color=None, fill=(1, 1, 1))
        page.insert_text((72, y), text, fontsize=14, color=(0, 0, 0.8))
    goto = lambda y, target: page.insert_link(
        {"kind": pymupdf.LINK_GOTO, "from": pymupdf.Rect(72, y - 14, 250, y + 4), "page": target, "to": pymupdf.Point(0, 300)})
    goto(620, 19)
    page.insert_link({"kind": pymupdf.LINK_URI, "from": pymupdf.Rect(72, 636, 250, 654), "uri": "https://example.com/a"})
    goto(680, 1)
    broken = doc.reload_page(page).get_links()[-1]["xref"]
    doc.xref_set_key(broken, "A", "null")
    doc.xref_set_key(broken, "Dest", "[98 /XYZ 0 500 0]")

    page = doc[4]
    page.draw_rect((60, 90, 530, 400), color=None, fill=(1, 1, 1))
    page.insert_text((72, 120), "This was truly remark-", fontsize=14)
    page.insert_text((72, 138), "able, said the owner of the caf\u00e9.", fontsize=14)

    doc.set_toc([[1, "Chapter one", 1], [2, "Part A", 3], [2, "Part B", 5], [1, "Chapter two", 12], [2, "Part C", 20], [1, "Missing chapter", 2]])
    missing = doc.get_toc(simple=False)[-1][3]["xref"]
    doc.xref_set_key(missing, "A", "null")
    doc.xref_set_key(missing, "Dest", "[98 /XYZ 0 500 0]")
    return doc


def many_contents():
    doc = pymupdf.open()
    for n in range(12):
        text_page(doc, f"Page {n + 1}", n)
    doc.set_toc([[1, f"Entry {n}", n % 12 + 1] for n in range(1200)])
    return doc


def turned():
    """TARGET and a link on pages that are normal, rotated, cropped and landscape. Page 1 links to page 4, the rest to page 1."""
    doc = pymupdf.open()
    for kind in ("normal", "rotated", "cropped", "landscape"):
        page = doc.new_page(width=842, height=595) if kind == "landscape" else doc.new_page(**A4)
        page.insert_text((200, 300), "Here is TARGET for you", fontsize=18)
        page.insert_text((200, 400), "Linked words", fontsize=18)
    for page in doc:
        target = 3 if page.number == 0 else 0
        page.insert_link({"kind": pymupdf.LINK_GOTO, "from": pymupdf.Rect(195, 380, 320, 408), "page": target, "to": pymupdf.Point(0, 0)})
    doc[1].set_rotation(90)
    doc[2].set_cropbox(pymupdf.Rect(100, 150, 500, 700))
    return doc


def columns():
    doc = pymupdf.open()
    page = doc.new_page(**A4)
    page.insert_text((60, 60), "Two columns", fontsize=16, fontname="hebo")
    for left in (60, 310):
        page.insert_textbox((left, 90, left + 225, 780), LOREM * 14, fontsize=10)
    return doc


def article():
    """40 pages in two columns, for text mode. Paragraphs are numbered from 1 and go on in the next column and on the next page."""
    dice = random.Random(7)
    words = LOREM.lower().replace(",", "").replace(".", "").split()
    lines = []
    number = 0
    while len(lines) < 40 * 2 * 55:
        number += 1
        text = f"Paragraph {number} begins " + " ".join(dice.choice(words) for _ in range(dice.randint(30, 160))) + "."
        line = "   "
        for word in text.split():
            if pymupdf.get_text_length(line + " " + word, fontsize=10) > 225:
                lines.append(line)
                line = word
            else:
                line = f"{line} {word}" if line.strip() else line + word
        lines.append(line)
    doc = pymupdf.open()
    for n in range(40):
        page = doc.new_page(**A4)
        page.insert_text((60, 40), "An article to read", fontsize=9)
        page.insert_text((520, 40), str(n + 1), fontsize=9)
        for column, left in enumerate((60, 310)):
            for row, line in enumerate(lines[(2 * n + column) * 55:][:55]):
                space = len(line) - len(line.lstrip())
                page.insert_text((left + space * 4, 90 + row * 12.5), line.lstrip(), fontsize=10)
        if n == 24:
            page.insert_text((60, 90 + 55 * 12.5), "Here is the needle in the haystack", fontsize=10)
    doc.set_toc([[1, "Beginning", 1], [1, "Middle", 20]])
    return doc


def aloud():
    """3 pages with numbered sentences, for reading aloud. Paragraphs have 6 sentences and go on on the next page, some in the middle of a sentence."""
    words = "one two three four five six seven eight nine ten".split()
    text = [" ".join(f"Sentence {n} says {' '.join(words[:3 + n % 7])} and ends here." for n in range(at, at + 6)) for at in range(1, 200, 6)]
    lines = []
    for paragraph in text:
        line = ""
        for word in paragraph.split():
            if pymupdf.get_text_length(f"{line} {word}", fontsize=13) > 475:
                lines.append(line)
                line = word
            else:
                line = f"{line} {word}".strip()
        lines += [line, ""]
    doc = pymupdf.open()
    for n in range(3):
        page = doc.new_page(**A4)
        for row, line in enumerate(lines[n * 40:n * 40 + 40]):
            page.insert_text((60, 80 + row * 18), line, fontsize=13)
    return doc


def arabic():
    doc = pymupdf.open()
    doc.new_page(**A4).insert_htmlbox((72, 72, 523, 300), '<p dir="rtl" style="font-size:24pt">\u0645\u0631\u062d\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645</p>')
    doc = pymupdf.open("pdf", doc.tobytes())
    for xref in range(1, doc.xref_length()):  # the built-in font has no code for the letter lam; Word's fonts do
        codes = doc.xref_stream(xref) if doc.xref_is_stream(xref) else b""
        if b"<064b>" in codes:
            doc.update_stream(xref, codes.replace(b"endcmap", b"1 beginbfchar\n<01c4> <fedf>\nendbfchar\nendcmap"))
    return doc


def ligatures():
    """As arabic.pdf, but written from left to right as Word does, and with shapes that stand for several letters, as in fonts
    for Urdu. Letters of theirs are in the same spot as the same letter beside them, which MuPDF can take for one drawn twice:
    the last one of "hah jeem reh" and "meem lam", and the first one of "lam noon". The first word is underlined."""
    doc = pymupdf.open("pdf", arabic().tobytes())
    shapes = {b"008c": b"062d062cfeae", b"01e6": b"fee1fedf", b"01c4": b"fedf0646"}
    for xref in range(1, doc.xref_length()):
        codes = doc.xref_stream(xref) if doc.xref_is_stream(xref) else b""
        if b"begincmap" in codes:
            if b"<fedf>" not in codes:
                continue
            for shape, letters in shapes.items():
                codes = codes.replace(b"<" + shape + b"> <", b"<0000> <").replace(b"endcmap", b"1 beginbfchar\n<%s> <%s>\nendbfchar\nendcmap" % (shape, letters), 1)
            doc.update_stream(xref, codes)
        elif b"/F0" in codes:
            first, second = [re.findall(rb"<\w{4}>", part) for part in codes.split(b"/F1")]
            show = b"[" + b"".join(second[:0:-1]) + b"]TJ /F1 24 Tf [" + second[0] + b"]TJ /F0 24 Tf [" + b"".join(first[::-1]) + b"]TJ"
            doc.update_stream(xref, b"q 1 0 0 -1 0 228 cm BT /F0 24 Tf 1 0 0 -1 250 45.6 Tm " + show + b" ET Q")
    doc[0].draw_line((380, 120), (430, 120), width=1)
    return doc


def form():
    doc = pymupdf.open()
    page = doc.new_page(**A4)
    page.insert_text((72, 100), "Name", fontsize=12)
    widget = pymupdf.Widget()
    widget.field_type = pymupdf.PDF_WIDGET_TYPE_TEXT
    widget.field_name = "name"
    widget.field_value = "Filled in"
    widget.rect = pymupdf.Rect(130, 85, 330, 108)
    page.add_widget(widget)
    return doc


def badpage():
    """Claims to have 4 pages, but page 4 doesn't exist."""
    doc = simple()
    doc.xref_set_key(int(doc.xref_get_key(doc.pdf_catalog(), "Pages")[1].split()[0]), "Count", "4")
    return doc


def heavy():
    """One page that takes a while to draw, for cancelling."""
    doc = pymupdf.open()
    page = doc.new_page(**A4)
    rng = random.Random(1)
    shape = page.new_shape()
    for _ in range(25_000):
        x, y, a = rng.uniform(50, 550), rng.uniform(50, 800), rng.uniform(0, 6.28)
        shape.draw_bezier((x, y), (x + 90 * math.cos(a), y), (x, y + 90 * math.sin(a)), (x + 60, y + 60))
        shape.finish(color=(rng.random(), rng.random(), rng.random()), width=3, stroke_opacity=0.5)
    shape.commit()
    return doc


def huge():
    doc = pymupdf.open()
    doc.new_page(width=14400, height=14400).insert_text((1000, 3000), "HUGE", fontsize=2000)
    return doc


def other_notes():
    """Notes as another app writes them, one of a type this app doesn't know."""
    doc = pymupdf.open()
    text_page(doc, "Notes from another app", 1)
    text_page(doc, "No notes", 2)
    page = doc[0]
    mark = page.add_highlight_annot(pymupdf.Rect(72, 104, 300, 118))
    mark.set_info(content="From another app")
    mark.update()
    page.add_text_annot((400, 60), "A sticky note")
    page.add_rect_annot((72, 300, 200, 360))
    return doc


def fields():
    """A form with a field of each kind that can be filled in, and one that can't."""
    doc = pymupdf.open()
    page = doc.new_page(**A4)
    page.insert_text((72, 60), "Form", fontsize=16)
    kinds = [
        ("name", pymupdf.PDF_WIDGET_TYPE_TEXT, dict(field_value="Filled in")),
        ("short", pymupdf.PDF_WIDGET_TYPE_TEXT, dict(text_maxlen=5)),
        ("fixed", pymupdf.PDF_WIDGET_TYPE_TEXT, dict(field_value="Fixed", field_flags=1)),
        ("agree", pymupdf.PDF_WIDGET_TYPE_CHECKBOX, dict(field_value=False)),
        ("country", pymupdf.PDF_WIDGET_TYPE_COMBOBOX, dict(choice_values=[["NO", "Norway"], ["ES", "Spain"]], field_value="NO")),
    ]
    for row, (name, kind, more) in enumerate(kinds):
        widget = pymupdf.Widget()
        widget.field_type, widget.field_name, widget.field_label = kind, name, name
        for key, value in more.items():
            setattr(widget, key, value)
        top = 85 + 40 * row
        widget.rect = pymupdf.Rect(130, top, 150 if name == "agree" else 330, top + 20)
        page.insert_text((72, top + 14), name, fontsize=12)
        page.add_widget(widget)
    linked_fields(doc)
    return doc


def linked_fields(doc):
    """A group of two choices, and one text field that shows on two pages."""
    form = doc.pdf_catalog()
    second = doc.new_page(**A4)
    second.insert_text((72, 60), "The same field again", fontsize=16)
    page = doc[0]

    def add(owner, rect, **more):
        widget = pymupdf.Widget()
        widget.field_type, widget.field_name, widget.rect = pymupdf.PDF_WIDGET_TYPE_TEXT, "x", pymupdf.Rect(rect)
        for key, value in more.items():
            setattr(widget, key, value)
        owner.add_widget(widget)
        return widget.xref

    def join(name, kids, entries):
        parent = doc.get_new_xref()
        doc.update_object(parent, f"<</T({name})/TU({name}){entries}/Kids[{' '.join(f'{kid} 0 R' for kid in kids)}]>>")
        for kid in kids:
            for key in ("T", "TU", "V", "Ff"):
                doc.xref_set_key(kid, key, "null")
            doc.xref_set_key(kid, "Parent", f"{parent} 0 R")
        kind, fields = doc.xref_get_key(form, "AcroForm/Fields")
        for kid in kids:
            fields = fields.replace(f"{kid} 0 R", "")
        doc.xref_set_key(form, "AcroForm/Fields", fields.rstrip("]") + f" {parent} 0 R]")

    twice = [add(page, (130, 285, 330, 305)), add(second, (130, 85, 330, 105))]
    join("twice", twice, "/FT/Tx")
    ticks = [add(page, (x, 325, x + 20, 345), field_type=pymupdf.PDF_WIDGET_TYPE_CHECKBOX, field_value=False) for x in (130, 180)]
    far = [add(second, (130, 125, 150, 145), field_type=pymupdf.PDF_WIDGET_TYPE_CHECKBOX, field_value=False)]
    for number, tick in enumerate(ticks + far):
        on = doc.xref_get_key(tick, "AP/N/Yes")[1]
        off = doc.xref_get_key(tick, "AP/N/Off")[1]
        doc.xref_set_key(tick, "AP", f"<</N<</choice{number} {on}/Off {off}>>>>")
        doc.xref_set_key(tick, "AS", "/Off")
    ticks += far
    join("one of", ticks, "/FT/Btn/Ff 49152/V/Off")  # radio buttons that can't be switched off


def pages():
    """Everything that can break when pages are moved or deleted. Each page has a word of its own: unicorn1, unicorn2 and so on."""
    doc = pymupdf.open()
    for n in range(1, 7):
        page = doc.new_page(**A4)
        page.insert_text((72, 80), f"unicorn{n}", fontsize=40)
    for y, target in ((200, 2), (300, 4)):
        doc[0].insert_text((72, y), f"Go to page {target + 1}", fontsize=14)
        doc[0].insert_link({"kind": pymupdf.LINK_GOTO, "from": pymupdf.Rect(72, y - 14, 250, y + 4), "page": target, "to": pymupdf.Point(0, 300)})
    doc[1].insert_link({"kind": pymupdf.LINK_URI, "from": pymupdf.Rect(72, 186, 250, 204), "uri": "https://example.com/a"})
    for n in (1, 2):  # notes on pages 2 and 3
        page = doc[n]
        note = page.add_highlight_annot(pymupdf.Rect(72, 50, 260, 90))
        note.set_info(content=f"note{n + 1}")
        note.update()
        page.add_text_annot((400, 60), f"sticky{n + 1}")
    for n in (3, 5):  # fields on pages 4 and 6
        widget = pymupdf.Widget()
        widget.field_type, widget.field_name, widget.field_value = pymupdf.PDF_WIDGET_TYPE_TEXT, f"field{n + 1}", f"value{n + 1}"
        widget.rect = pymupdf.Rect(130, 185, 330, 208)
        page = doc[n]
        page.add_widget(widget)
    kids = []
    for n in (3, 4):  # one field that shows on pages 4 and 5
        widget = pymupdf.Widget()
        widget.field_type, widget.field_name, widget.rect = pymupdf.PDF_WIDGET_TYPE_TEXT, f"part{n}", pymupdf.Rect(130, 285, 330, 308)
        page = doc[n]
        page.add_widget(widget)
        kids.append(widget.xref)
    parent, form = doc.get_new_xref(), doc.pdf_catalog()
    doc.update_object(parent, f"<</T(shared)/FT/Tx/V(sharedvalue)/Kids[{kids[0]} 0 R {kids[1]} 0 R]>>")
    fields = doc.xref_get_key(form, "AcroForm/Fields")[1]
    for kid in kids:
        for key in ("T", "FT", "V"):
            doc.xref_set_key(kid, key, "null")
        fields = fields.replace(doc.xref_get_key(kid, "Parent")[1], "")
        doc.xref_set_key(kid, "Parent", f"{parent} 0 R")
    doc.xref_set_key(form, "AcroForm/Fields", fields.rstrip("]") + f" {parent} 0 R]")
    first = [int(x) for x in fields.strip("[]").replace("0 R", "").split()]
    doc.xref_set_key(form, "AcroForm/CO", f"[{first[0]} 0 R {first[1]} 0 R {parent} 0 R]")
    doc.embfile_add("invoice.xml", b"<attached/>")
    doc.set_toc([[1, "One", 1], [2, "Two", 2], [1, "Four", 4], [1, "Six", 6]])
    doc[5].set_rotation(90)
    return doc


def signed():
    """Looks signed to a reader, but the signature isn't real."""
    doc = pymupdf.open()
    page = text_page(doc, "Signed page", 1)
    value, field = doc.get_new_xref(), doc.get_new_xref()
    doc.update_object(value, "<</Type/Sig/Filter/Adobe.PPKLite/SubFilter/adbe.pkcs7.detached/ByteRange[0 0 0 0]/Contents<00>>>")
    doc.update_object(field, f"<</Type/Annot/Subtype/Widget/FT/Sig/T(Signature)/Rect[72 72 200 120]/F 4/V {value} 0 R/P {page.xref} 0 R>>")
    doc.xref_set_key(page.xref, "Annots", f"[{field} 0 R]")
    doc.xref_set_key(doc.pdf_catalog(), "AcroForm", f"<</Fields[{field} 0 R]/SigFlags 3>>")
    return doc


def layout():
    """What is hard to turn into a Word file. Five pages with the same header and a page number."""
    doc = pymupdf.open()
    for n in range(1, 6):
        page = doc.new_page(**A4)
        page.insert_text((60, 40), "Layout test", fontsize=9)
        page.insert_text((290, 815), str(n), fontsize=9)

    page = doc[0]  # a wide title over two columns
    page.insert_text((60, 90), "A title that is so wide that it goes over both columns", fontsize=18, fontname="hebo")
    for left, first in ((60, "Left"), (310, "Right")):
        page.insert_textbox((left, 120, left + 225, 500), f"{first} column. " + LOREM * 6, fontsize=10, align=3)
    page.insert_textbox((60, 520, 535, 600), "Under the columns. " + LOREM * 3, fontsize=10)

    page = doc[1]  # tables
    page.insert_text((60, 80), "Without lines", fontsize=10)
    for row, words in enumerate((("Name", "Subject", "Mark"), ("Ann", "Maths", "8"), ("Bo", "Physics", "7"), ("Cy", "History", "9"))):
        for x, word in zip((60, 220, 400), words):
            page.insert_text((x, 110 + row * 18), word, fontsize=10)
    page.insert_text((60, 250), "With lines and joined cells", fontsize=10)
    page.draw_rect((60, 270, 480, 295), color=None, fill=(0.12, 0.3, 0.5))
    for y in (270, 295, 320, 345, 370):
        page.draw_line((60 if y != 345 else 200, y), (480, y))
    for x in (60, 200, 340, 480):
        page.draw_line((x, 270 if x in (60, 480) else 295), (x, 370))
    page.insert_text((66, 287), "One header over everything", fontsize=10, color=(1, 1, 1))
    for x, y, word in ((66, 312, "a1"), (206, 312, "b1"), (346, 312, "c1"), (66, 337, "two rows"), (206, 337, "b2"), (346, 337, "c2"), (206, 362, "b3"), (346, 362, "c3")):
        page.insert_text((x, y), word, fontsize=10)

    page = doc[2]  # a drawing with words in it, then a picture with text next to it
    page.insert_text((60, 80), "Before the chart", fontsize=10)
    page.draw_line((80, 110), (80, 250))
    page.draw_line((80, 250), (300, 250))
    for x, height, name in ((100, 60, "Mon"), (150, 90, "Tue"), (200, 40, "Wed")):
        page.draw_rect((x, 250 - height, x + 30, 250), color=None, fill=(0.2, 0.5, 0.5))
        page.insert_text((x + 4, 262), name, fontsize=8)
    page.draw_bezier((80, 200), (150, 100), (200, 240), (300, 130), color=(0.8, 0.3, 0.2), width=2)
    page.insert_text((60, 300), "After the chart", fontsize=10)
    photo = io.BytesIO()
    image = Image.new("RGB", (400, 200), (200, 30, 30))
    image.paste((30, 30, 200), (200, 0, 400, 200))
    image.save(photo, "PNG")
    page.insert_image((60, 330, 260, 430), stream=photo.getvalue())
    page.insert_textbox((280, 330, 535, 430), "Next to the picture. " + LOREM * 2, fontsize=10)

    page = doc[3]  # lines of text
    page.insert_text((60, 80), "This was truly remark-", fontsize=10)
    page.insert_text((60, 93), "able, and nobody expected it to happen on such a very cold winter morning in the north of", fontsize=10)
    page.insert_text((60, 106), "the country.", fontsize=10)
    page.insert_text((60, 140), "E = mc", fontsize=10)
    page.insert_text((93, 136), "2", fontsize=6)
    page.insert_text((99, 140), " and H", fontsize=10)
    page.insert_text((128, 142), "2", fontsize=6)
    page.insert_text((132, 140), "O", fontsize=10)
    for y, words in ((180, "\u2022 First"), (193, "\u2022 Second"), (219, "a) Letter"), (232, "b) Another")):
        writer = pymupdf.TextWriter(page.rect)
        writer.append((60, y), words, fontsize=10)
        writer.write_text(page)
    page.insert_text((60, 270), "Street 1", fontsize=10)
    page.insert_text((60, 283), "1234 Town", fontsize=10)
    page.insert_text((560, 500), "Sideways", fontsize=10, rotate=90)

    page = doc[4]
    page.insert_textbox((60, 70, 535, 200), "The last page. " + LOREM * 3, fontsize=10)
    page.add_freetext_annot((60, 300, 300, 330), "Typed onto the page", fontsize=12)
    return doc


def main(out, assets):
    path = lambda name: os.path.join(out, name)
    small = dict(garbage=4, deflate=True)
    if not os.path.exists(path("long.pdf")):
        long().save(path("long.pdf"), **small)
    if not os.path.exists(path("scan.pdf")):
        scan(200).save(path("scan.pdf"))

    scan(5).save(path("smallscan.pdf"))
    for make in (stamped, simple, book, many_contents, turned, columns, article, aloud, arabic, ligatures, form, badpage, heavy, huge, pages, layout):
        make().save(path(make.__name__ + ".pdf"), **({} if make is badpage else small))  # cleaning up would repair it
    simple().save(path("locked.pdf"), encryption=pymupdf.PDF_ENCRYPT_AES_256, user_pw="secret", owner_pw="secret")
    simple().save(path("nocopy.pdf"), encryption=pymupdf.PDF_ENCRYPT_AES_256, user_pw="", owner_pw="owner", permissions=pymupdf.PDF_PERM_PRINT)
    other_notes().save(path("othernotes.pdf"))
    signed().save(path("signed.pdf"))
    fields().save(path("fields.pdf"))
    shutil.copy(os.path.join(os.path.dirname(__file__), "report.pdf"), out)  # made with Word
    data = open(path("simple.pdf"), "rb").read()
    open(path("damaged.pdf"), "wb").write(data[:200])
    open(path("notpdf.pdf"), "wb").write(random.Random(1).randbytes(2048))

    for name in sorted(os.listdir(out)):
        if name not in NOT_IN_ASSETS:
            shutil.copy(path(name), assets)
        try:
            doc = pymupdf.open(path(name))
            info = "needs a password" if doc.needs_pass else f"{doc.page_count} pages"
        except Exception as e:
            info = f"can't be opened ({type(e).__name__})"
        print(f"{name}: {info}, {os.path.getsize(path(name)) / 1e6:.2f} MB")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
