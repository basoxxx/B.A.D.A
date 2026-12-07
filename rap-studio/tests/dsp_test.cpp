// Prova della catena voce sul PC: g++ -O2 -std=c++17 -I../app/src/main/cpp dsp_test.cpp && ./a.out
// Opzionale: ./a.out --wav cartella  scrive esempi audio da ascoltare.
#include "dsp.h"
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>

static int failures = 0;
static void check(bool ok, const char* what, double got) {
    std::printf("%s %-58s %.3f\n", ok ? "OK  " : "FAIL", what, got);
    if (!ok) ++failures;
}

static const float SR = 48000;

// Frequenza misurata con il rilevatore stesso sull'ultimo terzo del segnale.
static float measure(const std::vector<float>& x, float sr = SR) {
    dsp::PitchDetector d; d.init(sr);
    float last = 0;
    for (size_t i = x.size() * 2 / 3; i < x.size(); ++i) if (d.push(x[i]) && d.hz() > 0) last = d.hz();
    return last;
}

static float rms(const std::vector<float>& x, size_t from, size_t to) {
    double e = 0;
    for (size_t i = from; i < to; ++i) e += double(x[i]) * x[i];
    return float(std::sqrt(e / double(to - from)));
}

// Vocale sintetica: impulsi glottali filtrati da due formanti (simile a una "a"), con vibrato opzionale.
static std::vector<float> vowel(float hz, float secs, float vibrato = 0, float glideTo = 0) {
    size_t n = size_t(SR * secs);
    std::vector<float> v(n);
    dsp::Biquad f1, f2;
    f1.peak(SR, 800, 4, 18); f2.peak(SR, 1200, 4, 14);
    double phase = 0;
    for (size_t i = 0; i < n; ++i) {
        float t = float(i) / SR;
        float f = glideTo > 0 ? hz * std::pow(glideTo / hz, t / secs) : hz;
        f *= 1 + vibrato * std::sin(2 * dsp::kPi * 5.5f * t);
        phase += f / SR;
        if (phase >= 1) phase -= 1;
        float src = float(std::exp(-phase * 12) - 0.08);  // impulso glottale semplificato
        v[i] = 0.05f * f2.process(f1.process(src));
    }
    return v;
}

static std::vector<float> tone(float hz, float secs, float amp = 0.3f) {
    std::vector<float> v(size_t(SR * secs));
    for (size_t i = 0; i < v.size(); ++i) v[i] = amp * std::sin(2 * dsp::kPi * hz * float(i) / SR);
    return v;
}

static std::vector<float> runAutotune(const std::vector<float>& in, int key, int mode, float speed, int harmony = 0, float hmix = 0) {
    dsp::AutoTune at; at.init(SR); at.setScale(key, mode); at.setSpeed(speed); at.setAmount(1); at.setHarmony(harmony, hmix);
    std::vector<float> out(in.size());
    for (size_t i = 0; i < in.size(); ++i) out[i] = at.process(in[i]);
    return out;
}

static void writeWav(const std::string& path, const std::vector<float>& x) {
    FILE* f = std::fopen(path.c_str(), "wb");
    if (!f) return;
    auto u32 = [&](uint32_t v) { std::fwrite(&v, 4, 1, f); };
    auto u16 = [&](uint16_t v) { std::fwrite(&v, 2, 1, f); };
    std::fwrite("RIFF", 1, 4, f); u32(uint32_t(36 + x.size() * 2)); std::fwrite("WAVEfmt ", 1, 8, f);
    u32(16); u16(1); u16(1); u32(uint32_t(SR)); u32(uint32_t(SR * 2)); u16(2); u16(16);
    std::fwrite("data", 1, 4, f); u32(uint32_t(x.size() * 2));
    for (float s : x) { int16_t v = int16_t(std::clamp(s, -1.f, 1.f) * 32767); std::fwrite(&v, 2, 1, f); }
    std::fclose(f);
}

int main(int argc, char** argv) {
    // --- rilevamento ---
    for (float hz : {82.f, 150.f, 228.f, 440.f, 700.f}) {
        float got = measure(vowel(hz, 1));
        char label[64]; std::snprintf(label, sizeof label, "rilevamento vocale %.0f Hz", hz);
        check(std::fabs(got - hz) / hz < 0.01f, label, got);
    }

    // --- scale ---
    check(dsp::snapToScale(57.62f, dsp::scaleMask(0, 0)) == 57.f, "Do maggiore: 57.62 -> La (57)", dsp::snapToScale(57.62f, dsp::scaleMask(0, 0)));
    check(dsp::snapToScale(60.7f, dsp::scaleMask(9, 1)) == 60.f, "La minore: 60.7 -> Do (60)", dsp::snapToScale(60.7f, dsp::scaleMask(9, 1)));
    check(dsp::scaleStep(60, 2, dsp::scaleMask(0, 0)) == 64, "terza sopra Do in Do maggiore = Mi", dsp::scaleStep(60, 2, dsp::scaleMask(0, 0)));
    check(dsp::scaleStep(57, 2, dsp::scaleMask(9, 1)) == 60, "terza sopra La in La minore = Do", dsp::scaleStep(57, 2, dsp::scaleMask(9, 1)));
    check(dsp::scaleStep(62, 4, dsp::scaleMask(0, 0)) == 69, "quinta sopra Re in Do maggiore = La", dsp::scaleStep(62, 4, dsp::scaleMask(0, 0)));

    // --- PSOLA: a rapporto 1 deve restituire il segnale (ritardato) quasi identico ---
    {
        dsp::Psola ps; ps.init(SR);
        auto in = vowel(180, 1.5f);
        std::vector<float> out(in.size()), ref(in.size());
        // periodo fisso noto: ricostruzione su grani intonati
        ps.setPeriod(SR / 180.f); ps.setVoice(0, 1.f, 1.f); ps.setVoice(1, 1.f, 0.f);
        for (size_t i = 0; i < in.size(); ++i) { float d; out[i] = ps.process(in[i], &d); ref[i] = d; }
        double err = 0, sig = 0;
        for (size_t i = in.size() / 2; i < in.size(); ++i) { err += (out[i] - ref[i]) * (out[i] - ref[i]); sig += ref[i] * ref[i]; }
        float snr = float(10 * std::log10(sig / std::max(err, 1e-12)));
        check(snr > 25, "PSOLA rapporto 1: ricostruzione (SNR dB)", snr);
        check(ps.latency() < int(SR * 0.036f), "PSOLA latenza < 36 ms (campioni)", ps.latency());
    }

    // --- autotune: La crescente (228 Hz) in Do maggiore -> 220 Hz, a varie velocità ---
    for (float speed : {1.0f, 0.6f, 0.2f}) {
        auto in = vowel(228, 2.5f);
        auto out = runAutotune(in, 0, 0, speed);
        float got = measure(out);
        char label[80]; std::snprintf(label, sizeof label, "autotune 228 -> 220 Hz (velocita %.1f)", speed);
        check(std::fabs(got - 220.f) < 1.5f, label, got);
        float g = rms(out, out.size() / 2, out.size()) / rms(in, in.size() / 2, in.size());
        std::snprintf(label, sizeof label, "  volume conservato (rapporto) v=%.1f", speed);
        check(g > 0.75f && g < 1.3f, label, g);
    }
    // nota bassa (voce maschile): Mi2 crescente
    {
        auto out = runAutotune(vowel(84, 2.5f), 0, 0, 1);  // 84 Hz è più vicino al Mi2 che al Fa2
        float got = measure(out);
        check(std::fabs(got - 82.41f) < 1.2f, "autotune voce bassa 84 -> 82.4 Hz (Mi2)", got);
    }
    // con vibrato e velocità massima il vibrato sparisce (effetto robot)
    {
        auto out = runAutotune(vowel(220, 3, 0.02f), 0, 0, 1);
        dsp::PitchDetector d; d.init(SR);
        float lo = 1e9f, hi = 0;
        for (size_t i = out.size() / 2; i < out.size(); ++i) if (d.push(out[i]) && d.hz() > 0) { lo = std::min(lo, d.hz()); hi = std::max(hi, d.hz()); }
        float cents = 1200 * std::log2(hi / lo);
        check(cents < 25, "robot: vibrato ±2% schiacciato (escursione in cent)", cents);
    }
    // armonia: la voce di armonia esiste ed è sana
    {
        auto in = vowel(220, 2);
        auto out = runAutotune(in, 0, 0, 1, dsp::AutoTune::H_THIRD, 1);
        bool finite = true; for (float v : out) finite &= std::isfinite(v);
        float g = rms(out, out.size() / 2, out.size()) / rms(in, in.size() / 2, in.size());
        check(finite && g > 1.1f, "armonia terza: aggiunge una voce (volume x)", g);
    }

    // --- gate ---
    {
        dsp::Gate g; g.init(SR); g.setAmount(0.5f);
        auto quiet = tone(300, 1, 0.002f), loud = tone(300, 1, 0.3f);
        std::vector<float> a(quiet.size()), b(loud.size());
        for (size_t i = 0; i < quiet.size(); ++i) a[i] = g.process(quiet[i]);
        for (size_t i = 0; i < loud.size(); ++i) b[i] = g.process(loud[i]);
        float rq = rms(a, a.size() / 2, a.size()) / 0.002f * 1.414f, rl = rms(b, b.size() / 2, b.size()) / 0.3f * 1.414f;
        check(rq < 0.1f, "gate: rumore a -54 dB abbassato (guadagno)", rq);
        check(rl > 0.95f, "gate: voce forte passa (guadagno)", rl);
    }
    // --- de-esser ---
    {
        dsp::DeEsser d; d.init(SR); d.setAmount(1);
        auto s = tone(8000, 0.5f, 0.4f), v = tone(500, 0.5f, 0.4f);
        std::vector<float> a(s.size()), b(v.size());
        for (size_t i = 0; i < s.size(); ++i) a[i] = d.process(s[i]);
        d.init(SR);
        for (size_t i = 0; i < v.size(); ++i) b[i] = d.process(v[i]);
        float ga = rms(a, a.size() / 2, a.size()) / rms(s, 0, s.size()), gb = rms(b, b.size() / 2, b.size()) / rms(v, 0, v.size());
        check(ga < 0.45f, "de-esser: 's' a 8 kHz abbassata (guadagno)", ga);
        check(gb > 0.97f && gb < 1.03f, "de-esser: voce a 500 Hz intatta (guadagno)", gb);
    }
    // --- eco ---
    {
        dsp::Echo e; e.init(SR); e.setMix(1); e.setTimeMs(250);
        std::vector<float> out(static_cast<size_t>(SR));
        for (size_t i = 0; i < out.size(); ++i) out[i] = e.process(i == 100 ? 1.f : 0.f);
        size_t peak = 0; float pv = 0;
        for (size_t i = 200; i < out.size(); ++i) if (std::fabs(out[i]) > pv) { pv = std::fabs(out[i]); peak = i; }
        float ms = float(peak - 100) / SR * 1000;
        check(std::fabs(ms - 250) < 3, "eco: prima ripetizione a 250 ms", ms);
    }

    // --- catena completa ed elaborazione offline ---
    dsp::VoiceChain chain; chain.init(SR);
    for (int p : {dsp::P_DOUBLE, dsp::P_ECHO, dsp::P_REVERB}) chain.set(p, 0.5f);
    chain.set(dsp::P_HARMONY, 1);
    auto in = vowel(196, 2);
    float peak = 0; bool finite = true;
    for (float x : in) { float y = chain.process(x); finite &= std::isfinite(y); peak = std::max(peak, std::fabs(y)); }
    check(finite && peak < 2.f && peak > 0.02f, "catena completa con tutti gli effetti: uscita sana (picco)", peak);
    check(chain.latency() > 0, "catena con autotune: latenza dichiarata (campioni)", chain.latency());
    {
        // un colpo secco deve uscire nello stesso punto: l'offline toglie il ritardo dell'autotune
        std::vector<float> click(static_cast<size_t>(SR), 0.f);
        for (int i = 0; i < 40; ++i) click[24000 + i] = 0.6f * std::sin(float(i) * 0.9f);
        float params[dsp::P_COUNT];
        std::memcpy(params, dsp::defaultParams(), sizeof params);
        params[dsp::P_REVERB] = 0; params[dsp::P_GATE] = 0;
        auto out = dsp::processOffline(click.data(), click.size(), params, SR, 4800);
        size_t at = 0; float pv = 0;
        for (size_t i = 0; i < out.size(); ++i) if (std::fabs(out[i]) > pv) { pv = std::fabs(out[i]); at = i; }
        check(out.size() == click.size() + 4800, "offline: lunghezza con coda", double(out.size()));
        check(std::abs(long(at) - 24020) < 40, "offline: colpo allineato (posizione)", double(at));
    }

    if (argc == 3 && std::string(argv[1]) == "--wav") {
        std::string dir = argv[2];
        auto glide = vowel(196, 4, 0.006f, 262);  // Sol3 -> Do4 scivolando
        writeWav(dir + "/1_voce_originale.wav", glide);
        writeWav(dir + "/2_autotune_naturale.wav", runAutotune(glide, 0, 0, 0.3f));
        writeWav(dir + "/3_autotune_trap.wav", runAutotune(glide, 0, 0, 1.0f));
        writeWav(dir + "/4_trap_con_armonia.wav", runAutotune(glide, 0, 0, 1.0f, dsp::AutoTune::H_THIRD, 0.8f));
        std::printf("esempi scritti in %s\n", dir.c_str());
    }
    return failures ? 1 : 0;
}
