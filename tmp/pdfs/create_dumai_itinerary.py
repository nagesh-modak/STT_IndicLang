from pathlib import Path
from PIL import Image, ImageOps
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.pdfbase.pdfmetrics import stringWidth
from reportlab.pdfgen import canvas


ROOT = Path(__file__).resolve().parents[2]
IMG_DIR = ROOT / "tmp" / "pdfs" / "dumai_images"
OUT = ROOT / "output" / "pdf" / "dumai_overnight_itinerary_nov19-20_2026.pdf"
TMP = ROOT / "tmp" / "pdfs" / "prepared"
TMP.mkdir(parents=True, exist_ok=True)

W, H = A4
M = 42

NAVY = colors.HexColor("#102A43")
TEAL = colors.HexColor("#167D7F")
MINT = colors.HexColor("#DFF4EF")
GOLD = colors.HexColor("#F2B544")
CORAL = colors.HexColor("#E66A4E")
CREAM = colors.HexColor("#F7F4ED")
INK = colors.HexColor("#203040")
MID = colors.HexColor("#61717F")
LIGHT = colors.HexColor("#E6ECEF")
WHITE = colors.white


def prep_image(src: Path, name: str, size: tuple[int, int], focus=(0.5, 0.5)) -> Path:
    out = TMP / f"{name}.jpg"
    with Image.open(src) as im:
        im = im.convert("RGB")
        target_ratio = size[0] / size[1]
        ratio = im.width / im.height
        if ratio > target_ratio:
            new_w = int(im.height * target_ratio)
            left = int((im.width - new_w) * focus[0])
            im = im.crop((left, 0, left + new_w, im.height))
        else:
            new_h = int(im.width / target_ratio)
            top = int((im.height - new_h) * focus[1])
            im = im.crop((0, top, im.width, top + new_h))
        im = im.resize(size, Image.Resampling.LANCZOS)
        im.save(out, quality=91, optimize=True)
    return out


MOSQUE = prep_image(IMG_DIR / "mosque.webp", "mosque", (1400, 820), (0.5, 0.42))
PARK = prep_image(IMG_DIR / "park.jpg", "park", (700, 760), (0.5, 0.35))
MANGROVE = prep_image(IMG_DIR / "mangrove.webp", "mangrove", (920, 640), (0.5, 0.5))
BEACH = prep_image(IMG_DIR / "beach.jpg", "beach", (920, 640), (0.5, 0.5))


def rounded_image(c, path, x, y, w, h, radius=12):
    c.saveState()
    p = c.beginPath()
    p.roundRect(x, y, w, h, radius)
    c.clipPath(p, stroke=0, fill=0)
    c.drawImage(str(path), x, y, w, h, preserveAspectRatio=False, mask="auto")
    c.restoreState()


def wrap_lines(text, font, size, max_width):
    words = text.split()
    lines, line = [], ""
    for word in words:
        candidate = word if not line else f"{line} {word}"
        if stringWidth(candidate, font, size) <= max_width:
            line = candidate
        else:
            if line:
                lines.append(line)
            line = word
    if line:
        lines.append(line)
    return lines


def draw_wrapped(c, text, x, y, max_width, font="Helvetica", size=9.5,
                 color=INK, leading=13, max_lines=None):
    c.setFont(font, size)
    c.setFillColor(color)
    lines = wrap_lines(text, font, size, max_width)
    if max_lines:
        lines = lines[:max_lines]
    for line in lines:
        c.drawString(x, y, line)
        y -= leading
    return y


def footer(c, page, label="DUMAI / INDONESIA"):
    c.setStrokeColor(LIGHT)
    c.line(M, 28, W - M, 28)
    c.setFillColor(MID)
    c.setFont("Helvetica-Bold", 6.8)
    c.drawString(M, 16, label)
    c.setFont("Helvetica", 7)
    c.drawRightString(W - M, 16, f"NOV 19-20, 2026   |   {page}")


def header(c, kicker, title, subtitle=None):
    c.setFillColor(TEAL)
    c.setFont("Helvetica-Bold", 8)
    c.drawString(M, H - 52, kicker.upper())
    c.setFillColor(NAVY)
    c.setFont("Helvetica-Bold", 24)
    c.drawString(M, H - 82, title)
    if subtitle:
        c.setFillColor(MID)
        c.setFont("Helvetica", 9)
        c.drawString(M, H - 100, subtitle)


def timeline_item(c, y, time_text, title, desc, accent=TEAL, x=M, width=W - 2*M):
    c.setFillColor(accent)
    c.circle(x + 7, y - 4, 5, stroke=0, fill=1)
    c.setStrokeColor(LIGHT)
    c.setLineWidth(1.2)
    c.line(x + 7, y - 10, x + 7, y - 62)
    c.setFillColor(accent)
    c.setFont("Helvetica-Bold", 8.5)
    c.drawString(x + 23, y, time_text)
    c.setFillColor(NAVY)
    c.setFont("Helvetica-Bold", 11)
    c.drawString(x + 102, y, title)
    draw_wrapped(c, desc, x + 102, y - 16, width - 102, size=8.6, color=MID, leading=11.5, max_lines=3)


def info_pill(c, x, y, w, label, value, fill=MINT):
    c.setFillColor(fill)
    c.roundRect(x, y, w, 42, 10, stroke=0, fill=1)
    c.setFillColor(MID)
    c.setFont("Helvetica-Bold", 6.8)
    c.drawString(x + 12, y + 26, label.upper())
    c.setFillColor(NAVY)
    c.setFont("Helvetica-Bold", 9.5)
    c.drawString(x + 12, y + 11, value)


def photo_credit(c, text, x, y, width):
    c.setFillColor(colors.Color(1, 1, 1, alpha=0.92))
    c.roundRect(x, y, width, 15, 4, stroke=0, fill=1)
    c.setFillColor(NAVY)
    c.setFont("Helvetica", 5.8)
    c.drawString(x + 5, y + 5, text)


c = canvas.Canvas(str(OUT), pagesize=A4)
c.setTitle("Dumai Overnight Port Itinerary - November 19-20, 2026")
c.setAuthor("OpenAI Codex")

# PAGE 1 - COVER AND AT-A-GLANCE
c.setFillColor(CREAM)
c.rect(0, 0, W, H, stroke=0, fill=1)
rounded_image(c, MOSQUE, 0, H - 365, W, 365, 0)
c.setFillColor(colors.Color(0.04, 0.12, 0.18, alpha=0.35))
c.rect(0, H - 365, W, 365, stroke=0, fill=1)
c.setFillColor(WHITE)
c.setFont("Helvetica-Bold", 9)
c.drawString(M, H - 64, "PORT NIGHT + MORNING ESCAPE")
c.setFont("Helvetica-Bold", 34)
c.drawString(M, H - 108, "DUMAI")
c.setFont("Helvetica-Bold", 22)
c.drawString(M, H - 138, "Overnight itinerary")
c.setFillColor(GOLD)
c.roundRect(M, H - 186, 305, 30, 8, stroke=0, fill=1)
c.setFillColor(NAVY)
c.setFont("Helvetica-Bold", 11)
c.drawString(M + 14, H - 175, "NOV 19, 8:00 PM  -  NOV 20, 2:00 PM")
photo_credit(c, "Photo: Riau Pos / Masjid Agung Habiburrahman", M, H - 348, 196)

c.setFillColor(NAVY)
c.setFont("Helvetica-Bold", 18)
c.drawString(M, 440, "A compact taste of coastal Riau")
draw_wrapped(c,
    "A practical overnight plan pairing Dumai's illuminated city landmarks with an early coastal loop, local food and a conservative port-return buffer.",
    M, 418, W - 2*M, size=10.2, color=MID, leading=15)

gap = 10
pill_w = (W - 2*M - 2*gap) / 3
info_pill(c, M, 347, pill_w, "WINDOW", "18 hours")
info_pill(c, M + pill_w + gap, 347, pill_w, "BEST TRANSPORT", "Private driver")
info_pill(c, M + 2*(pill_w + gap), 347, pill_w, "PORT TARGET", "Back by 1:00 PM", colors.HexColor("#FFF0D5"))

c.setFillColor(WHITE)
c.roundRect(M, 146, W - 2*M, 174, 14, stroke=0, fill=1)
c.setFillColor(TEAL)
c.roundRect(M, 284, 118, 26, 8, stroke=0, fill=1)
c.setFillColor(WHITE)
c.setFont("Helvetica-Bold", 8)
c.drawString(M + 12, 294, "ROUTE AT A GLANCE")

stops = [
    ("19 NOV / NIGHT", "Dinner - city park - mosque by night - hotel"),
    ("20 NOV / EARLY", "Pantai Koneng - Islamic Center - Bandar Bakau"),
    ("20 NOV / NOON", "Local lunch - optional quick city stop - port"),
]
yy = 257
for idx, (a, b) in enumerate(stops, 1):
    c.setFillColor(GOLD if idx == 1 else TEAL)
    c.circle(M + 19, yy + 3, 10, stroke=0, fill=1)
    c.setFillColor(NAVY if idx == 1 else WHITE)
    c.setFont("Helvetica-Bold", 8)
    c.drawCentredString(M + 19, yy, str(idx))
    c.setFillColor(NAVY)
    c.setFont("Helvetica-Bold", 8)
    c.drawString(M + 42, yy + 7, a)
    c.setFillColor(MID)
    c.setFont("Helvetica", 9)
    c.drawString(M + 42, yy - 7, b)
    yy -= 45

c.setFillColor(colors.HexColor("#FFF0D5"))
c.roundRect(M, 67, W - 2*M, 58, 12, stroke=0, fill=1)
c.setFillColor(CORAL)
c.setFont("Helvetica-Bold", 8)
c.drawString(M + 14, 103, "IMPORTANT ASSUMPTION")
draw_wrapped(c,
    "This plan treats 2:00 PM as the end of your available window, not ship departure. If your all-aboard time is earlier, move the port target forward accordingly.",
    M + 14, 87, W - 2*M - 28, size=8.3, color=INK, leading=11)
footer(c, 1)
c.showPage()

# PAGE 2 - EVENING
c.setFillColor(CREAM)
c.rect(0, 0, W, H, stroke=0, fill=1)
header(c, "Thursday / November 19", "Dumai after dark", "Easy pacing after arrival - food, local atmosphere and illuminated architecture")

rounded_image(c, PARK, W - M - 188, 470, 188, 248, 14)
photo_credit(c, "Photo: Suara Kritik / Taman Bukit Gelanggang", W - M - 184, 478, 177)

c.setFillColor(NAVY)
c.setFont("Helvetica-Bold", 13)
c.drawString(M, 698, "Evening plan")
c.setFillColor(MID)
c.setFont("Helvetica", 8.5)
c.drawString(M, 682, "Allow extra time for port formalities and luggage.")

timeline_item(c, 644, "8:00-8:30 PM", "Arrival and transfer",
              "Meet your pre-arranged driver at the terminal. Confirm the next morning's pickup before leaving.", x=M, width=315)
timeline_item(c, 574, "8:30-9:40 PM", "Riau seafood dinner",
              "Choose grilled fish, udang, mie sagu or asam pedas. Ask for 'tidak pedas' if you prefer mild food.", accent=GOLD, x=M, width=315)
timeline_item(c, 504, "9:50-10:25 PM", "Taman Bukit Gelanggang",
              "Take a relaxed walk through Dumai's central public park. Evening activity varies by day and weather.", x=M, width=315)

c.setFillColor(WHITE)
c.roundRect(M, 248, W - 2*M, 184, 14, stroke=0, fill=1)
c.setFillColor(TEAL)
c.roundRect(M, 396, 138, 26, 8, stroke=0, fill=1)
c.setFillColor(WHITE)
c.setFont("Helvetica-Bold", 8)
c.drawString(M + 12, 406, "OPTIONAL NIGHT FINALE")
c.setFillColor(NAVY)
c.setFont("Helvetica-Bold", 14)
c.drawString(M + 18, 368, "Habiburrahman Grand Mosque")
draw_wrapped(c,
    "If your driver confirms visitor access, stop briefly to view the illuminated exterior and spacious courtyard. Keep voices low, dress modestly, remove shoes where indicated and never interrupt prayer.",
    M + 18, 346, W - 2*M - 36, size=9.2, color=MID, leading=13)
c.setFillColor(MINT)
c.roundRect(M + 18, 272, W - 2*M - 36, 46, 10, stroke=0, fill=1)
c.setFillColor(TEAL)
c.setFont("Helvetica-Bold", 8)
c.drawString(M + 30, 300, "10:35-11:00 PM")
c.setFillColor(INK)
c.setFont("Helvetica", 8.8)
c.drawString(M + 124, 300, "Exterior visit, then transfer to your hotel and rest.")
c.setFont("Helvetica", 7.5)
c.setFillColor(MID)
c.drawString(M + 30, 283, "Skip this stop if arrival formalities run late.")

c.setFillColor(NAVY)
c.setFont("Helvetica-Bold", 12)
c.drawString(M, 215, "Before sleeping")
checklist = [
    "Confirm a 6:20 AM driver pickup.",
    "Carry small Indonesian rupiah notes.",
    "Pack mosquito repellent, water and sun protection.",
]
yy = 190
for item in checklist:
    c.setFillColor(TEAL)
    c.circle(M + 5, yy + 2, 3, stroke=0, fill=1)
    c.setFillColor(INK)
    c.setFont("Helvetica", 8.7)
    c.drawString(M + 16, yy, item)
    yy -= 22

footer(c, 2)
c.showPage()

# PAGE 3 - MORNING LOOP
c.setFillColor(CREAM)
c.rect(0, 0, W, H, stroke=0, fill=1)
header(c, "Friday / November 20", "Coast, culture and port return", "An early start keeps the route comfortable and protects your final boarding buffer")

img_y, img_h = 563, 145
img_w = (W - 2*M - 12) / 2
rounded_image(c, BEACH, M, img_y, img_w, img_h, 12)
rounded_image(c, MANGROVE, M + img_w + 12, img_y, img_w, img_h, 12)
photo_credit(c, "Photo: Selaras Riau / Pantai Koneng", M + 6, img_y + 7, 151)
photo_credit(c, "Photo: Spirit Riau / Bandar Bakau", M + img_w + 18, img_y + 7, 145)

timeline_item(c, 530, "6:20 AM", "Leave hotel",
              "Check out first and load luggage into the car. Take a simple breakfast to go if needed.")
timeline_item(c, 468, "7:00-7:50 AM", "Pantai Koneng",
              "Enjoy the sea breeze and local shoreline. This is a brown-water Strait of Malacca coast, not a swimming stop.", accent=GOLD)
timeline_item(c, 396, "8:30-9:10 AM", "Dumai Islamic Center",
              "View the mosque in daylight. Visitor access is subject to local guidance and Friday activities.")
timeline_item(c, 324, "9:40-10:50 AM", "Bandar Bakau",
              "Walk the shaded mangrove boardwalk. Wear grippy shoes and use insect repellent.", accent=TEAL)
timeline_item(c, 252, "11:10-12:00 PM", "Early local lunch",
              "Keep lunch close to the city-port corridor. Grilled fish or a Padang-style rice plate is the fastest option.", accent=GOLD)
timeline_item(c, 180, "12:00-12:35 PM", "Flexible city stop",
              "Only if timing is comfortable: coffee, a small souvenir purchase or a quick photo at Hock Liong Kiong Temple.")

c.setFillColor(CORAL)
c.roundRect(M, 79, W - 2*M, 61, 12, stroke=0, fill=1)
c.setFillColor(WHITE)
c.setFont("Helvetica-Bold", 12)
c.drawString(M + 16, 116, "12:35 PM - Leave for port")
c.setFont("Helvetica", 9)
c.drawString(M + 16, 96, "Target terminal arrival by 1:00 PM. Keep the final hour as your safety margin.")
footer(c, 3)
c.showPage()

# PAGE 4 - PRACTICAL NOTES + SOURCES
c.setFillColor(CREAM)
c.rect(0, 0, W, H, stroke=0, fill=1)
header(c, "Travel smart", "Practical notes", "Useful details for a smooth overnight port visit")

cards = [
    (M, 597, "TRANSPORT", "Pre-book one driver for both days. Grab may work in the city, but a waiting vehicle is safer for the beach and port deadline."),
    (M + 258, 597, "MONEY", "Carry rupiah for small vendors, entry or parking charges. Keep a card as backup at larger restaurants and hotels."),
    (M, 449, "CLOTHING", "Dumai is predominantly Muslim. Wear shoulders and knees covered. Bring a light scarf and remove shoes when requested."),
    (M + 258, 449, "FRIDAY NOTE", "November 20, 2026 is Friday. Mosque access and traffic may change around midday prayer, so keep the visit early."),
]
for x, y, title, body in cards:
    c.setFillColor(WHITE)
    c.roundRect(x, y, 246, 124, 12, stroke=0, fill=1)
    c.setFillColor(TEAL)
    c.setFont("Helvetica-Bold", 8)
    c.drawString(x + 15, y + 94, title)
    draw_wrapped(c, body, x + 15, y + 74, 216, size=8.5, color=INK, leading=12, max_lines=5)

c.setFillColor(NAVY)
c.setFont("Helvetica-Bold", 13)
c.drawString(M, 407, "What to eat")
foods = [
    ("Asam pedas", "Tangy-spicy fish curry"),
    ("Mie sagu", "Chewy sago noodles"),
    ("Ikan bakar", "Char-grilled fish with sambal"),
    ("Lempuk durian", "Dense local durian sweet"),
]
yy = 374
for name, desc in foods:
    c.setFillColor(GOLD)
    c.circle(M + 5, yy + 2, 3.2, stroke=0, fill=1)
    c.setFillColor(NAVY)
    c.setFont("Helvetica-Bold", 9)
    c.drawString(M + 16, yy, name)
    c.setFillColor(MID)
    c.setFont("Helvetica", 8.5)
    c.drawString(M + 105, yy, desc)
    yy -= 24

c.setFillColor(colors.HexColor("#FFF0D5"))
c.roundRect(322, 316, W - M - 322, 86, 12, stroke=0, fill=1)
c.setFillColor(CORAL)
c.setFont("Helvetica-Bold", 8)
c.drawString(338, 380, "IF TIME SLIPS")
draw_wrapped(c,
    "Drop the flexible city stop first. Next, shorten Pantai Koneng. Never reduce the port buffer without confirming the ship's official all-aboard time.",
    338, 359, W - M - 354, size=8.4, color=INK, leading=12, max_lines=4)

c.setFillColor(NAVY)
c.setFont("Helvetica-Bold", 12)
c.drawString(M, 281, "Sources and photo credits")
sources = [
    ("Dumai City tourism overview", "https://dumaikota.go.id/berita/detail/targetkan-kunjungan-119-000-wisatawan-pada-2025-pemko-dumai-ajak-masyarakat-ikut-andil-promosikan-destinasi-wisata-dan-ciri-khas-di-kota-dumai"),
    ("Pantai Koneng - Indonesia tourism registry", "https://sisparnas.kemenpar.go.id/p/949"),
    ("Dumai Islamic Center - Riau provincial information", "https://ppid.riau.go.id/berita/7160/index.html"),
    ("Bandar Bakau conservation feature", "https://www.spiritriau.com/foto/Bandar-Bakau-Dumai--Tempat-Wisata-dan-Pelestarian-Lingkungan-Hidup"),
    ("Pantai Koneng feature and photograph", "https://selarasriau.com/detail/2811/dua-jam-dari-pekanbaru-nikmati-serunya-pantai-koneng-di-dumai"),
    ("Taman Bukit Gelanggang photograph", "https://suarakritik.com/detail/617/taman-bukit-gelanggang-masih-sepi-pengunjungpedagang-dan-juru-parkir-curhat"),
    ("Mosque photograph", "https://riaupos.jawapos.com/dumai/2253597663/pemko-dumai-target-dua-ribu-wisatawan"),
]
yy = 254
for idx, (label, url) in enumerate(sources, 1):
    c.setFillColor(TEAL)
    c.setFont("Helvetica-Bold", 7.6)
    c.drawString(M, yy, f"{idx}. {label}")
    c.linkURL(url, (M, yy - 3, W - M, yy + 9), relative=0)
    yy -= 20

c.setFillColor(MID)
c.setFont("Helvetica", 7)
c.drawString(M, 92, "Schedule, access and entry charges can change. Confirm locally on November 19 before setting out.")
c.drawString(M, 78, "Designed for private travel planning; destination photographs remain credited to their publishers.")
footer(c, 4)
c.save()

print(OUT)
