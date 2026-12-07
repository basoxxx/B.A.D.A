// Catena voce di Rap Studio: filtri, autotune, compressore, riverbero.
// Solo C++ standard (nessuna dipendenza Android) così si può provare anche sul PC: vedi tests/dsp_test.cpp.
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <vector>

namespace dsp {

constexpr float kPi = 3.14159265358979f;

inline float dbToGain(float db) { return std::pow(10.f, db / 20.f); }

// Biquad RBJ (Audio EQ Cookbook), forma diretta I.
struct Biquad {
    float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
    float x1 = 0, x2 = 0, y1 = 0, y2 = 0;

    void set(float nb0, float nb1, float nb2, float na0, float na1, float na2) {
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0;
    }
    void highpass(float sr, float f, float q = 0.707f) {
        float w = 2 * kPi * f / sr, c = std::cos(w), a = std::sin(w) / (2 * q);
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a);
    }
    void peak(float sr, float f, float q, float db) {
        float A = std::pow(10.f, db / 40.f), w = 2 * kPi * f / sr, c = std::cos(w), a = std::sin(w) / (2 * q);
        set(1 + a * A, -2 * c, 1 - a * A, 1 + a / A, -2 * c, 1 - a / A);
    }
    void lowShelf(float sr, float f, float db) {
        float A = std::pow(10.f, db / 40.f), w = 2 * kPi * f / sr, c = std::cos(w);
        float a = std::sin(w) / 2 * std::sqrt(2.f), s = 2 * std::sqrt(A) * a;
        set(A * ((A + 1) - (A - 1) * c + s), 2 * A * ((A - 1) - (A + 1) * c), A * ((A + 1) - (A - 1) * c - s),
            (A + 1) + (A - 1) * c + s, -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - s);
    }
    void highShelf(float sr, float f, float db) {
        float A = std::pow(10.f, db / 40.f), w = 2 * kPi * f / sr, c = std::cos(w);
        float a = std::sin(w) / 2 * std::sqrt(2.f), s = 2 * std::sqrt(A) * a;
        set(A * ((A + 1) + (A - 1) * c + s), -2 * A * ((A - 1) + (A + 1) * c), A * ((A + 1) + (A - 1) * c - s),
            (A + 1) - (A - 1) * c + s, 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - s);
    }
    inline float process(float x) {
        float y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        x2 = x1; x1 = x; y2 = y1; y1 = y;
        return y;
    }
};

// Stima dell'intonazione con YIN (de Cheveigné & Kawahara 2002) su segnale sottocampionato.
class PitchDetector {
public:
    void init(float sampleRate) {
        sr_ = sampleRate / 2;  // analisi a metà frequenza: costa 4 volte meno
        maxLag_ = std::min(kWindow - 2, int(sr_ / kMinHz));
        minLag_ = std::max(2, int(sr_ / kMaxHz));
        buf_.assign(kWindow * 2, 0.f);
        diff_.assign(kWindow, 0.f);
        pos_ = 0; half_ = 0; halfAcc_ = 0; sinceHop_ = 0;
    }
    // Ritorna true quando è pronta una nuova stima (ogni kHop campioni sottocampionati).
    bool push(float x) {
        halfAcc_ += x;
        if (++half_ < 2) return false;
        float y = halfAcc_ * 0.5f;
        half_ = 0; halfAcc_ = 0;
        buf_[pos_] = y; buf_[pos_ + kWindow] = y;  // buffer doppio: finestra sempre contigua
        pos_ = (pos_ + 1) % kWindow;
        if (++sinceHop_ < kHop) return false;
        sinceHop_ = 0;
        analyze();
        return true;
    }
    float hz() const { return hz_; }          // 0 = nessuna nota (silenzio o rumore)
    float confidence() const { return conf_; }

private:
    static constexpr int kWindow = 1024;
    static constexpr int kHop = 256;
    static constexpr float kMinHz = 70.f, kMaxHz = 1000.f, kThreshold = 0.15f;

    void analyze() {
        const float* x = &buf_[pos_];  // i kWindow campioni più recenti, in ordine
        const int W = kWindow - maxLag_;
        float energy = 0;
        for (int i = 0; i < kWindow; ++i) energy += x[i] * x[i];
        if (energy / kWindow < 1e-6f) { hz_ = 0; conf_ = 0; return; }  // circa -60 dBFS: silenzio
        diff_[0] = 1;
        float running = 0;
        int best = -1;
        for (int tau = 1; tau <= maxLag_; ++tau) {
            float d = 0;
            for (int i = 0; i < W; ++i) { float t = x[i] - x[i + tau]; d += t * t; }
            running += d;
            diff_[tau] = running > 0 ? d * tau / running : 1;  // differenza normalizzata cumulativa
        }
        for (int tau = minLag_; tau <= maxLag_; ++tau) {
            if (diff_[tau] < kThreshold) {
                while (tau + 1 <= maxLag_ && diff_[tau + 1] < diff_[tau]) ++tau;
                best = tau;
                break;
            }
        }
        if (best < 0) { hz_ = 0; conf_ = 0; return; }
        float shift = 0;  // interpolazione parabolica del minimo
        if (best > 1 && best < maxLag_) {
            float a = diff_[best - 1], b = diff_[best], c = diff_[best + 1], den = a - 2 * b + c;
            if (std::fabs(den) > 1e-9f) shift = 0.5f * (a - c) / den;
        }
        hz_ = sr_ / (best + shift);
        conf_ = 1 - diff_[best];
    }

    float sr_ = 24000;
    int minLag_ = 24, maxLag_ = 342;
    std::vector<float> buf_, diff_;
    int pos_ = 0, half_ = 0, sinceHop_ = 0;
    float halfAcc_ = 0, hz_ = 0, conf_ = 0;
};

// Pitch shifter a linea di ritardo con due testine in dissolvenza (stile "harmonizer").
// Latenza circa grain/2; per correzioni di pochi semitoni suona pulito e costa pochissimo.
class PitchShifter {
public:
    void init(float sampleRate) {
        grain_ = int(sampleRate * 0.030f);  // 30 ms
        size_ = 1;
        while (size_ < grain_ * 3) size_ <<= 1;
        buf_.assign(size_, 0.f);
        w_ = 0; d_ = 0;
    }
    void setRatio(float r) { ratio_ = std::clamp(r, 0.5f, 2.0f); }
    float process(float x) {
        buf_[w_] = x;
        // il ritardo cambia di (1 - ratio) a campione: la lettura va più veloce o più lenta della scrittura
        d_ += 1.f - ratio_;
        const float G = float(grain_);
        while (d_ < 0) d_ += G;
        while (d_ >= G) d_ -= G;
        float d2 = d_ + G * 0.5f;
        if (d2 >= G) d2 -= G;
        float g1 = std::sin(kPi * d_ / G), g2 = std::sin(kPi * d2 / G);  // g1² + g2² = 1: potenza costante
        float y = g1 * tap(d_ + 1) + g2 * tap(d2 + 1);
        w_ = (w_ + 1) & (size_ - 1);
        return y;
    }

private:
    float tap(float delay) const {
        float p = float(w_) - delay;
        while (p < 0) p += float(size_);
        int i = int(p);
        float f = p - float(i);
        float a = buf_[i & (size_ - 1)], b = buf_[(i + 1) & (size_ - 1)];
        return a + (b - a) * f;
    }
    std::vector<float> buf_;
    int size_ = 0, w_ = 0, grain_ = 1440;
    float d_ = 0, ratio_ = 1;
};

// Note ammesse: bitmask di 12 bit (bit 0 = Do). Le scale si calcolano da tonica e modo.
inline uint16_t scaleMask(int key, int mode) {
    static const int major[] = {0, 2, 4, 5, 7, 9, 11};
    static const int minor[] = {0, 2, 3, 5, 7, 8, 10};
    if (mode == 2) return 0x0FFF;  // cromatica: corregge verso il semitono più vicino
    const int* s = mode == 1 ? minor : major;
    uint16_t m = 0;
    for (int i = 0; i < 7; ++i) m |= uint16_t(1u << ((key + s[i]) % 12));
    return m;
}

// Nota MIDI (anche frazionaria) -> nota ammessa più vicina.
inline float snapToScale(float midi, uint16_t mask) {
    if (mask == 0) return midi;
    int base = int(std::floor(midi));
    float best = midi, bestDist = 1e9f;
    for (int n = base - 6; n <= base + 6; ++n) {
        int pc = ((n % 12) + 12) % 12;
        if (!(mask & (1u << pc))) continue;
        float dist = std::fabs(float(n) - midi);
        if (dist < bestDist) { bestDist = dist; best = float(n); }
    }
    return best;
}

class AutoTune {
public:
    void init(float sr) {
        sr_ = sr;
        det_.init(sr);
        shifter_.init(sr);
        corr_ = 0;
    }
    void setScale(int key, int mode) { mask_ = scaleMask(key, mode); }
    // speed 0..1: 1 = scatto immediato (effetto robot), 0 = correzione morbida
    void setSpeed(float s) { speed_ = std::clamp(s, 0.f, 1.f); }
    void setAmount(float a) { amount_ = std::clamp(a, 0.f, 1.f); }

    float process(float x) {
        if (det_.push(x)) {
            float hz = det_.hz();
            float target = 0;
            if (hz > 0 && det_.confidence() > 0.5f) {
                float midi = 69.f + 12.f * std::log2(hz / 440.f);
                lastMidi_ = midi;
                target = snapToScale(midi, mask_) - midi;  // correzione in semitoni
            }
            // alpha per stima (circa 94 al secondo a 48 kHz): da 0.05 (morbido) a 1 (istantaneo)
            float alpha = 0.05f + 0.95f * speed_ * speed_;
            corr_ += (target - corr_) * alpha;
            shifter_.setRatio(std::pow(2.f, corr_ * amount_ / 12.f));
        }
        return shifter_.process(x);
    }
    float detectedHz() const { return det_.hz(); }
    float correction() const { return corr_ * amount_; }

private:
    PitchDetector det_;
    PitchShifter shifter_;
    float sr_ = 48000, corr_ = 0, speed_ = 0.8f, amount_ = 1.f, lastMidi_ = 0;
    uint16_t mask_ = 0x0FFF;
};

// Compressore feed-forward con guadagno di recupero automatico.
class Compressor {
public:
    void init(float sr) {
        att_ = std::exp(-1.f / (0.003f * sr));
        rel_ = std::exp(-1.f / (0.120f * sr));
        env_ = 0;
    }
    // amount 0..1: soglia da 0 a -30 dB, rapporto da 1:1 a 6:1
    void setAmount(float a) {
        a = std::clamp(a, 0.f, 1.f);
        thresholdDb_ = -30.f * a;
        ratio_ = 1.f + 5.f * a;
        makeup_ = dbToGain(-thresholdDb_ * (1 - 1 / ratio_) * 0.5f);
    }
    float process(float x) {
        float level = std::fabs(x);
        env_ = level > env_ ? att_ * env_ + (1 - att_) * level : rel_ * env_ + (1 - rel_) * level;
        float db = 20.f * std::log10(env_ + 1e-9f);
        float gainDb = db > thresholdDb_ ? (thresholdDb_ - db) * (1 - 1 / ratio_) : 0;
        return x * dbToGain(gainDb) * makeup_;
    }

private:
    float att_ = 0, rel_ = 0, env_ = 0, thresholdDb_ = 0, ratio_ = 1, makeup_ = 1;
};

// Riverbero mono stile Freeverb: 4 comb in parallelo + 2 allpass in serie.
class Reverb {
public:
    void init(float sr) {
        static const int combMs[] = {1116, 1188, 1277, 1356};  // ritardi originali a 44.1 kHz
        static const int apMs[] = {556, 441};
        float k = sr / 44100.f;
        for (int i = 0; i < 4; ++i) { combs_[i].assign(int(combMs[i] * k), 0.f); cIdx_[i] = 0; cStore_[i] = 0; }
        for (int i = 0; i < 2; ++i) { aps_[i].assign(int(apMs[i] * k), 0.f); aIdx_[i] = 0; }
    }
    void setMix(float m) { mix_ = std::clamp(m, 0.f, 1.f); }
    float process(float x) {
        if (mix_ <= 0.001f) return x;
        float in = x * 0.15f, out = 0;
        for (int i = 0; i < 4; ++i) {
            auto& b = combs_[i];
            float y = b[cIdx_[i]];
            cStore_[i] = y * 0.8f + cStore_[i] * 0.2f;  // smorzamento delle alte
            b[cIdx_[i]] = in + cStore_[i] * 0.84f;
            if (++cIdx_[i] >= int(b.size())) cIdx_[i] = 0;
            out += y;
        }
        for (int i = 0; i < 2; ++i) {
            auto& b = aps_[i];
            float buf = b[aIdx_[i]];
            float y = -out + buf;
            b[aIdx_[i]] = out + buf * 0.5f;
            if (++aIdx_[i] >= int(b.size())) aIdx_[i] = 0;
            out = y;
        }
        return x * (1 - mix_ * 0.5f) + out * mix_;
    }

private:
    std::array<std::vector<float>, 4> combs_;
    std::array<std::vector<float>, 2> aps_;
    std::array<int, 4> cIdx_{};
    std::array<float, 4> cStore_{};
    std::array<int, 2> aIdx_{};
    float mix_ = 0;
};

// Parametri della catena voce (indici condivisi con Kotlin: vedi Param.kt).
enum Param : int {
    P_INPUT_GAIN = 0,   // dB
    P_AUTOTUNE_ON = 1,  // 0/1
    P_KEY = 2,          // 0..11 (Do..Si)
    P_MODE = 3,         // 0 maggiore, 1 minore, 2 cromatica
    P_SPEED = 4,        // 0..1
    P_AMOUNT = 5,       // 0..1
    P_EQ_LOW = 6,       // dB
    P_EQ_MID = 7,       // dB
    P_EQ_HIGH = 8,      // dB
    P_COMP = 9,         // 0..1
    P_REVERB = 10,      // 0..1
    P_BEAT_GAIN = 11,   // 0..1.5
    P_VOICE_GAIN = 12,  // 0..1.5 (ascolto in diretta)
    P_MONITOR = 13,     // 0/1
    P_COUNT = 14
};

class VoiceChain {
public:
    VoiceChain() {
        static const float defaults[P_COUNT] = {0, 1, 0, 1, 0.8f, 1, 0, 2, 3, 0.5f, 0.15f, 0.8f, 1, 1};
        for (int i = 0; i < P_COUNT; ++i) params_[i].store(defaults[i]);
    }
    void init(float sr) {
        sr_ = sr;
        hpf_.highpass(sr, 90.f);
        autotune_.init(sr);
        comp_.init(sr);
        reverb_.init(sr);
        dirty_.store(true);
    }
    void set(int p, float v) {
        if (p < 0 || p >= P_COUNT) return;
        params_[p].store(v);
        dirty_.store(true);
    }
    float get(int p) const { return params_[p].load(); }

    float process(float x) {
        if (dirty_.exchange(false)) apply();  // i parametri arrivano dal thread UI
        float y = hpf_.process(x * inGain_);
        if (autotuneOn_) y = autotune_.process(y);
        y = low_.process(y);
        y = mid_.process(y);
        y = high_.process(y);
        y = comp_.process(y);
        y = reverb_.process(y);
        return y;
    }
    const AutoTune& autotune() const { return autotune_; }

private:
    void apply() {
        inGain_ = dbToGain(params_[P_INPUT_GAIN]);
        autotuneOn_ = params_[P_AUTOTUNE_ON] > 0.5f;
        autotune_.setScale(int(params_[P_KEY]) % 12, int(params_[P_MODE]));
        autotune_.setSpeed(params_[P_SPEED]);
        autotune_.setAmount(params_[P_AMOUNT]);
        low_.lowShelf(sr_, 150.f, params_[P_EQ_LOW]);
        mid_.peak(sr_, 2500.f, 0.9f, params_[P_EQ_MID]);
        high_.highShelf(sr_, 8000.f, params_[P_EQ_HIGH]);
        comp_.setAmount(params_[P_COMP]);
        reverb_.setMix(params_[P_REVERB]);
    }

    float sr_ = 48000, inGain_ = 1;
    bool autotuneOn_ = true;
    std::atomic<bool> dirty_{true};
    std::array<std::atomic<float>, P_COUNT> params_;
    Biquad hpf_, low_, mid_, high_;
    AutoTune autotune_;
    Compressor comp_;
    Reverb reverb_;
};

}  // namespace dsp
