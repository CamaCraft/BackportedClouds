#version 150

// Vanilla's position_tex_color_normal (the cloud shader of 1.20.1) with the horizon fade of 1.21.6 and later: no
// colour fog; each cloud's opacity falls in a straight line with its distance from the camera, gone at FogEnd (the
// cloud fog distance). Vanilla: color.a *= 1 - linear_fog_value(vertexDistance, 0, FogCloudsEnd).

uniform sampler2D Sampler0;

uniform vec4 ColorModulator;
uniform float FogEnd;
uniform float PlanetBelowAlpha;
uniform vec4 PlanetBelow;
uniform float PlanetGround;

in vec2 texCoord0;
in float vertexDistance;
in vec3 cloudRel;
in vec4 vertexColor;
in vec4 normal;

out vec4 fragColor;

// The clouds fade into VS Genesis' planet below as it fades in (Backported Clouds 1.0.7): alpha is the planet's own
// fade-in, the cloud's opacity goes with it from 32 blocks off on (all of it from 96), as the far world fades into the
// planet (Space Events), and the planet's own painted clouds take their place.
float planet_below_fade(float distance, float alpha) {
    return 1.0 - clamp(alpha, 0.0, 1.0) * smoothstep(32.0, 96.0, distance);
}

// VS Genesis' planet below drawn as the ground (Space Events 0.1.11, Backported Clouds 1.0.11): the world's clouds are the
// planet's clouds. By PlanetGround (0 near the ground, 1 high up) they end at the planet's edge (PlanetBelow: its centre
// from the camera and half width, in the world's axes) and no longer thin with their distance from the camera: from above
// all of the planet's clouds are seen.
float planet_ground_edge(vec3 rel) {
    // seen from over the clouds: where the eye meets the ground behind the cloud, so the clouds end on the planet's
    // outline as it is seen and not 130 blocks over it
    vec2 at = rel.xz;
    float ground = PlanetBelow.y + PlanetBelow.w;
    if (rel.y < -1.0 && ground < rel.y) {
        at *= ground / rel.y;
    }
    float m = max(abs(at.x - PlanetBelow.x), abs(at.y - PlanetBelow.z)) / max(PlanetBelow.w, 1.0);
    return 1.0 - smoothstep(0.96, 1.0, m);
}

void main() {
    vec4 color = texture(Sampler0, texCoord0) * vertexColor * ColorModulator;
    if (color.a < 0.1) {
        discard;
    }
    float fade = 1.0 - clamp(vertexDistance / max(FogEnd, 1.0), 0.0, 1.0);
    if (PlanetGround > 0.0) {
        fade = mix(fade, 1.0, PlanetGround) * mix(1.0, planet_ground_edge(cloudRel), PlanetGround);
    }
    color.a *= fade;
    color.a *= planet_below_fade(vertexDistance, PlanetBelowAlpha);
    fragColor = color;
}
