#version 330
uniform sampler2D InSampler;
uniform sampler2D SceneDepthSampler;
layout(std140) uniform SensorInfo {
    vec4 Bounds[96];
    mat4 InvViewProj;
    vec4 Info;
};
in vec2 texCoord;
out vec4 fragColor;

void main() {
    float luma = dot(texture(InSampler, texCoord).rgb, vec3(0.2126, 0.7152, 0.0722));
    float grain = fract(52.982 * fract(dot(gl_FragCoord.xy + Info.z, vec2(0.06711, 0.00584)))) - 0.5;
    float value = luma * 1.07 + grain * 0.055;
    bool thermal = Info.x > 0.5;
    if (Info.w > 0.5) {
        vec2 offset = texCoord - 0.5;
        float falloff = 1.0 - 0.52 * dot(offset, offset);
        float grey = smoothstep(0.0, 0.92, luma);
        value = thermal ? 0.055 + 0.64 * sqrt(grey) : 0.025 + 0.95 * grey;
        value = value * falloff + grain * 0.052;
    } else if (thermal) {
        value = 0.045 + luma * 0.35 + grain * 0.018;
    }
    if (thermal && Info.y > 0.0) {
        float d = texture(SceneDepthSampler, texCoord).r;
        vec4 p = InvViewProj * vec4(texCoord * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
        vec3 pos = p.xyz / p.w;
        // Only surfaces actually drawn inside a mob's bounds can be hot.
        for (int i = 0; i < int(Info.y); ++i) {
            vec4 b = Bounds[2*i];
            vec3 delta = abs(pos - b.xyz);
            if (max(delta.x, delta.z) <= b.w && delta.y < Bounds[2*i+1].x) {
                value = 0.81 + 0.19 * luma;
                break;
            }
        }
    }
    fragColor = vec4(vec3(value), 1.0);
}
