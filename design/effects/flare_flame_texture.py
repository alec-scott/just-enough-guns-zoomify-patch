"""Generates the directional asymmetric burning flare flame silhouette (straight-alpha white)."""
import math, sys
from PIL import Image

out = sys.argv[1] if len(sys.argv) > 1 else "src/main/resources/assets/jeg/textures/effect/flare_flame.png"
W, H = 128, 64
img = Image.new("RGBA", (W, H))

for y in range(H):
    v = (y + 0.5) / H * 2.0 - 1.0  # -1..1 across width
    for x in range(W):
        u = (x + 0.5) / W  # 0 = leading tip, 1 = trailing tail

        # Slight asymmetric bend and jagged flame-lick width along the tail.
        bend = 0.09 * math.sin(u * 5.2 + 0.4) * (u ** 0.8) - 0.05 * u
        dv = v - bend

        # Sharp pointed nose at u~0.08, widest around u~0.16, tapering irregularly to u~0.94.
        if u < 0.04 or u > 0.96:
            a = 0.0
        else:
            if u < 0.16:
                profile = ((u - 0.04) / 0.12) ** 0.55
            else:
                t = (u - 0.16) / 0.80
                profile = max(0.0, (1.0 - t) ** 1.35)
            # Smoothly introduce asymmetric flame-lick undulations behind the burning nose.
            mod_blend = max(0.0, min(1.0, (u - 0.10) / 0.16))
            edge_mod = 1.0 + mod_blend * (
                0.24 * math.sin(u * 17.0 + (1.1 if dv >= 0 else -0.7))
                + 0.14 * math.sin(u * 31.0 + (0.3 if dv >= 0 else 2.2))
            )
            profile *= max(0.25, edge_mod)

            half_w = 0.52 * profile
            if half_w <= 1e-4:
                a = 0.0
            else:
                r = abs(dv) / half_w
                # Bright solid-hot core near the axis, soft flame edge without any ring.
                core = max(0.0, 1.0 - r * r) ** 1.45
                # Extra intensity at the burning magnesium tip, fading naturally along the tail.
                head_boost = 1.0 if u < 0.30 else max(0.0, 1.0 - ((u - 0.30) / 0.66) ** 1.15)
                a = core * (0.35 + 0.65 * head_boost)

                # Wispy secondary lick off-axis near mid-tail.
                lick_v = dv - 0.22 * (1.0 - u) * math.sin(u * 11.0 + 0.8)
                lick_u = (u - 0.46) / 0.28
                if abs(lick_u) < 1.0:
                    lick = max(0.0, 1.0 - lick_u * lick_u) * math.exp(-((lick_v / 0.12) ** 2)) * 0.48
                    a = max(a, lick)

            # Soft outer margin fade so quad borders are never visible.
            edge_y = max(0.0, min(1.0, (0.96 - abs(v)) / 0.10))
            edge_x = max(0.0, min(1.0, (0.96 - u) / 0.08)) * max(0.0, min(1.0, (u - 0.04) / 0.04))
            a *= edge_y * edge_x

        alpha = max(0, min(255, round(a * 255)))
        img.putpixel((x, y), (255, 255, 255, alpha))

img.save(out)
print(f"wrote {out} ({W}x{H})")
