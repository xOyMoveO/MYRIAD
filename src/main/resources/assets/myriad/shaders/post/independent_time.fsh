#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D InSampler;
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    vec3 color = texture(InSampler, texCoord).rgb;
    float light = dot(color, vec3(0.2126, 0.7152, 0.0722));
    float brass = min(color.r - color.b, color.g - color.b);
    float jade = min(color.g - color.r, color.b - color.r);
    float accent = smoothstep(0.09, 0.28, max(brass, jade)) * smoothstep(0.38, 0.78, light);
    vec3 silver = vec3(0.88, 0.95, 1.0) * light;
    fragColor = vec4(mix(silver, color, 0.09 + 0.91 * accent), 1.0);
}
