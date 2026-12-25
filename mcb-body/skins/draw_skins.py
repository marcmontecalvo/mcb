"""Draws the eight team skins (64x64, wide arms) and pictures of each."""

import random
from pathlib import Path

from PIL import Image

OUT = Path(__file__).parent
TEAMS = {
    "red": ((204, 38, 42), (128, 18, 26), (255, 120, 96)),
    "blue": ((38, 92, 214), (18, 46, 128), (110, 200, 255)),
    "green": ((44, 160, 52), (20, 88, 28), (150, 255, 130)),
    "yellow": ((250, 214, 40), (176, 138, 12), (255, 250, 170)),
    "purple": ((140, 50, 190), (78, 22, 112), (226, 150, 255)),
    "aqua": ((40, 200, 205), (14, 112, 120), (180, 255, 250)),
    "orange": ((246, 122, 16), (164, 70, 6), (255, 196, 110)),
    "white": ((232, 234, 238), (160, 166, 176), (255, 255, 255)),
}
STEEL, STEEL_D, DARK, BLACK, WHITE = (
    (176, 182, 190),
    (120, 126, 136),
    (52, 56, 66),
    (22, 24, 30),
    (238, 240, 244),
)
# The mark on chest and back, eight wide from row 22 down: every team has its own.
MARKS = {
    "red": ("........", "...##...", "..####..", ".##..##.", "##....##", "#......#"),
    "blue": (".######.", ".######.", "........", ".######.", ".######."),
    "green": ("...##...", "...##...", ".######.", "...##...", "...##..."),
    "yellow": ("##....##", ".##..##.", "..####..", ".##..##.", "##....##"),
    "purple": ("...##...", "..####..", ".######.", "..####..", "...##..."),
    "aqua": (".##..##.", ".##..##.", ".##..##.", ".##..##.", ".##..##."),
    "orange": (".######.", ".##..##.", ".##..##.", ".##..##.", ".######."),
    "white": ("##......", ".##.....", "..####..", ".....##.", "......##"),
}


def draw(team):
    main, deep, glow = TEAMS[team]
    # white would not show on these two
    mark = BLACK if team in ("yellow", "white") else WHITE
    im = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
    rnd = random.Random(7)

    def rect(x, y, w, h, c):
        for i in range(x, x + w):
            for j in range(y, y + h):
                n = 0 if c in (glow, WHITE, BLACK) else rnd.choice((-7, 0, 0, 6))
                im.putpixel((i, j), tuple(max(0, min(255, v + n)) for v in c) + (255,))

    def box(x, y, w, h, d, c):  # every face of one body part
        rect(x + d, y, 2 * w, d, c)
        rect(x, y + d, 2 * (w + d), h, c)

    # head: a team-coloured shell round a steel face with a dark visor
    box(0, 0, 8, 8, 8, main)
    rect(16, 0, 8, 8, DARK)
    rect(0, 14, 32, 2, deep)
    rect(11, 0, 2, 8, mark)  # stripe over the top and down the back
    rect(27, 8, 2, 6, mark)
    rect(9, 10, 6, 5, STEEL)
    rect(9, 11, 6, 2, BLACK)
    rect(10, 11, 1, 2, glow)
    rect(13, 11, 1, 2, glow)
    rect(10, 14, 4, 1, STEEL_D)
    for x in (3, 19):  # ear discs
        rect(x, 11, 2, 2, STEEL)

    # body: team jacket, dark belt, and a mark that differs in shape as well as colour
    box(16, 16, 8, 12, 4, main)
    rect(16, 20, 24, 1, deep)
    rect(16, 29, 24, 1, BLACK)
    rect(16, 30, 24, 2, DARK)
    rect(23, 29, 2, 1, STEEL)
    for x0 in (20, 32):  # front and back
        for y, row in enumerate(MARKS[team]):
            for x, cell in enumerate(row):
                if cell == "#":
                    rect(x0 + x, 22 + y, 1, 1, mark)

    for x, y in ((40, 16), (32, 48)):
        box(x, y, 4, 12, 4, main)
        rect(x + 4, y, 4, 4, STEEL)
        rect(x, y + 4, 16, 2, STEEL)
        rect(x, y + 8, 16, 1, DARK)
        rect(x, y + 13, 16, 3, deep)
        rect(x + 8, y, 4, 4, deep)
    # legs: dark trousers, a team stripe at the knee, steel boots
    for x, y in ((0, 16), (16, 48)):
        box(x, y, 4, 12, 4, DARK)
        rect(x, y + 8, 16, 2, main)
        rect(x, y + 13, 16, 3, STEEL_D)
        rect(x + 8, y, 4, 4, BLACK)
    im.save(OUT / f"{team}-team-skin.png")
    return im


def view(im, back=False):
    page = Image.new("RGBA", (16, 32), (0, 0, 0, 0))

    def f(x, y, w, h):
        return im.crop((x, y, x + w, y + h))

    if back:
        parts = [
            (f(24, 8, 8, 8), 4, 0),
            (f(32, 20, 8, 12), 4, 8),
            (f(44, 52, 4, 12), 0, 8),
            (f(52, 20, 4, 12), 12, 8),
            (f(28, 52, 4, 12), 4, 20),
            (f(12, 20, 4, 12), 8, 20),
        ]
    else:
        parts = [
            (f(8, 8, 8, 8), 4, 0),
            (f(20, 20, 8, 12), 4, 8),
            (f(44, 20, 4, 12), 0, 8),
            (f(36, 52, 4, 12), 12, 8),
            (f(4, 20, 4, 12), 4, 20),
            (f(20, 52, 4, 12), 8, 20),
        ]
    for p, x, y in parts:
        page.paste(p, (x, y))
    return page.resize((320, 640), Image.NEAREST)


for team in TEAMS:
    im = draw(team)
    assert im.size == (64, 64)
    sheet = Image.new("RGBA", (800, 720), (226, 230, 234, 255))
    for i, back in enumerate((False, True)):
        v = view(im, back)
        sheet.paste(v, (40 + 400 * i, 40), v)
    sheet.convert("RGB").save(OUT / f"{team}-team-preview.png")
