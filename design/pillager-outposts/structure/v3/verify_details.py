"""Run from structure with python -B -m v3.verify_details after regional3.py."""
import json
import math

import regional3 as r
from v3 import air_defence, merge

qa = r.qa
v = qa.v
air = 'minecraft:air'


def walk(w,t):
    R=lambda p:v.rot_pos(p,t)
    path=[(24,0,z) for z in range(13,9,-1)]+[(23,0,10),(22,1,10),(21,1,10)]
    path += [(21,i,11-i) for i in range(2,6)]+[(21,5,5),(21,5,4)]
    path += [(21+i,5+i,4) for i in range(1,6)]+[(27,10,4)]
    path += [(27,10+i,4+i) for i in range(1,6)]+[(27,15,10),(26,15,10),(25,15,10)]
    path += [(25,15,z) for z in range(9,6,-1)]
    path=list(map(R,path))
    def block(p):return w[p]['Name']
    stairs=0
    for a,b in zip(path,path[1:]):
        x,y,z=b
        if y>a[1]:
            stairs+=1
            f=next(k for k,d in qa.DIRECTIONS.items() if d==(x-a[0],z-a[2]))
            assert block(b)=='minecraft:polished_andesite_stairs' and w[b]['Properties']==dict(shape='straight',half='bottom',waterlogged='false',facing=f),(b,w[b])
            assert not any(block((x+dx,y,z+dz)).endswith('_stairs') for dx,dz in qa.DIRECTIONS.values()),b
            assert block((x,y-1,z))!=air,b
        else: assert block(b)!=air and not block(b).endswith(('slab','stairs','carpet')),b
    assert stairs==15
    # Sample the 0.6-wide player footprint on the half-block collision grid.
    height=1
    for a,b in zip(path,path[1:]):
        for step in range(1,21):
            X,Z=[a[i]+.5+(b[i]-a[i])*step/20 for i in [0,2]]
            top=0
            for u in range(math.floor((X-.299999)*2),math.floor((X+.299999)*2)+1):
                for j in range(math.floor((Z-.299999)*2),math.floor((Z+.299999)*2)+1):
                    p=(u//2,j//2)
                    for y in range(max(0,a[1]-1),b[1]+1):
                        pos=(p[0],y,p[1])
                        if block(pos)==air:continue
                        h=y+1
                        if block(pos).endswith('_stairs'):
                            dx,dz=qa.DIRECTIONS[w[pos]['Properties']['facing']]
                            if dx*(u%2-.5)+dz*(j%2-.5)<0:h-=.5
                        top=max(top,h)
            assert 0<=top-height<=.5,(a,b,step,top,height)
            height=top
            for x in range(math.floor(X-.299999),math.floor(X+.299999)+1):
                for z in range(math.floor(Z-.299999),math.floor(Z+.299999)+1):
                    for y in range(math.ceil(top),math.ceil(top+1.8)):
                        assert block((x,y,z))==air,(a,b,step,x,y,z,w[x,y,z])
    assert height==16
def structure(w,n,t):
    def b(x,y,z):return w[v.rot_pos((x,y,z),t)]['Name']
    for x in (*range(3,18),*range(30,45)):
        for h in (6,7):assert b(x,h,39)!=air,(n,x,h)
    for x in (3,9,11,30,37,44) if n in ('field','stockade','polar','depot') else (3,10,30,37,44):
        for y in range(7):assert b(x,y,39)!=air,(n,x,y)
    for y in range(6):
        assert qa.decor.full_name(b(17,y,39)), (n,t,y,b(17,y,39))
    for y in range(1,5):
        assert b(17,y,39) == b(30,y,39), (n,t,y)
    assert b(24,5,45) == 'minecraft:redstone_lamp'
    assert all(b(24,5,z) == air for z in (44,46,47))
    for z in range(39,46):assert b(17,5,z)!=air,(n,z)
    for y in range(6):assert b(17,y,45)!=air,(n,y)
    walk(w,t)

def decks(w, name, t):
    def block(x, y, z):
        return w.get(v.rot_pos((x, y, z), t), {'Name': air})['Name']

    for start in (12, 31):
        for x in range(start, start+5):
            for z in range(37, 41):
                assert qa.decor.full_name(block(x, 8, z))
                assert all(block(x, h, z) == air for h in range(9, 17))
    for mount in air_defence.mounts(name):
        x, y, z, mixed = mount
        rim = dict(air_defence.rim(name, *mount))
        assert len(rim) == (12 if mixed else 22)
        for i in range(x-4, x+5):
            for j in range(z-4, z+5):
                if max(abs(i-x), abs(j-z)) <= 3 or (i, y, j) in rim:
                    assert block(i, y-1, j) != air
                for h in range(y, 25):
                    assert block(i, h, j) == 'minecraft:' + rim.get((i, h, j), 'air')
        if y == 13:
            assert all(block(x, h, 4) == air for h in range(13, 25))
            assert all(block(x+1, h, 3) == 'minecraft:ladder' for h in range(8, 12))
            assert block(x+1, 12, 4) == 'minecraft:polished_andesite_slab'
            assert all(block(x+1, 13, j) == air for j in range(3, 7))
        else:
            side = -1 if x == 7 else 1
            assert all(block(x+side*i, h, 39) == air for i in range(2, 6) for h in (9, 10))
            assert all(block(x, h, 39) == air for h in (9, 10, 11))


def main():
    routes = {cell for *_, cell in qa.guards.route_cells()}
    x0,z0,x1,z1 = r.SOUTH_TURN
    assert x1-x0 == z1-z0 == 13 and x1 < 28 and z1 < 39
    roads = {**v.ROUTES, '14 south turn': r.SOUTH_TURN}
    skin = json.loads(r.SKIN.read_bytes())
    assert len(merge.FAMILIES) == 7 and len(merge.REGIONS) == 12
    for n in merge.FAMILIES:
        world = v.load(r.OUT / f'yard_{n}.nbt')[1]
        w = v.core_frame(world) if n == 'airfield' else world
        for region in merge.REGIONS:
            painted=w.copy()
            for (x,y,z),base,b in merge.changes(skin,n,region,20261222):
                if n=='airfield':x,z=x-16,z-32
                assert painted[x,y,z]['Name']=='minecraft:'+base
                painted[x,y,z]={'Name':'minecraft:'+b}
            qa.guards.check_posts(painted, n == 'airfield')
            for cell in routes:
                assert not qa.guards.cell_ok(painted, *cell, False), (n, region, cell)
            for t in range(4):
                rotated=v.rotate(painted,t)
                structure(rotated,n,t)
                decks(rotated,n,t)
                for x,z,xx,zz in roads.values():
                    for i in range(x,xx+1):
                        for j in range(z,zz+1):
                            assert rotated[v.rot_pos((i,0,j),t)]['Name']!=air
                            for h in range(1,5):assert rotated[v.rot_pos((i,h,j),t)]['Name'] in v.PASSABLE
                for spot in v.RESERVED.values():
                    (x,y,z),(xx,yy,zz)=spot['box']
                    for i in range(x,xx+1):
                        for j in range(z,zz+1):
                            assert rotated[v.rot_pos((i,0,j),t)]['Name']!=air
                            for h in range(y,yy+1):assert rotated[v.rot_pos((i,h,j),t)]['Name'] in v.PASSABLE
        print(n,'12 palettes x 4 rotations PASS')
    print('PASS 336')


if __name__ == '__main__':
    main()
