"""Makes the lamp glow textures: a tight core, a wide soft bloom and a starburst, each plain (white, alpha) and
premultiplied (_soft, for shader packs, whose colour fades with the alpha)."""
import math, sys
from PIL import Image

out = sys.argv[1] if len(sys.argv) > 1 else "src/main/resources/assets/jeg/textures/effect"
N = 128

def save(name, f):
    plain = Image.new('RGBA', (N, N))
    soft = Image.new('RGBA', (N, N))
    for y in range(N):
        for x in range(N):
            dx = (x + 0.5) / N * 2 - 1
            dy = (y + 0.5) / N * 2 - 1
            a = max(0.0, min(1.0, f(dx, dy)))
            # Nothing at the square's edge, so no quad outline ever shows.
            edge = max(abs(dx), abs(dy))
            if edge > 0.85:
                a *= max(0.0, (1 - edge) / 0.15)
            v = round(a * 255)
            plain.putpixel((x, y), (255, 255, 255, v))
            soft.putpixel((x, y), (v, v, v, v))
    plain.save(f'{out}/{name}.png')
    soft.save(f'{out}/{name}_soft.png')

# The lamp itself: a hot point that falls away fast (no visible rim, so it is not a disc).
def core(dx, dy):
    r = math.hypot(dx, dy)
    return 1.0 / (1.0 + (r / 0.12) ** 2) ** 1.5 - 0.004

# Light scattered in the air round it: faint, wide, a long inverse-square tail.
def bloom(dx, dy):
    r = math.hypot(dx, dy)
    return 0.55 / (1.0 + (r / 0.18) ** 2) - 0.02

# Rays from a bright point: four thin spikes (horizontal and vertical) and four fainter diagonals, fading outward.
def star(dx, dy):
    r = math.hypot(dx, dy)
    if r < 1e-6:
        return 1.0
    fade = max(0.0, 1 - r) ** 1.6
    def ray(along, across, width):
        return math.exp(-(across / width) ** 2) * fade
    main = max(ray(abs(dx), abs(dy), 0.018 + 0.02 * abs(dx)), ray(abs(dy), abs(dx), 0.018 + 0.02 * abs(dy)))
    u = (dx + dy) / math.sqrt(2)
    v = (dx - dy) / math.sqrt(2)
    diag = 0.45 * max(ray(abs(u), abs(v), 0.012 + 0.012 * abs(u)), ray(abs(v), abs(u), 0.012 + 0.012 * abs(v)))
    return max(main, diag) * (1.0 if r > 0.02 else 1.0)

# A soft horizontal streak, as a lens draws a bright lamp: long and thin.
def streak(dx, dy):
    return math.exp(-(dy / 0.05) ** 2) * max(0.0, 1 - abs(dx)) ** 2.2

save('light_core', core)
save('light_bloom', bloom)
save('light_star', star)
save('light_streak', streak)
print('ok')
