"""Give the cube and mesh faces private atlas islands in the same model-space scale."""
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

import refit
import airframe_paint

sys.path.insert(0, str(refit.HERE.parent / 'ground-vehicles'))
import detail_texture

EQUIPMENT = ('gear', 'wheel', 'propeller', 'gun', 'rotary', 'recoil', 'port_sensor')
INTERIOR = ('cockpit_fittings', 'cabin_', 'port_station', 'starboard_station')
LAMP = ('nav_', 'beacon_', 'taxi_lens', 'cockpit_lamp')
PROP_PAINT = ((59, 62, 65), (94, 98, 101), (121, 126, 130))


def stencil(text, size):
    font = ImageFont.truetype(str(refit.HERE.parent / 'hud/Inter-SemiBold.ttf'), size)
    box = font.getbbox(text)
    label = Image.new('L', (box[2]-box[0], box[3]-box[1]))
    ImageDraw.Draw(label).text((-box[0], -box[1]), text, font=font, fill=255)
    return np.array(label)


def finish(source, faces, assets):
    original = Image.open(refit.SOURCE / 'textures/entity/ac_130h.png').convert('RGBA')
    swatches = ((230, 30, 18), (45, 218, 75), (238, 233, 210), (245, 183, 106),
                (244, 246, 247), *PROP_PAINT)
    for i, colour in enumerate(swatches):
        ImageDraw.Draw(original).rectangle((728+6*i, 16, 731+6*i, 19), fill=colour+(255,))
    proxy = {'name': 'mesh_atlas', 'cubes': []}
    for name, points, _, uv in faces:
        lengths = np.linalg.norm(points - np.roll(points, -1, axis=0), axis=1)
        width, height = np.maximum(lengths[:2], lengths[2:])
        if name == 'deck_overhead':
            width, height = width*24, height*24
        proxy['cubes'].append(dict(origin=[0, 0, 0], size=[max(2, width), max(2, height), 1],
                                   uv={'north': dict(uv=[0, 0], uv_size=[1, 1])}))
    refit.lib.bones_of(source).append(proxy)
    density = {b['name']: (4 if b['name']=='cockpit_fittings' else 2)
               for b in refit.lib.bones_of(source) if b['name'].startswith(INTERIOR)}
    geo, atlas, items = refit.lib.rebake_imported(source, original, texels=2, pad=8, boost=density)
    refit.lib.bones_of(source).pop()
    refit.lib.bones_of(geo).pop()
    atlas, cubes, _ = detail_texture.detail_image(geo, atlas, dict(
        upscale=1, wear=.75, mud_height=0, skip='glass|lamp|lens|beacon|nav_|propeller|cockpit|cabin|station'))
    pixels = np.array(atlas)
    original = np.asarray(original)
    glow = np.zeros_like(pixels)
    glass = np.zeros_like(pixels)
    mask = np.zeros(pixels.shape[:2], np.uint8)
    labels = [(stencil('U.S. AIR FORCE', 24), -125, 49, .34),
              (stencil('RESCUE', 18), -103, 39, .17)]
    tyre_pivots = {bone['name']: bone['pivot'] for bone in refit.lib.bones_of(geo)
                   if bone['name'].startswith('tire_')}
    def paint(name, points, uv, rect, source_uv=None):
        x0, y0, x1, y1 = rect
        yy, xx = np.mgrid[y0:y1, x0:x1]
        s = ((xx+.5-uv[0,0])/(uv[1,0]-uv[0,0])).clip(0,1)
        t = ((yy+.5-uv[0,1])/(uv[2,1]-uv[1,1])).clip(0,1)
        # The game splits each quad along 0-2, including collapsed triangle quads.
        weights = np.stack([1-np.maximum(s,t), np.maximum(0,s-t), np.minimum(s,t), np.maximum(0,t-s)], axis=-1)
        pos = weights @ points
        x,y,z = pos.transpose(2,0,1)
        patch = pixels[y0:y1,x0:x1]
        if source_uv is not None:
            lookup = ((weights @ source_uv) * original.shape[0]).astype(int).clip(0,original.shape[0]-1)
            patch[:] = original[lookup[:,:,1],lookup[:,:,0]]
        if name == 'deck_overhead':
            plate = Image.new('RGBA',(x1-x0,y1-y0),(52,57,56,255))
            draw = ImageDraw.Draw(plate)
            font = ImageFont.truetype(str(refit.HERE.parent/'hud/Inter-SemiBold.ttf'),19)
            for row,label in enumerate(('ELECTRICAL','LIGHTING','AIR CONDITIONING')):
                cy = 15+row*(plate.height//3)
                draw.rounded_rectangle((12,cy,plate.width-13,cy+plate.height//3-12),8,
                                       fill=(44,49,48),outline=(109,115,111),width=2)
                draw.text((30,cy+12),label,font=font,fill=(222,223,210))
                for col in range(8):
                    cx = 56+col*(plate.width-60)//8
                    h = cy+plate.height//6
                    draw.ellipse((cx-12,h-12,cx+12,h+12),fill=(23,28,27),outline=(139,143,134),width=3)
                    if row != 2:
                        draw.line((cx,h,cx+3,h-16),fill=(195,198,188),width=6)
                    else:
                        draw.ellipse((cx-6,h-6,cx+6,h+6),fill=(68,71,67))
            patch[:] = np.array(plate)[::-1]
            return
        if name.startswith('deck_trim'):
            edge = np.minimum.reduce([s, 1-s, t, 1-t])
            shade = 53 + 6 * np.clip(1 - edge / .25, 0, 1)
            patch[:] = np.stack([shade-4, shade, shade+3, np.full_like(shade, 255)], axis=-1)
            return
        active = patch[:,:,3] > 0
        if name.startswith('lamp_mount_'):
            patch[:] = (60, 66, 68, 255)
            return
        if name.startswith(LAMP):
            emission = glow[y0:y1,x0:x1]
            emission[:] = patch
            if 'tail_' not in name:
                lens = np.minimum.reduce([s, 1-s, t, 1-t])
                emission[:, :, 3] = np.where(lens > .13, 255, 0)
                patch[:, :, :3] = (patch[:, :, :3] * .43).astype(np.uint8)
            return
        if name == 'flightdeck_panes':
            shade = 33 + 12 * np.clip((y - 61) / 5, 0, 1)**2
            tint = np.where(y < 52, 65, 54)
            patch[:] = np.stack([shade-10, shade+9, shade+20, tint], axis=-1).astype(np.uint8)
            glass[y0:y1,x0:x1] = patch
            patch[:] = 0
            return
        if name.startswith(('gear_leaf_', 'gear_door_')):
            grain = 2*np.sin(z*.7) + 1.5*np.cos(x*1.1)
            patch[:,:,:3] = (np.array([60,65,68]) + grain[:,:,None]).astype(np.uint8)
            return
        if name.startswith('tire_'):
            material = round((source_uv[0, 0] * 1024 - 730) / 6)
            across = np.ptp(points[:, 0])
            _, axle_y, axle_z = tyre_pivots[name]
            phase = np.arctan2(y - axle_y, z - axle_z) / (2 * np.pi)
            grain = 1.6 * np.sin(x * 13.7 + y * 19.1) * np.cos(z * 11.9 - x * 4.2)
            if material == 5:
                tread = (across > 3) & (np.abs(np.mod((x - x.mean()) * .92 + .5, 1) - .5) < .13)
                base = 33 + grain - 9 * tread
                patch[:,:,:3] = np.stack([base, base + 1, base + 1], axis=-1)
            elif material == 6:
                base = 42 + grain - 5 * (np.mod(t * 7, 1) < .18)
                patch[:,:,:3] = np.stack([base, base + 1, base + 1], axis=-1)
            else:
                radius = np.hypot(y - axle_y, z - axle_z)
                fastener = (np.mod(phase * 12, 1) < .22) & (radius > 1.6) & (radius < 2.3)
                base = 87 + grain + 18 * fastener
                patch[:,:,:3] = np.stack([base - 4, base, base + 3], axis=-1)
            return
        if name.startswith(EQUIPMENT):
            return
        rgb = patch[:,:,:3].astype(float)
        normal = np.cross(points[3]-points[0],points[1]-points[0])
        inward = normal[0]*x.mean()<0 and abs(normal[0])>abs(normal[1])
        if name=='cockpit_fittings':
            seated = (-157<z.mean()<-128 and 42<y.mean()<58 and np.ptp(x)>2)
            if seated:
                warp = np.cos((x+.24*z)*13)
                weft = np.cos((y+.87*z)*15)
                grain = 6*warp+4*weft+2*warp*weft
                piping = (np.minimum.reduce([s,1-s,t,1-t])<.045)*9
                rgb[:] = (67,74,70)+((grain-piping)[:,:,None])
            else:
                lum = rgb.mean(axis=2)
                finish = 35+.21*lum+1.8*np.sin(x*13+z*7+y*5)
                rgb[:] = np.stack([finish-2,finish,finish+1],axis=-1)
        elif name.startswith(INTERIOR) and not name.startswith('cabin_') and (inward or abs(x.mean())<16):
            # Floor strips and padded cabin lining follow the airframe axes.
            floor = np.ptp(y) < max(np.ptp(x), np.ptp(z))*.2
            pattern = ((np.mod(x+z,5)<1) & (np.mod(x-z,5)<2)) if floor else ((np.mod(z+y,13)<1)|(np.mod(z-y,13)<1))
            rgb *= np.where(pattern, .69, 1.06)[:,:,None]
        else:
            lum = rgb.mean(axis=2)
            paintable = active & (lum>29) & (lum<238) & (np.ptp(rgb,axis=2)<42)
            grain = (1.6 * np.sin(x * 3.17 + z * 7.93) * np.cos(y * 8.14 + z * 4.74)
                     + 2.3 * np.sin(z * .14 + np.cos(x * .11))
                     + 1.8 * np.sin(y * .12 + x * .17) * np.cos(z * .049))
            ax = abs(x)
            span_seam = np.minimum.reduce([abs(ax - station) for station in (47, 83, 104, 151, 185, 224, 270, 306)])
            chord_seam = np.minimum(abs(z + 14 + ax * .015), abs(z - (28 - ax * .07)))
            seams = np.clip(1 - np.minimum(span_seam, chord_seam) / .55, 0, 1)
            rivets = ((np.mod(z + 1.5, 3.4) < .55) & (abs(span_seam - .85) < .40)
                      | (np.mod(ax + .7, 3.6) < .55) & (abs(chord_seam - .85) < .40))
            value = 78 + lum * .08 + grain - seams * 9 + rivets * 9
            if name.startswith(('fin_', 'tailplane_', 'elevator_', 'rudder', 'tail_fairings')):
                paintable = active
                hinge = abs(z - (222 + np.maximum(0, y - 100) * .12))
                value -= 7 * np.clip(1 - hinge / .65, 0, 1)
            if name.startswith(('wing_', 'flap_', 'aileron_')):
                paintable = active
                chord = z + ax * .03
                upper = normal[1] > 0
                for station, access_chord in ((65, -3), (122, -5), (198, -4), (256, -5)):
                    access = np.hypot((ax - station) / 5, (chord - access_chord) / 3)
                    value -= 12 * np.clip(1 - abs(access - 1) / .15, 0, 1) * upper
                walkway = (ax < 72) & (abs(chord - 7) < 4) & upper
                value -= walkway * (6 + 1.7 * np.sin(x * 9) * np.cos(z * 13))
            for engine_x in (83, 166):
                distance = abs(x)-engine_x
                aft = np.maximum(0,z+12)
                value -= 16*np.exp(-(distance/(5+aft*.055))**2-aft/65)*(z>-12)
                if name.startswith('nacelle'):
                    cowl = np.minimum.reduce([abs(z - joint) for joint in (-50, -38, -12, 8)])
                    exhaust = np.exp(-((z - 8) / 12)**2-((y-58) / 4)**2)
                    value -= 9 * np.clip(1 - cowl / .6, 0, 1) + 14 * exhaust
                    value += 10 * (z < -50)
            belly_skin = name == 'airframe_fittings' and y.max() < 23 and np.ptp(z) > 10
            if name.startswith(('fuselage', 'cabin_')) or name in ('nose_fittings', 'belly_skin') or belly_skin:
                saturation = np.ptp(rgb, axis=2)
                paintable = (saturation < 42) | (lum > 200)
                rings = np.abs(np.mod(z + 12, 29) - 14.5)
                straight_seam = np.minimum(abs(y - 28), abs(y - 64))
                panel = np.maximum(np.clip(1 - rings / .7, 0, 1),
                                   np.clip(1 - straight_seam / .6, 0, 1) * (abs(x) > 16))
                radome = np.clip((-z - 179) / 12, 0, 1) * np.clip((58 - y) / 7, 0, 1)
                fasteners = (np.mod(y + .3 * x, 3.3) < .47) & (abs(rings - .9) < .37)
                drainage = np.clip((41-y)/21, 0, 1) * np.exp(-((rings-1.5)/2.9)**2)
                value = 87 + grain - 8 * panel + 8 * fasteners - 6 * drainage - 11 * radome
                if name.startswith(('fuselage', 'cabin_')):
                    hatches = ((-123, 29.2, 6.1, 10.4, x < -23),
                               (71.8, 36.1, 7.5, 13, abs(x) > 28))
                    for cz, cy, half_z, half_y, side in hatches:
                        inherited = (abs(z-cz) < half_z+2) & (abs(y-cy) < half_y+5) & side
                        paintable |= inherited
            airframe_paint.apply(name, x, y, z, rgb, value, paintable, active,
                                 mask[y0:y1,x0:x1], labels)
        patch[:,:,:3] = rgb.clip(0,255).astype(np.uint8)
        if name.startswith('rudder_detail_'):
            lens = y >= 184.79
            patch[lens] = (244, 246, 247, 255)
            glow[y0:y1,x0:x1][lens] = patch[lens]
            mask[y0:y1,x0:x1][lens] = 0
    for name, _, points, uv in cubes:
        uv = np.asarray(uv)*2
        a,b = uv.min(0),uv.max(0)
        paint(name,points,uv,(*np.floor(a+.0001).astype(int),*np.ceil(b-.0001).astype(int)))
    baked = []
    mesh_items = [item for item in items if item['bone']=='mesh_atlas']
    for (name,points,normals,old_uv),item in zip(faces,mesh_items,strict=True):
        x,y,r,b = item['rect']
        uv = np.array([[x,y],[r,y],[r,b],[x,b]],float)
        paint(name,points,uv,item['rect'],old_uv)
        if np.array_equal(points[2],points[3]):
            uv[3] = uv[2]
        baked.append((name,points,normals,uv/atlas.size))
    pane_rects = {tuple(item['rect']) for (name,*_),item in zip(faces,mesh_items) if name=='flightdeck_panes'}
    for item in items:
        x,y,r,b = item['rect']
        if (x,y,r,b) not in pane_rects:
            pixels[y:b,x:r,3] = 255
        for channel in (pixels,mask,glow,glass):
            left, top = min(4,x), min(4,y)
            right, bottom = min(4,atlas.width-r), min(4,atlas.height-b)
            border = [(top,bottom),(left,right)] + ([(0,0)] if channel.ndim==3 else [])
            channel[y-top:b+bottom,x-left:r+right] = np.pad(channel[y:b,x:r],border,mode='edge')
    out = assets/'textures/entity/vehicle'
    Image.fromarray(pixels).save(out/'ac130.png')
    Image.fromarray(glow).save(out/'ac130_glow.png')
    Image.fromarray(glass).resize((atlas.width//2,atlas.height//2),Image.Resampling.BOX).save(out/'ac130_glass.png')
    Image.fromarray(mask).save(assets/'vehicle_paint/ac130_mask.png')
    return geo,baked


def check_coverage(geo, mesh, assets):
    alpha = np.asarray(Image.open(assets/'textures/entity/vehicle/ac130.png').getchannel('A'))
    height,width = alpha.shape
    quads,size,_,_ = refit.review.load_quads(geo)
    coords = [uv/size for _,_,_,uv in quads]
    coords.extend(uv for name,_,_,uv in mesh if name!='flightdeck_panes')
    failures = 0
    for uv in coords:
        bounds = uv*[width,height]
        x,y = np.floor(bounds.min(0)+1e-5).astype(int)-1
        r,b = np.ceil(bounds.max(0)-1e-5).astype(int)+1
        failures += x<0 or y<0 or r>width or b>height or bool((alpha[y:b,x:r]<255).any())
    print(f'Opaque faces failing alpha coverage including border: {failures}/{len(coords)}')
    if failures:
        raise ValueError('Opaque atlas coverage failed')
