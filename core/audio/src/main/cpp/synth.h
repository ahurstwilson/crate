// Synth pads (Sampler) and tunes (Studio): a small built-in synth a pad can play instead of its slice.
// Ten starting sounds, each with two knobs: Tone (darker .. brighter) and Character (clean .. rich).
// Studio has a Kotlin copy of these sums (feature/sampler SynthVoice.kt): change both together. The pad's own attack, release, pitch, filter, volume and pan
// still apply on top, in engine.cpp. Plain C++ with no Android parts, so it can be tested anywhere.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace crate::synth {

enum Preset {
    kNone = 0, kBass = 1, kKeys = 2, kPad = 3, kPluck = 4,
    k808 = 5, kOrgan = 6, kBrass = 7, kStrings = 8, kLead = 9, kBell = 10,
};
constexpr int kPresets = 11;

// The note each sound plays when its pad is hit with pitch 0 (MIDI numbers: 48 is a low C,
// 60 middle C). Note mode treats this as the home note.
inline float baseNote(int preset) {
    switch (preset) {
        case kBass: return 48.f;  // its sub an octave lower, so it sounds a low C
        case kPad: return 48.f;
        case k808: return 36.f;   // a single deep sine
        case kBell: return 72.f;
        default: return 60.f;
    }
}

inline double noteHz(double note) { return 440.0 * std::pow(2.0, (note - 69.0) / 12.0); }

// Worked out once per buffer for a voice: everything that only changes when a knob moves.
struct Coefs {
    int preset = kNone;
    double inc[4] = {0, 0, 0, 0};  // oscillator steps, in cycles per frame
    float cutoff = 1000;        // low-pass cutoff before the filter envelope, Hz
    float envOctaves = 0;       // how far the filter envelope opens it, in octaves
    float envMul = 0;           // filter envelope: kept per frame (decays towards 0)
    float ampMul = 0;           // loudness decays towards [sustain] by this per frame
    float sustain = 1;
    float k = 1.4f;             // filter damping (lower rings more)
    float drive = 1;            // soft saturation amount (1 = clean)
    float bite = 0;             // keys: how bright the start of each note is
    float level = 0.3f;
    float rate = 48000;
    bool envUp = false;         // brass: the filter opens as the envelope dies (closed at the start)
    bool postFilter = false;    // 808: drive first, then the filter (so Tone shapes the grit)
    float pitchOctaves = 0;     // 808: the note starts this many octaves higher and drops (with the envelope)
    float vibrato = 0;          // strings, lead: pitch wobble, as a share of the pitch
    double lfoInc = 0;          // the wobble's speed, cycles per frame
    float vibratoIn = 1;        // the wobble fades in over this many frames
    float width = 0.5f;         // lead: the square's width (0.5 even; smaller is thinner)
    float partials[4] = {0, 0, 0, 0};  // organ: 2nd, 3rd, 4th and 8th harmonics' levels
    float fmRatio = 0, fmIndex = 0;    // bell: a second sine bending the first
};

// One voice's running state.
struct State {
    double ph[4] = {0, 0, 0, 0};
    double lfo = 0;
    float s1[2] = {0, 0}, s2[2] = {0, 0};
    float amp = 1, env = 1;
    float g = 0, a1 = 0, a2 = 0, a3 = 0;
    float fmul = 1;   // pitch change from the 808's drop and the wobble, worked out every 16 frames
    int frames = 0;
    int countdown = 0;
};

inline void start(State &s, uint32_t seed) {
    s = State();
    // Start the oscillators at different points so stacked notes don't all line up.
    for (int i = 0; i < 4; ++i) {
        seed = seed * 1664525u + 1013904223u;
        s.ph[i] = double(seed >> 8) / double(1u << 24);
    }
}

inline float perFrame(float seconds, float rate) {
    return seconds <= 0 ? 0.f : std::exp(-1.f / (seconds * rate));
}

// [hz] is the note's pitch; [tone] -1..1 (0 = as designed); [character] 0..1.
inline Coefs prepare(int preset, double hz, float tone, float character, float rate) {
    Coefs c;
    c.preset = preset;
    c.rate = rate;
    tone = std::clamp(tone, -1.f, 1.f);
    character = std::clamp(character, 0.f, 1.f);
    const float toneMul = std::pow(2.f, tone * 2.5f);
    auto cents = [](float ct) { return std::pow(2.0, ct / 1200.0); };
    hz = std::clamp(hz, 8.0, 12000.0);
    switch (preset) {
        case kBass:
            c.inc[0] = hz / rate;          // saw
            c.inc[1] = hz * 0.5 / rate;    // square, an octave down
            c.cutoff = 180.f * toneMul;
            c.envOctaves = 2.5f;
            c.envMul = perFrame(0.12f, rate);
            c.ampMul = perFrame(0.4f, rate);
            c.sustain = 0.75f;
            c.k = 0.9f;
            c.drive = 1.f + 3.f * character;
            c.level = 0.28f;
            break;
        case kKeys:
            c.inc[0] = hz / rate;
            // Tone works mostly through the bend (how bright the sine is), as a filter alone
            // has little to take away from it.
            c.cutoff = 2500.f * toneMul;
            c.envMul = perFrame(0.25f, rate);
            c.ampMul = perFrame(1.5f, rate);
            c.sustain = 0.2f;
            c.bite = (0.6f + 1.6f * character) * std::pow(2.f, tone * 1.5f);
            c.level = 0.26f;
            break;
        case kPad: {
            const float spread = 6.f + 20.f * character;
            c.inc[0] = hz / rate;
            c.inc[1] = hz * cents(spread) / rate;
            c.inc[2] = hz * cents(-spread) / rate;
            c.cutoff = 900.f * toneMul;
            c.ampMul = 0;   // straight to sustain: no decay
            c.sustain = 1.f;
            c.k = 1.3f;
            c.level = 0.15f;
            break;
        }
        case kPluck:
            c.inc[0] = hz / rate;
            c.inc[1] = hz * cents(4.f + 12.f * character) / rate;
            c.cutoff = 350.f * toneMul;
            c.envOctaves = 3.5f + 2.f * tone;  // brighter: a wider sweep at the start too
            c.envMul = perFrame(0.09f, rate);
            c.ampMul = perFrame(0.35f, rate);
            c.sustain = 0.f;
            c.k = 1.1f;
            c.drive = 1.f + 2.f * character;
            c.level = 0.25f;
            break;
        case k808:
            // A deep sine that starts higher and drops, made gritty by Character; Tone filters the grit.
            c.inc[0] = hz / rate;
            c.pitchOctaves = 1.f;
            c.envMul = perFrame(0.035f, rate);
            c.ampMul = perFrame(0.9f, rate);
            c.sustain = 0.f;
            c.postFilter = true;
            c.drive = 1.6f + 5.f * character;
            c.cutoff = 260.f * std::pow(2.f, tone * 3.5f);
            c.k = 1.2f;
            c.level = 0.3f;
            break;
        case kOrgan:
            // Stacked sines, like an organ's drawbars: Character pulls out the higher ones.
            c.inc[0] = hz / rate;
            c.partials[0] = 0.7f;
            c.partials[1] = 0.25f + 0.45f * character;
            c.partials[2] = (0.15f + 0.4f * character) * (1.f + 0.5f * tone);
            c.partials[3] = (0.05f + 0.25f * character) * (1.f + tone);
            c.cutoff = 1600.f * toneMul;
            c.ampMul = 0;
            c.sustain = 1.f;
            c.k = 1.4f;
            c.level = 0.15f;
            break;
        case kBrass: {
            // Two saws; the filter opens over the first moment of each note, as a horn does.
            const float spread = 3.f + 9.f * character;
            c.inc[0] = hz * cents(spread) / rate;
            c.inc[1] = hz * cents(-spread) / rate;
            c.cutoff = 300.f * toneMul;
            c.envUp = true;
            c.envOctaves = 2.8f;
            c.envMul = perFrame(0.06f, rate);
            c.ampMul = perFrame(0.5f, rate);
            c.sustain = 0.8f;
            c.k = 1.f;
            c.drive = 1.f + 3.f * character;
            c.level = 0.2f;
            break;
        }
        case kStrings: {
            // Three detuned saws, brighter than Pad, with a slow wobble that comes in as the note goes on.
            const float spread = 8.f + 14.f * character;
            c.inc[0] = hz / rate;
            c.inc[1] = hz * cents(spread) / rate;
            c.inc[2] = hz * cents(-spread) / rate;
            c.cutoff = 1800.f * toneMul;
            c.ampMul = 0;
            c.sustain = 1.f;
            c.k = 1.4f;
            c.vibrato = 0.002f + 0.003f * character;
            c.lfoInc = 5.5 / rate;
            c.vibratoIn = 0.4f * rate;
            c.level = 0.14f;
            break;
        }
        case kLead:
            // A square that gets thinner and grittier with Character, with a little wobble once the note has been held.
            // The width follows the square root of Character, so the change is spread along the whole knob
            // (a square only starts to sound thinner well away from even); the level makes up for the thinner
            // wave's lost loudness, so turning Character changes the sound, not how loud it is.
            c.inc[0] = hz / rate;
            c.width = 0.5f - 0.4f * std::sqrt(character);
            c.drive = 1.f + 1.5f * character;
            c.cutoff = 1500.f * toneMul * (1.f + character);
            c.envOctaves = 1.f;
            c.envMul = perFrame(0.15f, rate);
            c.ampMul = 0;
            c.sustain = 1.f;
            c.k = 1.1f;
            c.vibrato = 0.004f;
            c.lfoInc = 5.f / rate;
            c.vibratoIn = 0.35f * rate;
            c.level = 0.2f / (2.f * std::sqrt(c.width * (1.f - c.width)));
            break;
        case kBell:
            // A sine bent by another four times as fast (FM), which gives the glassy ring; it rings away.
            // A whole-number ratio keeps it in tune (an uneven one sounds an octave out).
            c.inc[0] = hz / rate;
            c.fmRatio = 4.f;
            c.inc[1] = hz * c.fmRatio / rate;
            c.fmIndex = (0.8f + 2.5f * character) * std::pow(2.f, tone * 1.2f);
            c.cutoff = 6000.f * toneMul;
            c.envMul = perFrame(0.6f, rate);
            c.ampMul = perFrame(1.4f, rate);
            c.sustain = 0.f;
            c.k = 1.4f;
            c.level = 0.26f;
            break;
        default:
            break;
    }
    // The filter follows the note, so higher notes aren't muffled away (and low ones not harsh).
    if (preset != kNone) c.cutoff *= float(std::clamp(hz / noteHz(baseNote(preset)), 0.125, 8.0));
    return c;
}

// Removes the click in a jump of a saw or square (PolyBLEP), so high notes don't sound harsh.
inline float blep(double t, double dt) {
    if (dt <= 0) return 0;
    if (t < dt) { const double x = t / dt; return float(x + x - x * x - 1.0); }
    if (t > 1.0 - dt) { const double x = (t - 1.0) / dt; return float(x * x + x + x + 1.0); }
    return 0;
}

inline float saw(double t, double dt) { return float(2.0 * t - 1.0) - blep(t, dt); }

inline float square(double t, double dt) {
    double t2 = t + 0.5;
    if (t2 >= 1.0) t2 -= 1.0;
    return (t < 0.5 ? 1.f : -1.f) + blep(t, dt) - blep(t2, dt);
}

// A square [w] wide (0.5 even): high for the first [w] of each cycle.
inline float pulse(double t, double dt, double w) {
    double t2 = t + 1.0 - w;
    if (t2 >= 1.0) t2 -= 1.0;
    return (t < w ? 1.f : -1.f) + blep(t, dt) - blep(t2, dt) - float(2.0 * w - 1.0);  // minus its average, so it stays centred
}

inline void advance(double &ph, double inc) {
    ph += inc;
    if (ph >= 1.0) ph -= std::floor(ph);
}

// True once the sound has died away by itself (sounds with no sustain), so the voice can stop.
inline bool finished(const State &s, const Coefs &c) { return c.sustain <= 0 && s.amp < 1e-4f; }

// One frame of sound, stereo, about -10 dB at its loudest, so a three-note chord still has room.
inline void tick(State &s, const Coefs &c, float &left, float &right) {
    constexpr float kTwoPi = 6.28318530718f;
    // Worked out every 16 frames: the filter, and the pitch change (808 drop, wobble).
    if (--s.countdown <= 0) {
        s.countdown = 16;
        const float open = c.envUp ? 1.f - s.env : s.env;
        const float fc = std::min(c.cutoff * std::exp2(c.envOctaves * open), c.rate * 0.45f);
        s.g = std::tan(3.14159265359f * std::max(fc, 20.f) / c.rate);
        s.a1 = 1.f / (1.f + s.g * (s.g + c.k));
        s.a2 = s.g * s.a1;
        s.a3 = s.g * s.a2;
        float m = 1.f;
        if (c.pitchOctaves != 0) m *= std::exp2(c.pitchOctaves * s.env);
        if (c.vibrato > 0) m *= 1.f + c.vibrato * std::min(1.f, s.frames / c.vibratoIn) * std::sin(kTwoPi * float(s.lfo));
        s.fmul = m;
    }
    const double fm = s.fmul;
    float l = 0, r = 0;
    switch (c.preset) {
        case kBass: {
            const float x = 0.7f * saw(s.ph[0], c.inc[0]) + 0.6f * square(s.ph[1], c.inc[1]);
            advance(s.ph[0], c.inc[0]);
            advance(s.ph[1], c.inc[1]);
            l = r = x;
            break;
        }
        case kKeys: {
            // A sine whose start is brightened by a second sine bending it (a little like an electric piano).
            const float p = float(s.ph[0]);
            // Some bend stays after the start, so Tone is heard all through the note.
            const float x = std::sin(kTwoPi * p + c.bite * (0.25f + s.env) * std::sin(kTwoPi * p)) + 0.25f * std::sin(2.f * kTwoPi * p);
            advance(s.ph[0], c.inc[0]);
            l = r = x * 0.8f;
            break;
        }
        case kPad: {
            const float a = saw(s.ph[0], c.inc[0]), b = saw(s.ph[1], c.inc[1]), d = saw(s.ph[2], c.inc[2]);
            for (int i = 0; i < 3; ++i) advance(s.ph[i], c.inc[i]);
            l = a + 0.8f * b + 0.45f * d;  // the detuned copies lean left and right
            r = a + 0.45f * b + 0.8f * d;
            break;
        }
        case kPluck: {
            const float x = 0.6f * saw(s.ph[0], c.inc[0]) + 0.5f * square(s.ph[1], c.inc[1]);
            advance(s.ph[0], c.inc[0]);
            advance(s.ph[1], c.inc[1]);
            l = r = x;
            break;
        }
        case k808: {
            const double inc = c.inc[0] * fm;
            l = r = std::sin(kTwoPi * float(s.ph[0]));
            advance(s.ph[0], inc);
            break;
        }
        case kOrgan: {
            // The harmonics from one sine and cosine (sin(n x) by the usual step), so it costs little.
            const float p = kTwoPi * float(s.ph[0]);
            const float s1v = std::sin(p), c2 = 2.f * std::cos(p);
            const float s2v = c2 * s1v, s3v = c2 * s2v - s1v, s4v = c2 * s3v - s2v;
            const float s8v = 2.f * s4v * (1.f - 2.f * s2v * s2v);  // sin 8x = 2 sin 4x cos 4x
            const float x = c.partials[0] * s1v + c.partials[1] * s2v + c.partials[2] * s3v + c.partials[3] * (0.6f * s4v + 0.4f * s8v);
            advance(s.ph[0], c.inc[0]);
            l = r = x;
            break;
        }
        case kBrass: {
            const float a = saw(s.ph[0], c.inc[0]), b = saw(s.ph[1], c.inc[1]);
            advance(s.ph[0], c.inc[0]);
            advance(s.ph[1], c.inc[1]);
            l = a + 0.7f * b;
            r = 0.7f * a + b;
            break;
        }
        case kStrings: {
            const double i0 = c.inc[0] * fm, i1 = c.inc[1] * fm, i2 = c.inc[2] * fm;
            const float a = saw(s.ph[0], i0), b = saw(s.ph[1], i1), d = saw(s.ph[2], i2);
            advance(s.ph[0], i0);
            advance(s.ph[1], i1);
            advance(s.ph[2], i2);
            l = a + 0.85f * b + 0.4f * d;
            r = a + 0.4f * b + 0.85f * d;
            break;
        }
        case kLead: {
            const double inc = c.inc[0] * fm;
            l = r = 0.8f * pulse(s.ph[0], inc, c.width);
            advance(s.ph[0], inc);
            break;
        }
        case kBell: {
            const float m = std::sin(kTwoPi * float(s.ph[1]));
            l = r = std::sin(kTwoPi * float(s.ph[0]) + c.fmIndex * (0.15f + s.env) * m);
            advance(s.ph[0], c.inc[0]);
            advance(s.ph[1], c.inc[1]);
            break;
        }
        default:
            left = right = 0;
            return;
    }

    float in[2] = {l, r};
    auto drive = [&] {
        if (c.drive > 1.01f) {
            const float norm = 1.f / std::tanh(c.drive);
            for (float &x : in) x = std::tanh(x * c.drive) * norm;
        }
    };
    if (c.postFilter) drive();
    // Low-pass (state-variable), opened by the filter envelope.
    for (int ch = 0; ch < 2; ++ch) {
        const float v3 = in[ch] - s.s2[ch];
        const float v1 = s.a1 * s.s1[ch] + s.a2 * v3;
        const float v2 = s.s2[ch] + s.a2 * s.s1[ch] + s.a3 * v3;
        s.s1[ch] = 2 * v1 - s.s1[ch];
        s.s2[ch] = 2 * v2 - s.s2[ch];
        in[ch] = v2;
    }
    if (!c.postFilter) drive();
    const float gain = c.level * s.amp;
    left = in[0] * gain;
    right = in[1] * gain;

    s.env *= c.envMul;
    s.amp = c.sustain + (s.amp - c.sustain) * c.ampMul;
    if (c.lfoInc > 0) advance(s.lfo, c.lfoInc);
    ++s.frames;
}

}  // namespace crate::synth
