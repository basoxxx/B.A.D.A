// Catena voce di Rap Studio: gate, autotune PSOLA con armonie, EQ, de-esser, compressore,
// saturazione, doppia voce, eco e riverbero.
// Solo C++ standard (nessuna dipendenza Android) così si prova anche sul PC: vedi tests/dsp_test.cpp.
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
inline float gainToDb(float g) { return 20.f * std::log10(std::max(g, 1e-9f)); }
// Coefficiente di un filtro a un polo con costante di tempo [sec].
inline float onePole(float sec, float sr) { return sec <= 0 ? 0.f : std::exp(-1.f / (sec * sr)); }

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
    void lowpass(float sr, float f, float q = 0.707f) {
        float w = 2 * kPi * f / sr, c = std::cos(w), a = std::sin(w) / (2 * q);
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a);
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

// Stima dell'intonazione con YIN (de Cheveigné & Kawahara 2002) su segnale sottocampionato a metà.
class PitchDetector {
public:
    static constexpr float kMinHz = 75.f, kMaxHz = 1000.f;

    void init(float sampleRate) {
        sr_ = sampleRate / 2;  // analisi a metà frequenza: costa 4 volte meno
        maxLag_ = std::min(kWindow - 2, int(sr_ / kMinHz));
        minLag_ = std::max(2, int(sr_ / kMaxHz));
        buf_.assign(kWindow * 2, 0.f);
        diff_.assign(kWindow, 0.f);
        pos_ = 0; half_ = 0; halfAcc_ = 0; sinceHop_ = 0; hz_ = 0; conf_ = 0;
        aa_.lowpass(sampleRate, sampleRate * 0.22f);  // anti-aliasing prima di dimezzare
    }
    // true quando è pronta una nuova stima (ogni kHop campioni sottocampionati, ~5 ms).
    bool push(float x) {
        halfAcc_ = aa_.process(x);
        if (++half_ < 2) return false;
        half_ = 0;
        float y = halfAcc_;
        buf_[pos_] = y; buf_[pos_ + kWindow] = y;  // buffer doppio: finestra sempre contigua
        pos_ = (pos_ + 1) % kWindow;
        if (++sinceHop_ < kHop) return false;
        sinceHop_ = 0;
        analyze();
        return true;
    }
    float hz() const { return hz_; }  // 0 = nessuna nota (silenzio, consonanti, rumore)
    float confidence() const { return conf_; }
    float rms() const { return rms_; }

private:
    static constexpr int kWindow = 1024;
    static constexpr int kHop = 128;
    static constexpr float kThreshold = 0.15f;

    void analyze() {
        const float* x = &buf_[pos_];  // i kWindow campioni più recenti, in ordine
        const int W = kWindow - maxLag_;
        float energy = 0;
        for (int i = 0; i < kWindow; ++i) energy += x[i] * x[i];
        rms_ = std::sqrt(energy / kWindow);
        if (rms_ < 0.003f) { hz_ = 0; conf_ = 0; return; }  // circa -50 dBFS: silenzio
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

    Biquad aa_;
    float sr_ = 24000;
    int minLag_ = 24, maxLag_ = 320;
    std::vector<float> buf_, diff_;
    int pos_ = 0, half_ = 0, sinceHop_ = 0;
    float halfAcc_ = 0, hz_ = 0, conf_ = 0, rms_ = 0;
};

// Pitch shifting TD-PSOLA: la voce viene tagliata in grani lunghi due periodi e ricucita
// a una distanza diversa. Cambia la nota senza cambiare il timbro (niente effetto "scoiattolo").
// Più voci di sintesi condividono la stessa analisi: voce principale + armonia.
class Psola {
public:
    static constexpr int kVoices = 2;

    void init(float sr) {
        maxT_ = int(sr / PitchDetector::kMinHz) + 2;
        latency_ = maxT_ * 5 / 2 + 8;
        size_ = 1;
        while (size_ < latency_ * 4 + maxT_ * 4) size_ <<= 1;
        mask_ = size_ - 1;
        in_.assign(size_, 0.f);
        for (auto& v : v_) { v.acc.assign(size_, 0.f); v.w.assign(size_, 0.f); v.mark = 0; v.ratio = 1; v.gain = 0; }
        n_ = 0; anaBase_ = 0; T_ = unvoicedT(sr); sr_ = sr;
    }
    int latency() const { return latency_; }

    // Periodo della voce in campioni; 0 = non intonata (consonanti, respiri): grani fissi, nessuna correzione.
    void setPeriod(float period) {
        T_ = period > 8 && period < maxT_ ? period : unvoicedT(sr_);
        voiced_ = period > 8 && period < maxT_;
    }
    void setVoice(int i, float ratio, float gain) {
        v_[i].ratio = std::clamp(ratio, 0.45f, 2.2f);
        v_[i].gain = gain;
    }
    bool voiced() const { return voiced_; }

    // Ritorna le uscite (ritardate di latency()) delle voci, già sommate con il loro guadagno.
    float process(float x, float* dryDelayed = nullptr) {
        in_[n_ & mask_] = x;
        ++n_;
        const int64_t ot = n_ - 1 - latency_;  // campione di uscita di questo giro
        if (ot < 0) { if (dryDelayed) *dryDelayed = 0; return 0.f; }
        const float T = T_;
        while (anaBase_ + T <= double(ot)) anaBase_ += T;
        float y = 0;
        for (int vi = 0; vi < kVoices; ++vi) {
            Voice& v = v_[vi];
            if (v.mark < double(ot) - 2 * maxT_) v.mark = double(ot);  // dopo silenzio o salto: riparti
            const float r = voiced_ ? v.ratio : 1.f;
            while (v.mark - T <= double(ot)) {
                placeGrain(v, T, ot);
                v.mark += T / r;
            }
            const size_t p = size_t(ot) & mask_;
            float out = v.acc[p] / std::max(v.w[p], 1.f);
            v.acc[p] = 0; v.w[p] = 0;
            // l'armonia esiste solo sulle note intonate: sulle consonanti si spegne dolcemente
            float target = (vi == 0 || voiced_) ? v.gain : 0.f;
            v.smoothGain += (target - v.smoothGain) * 0.002f;
            y += out * v.smoothGain;
        }
        if (dryDelayed) *dryDelayed = in_[size_t(ot) & mask_];
        return y;
    }

private:
    struct Voice {
        std::vector<float> acc, w;
        double mark = 0;
        float ratio = 1, gain = 0, smoothGain = 0;
    };

    static float unvoicedT(float sr) { return sr * 0.006f; }

    void placeGrain(Voice& v, float T, int64_t ot) {
        const int Ti = std::max(4, int(T + 0.5f));
        double k = std::floor((v.mark - anaBase_) / T + 0.5);
        double a = anaBase_ + k * T;  // marca di analisi più vicina al centro del grano
        while (a + Ti > double(n_ - 1)) a -= T;   // non leggere nel futuro
        const int64_t ac = int64_t(std::llround(a)), c = int64_t(std::llround(v.mark));
        const float inv = kPi / float(Ti);
        for (int j = -Ti; j < Ti; ++j) {
            const int64_t t = c + j;
            if (t < ot) continue;  // campione già uscito
            const float w = 0.5f + 0.5f * std::cos(inv * float(j));
            const size_t p = size_t(t) & mask_;
            v.acc[p] += in_[size_t(ac + j) & mask_] * w;
            v.w[p] += w;
        }
    }

    std::vector<float> in_;
    std::array<Voice, kVoices> v_;
    int size_ = 0, mask_ = 0, maxT_ = 640, latency_ = 1600;
    int64_t n_ = 0;
    double anaBase_ = 0;
    float T_ = 288, sr_ = 48000;
    bool voiced_ = false;
};

// Note ammesse: bitmask di 12 bit (bit 0 = Do).
inline uint16_t scaleMask(int key, int mode) {
    static const int major[] = {0, 2, 4, 5, 7, 9, 11};
    static const int minor[] = {0, 2, 3, 5, 7, 8, 10};
    if (mode == 2) return 0x0FFF;  // cromatica: corregge verso il semitono più vicino
    const int* s = mode == 1 ? minor : major;
    uint16_t m = 0;
    for (int i = 0; i < 7; ++i) m |= uint16_t(1u << ((key + s[i]) % 12));
    return m;
}

inline bool inScale(int note, uint16_t mask) { return mask & (1u << (((note % 12) + 12) % 12)); }

// Nota MIDI (anche frazionaria) -> nota ammessa più vicina.
inline float snapToScale(float midi, uint16_t mask) {
    if (mask == 0) return midi;
    int base = int(std::floor(midi));
    float best = midi, bestDist = 1e9f;
    for (int n = base - 6; n <= base + 6; ++n) {
        if (!inScale(n, mask)) continue;
        float dist = std::fabs(float(n) - midi);
        if (dist < bestDist) { bestDist = dist; best = float(n); }
    }
    return best;
}

// Nota [steps] gradi sopra (o sotto) [note] restando nella scala: la terza sopra di Do in Do maggiore è Mi.
inline int scaleStep(int note, int steps, uint16_t mask) {
    if (mask == 0x0FFF) return note + (steps == 2 ? 4 : steps == 4 ? 7 : steps);  // cromatica: terza maggiore, quinta
    int n = note, dir = steps > 0 ? 1 : -1;
    for (int s = 0; s != steps; s += dir) {
        do { n += dir; } while (!inScale(n, mask));
    }
    return n;
}

class AutoTune {
public:
    enum Harmony { H_OFF = 0, H_THIRD = 1, H_FIFTH = 2, H_OCT_DOWN = 3, H_OCT_UP = 4 };

    void init(float sr) {
        sr_ = sr;
        det_.init(sr);
        psola_.init(sr);
        corr_ = 0; corrTarget_ = 0; hcorr_ = 0; hcorrTarget_ = 0;
        note_ = -1; unvoicedHops_ = 1000;
        hist_.fill(0); histN_ = 0;
        updateCoeff();
    }
    int latency() const { return psola_.latency(); }
    void setScale(int key, int mode) { mask_ = scaleMask(key, mode); }
    // speed 0..1: 1 = scatto immediato (effetto T-Pain), 0 = correzione lenta e naturale (~250 ms)
    void setSpeed(float s) { speed_ = std::clamp(s, 0.f, 1.f); updateCoeff(); }
    void setAmount(float a) { amount_ = std::clamp(a, 0.f, 1.f); }
    void setHarmony(int type, float mix) { harmony_ = type; harmonyMix_ = std::clamp(mix, 0.f, 1.f); }

    float process(float x) {
        if (det_.push(x)) onPitch();
        // la correzione scorre campione per campione verso il bersaglio: niente scalini
        corr_ = corrTarget_ + (corr_ - corrTarget_) * coeff_;
        hcorr_ = hcorrTarget_ + (hcorr_ - hcorrTarget_) * coeff_;
        psola_.setVoice(0, std::pow(2.f, corr_ * amount_ / 12.f), 1.f);
        psola_.setVoice(1, std::pow(2.f, hcorr_ / 12.f), harmony_ != H_OFF ? harmonyMix_ * 0.8f : 0.f);
        return psola_.process(x);
    }

    float detectedHz() const { return det_.hz(); }
    float correction() const { return corr_ * amount_; }
    int targetNote() const { return note_; }

private:
    void updateCoeff() {
        float tau = (1 - speed_) * (1 - speed_) * 0.25f;  // da 250 ms a 0
        coeff_ = onePole(tau, sr_);
    }

    void onPitch() {
        float hz = det_.hz();
        bool voiced = hz > 0 && det_.confidence() > 0.6f;
        if (!voiced) {
            psola_.setPeriod(0);
            if (++unvoicedHops_ > 20) note_ = -1;  // ~50 ms di pausa: la prossima nota si sceglie da capo
            corrTarget_ = 0;
            return;
        }
        float midi = 69.f + 12.f * std::log2(hz / 440.f);
        // mediana delle ultime 3 stime: un errore d'ottava isolato non fa saltare la correzione
        hist_[histN_++ % 3] = midi;
        if (histN_ >= 3 && unvoicedHops_ == 0) {
            float a = hist_[0], b = hist_[1], c = hist_[2];
            midi = std::max(std::min(a, b), std::min(std::max(a, b), c));
        }
        unvoicedHops_ = 0;
        psola_.setPeriod(sr_ / (440.f * std::pow(2.f, (midi - 69.f) / 12.f)));
        // isteresi: si cambia nota bersaglio solo quando la voce si allontana davvero da quella attuale
        float snapped = snapToScale(midi, mask_);
        if (note_ < 0 || std::fabs(midi - float(note_)) > 0.5f + 0.18f * (1 - speed_) ||
            (std::fabs(midi - snapped) < 0.35f && int(snapped) != note_ && std::fabs(midi - float(note_)) > 0.5f)) {
            note_ = int(snapped);
        }
        corrTarget_ = float(note_) - midi;
        // armonia: nota della scala sopra/sotto la nota corretta
        int h = note_;
        switch (harmony_) {
            case H_THIRD: h = scaleStep(note_, 2, mask_); break;
            case H_FIFTH: h = scaleStep(note_, 4, mask_); break;
            case H_OCT_DOWN: h = note_ - 12; break;
            case H_OCT_UP: h = note_ + 12; break;
            default: break;
        }
        hcorrTarget_ = float(h) - midi;
    }

    PitchDetector det_;
    Psola psola_;
    float sr_ = 48000, corr_ = 0, corrTarget_ = 0, hcorr_ = 0, hcorrTarget_ = 0;
    float speed_ = 0.8f, amount_ = 1.f, coeff_ = 0, harmonyMix_ = 0.5f;
    int note_ = -1, unvoicedHops_ = 1000, harmony_ = H_OFF;
    std::array<float, 3> hist_{};
    int histN_ = 0;
    uint16_t mask_ = 0x0FFF;
};

// Noise gate: abbassa tutto quando non si canta (la base che rientra nel microfono, il rumore di fondo).
class Gate {
public:
    void init(float sr) { att_ = onePole(0.001f, sr); rel_ = onePole(0.15f, sr); env_ = 0; g_ = 1; hold_ = 0; holdN_ = int(sr * 0.06f); }
    void setAmount(float a) { a = std::clamp(a, 0.f, 1.f); on_ = a > 0.01f; thr_ = dbToGain(-65.f + 35.f * a); }
    float process(float x) {
        if (!on_) return x;
        float l = std::fabs(x);
        env_ = l > env_ ? l : env_ * 0.9995f;
        bool open = env_ > thr_;
        if (open) hold_ = holdN_; else if (hold_ > 0) --hold_;
        float target = (open || hold_ > 0) ? 1.f : 0.05f;  // -26 dB, non muto: suona più naturale
        g_ = target + (g_ - target) * (target > g_ ? att_ : rel_);
        return x * g_;
    }

private:
    float att_ = 0, rel_ = 0, env_ = 0, g_ = 1, thr_ = 0;
    int hold_ = 0, holdN_ = 0;
    bool on_ = false;
};

// De-esser a banda divisa: abbassa solo le "s" e le "z" troppo taglienti.
class DeEsser {
public:
    void init(float sr) {
        lp1_.lowpass(sr, 4500.f); lp2_.lowpass(sr, 4500.f);  // 4° ordine: sopra i 7 kHz il "basso" è quasi zero
        att_ = onePole(0.0008f, sr); rel_ = onePole(0.06f, sr); env_ = 0;
    }
    void setAmount(float a) { amount_ = std::clamp(a, 0.f, 1.f); thr_ = dbToGain(-18.f - 14.f * amount_); }
    float process(float x) {
        if (amount_ < 0.01f) return x;
        float lo = lp2_.process(lp1_.process(x)), hi = x - lo;  // lo + hi = x esattamente
        float l = std::fabs(hi);
        env_ = l > env_ ? att_ * env_ + (1 - att_) * l : rel_ * env_ + (1 - rel_) * l;
        float g = 1;
        if (env_ > thr_) g = std::max(dbToGain(-12.f * amount_), thr_ / env_);
        return lo + hi * g;
    }

private:
    Biquad lp1_, lp2_;
    float att_ = 0, rel_ = 0, env_ = 0, thr_ = 1, amount_ = 0;
};

// Compressore feed-forward con ginocchio morbido e recupero automatico.
class Compressor {
public:
    void init(float sr) { att_ = onePole(0.004f, sr); rel_ = onePole(0.12f, sr); env_ = 0; }
    // amount 0..1: soglia da -6 a -32 dB, rapporto da 1.5:1 a 6:1
    void setAmount(float a) {
        a = std::clamp(a, 0.f, 1.f);
        on_ = a > 0.01f;
        thresholdDb_ = -6.f - 26.f * a;
        ratio_ = 1.5f + 4.5f * a;
        makeup_ = dbToGain(-thresholdDb_ * (1 - 1 / ratio_) * 0.55f);
    }
    float process(float x) {
        if (!on_) return x;
        float level = std::fabs(x);
        env_ = level > env_ ? att_ * env_ + (1 - att_) * level : rel_ * env_ + (1 - rel_) * level;
        float db = gainToDb(env_), over = db - thresholdDb_, knee = 6.f, gr = 0;
        if (over > knee / 2) gr = over * (1 - 1 / ratio_);
        else if (over > -knee / 2) gr = (1 - 1 / ratio_) * (over + knee / 2) * (over + knee / 2) / (2 * knee);
        return x * dbToGain(-gr) * makeup_;
    }

private:
    float att_ = 0, rel_ = 0, env_ = 0, thresholdDb_ = 0, ratio_ = 1, makeup_ = 1;
    bool on_ = false;
};

// Saturazione morbida: armoniche calde, voce più "davanti".
class Warmth {
public:
    void setAmount(float a) { a = std::clamp(a, 0.f, 1.f); drive_ = 1.f + 5.f * a; mix_ = a; norm_ = 1.f / std::tanh(drive_ * 0.5f); }
    float process(float x) {
        if (mix_ < 0.01f) return x;
        float s = std::tanh(x * drive_ * 0.5f) * norm_ * 0.5f;
        return x * (1 - mix_) + s * mix_ * 1.4f;
    }

private:
    float drive_ = 1, mix_ = 0, norm_ = 1;
};

// Linea di ritardo con lettura frazionaria.
class DelayLine {
public:
    void init(int maxSamples) { size_ = 1; while (size_ < maxSamples + 4) size_ <<= 1; buf_.assign(size_, 0.f); w_ = 0; }
    void push(float x) { buf_[w_] = x; w_ = (w_ + 1) & (size_ - 1); }
    float read(float delay) const {  // delay in campioni, >= 1
        float p = float(w_) - delay;
        while (p < 0) p += float(size_);
        int i = int(p);
        float f = p - float(i);
        return buf_[i & (size_ - 1)] * (1 - f) + buf_[(i + 1) & (size_ - 1)] * f;
    }

private:
    std::vector<float> buf_;
    int size_ = 1, w_ = 0;
};

// Doppia voce: due copie leggermente sfasate e "stonate" come se avessi registrato due volte.
class Doubler {
public:
    void init(float sr) { sr_ = sr; line_.init(int(sr * 0.05f)); ph1_ = 0; ph2_ = 0.37f; }
    void setAmount(float a) { mix_ = std::clamp(a, 0.f, 1.f); }
    float process(float x) {
        line_.push(x);
        if (mix_ < 0.01f) return x;
        ph1_ += 0.43f / sr_; if (ph1_ >= 1) ph1_ -= 1;
        ph2_ += 0.61f / sr_; if (ph2_ >= 1) ph2_ -= 1;
        float d1 = sr_ * (0.017f + 0.0022f * std::sin(2 * kPi * ph1_));
        float d2 = sr_ * (0.027f + 0.0028f * std::sin(2 * kPi * ph2_));
        float dbl = 0.5f * (line_.read(d1) + line_.read(d2));
        return x + dbl * mix_ * 0.8f;
    }

private:
    DelayLine line_;
    float sr_ = 48000, mix_ = 0, ph1_ = 0, ph2_ = 0;
};

// Eco a tempo (di solito 1/4 della base): le ripetizioni sono più scure e più strette, come nei mix trap.
class Echo {
public:
    void init(float sr) {
        sr_ = sr;
        line_.init(int(sr * 1.2f));
        lp_.lowpass(sr, 3500.f); hp_.highpass(sr, 300.f);
        timeSmooth_ = 0.375f * sr;
    }
    void setMix(float m) { mix_ = std::clamp(m, 0.f, 1.f); }
    void setTimeMs(float ms) { time_ = std::clamp(ms, 60.f, 1100.f) * 0.001f * sr_; }
    float process(float x) {
        timeSmooth_ += (time_ - timeSmooth_) * 0.0005f;
        float fb = line_.read(timeSmooth_);
        float send = hp_.process(lp_.process(fb * 0.38f + x));
        line_.push(mix_ > 0.01f ? send : 0.f);
        return x + fb * mix_ * 0.7f;
    }

private:
    DelayLine line_;
    Biquad lp_, hp_;
    float sr_ = 48000, mix_ = 0, time_ = 18000, timeSmooth_ = 18000;
};

// Riverbero mono stile Freeverb: 8 comb in parallelo + 4 allpass, pre-delay e niente bassi nella coda.
class Reverb {
public:
    void init(float sr) {
        static const int combLen[] = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617};  // a 44.1 kHz
        static const int apLen[] = {556, 441, 341, 225};
        float k = sr / 44100.f;
        for (int i = 0; i < 8; ++i) { combs_[i].assign(size_t(combLen[i] * k), 0.f); cIdx_[i] = 0; cStore_[i] = 0; }
        for (int i = 0; i < 4; ++i) { aps_[i].assign(size_t(apLen[i] * k), 0.f); aIdx_[i] = 0; }
        pre_.init(int(sr * 0.03f));
        preD_ = sr * 0.022f;
        hp_.highpass(sr, 250.f);
        lp_.lowpass(sr, 7000.f);
    }
    void setMix(float m) { mix_ = std::clamp(m, 0.f, 1.f); }
    float process(float x) {
        pre_.push(x);
        if (mix_ <= 0.001f) return x;
        float in = lp_.process(hp_.process(pre_.read(preD_))) * 0.06f, out = 0;
        for (int i = 0; i < 8; ++i) {
            auto& b = combs_[i];
            float y = b[cIdx_[i]];
            cStore_[i] = y * 0.75f + cStore_[i] * 0.25f;  // smorzamento delle alte
            b[cIdx_[i]] = in + cStore_[i] * 0.84f;
            if (++cIdx_[i] >= int(b.size())) cIdx_[i] = 0;
            out += y;
        }
        for (int i = 0; i < 4; ++i) {
            auto& b = aps_[i];
            float buf = b[aIdx_[i]];
            float y = -out + buf;
            b[aIdx_[i]] = out + buf * 0.5f;
            if (++aIdx_[i] >= int(b.size())) aIdx_[i] = 0;
            out = y;
        }
        return x + out * mix_ * 1.6f;
    }

private:
    std::array<std::vector<float>, 8> combs_;
    std::array<std::vector<float>, 4> aps_;
    std::array<int, 8> cIdx_{};
    std::array<float, 8> cStore_{};
    std::array<int, 4> aIdx_{};
    DelayLine pre_;
    Biquad hp_, lp_;
    float mix_ = 0, preD_ = 1000;
};

// Parametri della catena voce (indici condivisi con Kotlin: vedi NativeEngine.kt / Param).
enum Param : int {
    P_INPUT_GAIN = 0,   // dB
    P_AUTOTUNE_ON = 1,  // 0/1
    P_KEY = 2,          // 0..11 (Do..Si)
    P_MODE = 3,         // 0 maggiore, 1 minore, 2 cromatica
    P_SPEED = 4,        // 0..1
    P_AMOUNT = 5,       // 0..1
    P_EQ_LOW = 6,       // dB, corpo
    P_EQ_MID = 7,       // dB, presenza
    P_EQ_HIGH = 8,      // dB, aria
    P_COMP = 9,         // 0..1
    P_REVERB = 10,      // 0..1
    P_BEAT_GAIN = 11,   // 0..1.5
    P_VOICE_GAIN = 12,  // 0..1.5 (ascolto in diretta)
    P_MONITOR = 13,     // 0/1
    P_GATE = 14,        // 0..1
    P_DEESS = 15,       // 0..1
    P_WARMTH = 16,      // 0..1
    P_DOUBLE = 17,      // 0..1
    P_ECHO = 18,        // 0..1
    P_ECHO_MS = 19,     // ms
    P_HARMONY = 20,     // AutoTune::Harmony
    P_HARMONY_MIX = 21, // 0..1
    P_CLEAN = 22,       // 0..1: toglie il rimbombo sui 300 Hz
    P_COUNT = 23
};

inline const float* defaultParams() {
    static const float d[P_COUNT] = {
        0, 1, 0, 1, 0.8f, 1, 0, 2, 3, 0.5f, 0.15f, 0.8f, 1, 1,
        0.3f, 0.4f, 0.2f, 0.f, 0.f, 375.f, 0, 0.5f, 0.5f,
    };
    return d;
}

class VoiceChain {
public:
    VoiceChain() { for (int i = 0; i < P_COUNT; ++i) params_[i].store(defaultParams()[i]); }

    void init(float sr) {
        sr_ = sr;
        hpf_.highpass(sr, 80.f);
        gate_.init(sr);
        autotune_.init(sr);
        deess_.init(sr);
        comp_.init(sr);
        doubler_.init(sr);
        echo_.init(sr);
        reverb_.init(sr);
        dirty_.store(true);
    }
    void set(int p, float v) {
        if (p < 0 || p >= P_COUNT) return;
        params_[p].store(v);
        dirty_.store(true);
    }
    float get(int p) const { return params_[p].load(); }
    // Applica subito i parametri in sospeso (lo fa anche process()).
    void prepare() { if (dirty_.exchange(false)) apply(); }

    // Ritardo introdotto dalla catena (solo l'autotune ne ha): serve ad allineare la voce alla base.
    int latency() const { return autotuneOn_ ? autotune_.latency() : 0; }

    float process(float x) {
        prepare();  // i parametri arrivano dal thread UI
        float y = hpf_.process(x * inGain_);
        y = gate_.process(y);
        if (autotuneOn_) y = autotune_.process(y);
        y = mud_.process(y);
        y = low_.process(y);
        y = mid_.process(y);
        y = high_.process(y);
        y = deess_.process(y);
        y = comp_.process(y);
        y = warmth_.process(y);
        y = doubler_.process(y);
        y = echo_.process(y);
        y = reverb_.process(y);
        return y;
    }
    const AutoTune& autotune() const { return autotune_; }

private:
    void apply() {
        float p[P_COUNT];
        for (int i = 0; i < P_COUNT; ++i) p[i] = params_[i].load();
        inGain_ = dbToGain(p[P_INPUT_GAIN]);
        bool on = p[P_AUTOTUNE_ON] > 0.5f;
        if (on && !autotuneOn_) autotune_.init(sr_);  // riparte pulito
        autotuneOn_ = on;
        autotune_.setScale(int(p[P_KEY]) % 12, int(p[P_MODE]));
        autotune_.setSpeed(p[P_SPEED]);
        autotune_.setAmount(p[P_AMOUNT]);
        autotune_.setHarmony(int(p[P_HARMONY]), p[P_HARMONY_MIX]);
        gate_.setAmount(p[P_GATE]);
        mud_.peak(sr_, 320.f, 1.1f, -6.f * p[P_CLEAN]);
        low_.lowShelf(sr_, 160.f, p[P_EQ_LOW]);
        mid_.peak(sr_, 3000.f, 0.8f, p[P_EQ_MID]);
        high_.highShelf(sr_, 9000.f, p[P_EQ_HIGH]);
        deess_.setAmount(p[P_DEESS]);
        comp_.setAmount(p[P_COMP]);
        warmth_.setAmount(p[P_WARMTH]);
        doubler_.setAmount(p[P_DOUBLE]);
        echo_.setMix(p[P_ECHO]);
        echo_.setTimeMs(p[P_ECHO_MS]);
        reverb_.setMix(p[P_REVERB]);
    }

    float sr_ = 48000, inGain_ = 1;
    bool autotuneOn_ = false;
    std::atomic<bool> dirty_{true};
    std::array<std::atomic<float>, P_COUNT> params_;
    Biquad hpf_, mud_, low_, mid_, high_;
    Gate gate_;
    AutoTune autotune_;
    DeEsser deess_;
    Compressor comp_;
    Warmth warmth_;
    Doubler doubler_;
    Echo echo_;
    Reverb reverb_;
};

// Elaborazione di una registrazione intera (voce pulita -> voce con effetti), già riallineata:
// il ritardo dell'autotune viene tolto, la coda di eco e riverbero aggiunta.
inline std::vector<float> processOffline(const float* in, size_t n, const float* params, float sr, size_t tail) {
    VoiceChain chain;
    for (int i = 0; i < P_COUNT; ++i) chain.set(i, params[i]);
    chain.init(sr);
    chain.prepare();
    const size_t lat = size_t(chain.latency());
    std::vector<float> out(n + tail);
    for (size_t i = 0; i < n + tail + lat; ++i) {
        float y = chain.process(i < n ? in[i] : 0.f);
        if (i >= lat) out[i - lat] = y;
    }
    return out;
}

}  // namespace dsp
