"""Final structural pass in yard-local coordinates."""

FRAMES = {
    'field': ('stripped_spruce_log', 'spruce_planks'),
    'stockade': ('stripped_dark_oak_log', 'dark_oak_planks'),
    'depot': ('stripped_spruce_log', 'spruce_planks'),
    'highland': ('stripped_dark_oak_log', 'stone_bricks'),
    'kasbah': ('stripped_jungle_log', 'cut_sandstone'),
    'polar': ('polished_deepslate', 'white_concrete'),
    'airfield': ('polished_deepslate', 'light_gray_concrete'),
}


def apply(g, name):
    dx, dz = (16, 32) if name == 'airfield' else (0, 0)
    put = g['put']
    beam, infill = FRAMES[name]

    def grain(axis):
        return {'axis': axis} if beam.endswith('_log') else {}

    for start in (3, 30):
        for x in range(start, start + 15):
            if g['grid'][x+dx, 6, 39+dz][0] == 'minecraft:air':
                put(x+dx, 6, 39+dz, beam, **grain('x'))
            if g['grid'][x+dx, 7, 39+dz][0] == 'minecraft:air':
                put(x+dx, 7, 39+dz, infill)

    # Mirror the opposite gate jamb, including the family-specific foot and hazard stripe.
    for y in range(1, 5):
        g['grid'][17+dx, y, 39+dz] = g['grid'][30+dx, y, 39+dz]
    for z in range(39, 45):
        put(17+dx, 5, z+dz, beam, **grain('z'))

    # The south wall prevents a straight approach to the north flight.
    g['stairs'](22+dx, 1, 10+dz, 'west', 'polished_andesite')
    put(21+dx, 1, 10+dz, 'polished_andesite')
    for i in range(1, 5):
        put(22+i+dx, 5+i, 4+dz, 'polished_andesite')
        put(27+dx, 10+i, 5+i+dz, 'polished_andesite')
