// Anti-fischio (ritorno microfono -> cassa) per la voce in cassa.
// Il fischio è un tono quasi puro che resta fermo e cresce: si cerca nello spettro un picco unico che domina
// tutto il resto per un decimo di secondo, e lì si mette un filtro "notch" strettissimo (toglie solo quella
// frequenza). La voce passa quasi intatta, il fischio no. Lavora solo sul ritorno in cassa: la registrazione
// resta pulita. Puro C++ (provato anche sul computer).
#pragma once
#include <algorithm>
#include <cmath>
#include <complex>
#include <vector>

namespace howl {

class Guard {
public:
    static constexpr int N = 1024, HOP = 512, MAX_NOTCH = 8;

    void init(float rate) {
        rate_ = rate;
        buf_.assign(N, 0.f);
        win_.resize(N);
        for (int i = 0; i < N; ++i) win_[i] = 0.5f - 0.5f * std::cos(2.f * float(M_PI) * i / N);
        fft_.resize(N);
        reset();
    }
    void reset() {
        n_ = 0; fill_ = 0; candBin_ = -1; candHops_ = 0; candAmp_ = 0; found_ = 0;
        for (auto& f : notch_) f = Notch{};
    }

    /** Un campione del ritorno in cassa: esce senza i fischi trovati finora. */
    float process(float x) {
        for (auto& f : notch_) if (f.on) x = f.run(x);
        buf_[size_t(fill_)] = x;
        if (++fill_ == N) {
            analyze();
            // finestra a metà sovrapposta
            std::copy(buf_.begin() + HOP, buf_.end(), buf_.begin());
            fill_ = N - HOP;
        }
        return x;
    }

    /** Quanti fischi ha tolto dall'ultima volta che l'hai chiesto. */
    int takeFound() { int f = found_; found_ = 0; return f; }
    int active() const { int c = 0; for (auto& f : notch_) c += f.on; return c; }
    float notchHz(int i) const { return notch_[i].on ? notch_[i].hz : 0.f; }

private:
    struct Notch {
        bool on = false;
        float hz = 0, q = 0;
        float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
        float x1 = 0, x2 = 0, y1 = 0, y2 = 0;
        int age = 0;
        void set(float f, float qq, float rate) {
            hz = f; q = qq; on = true;
            const float w = 2.f * float(M_PI) * f / rate, c = std::cos(w), al = std::sin(w) / (2.f * q), a0 = 1.f + al;
            b0 = 1.f / a0; b1 = -2.f * c / a0; b2 = 1.f / a0; a1 = -2.f * c / a0; a2 = (1.f - al) / a0;
        }
        float run(float x) {
            float y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1; x1 = x; y2 = y1; y1 = y;
            return y;
        }
    };

    void analyze() {
        for (int i = 0; i < N; ++i) fft_[i] = {buf_[i] * win_[i], 0.f};
        transform();
        const int kmin = std::max(5, int(120.f * N / rate_)), kmax = std::min(N / 2 - 5, int(10000.f * N / rate_));  // margine per i vicini a ±4
        float total = 1e-12f, best = 0; int m = -1;
        for (int k = kmin; k <= kmax; ++k) {
            const float p = std::norm(fft_[k]);
            total += p;
            if (p > best) { best = p; m = k; }
        }
        // ampiezza del sinusoide: la finestra di Hann dimezza (|X| = A·N/4)
        const float amp = 4.f * std::sqrt(best) / N;
        bool tone = false;
        if (m > kmin && m < kmax && amp > 0.04f) {
            const float main = best + std::norm(fft_[m - 1]) + std::norm(fft_[m + 1]);
            const float side = std::max(std::norm(fft_[m - 4]), std::norm(fft_[m + 4]));
            // un tono solo che prende quasi tutto lo spettro e sta molto sopra i vicini
            tone = main > 0.7f * total && best > 300.f * side;
        }
        if (tone && candBin_ >= 0 && std::abs(m - candBin_) <= 1 && amp > candAmp_ * 0.7f) {
            ++candHops_;
        } else {
            candHops_ = tone ? 1 : 0;
        }
        candBin_ = tone ? m : -1;
        candAmp_ = tone ? amp : 0.f;
        for (auto& f : notch_) if (f.on) ++f.age;
        // ~0,1 s di tono fermo e che non cala: è un fischio
        if (candHops_ >= int(0.1f * rate_ / HOP)) {
            addNotch(peakHz(m));
            candHops_ = 0; candBin_ = -1;
            ++found_;
        }
    }

    /** Frequenza precisa del picco (interpolazione parabolica sul logaritmo). */
    float peakHz(int m) const {
        const float a = std::log(std::norm(fft_[m - 1]) + 1e-20f), b = std::log(std::norm(fft_[m]) + 1e-20f),
                    c = std::log(std::norm(fft_[m + 1]) + 1e-20f);
        const float d = a - 2 * b + c;
        const float off = d < 0 ? 0.5f * (a - c) / d : 0.f;
        return (m + std::max(-0.5f, std::min(0.5f, off))) * rate_ / N;
    }

    void addNotch(float hz) {
        // già un filtro lì vicino: il fischio è scivolato o ne passa ancora un po', si allarga e si ricentra
        for (auto& f : notch_) {
            if (f.on && std::fabs(f.hz - hz) < f.hz / f.q) {
                f.set(0.5f * (f.hz + hz), std::max(6.f, f.q * 0.7f), rate_);
                f.age = 0;
                return;
            }
        }
        Notch* slot = nullptr;
        for (auto& f : notch_) if (!f.on) { slot = &f; break; }
        if (!slot) {  // tutti occupati: si sostituisce il più vecchio
            slot = &notch_[0];
            for (auto& f : notch_) if (f.age > slot->age) slot = &f;
            *slot = Notch{};
        }
        slot->set(hz, 18.f, rate_);
        slot->age = 0;
    }

    void transform() {
        // FFT radix-2 iterativa sul posto
        for (int i = 1, j = 0; i < N; ++i) {
            int bit = N >> 1;
            for (; j & bit; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) std::swap(fft_[i], fft_[j]);
        }
        for (int len = 2; len <= N; len <<= 1) {
            const float ang = -2.f * float(M_PI) / len;
            const std::complex<float> wl(std::cos(ang), std::sin(ang));
            for (int i = 0; i < N; i += len) {
                std::complex<float> w(1.f, 0.f);
                for (int k = 0; k < len / 2; ++k) {
                    auto u = fft_[i + k], v = fft_[i + k + len / 2] * w;
                    fft_[i + k] = u + v;
                    fft_[i + k + len / 2] = u - v;
                    w *= wl;
                }
            }
        }
    }

    float rate_ = 48000;
    std::vector<float> buf_, win_;
    std::vector<std::complex<float>> fft_;
    int n_ = 0, fill_ = 0, candBin_ = -1, candHops_ = 0, found_ = 0;
    float candAmp_ = 0;
    Notch notch_[MAX_NOTCH];
};

}  // namespace howl
