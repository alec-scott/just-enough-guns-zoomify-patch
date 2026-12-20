"""Draw the AC-130 flight and engineer instrument faces at 48 texels per model pixel."""
from pathlib import Path
from math import radians, sin, cos

from PIL import Image, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
OUT = HERE.parents[1] / 'src/main/resources/assets/jeg/textures/entity/vehicle/cockpit'
SCALE = 48
WHITE = (213, 231, 228)
TEAL = (132, 205, 192)
AMBER = (230, 173, 102)


def label(draw, x, y, word, size, color=WHITE):
    font = ImageFont.truetype(str(HERE.parent/'hud/Inter-SemiBold.ttf'), round(size*SCALE))
    draw.text((x*SCALE, y*SCALE), word, font=font, fill=color, anchor='mt')


def fastener(draw, x, y):
    x, y = round(x*SCALE), round(y*SCALE)
    draw.ellipse((x-5, y-5, x+5, y+5), fill=(9, 15, 19))
    draw.ellipse((x-4, y-4, x+3, y+3), fill=(120, 139, 144))
    draw.line((x-2, y+1, x+1, y-2), fill=(33, 48, 53), width=2)


def bezel(draw, x, y, w, h, glass=(8, 24, 29)):
    left, top, right, bottom = (round(v*SCALE) for v in (x, y, x+w, y+h))
    draw.rounded_rectangle((left, top, right, bottom), 7, fill=(6, 10, 12))
    draw.rounded_rectangle((left+2, top+2, right-2, bottom-2), 6, fill=(75, 94, 100))
    draw.rounded_rectangle((left+3, top+3, right-5, bottom-6), 5, fill=(30, 43, 49))
    draw.rounded_rectangle((left+6, top+6, right-6, bottom-6), 4, fill=glass)
    draw.line((left+10, top+7, right-10, top+7), fill=(26, 48, 54), width=2)


def instrument_face(engineer):
    img = Image.new('RGB', (18*SCALE, 7*SCALE), (16, 23, 28))
    draw = ImageDraw.Draw(img)
    for y in range(img.height):
        shade = round(12 * (1-y/img.height))
        draw.line((0, y, img.width, y), fill=(16+shade, 23+shade, 28+shade))
    draw.rectangle((3, 3, img.width-4, img.height-4), outline=(57, 74, 82), width=3)
    def dial(cx,cy,r):
        def ring(radius, color, offset=0):
            bounds = tuple(round(i*SCALE) for i in (cx-radius, cy-radius+offset, cx+radius, cy+radius+offset))
            draw.ellipse(bounds, fill=color)
        ring(r, (5, 9, 11), .06)
        ring(r, (94, 113, 121))
        ring(r-.07, (37, 52, 58), .025)
        ring(r-.14, (8, 19, 25))
        for deg in range(-135,136,27):
            a=radians(deg)
            draw.line([(SCALE*(cx+sin(a)*(r-.13)*k),SCALE*(cy-cos(a)*(r-.13)*k)) for k in (.74,.94)],
                      fill=AMBER if deg >= 108 else TEAL, width=2)
    if engineer:
        for i in range(4):
            x=2.3+i*4.4
            label(draw, x,.27,'ENGINE '+str(i+1),.46)
            dial(x,2.7,1.48)
            label(draw, x,3.39,'% RPM',.35, TEAL)
        for x,word in ((1.9,'ENERGY %'),(6.2,'HULL %'),(10.5,'GEAR %'),(14.8,'FLAPS')):
            bezel(draw, x-1.62,4.52,3.60,2.05)
            label(draw, x+.12,4.73,word,.42, TEAL)
    else:
        bezel(draw, .20,.22,4.85,4.36, (16, 50, 65))
        label(draw, 2.62,.43,'ATTITUDE',.46)
        for x,word in ((5.34,'IAS  m/s'),(9.58,'AGL  m'),(13.78,'V/S  m/s')):
            bezel(draw, x,.22,3.96,2.48)
            label(draw, x+1.98,.45,word,.46, TEAL)
        for x,word in ((5.34,'HDG'),(9.58,'GEAR'),(13.78,'FLAPS')):
            bezel(draw, x,2.9,3.96,1.67)
            label(draw, x+1.98,3.07,word,.42)
        for i in range(4):
            x=1.05+i*1.88
            label(draw, x,4.97,f'ENG {i+1}',.34, AMBER)
            dial(x,6.02,.69)
        for x,word in ((7.95,'HULL %'),(11.28,'ENERGY %')):
            bezel(draw, x,4.85,3.16,1.86)
            label(draw, x+1.58,5.06,word,.37, TEAL)
        bezel(draw, 14.65,4.85,3.09,1.86)
        for x, word in ((15.22, 'PWR'), (16.2, 'RUN'), (17.18, 'LOW')):
            label(draw, x,5.16,word,.34, AMBER if word == 'LOW' else WHITE)
            bezel(draw, x-.28,5.82,.56,.43, (22, 40, 43))
    for x,y in ((.12,.12),(17.88,.12),(.12,6.88),(17.88,6.88)):
        fastener(draw, x, y)
    OUT.mkdir(exist_ok=True,parents=True)
    img.save(OUT/('ac130_engineer.png' if engineer else 'ac130_flight.png'))


def switch_panel():
    img = Image.new('RGB', (8*SCALE, 5*SCALE), (28, 42, 49))
    draw = ImageDraw.Draw(img)
    bezel(draw, .10, .10, 7.80, 4.80, (17, 29, 34))
    label(draw, 4, .39, 'ELECTRICAL', .56, AMBER)
    for i, word in enumerate(('BATTERY', 'PANEL', 'NAV')):
        x = 1.59 + i*2.41
        label(draw, x, 1.53, word, .36, TEAL)
        bezel(draw, x-.53, 2.36, 1.06, 1.48)
        cx = round(x*SCALE)
        draw.rounded_rectangle((cx-8, 126, cx+9, 166), 4, fill=(9, 15, 19))
        draw.rounded_rectangle((cx-7, 126, cx+6, 150), 4, fill=(131, 154, 161))
        draw.line((cx-4, 128, cx+4, 128), fill=WHITE, width=2)
    img.save(OUT/'ac130_switches.png')


def crew_sills():
    height = round(2.6*SCALE)
    atlas = Image.new('RGB', (10*SCALE, 3*height))
    for index, bay in enumerate(('FORWARD', 'MID CABIN', 'AFT')):
        strip = Image.new('RGB', (atlas.width, height), (34, 45, 51))
        draw = ImageDraw.Draw(strip)
        bezel(draw, .13, .12, 9.74, 2.36, (21, 33, 39))
        for x in (.40, 9.60):
            fastener(draw, x, .42)
            fastener(draw, x, 2.15)
        for left in (32, 328):
            draw.rounded_rectangle((left, 27, left+120, 96), 5, fill=(15, 23, 28), outline=(59, 75, 81), width=2)
            for y in (36, 48, 60, 72, 84):
                draw.rounded_rectangle((left+8, y, left+112, y+4), 2, fill=(6, 13, 17))
                draw.line((left+9, y+5, left+111, y+5), fill=(62, 80, 84))
        bezel(draw, 3.6, .64, 2.8, 1.28, (25, 39, 44))
        label(draw, 5, .83, f'{index + 1:02}  {bay}', .34, TEAL)
        label(draw, 5, 1.31, 'VENTILATION', .27, WHITE)
        atlas.paste(strip, (0, index*height))
    atlas.save(OUT/'ac130_crew.png')


def vent_panel():
    img = Image.new('RGB', (4*SCALE, 4*SCALE), (32, 45, 51))
    draw = ImageDraw.Draw(img)
    bezel(draw, .09, .09, 3.82, 3.82, (19, 30, 35))
    label(draw, 2, .43, 'AIR', .39, WHITE)
    for y in range(53, 151, 14):
        draw.rounded_rectangle((29, y, img.width-30, y+5), 2, fill=(6, 12, 15))
        draw.line((33, y+6, img.width-34, y+6), fill=(78, 95, 100), width=2)
    for x in (.45, 3.55):
        fastener(draw, x, .46)
        fastener(draw, x, 3.55)
    img.save(OUT/'ac130_vent.png')


def cabin_lining():
    img = Image.new('RGB', (160, 304), (33, 44, 49))
    draw = ImageDraw.Draw(img)
    draw.rounded_rectangle((4, 4, 155, 299), 14, fill=(65, 77, 79), outline=(29, 37, 41), width=4)
    pad = Image.new('RGB', (130, 272), (66, 77, 78))
    stitch = ImageDraw.Draw(pad)
    for x in range(-320, 320, 31):
        for direction in (-1, 1):
            stitch.line((x, 0, x + direction * 216, 272), fill=(49, 59, 61), width=3)
            stitch.line((x+3, 0, x + direction * 216+3, 272), fill=(82, 93, 90))
    img.paste(pad, (15, 16))
    draw.rounded_rectangle((14, 15, 145, 288), 7, outline=(47, 56, 60), width=2)
    for x in (.21, 3.09):
        for y in (.25, 6.07):
            fastener(draw, x, y)
    img.save(OUT/'ac130_cabin_lining.png')


def cabin_air():
    img = Image.new('RGB', (3*SCALE, 3*SCALE), (49, 59, 63))
    draw = ImageDraw.Draw(img)
    bezel(draw, .05, .06, 2.90, 2.89, (22, 28, 32))
    draw.rounded_rectangle((29, 20, 114, 30), 4, fill=(109, 78, 52))
    draw.rounded_rectangle((32, 22, 111, 27), 3, fill=(189, 145, 91))
    label(draw, 1.5, .8, 'CABIN AIR', .38, WHITE)
    for x, name in ((.85, 'FLOW'), (2.15, 'TEMP')):
        label(draw, x, 1.35, name, .29, TEAL)
        cx = round(x*SCALE)
        draw.ellipse((cx-17, 85, cx+17, 119), fill=(14, 21, 26), outline=(90, 105, 108), width=2)
        draw.ellipse((cx-13, 89, cx+13, 115), fill=(52, 62, 67))
        draw.line((cx, 102, cx+6, 94), fill=WHITE, width=2)
    img.save(OUT/'ac130_cabin_air.png')


if __name__=='__main__':
    instrument_face(False)
    instrument_face(True)
    switch_panel()
    crew_sills()
    vent_panel()
    cabin_lining()
    cabin_air()
