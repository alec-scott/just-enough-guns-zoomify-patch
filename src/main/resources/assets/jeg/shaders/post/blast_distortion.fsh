#version 330

// The shock front of a blast bending the light behind it (BlastDistortion). Each pixel's view ray is traced against
// every front's sphere; the ray is turned toward the sphere's centre by the gradient of the compressed layer's column
// density at its closest approach, then the finished frame is read along the turned ray. Over it, the white of the
// compressed air condensing just behind the front, swept outward with it.

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;
uniform sampler2D SceneDepthSampler;

layout(std140) uniform BlastInfo {
    mat4 InvViewProj;   // clip -> direction from the camera (rotation and projection only)
    mat4 ViewProj;      // direction -> clip
    vec4 Info;          // x: number of fronts, y: 1 when SceneDepthSampler holds this frame's level depth
    vec4 Front[4];      // xyz: centre relative to the camera, w: radius
    vec4 Shape[4];      // x: layer thickness, y: bend (radians), z: 1 for a dome on the ground, w: ground height relative to the camera
    vec4 Mist[4];       // x: condensation strength, y: its brightness (daylight), z: noise seed
    vec4 Push[4];       // xyz: the way the hit pushed the front, w: how much (faded as it spreads)
    vec4 LobeA[4];      // xyz, w: the blast's own lobes (direction, amplitude)
    vec4 LobeB[4];
};

float lobe(vec4 l, vec3 n) {
    float c = dot(n, l.xyz);
    return l.w * (1.5 * c * c - 0.5);
}

in vec2 texCoord;

out vec4 fragColor;

// Column density through a thin shell against how far inside the limb the ray passes, in layer thicknesses (u > 0
// inside): a sharp edge outside, the limb's peak, then a slow fall across the face.
float column(float u) {
    return u < 0.0 ? exp(-2.2 * u * u) : inversesqrt(1.0 + 0.6 * u);
}

float hash(vec3 p) {
    p = fract(p * 0.3183099 + 0.1);
    p *= 17.0;
    return fract(p.x * p.y * p.z * (p.x + p.y + p.z));
}

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(mix(hash(i), hash(i + vec3(1, 0, 0)), f.x), mix(hash(i + vec3(0, 1, 0)), hash(i + vec3(1, 1, 0)), f.x), f.y),
               mix(mix(hash(i + vec3(0, 0, 1)), hash(i + vec3(1, 0, 1)), f.x), mix(hash(i + vec3(0, 1, 1)), hash(i + vec3(1, 1, 1)), f.x), f.y), f.z);
}

float clouds(vec3 p) {
    return 0.55 * noise(p) + 0.3 * noise(p * 2.13 + 7.1) + 0.15 * noise(p * 4.37 + 3.7);
}

void main() {
    // The hand: the level's depth is cleared before it is drawn, so only the hand stands in front of the far plane here.
    if (texture(DepthSampler, texCoord).r < 1.0) {
        fragColor = vec4(texture(InSampler, texCoord).rgb, 1.0);
        return;
    }
    vec4 farPoint = InvViewProj * vec4(texCoord * 2.0 - 1.0, 1.0, 1.0);
    vec3 dir = normalize(farPoint.xyz / farPoint.w);
    vec3 bend = vec3(0.0);
    float shade = 0.0;
    float mistAlpha = 0.0;
    float mistLight = 0.0;
    int count = int(Info.x + 0.5);
    float sceneDepth = Info.y > 0.5 ? texture(SceneDepthSampler, texCoord).r : 1.0;
    for (int i = 0; i < 4; i++) {
        if (i >= count) {
            break;
        }
        vec3 centre = Front[i].xyz;
        float width = Shape[i].x;
        float along = dot(centre, dir);
        if (along <= 0.0) {
            continue;
        }
        vec3 closest = dir * along;
        vec3 toCentre = centre - closest;
        float miss = length(toCentre);
        // Lopsided by the hit and lumpy by the blast's own lobes, toward where this ray passes the centre.
        vec3 outward = miss > 1.0e-3 ? -toCentre / miss : -dir;
        float shape = clamp(1.0 + Push[i].w * dot(outward, Push[i].xyz) + lobe(LobeA[i], outward) + lobe(LobeB[i], outward), 0.6, 1.6);
        float radius = Front[i].w * shape;
        float u = (radius - miss) / width;
        if (u < -3.0 || u > 400.0) {
            continue;
        }
        // Hidden behind anything nearer than the shell where this ray meets it (the near side from outside, the far side
        // from within).
        float chord = sqrt(max(radius * radius - miss * miss, 0.0));
        float inside = dot(centre, centre) < radius * radius ? 1.0 : 0.0;
        float reach = inside > 0.5 ? along + chord : max(along - chord, 0.05);
        vec4 shellClip = ViewProj * vec4(dir * reach, 1.0);
        if (sceneDepth < shellClip.z / shellClip.w * 0.5 + 0.5 - 1.0e-5) {
            continue;
        }
        float fade = 1.0;
        float low = 1.0;
        if (Shape[i].z > 0.5) {
            // A dome on the ground: what would lie below the ground is not there.
            float height = closest.y - Shape[i].w;
            fade = smoothstep(-0.4 * width, 1.2 * width, height);
            // The condensation hangs thickest low down, where the air is pushed along the ground.
            low = 1.0 + 0.9 * exp(-max(height, 0.0) / (0.3 * radius));
        }
        if (u < 60.0) {
            float gradient = (column(u + 0.04) - column(u - 0.04)) * 12.5;
            float turn = gradient * Shape[i].y * fade;
            bend += toCentre / max(miss, 1.0e-3) * turn;
            shade += turn;
        }

        // The condensation: a layer a few thicknesses deep just inside the front, seen thick along the limb and fading fast
        // across the face (the fireball shows through); cloudy, its pattern fixed to the shell (scaled with it) so it streams outward as the front grows.
        float strength = Mist[i].x;
        if (strength > 0.0) {
            float v = (radius - miss) / (width * 3.4) - 0.35;
            float layer = v < 0.0 ? exp(-3.0 * v * v) : exp(-1.1 * v);
            float cloud = clouds(-toCentre / radius * 6.0 + Mist[i].z);
            float wisps = smoothstep(0.28, 0.78, cloud);
            // From inside, only the far side's thin face is left: a sheet across the whole view otherwise.
            // Thicker where the front was pushed out further, thinner where it lags: the cloud is never an even ring.
            float lumps = clamp(1.0 + 3.0 * (shape - 1.0), 0.3, 2.0);
            float a = layer * (0.35 + 0.9 * wisps) * strength * low * fade * lumps * (inside > 0.5 ? 0.3 : 1.0);
            mistAlpha = 1.0 - (1.0 - mistAlpha) * (1.0 - clamp(a, 0.0, 0.92));
            mistLight = max(mistLight, Mist[i].y);
        }
    }
    vec3 bent = normalize(dir + bend);
    vec4 clip = ViewProj * vec4(bent, 1.0);
    vec2 uv = clamp(clip.xy / clip.w * 0.5 + 0.5, vec2(0.0), vec2(1.0));
    vec3 colour = texture(InSampler, uv).rgb;
    // Where the layer gathers the light the scene brightens a touch, where it spreads it, it dims: the faint
    // bright-dark double edge of a shock front in footage.
    colour *= 1.0 + clamp(shade * 1.5, -0.035, 0.035);
    // Condensed air: bright white in daylight, a dull grey at night.
    vec3 mistColour = vec3(0.92, 0.93, 0.95) * mix(0.14, 1.0, mistLight);
    colour = mix(colour, mistColour, mistAlpha);
    fragColor = vec4(colour, 1.0);
}
