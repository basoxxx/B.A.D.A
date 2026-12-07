// Prova della catena voce sul PC: g++ -O2 -std=c++17 -I../app/src/main/cpp dsp_test.cpp && ./a.out
#include "dsp.h"
#include <cstdio>
#include <cstdlib>

static int failures = 0;
static void check(bool ok, const char* what, double got) {
    std::printf("%s %-48s %.2f\n", ok ? "OK  " : "FAIL", what, got);
    if (!ok) ++failures;
}

// Frequenza misurata con il rilevatore stesso sull'ultimo mezzo secondo.
static float measure(const std::vector<float>& x, float sr) {
    dsp::PitchDetector d; d.init(sr);
    float last = 0;
    for (size_t i = x.size() / 2; i < x.size(); ++i) if (d.push(x[i]) && d.hz() > 0) last = d.hz();
    return last;
}

static std::vector<float> tone(float hz, float sr, float secs) {
    std::vector<float> v(size_t(sr * secs));
    for (size_t i = 0; i < v.size(); ++i) {
        float t = float(i) / sr;  // tono con armoniche, più simile a una voce di una sinusoide
        v[i] = 0.3f * std::sin(2 * dsp::kPi * hz * t) + 0.15f * std::sin(4 * dsp::kPi * hz * t) + 0.07f * std::sin(6 * dsp::kPi * hz * t);
    }
    return v;
}

int main() {
    const float sr = 48000;
    for (float hz : {82.f, 150.f, 228.f, 440.f, 700.f}) {
        float got = measure(tone(hz, sr, 1), sr);
        char label[64]; std::snprintf(label, sizeof label, "rilevamento %.0f Hz", hz);
        check(std::fabs(got - hz) / hz < 0.01f, label, got);
    }
    check(dsp::snapToScale(57.62f, dsp::scaleMask(0, 0)) == 57.f, "Do maggiore: 57.62 -> La (57)", dsp::snapToScale(57.62f, dsp::scaleMask(0, 0)));
    check(dsp::snapToScale(60.7f, dsp::scaleMask(9, 1)) == 60.f, "La minore: 60.7 -> Do (60)", dsp::snapToScale(60.7f, dsp::scaleMask(9, 1)));

    // Autotune: 228 Hz (La un po' crescente) in Do maggiore deve uscire a 220 Hz.
    for (auto speed : {1.0f, 0.4f}) {
        dsp::AutoTune at; at.init(sr); at.setScale(0, 0); at.setSpeed(speed); at.setAmount(1);
        auto in = tone(228, sr, 2);
        std::vector<float> out(in.size());
        for (size_t i = 0; i < in.size(); ++i) out[i] = at.process(in[i]);
        float got = measure(out, sr);
        char label[64]; std::snprintf(label, sizeof label, "autotune 228 Hz -> 220 Hz (velocita %.1f)", speed);
        check(std::fabs(got - 220.f) < 2.f, label, got);
    }
    // Catena completa: niente NaN, niente esplosioni.
    dsp::VoiceChain chain; chain.init(sr);
    auto in = tone(196, sr, 2);
    float peak = 0; bool finite = true;
    for (float x : in) { float y = chain.process(x); finite &= std::isfinite(y); peak = std::max(peak, std::fabs(y)); }
    check(finite && peak < 4.f && peak > 0.05f, "catena completa: uscita sana (picco)", peak);
    return failures ? 1 : 0;
}
