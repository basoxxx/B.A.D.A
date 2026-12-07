// Motore audio in tempo reale: microfono -> catena voce -> uscita mono insieme alla base.
// Un solo callback di uscita legge anche il microfono, così voce e base restano sullo stesso orologio.
#include <android/log.h>
#include <jni.h>
#include <oboe/Oboe.h>

#include <atomic>
#include <cstring>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

#include "dsp.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RapStudio", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RapStudio", __VA_ARGS__)

namespace {

// Coda a un produttore (thread audio) e un consumatore (thread Kotlin che scrive il WAV).
class Ring {
public:
    explicit Ring(size_t sizePow2) : buf_(sizePow2), mask_(sizePow2 - 1) {}
    void reset() { r_.store(0); w_.store(0); }
    void push(float x) {
        size_t w = w_.load(std::memory_order_relaxed);
        if (w - r_.load(std::memory_order_acquire) >= buf_.size()) { overflow_.store(true); return; }
        buf_[w & mask_] = x;
        w_.store(w + 1, std::memory_order_release);
    }
    int pop(float* out, int max) {
        size_t r = r_.load(std::memory_order_relaxed), w = w_.load(std::memory_order_acquire);
        int n = int(std::min<size_t>(w - r, size_t(max)));
        for (int i = 0; i < n; ++i) out[i] = buf_[(r + i) & mask_];
        r_.store(r + n, std::memory_order_release);
        return n;
    }
    bool takeOverflow() { return overflow_.exchange(false); }

private:
    std::vector<float> buf_;
    size_t mask_;
    std::atomic<size_t> r_{0}, w_{0};
    std::atomic<bool> overflow_{false};
};

class Engine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    Engine() : ring_(1 << 21), dryRing_(1 << 21) {}  // circa 43 s a 48 kHz: il thread Kotlin svuota ogni 50 ms

    int start(int requestedRate) {
        std::lock_guard<std::mutex> g(streamLock_);
        closeLocked();
        oboe::AudioStreamBuilder out;
        out.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Stereo)  // stesso segnale sui due canali: la cassa mono prende tutto
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setDataCallback(this)
            ->setErrorCallback(this);
        if (requestedRate > 0) out.setSampleRate(requestedRate);
        oboe::Result r = out.openStream(output_);
        if (r != oboe::Result::OK) { LOGE("uscita: %s", oboe::convertToText(r)); return -1; }
        rate_ = output_->getSampleRate();
        outChannels_ = output_->getChannelCount();

        oboe::AudioStreamBuilder in;
        in.setDirection(oboe::Direction::Input)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Mono)
            ->setSampleRate(rate_)
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            ->setInputPreset(oboe::InputPreset::VoicePerformance);  // niente cancellazione eco/rumore: voce pulita
        r = in.openStream(input_);
        if (r != oboe::Result::OK) {
            LOGE("microfono: %s", oboe::convertToText(r));
            in.setInputPreset(oboe::InputPreset::Unprocessed);
            r = in.openStream(input_);
            if (r != oboe::Result::OK) { closeLocked(); return -2; }
        }
        inBuf_.assign(size_t(std::max(4096, output_->getBufferCapacityInFrames() * 2)), 0.f);
        chain_.init(float(rate_));
        // Buffer di uscita più piccolo possibile senza scatti: 2 burst.
        output_->setBufferSizeInFrames(output_->getFramesPerBurst() * 2);

        r = input_->requestStart();
        if (r == oboe::Result::OK) r = output_->requestStart();
        if (r != oboe::Result::OK) { LOGE("avvio: %s", oboe::convertToText(r)); closeLocked(); return -3; }
        LOGI("avviato a %d Hz, burst %d", rate_, output_->getFramesPerBurst());
        running_.store(true);
        return rate_;
    }

    void stop() {
        std::lock_guard<std::mutex> g(streamLock_);
        closeLocked();
    }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* audioData, int32_t numFrames) override {
        auto* out = static_cast<float*>(audioData);
        int got = 0;
        if (input_) {
            // Se il microfono ha accumulato troppo (avvio, scatti) butta il vecchio: meglio un salto che ritardo.
            auto avail = input_->getAvailableFrames();
            if (avail && avail.value() > numFrames * 3) {
                int drop = avail.value() - numFrames;
                while (drop > 0) {
                    int n = std::min<int>(drop, int(inBuf_.size()));
                    auto res = input_->read(inBuf_.data(), n, 0);
                    if (!res || res.value() <= 0) break;
                    drop -= res.value();
                }
            }
            int want = std::min<int>(numFrames, int(inBuf_.size()));
            auto res = input_->read(inBuf_.data(), want, 0);
            if (res) got = res.value();
        }
        for (int i = got; i < numFrames && i < int(inBuf_.size()); ++i) inBuf_[i] = 0.f;

        if (recordPending_.exchange(false)) {
            recStartBeatPos_.store(beatPos_.load());
            recording_.store(true);
        }
        const bool rec = recording_.load();
        const bool monitor = chain_.get(dsp::P_MONITOR) > 0.5f;
        const float voiceGain = chain_.get(dsp::P_VOICE_GAIN);
        const float beatGain = chain_.get(dsp::P_BEAT_GAIN);

        std::unique_lock<std::mutex> beatLock(beatLock_, std::try_to_lock);
        const bool beatOk = beatLock.owns_lock() && beatPlaying_.load() && !beat_.empty();
        int64_t pos = beatPos_.load();
        const int64_t frames = int64_t(beat_.size() / 2);

        float peak = 0;
        for (int i = 0; i < numFrames; ++i) {
            float mic = i < int(inBuf_.size()) ? inBuf_[i] : 0.f;
            peak = std::max(peak, std::fabs(mic));
            float voice = chain_.process(mic);
            if (i == 0) chainLatency_.store(chain_.latency());
            if (rec) { ring_.push(voice); dryRing_.push(mic); }
            float b = 0;
            if (beatOk && pos < frames) {
                b = (beat_[size_t(pos) * 2] + beat_[size_t(pos) * 2 + 1]) * (0.5f / 32768.f);  // somma mono
                ++pos;
            }
            float y = b * beatGain + (monitor ? voice * voiceGain : 0.f);
            y = y > 1.f || y < -1.f ? std::tanh(y) : y;  // limitatore morbido: niente distorsione digitale dura
            for (int c = 0; c < outChannels_; ++c) out[i * outChannels_ + c] = y;
        }
        if (beatOk) {
            beatPos_.store(pos);
            if (pos >= frames) { beatPlaying_.store(false); beatEnded_.store(true); }
        }
        peak_.store(std::max(peak, peak_.load() * 0.9f));
        return oboe::DataCallbackResult::Continue;
    }

    // Cuffie/USB collegate o scollegate: Oboe chiude lo stream, lo riapriamo sul nuovo dispositivo.
    void onErrorAfterClose(oboe::AudioStream*, oboe::Result error) override {
        LOGI("stream chiuso (%s): riavvio", oboe::convertToText(error));
        if (error == oboe::Result::ErrorDisconnected && running_.load()) {
            std::thread([this] { start(0); }).detach();
        }
    }

    void loadBeat(const int16_t* data, size_t samples) {
        std::lock_guard<std::mutex> g(beatLock_);
        beatPlaying_.store(false);
        beat_.assign(data, data + samples);
        beatPos_.store(0);
        beatEnded_.store(false);
    }
    void clearBeat() {
        std::lock_guard<std::mutex> g(beatLock_);
        beatPlaying_.store(false);
        beat_.clear();
        beat_.shrink_to_fit();
        beatPos_.store(0);
    }
    void setBeatPlaying(bool on) { if (on) beatEnded_.store(false); beatPlaying_.store(on); }
    void seekBeat(int64_t frame) { beatPos_.store(std::max<int64_t>(0, frame)); }
    int64_t beatPos() const { return beatPos_.load(); }
    bool beatPlaying() const { return beatPlaying_.load(); }
    bool takeBeatEnded() { return beatEnded_.exchange(false); }

    void startRecording() { ring_.reset(); dryRing_.reset(); recordPending_.store(true); }
    void stopRecording() { recording_.store(false); recordPending_.store(false); }
    bool isRecording() const { return recording_.load() || recordPending_.load(); }
    int64_t recordStartBeatPos() const { return recStartBeatPos_.load(); }
    int readRecorded(float* out, int max) { return ring_.pop(out, max); }
    int readRecordedDry(float* out, int max) { return dryRing_.pop(out, max); }
    bool takeOverflow() { return ring_.takeOverflow() | dryRing_.takeOverflow(); }
    int chainLatency() const { return chainLatency_.load(); }

    // Ritardo tra il suono che esce e la voce che rientra, in campioni (stima di Oboe).
    int latencyFrames() {
        std::lock_guard<std::mutex> g(streamLock_);
        double ms = 0;
        if (output_) { auto l = output_->calculateLatencyMillis(); if (l) ms += l.value(); }
        if (input_) { auto l = input_->calculateLatencyMillis(); if (l) ms += l.value(); }
        return int(ms * rate_ / 1000.0);
    }

    void setParam(int p, float v) { chain_.set(p, v); }
    float peak() { return peak_.exchange(0.f); }
    float pitchHz() const { return chain_.autotune().detectedHz(); }
    float correction() const { return chain_.autotune().correction(); }
    int rate() const { return rate_; }
    bool running() const { return running_.load(); }
    int outputDeviceId() {
        std::lock_guard<std::mutex> g(streamLock_);
        return output_ ? output_->getDeviceId() : 0;
    }

private:
    void closeLocked() {
        running_.store(false);
        if (output_) { output_->stop(); output_->close(); output_.reset(); }
        if (input_) { input_->stop(); input_->close(); input_.reset(); }
    }

    std::mutex streamLock_;
    std::shared_ptr<oboe::AudioStream> output_, input_;
    std::vector<float> inBuf_;
    int rate_ = 48000, outChannels_ = 2;
    dsp::VoiceChain chain_;
    Ring ring_, dryRing_;
    std::atomic<int> chainLatency_{0};

    std::mutex beatLock_;
    std::vector<int16_t> beat_;  // stereo interleaved, già al sample rate del motore
    std::atomic<int64_t> beatPos_{0}, recStartBeatPos_{0};
    std::atomic<bool> beatPlaying_{false}, beatEnded_{false}, running_{false};
    std::atomic<bool> recording_{false}, recordPending_{false};
    std::atomic<float> peak_{0.f};
};

Engine& engine() {
    static Engine e;
    return e;
}

}  // namespace

#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_app_bada_rapstudio_audio_NativeEngine_##name

FN(jint, start)(JNIEnv*, jobject, jint rate) { return engine().start(rate); }
FN(void, stop)(JNIEnv*, jobject) { engine().stop(); }
FN(jboolean, isRunning)(JNIEnv*, jobject) { return engine().running(); }
FN(jint, sampleRate)(JNIEnv*, jobject) { return engine().rate(); }
FN(jint, outputDeviceId)(JNIEnv*, jobject) { return engine().outputDeviceId(); }

FN(void, loadBeat)(JNIEnv* env, jobject, jshortArray data) {
    jsize n = env->GetArrayLength(data);
    jshort* p = env->GetShortArrayElements(data, nullptr);
    engine().loadBeat(reinterpret_cast<int16_t*>(p), size_t(n));
    env->ReleaseShortArrayElements(data, p, JNI_ABORT);
}
FN(void, clearBeat)(JNIEnv*, jobject) { engine().clearBeat(); }
FN(void, setBeatPlaying)(JNIEnv*, jobject, jboolean on) { engine().setBeatPlaying(on); }
FN(void, seekBeat)(JNIEnv*, jobject, jlong frame) { engine().seekBeat(frame); }
FN(jlong, beatPosition)(JNIEnv*, jobject) { return engine().beatPos(); }
FN(jboolean, isBeatPlaying)(JNIEnv*, jobject) { return engine().beatPlaying(); }
FN(jboolean, takeBeatEnded)(JNIEnv*, jobject) { return engine().takeBeatEnded(); }

FN(void, startRecording)(JNIEnv*, jobject) { engine().startRecording(); }
FN(void, stopRecording)(JNIEnv*, jobject) { engine().stopRecording(); }
FN(jboolean, isRecording)(JNIEnv*, jobject) { return engine().isRecording(); }
FN(jlong, recordStartBeatPosition)(JNIEnv*, jobject) { return engine().recordStartBeatPos(); }
FN(jint, readRecorded)(JNIEnv* env, jobject, jfloatArray out) {
    jsize n = env->GetArrayLength(out);
    jfloat* p = env->GetFloatArrayElements(out, nullptr);
    int got = engine().readRecorded(p, n);
    env->ReleaseFloatArrayElements(out, p, 0);
    return got;
}
FN(jint, readRecordedDry)(JNIEnv* env, jobject, jfloatArray out) {
    jsize n = env->GetArrayLength(out);
    jfloat* p = env->GetFloatArrayElements(out, nullptr);
    int got = engine().readRecordedDry(p, n);
    env->ReleaseFloatArrayElements(out, p, 0);
    return got;
}
FN(jint, chainLatency)(JNIEnv*, jobject) { return engine().chainLatency(); }

// Voce pulita -> voce con effetti, per cambiare stile dopo aver registrato.
FN(jfloatArray, processOffline)(JNIEnv* env, jobject, jfloatArray input, jfloatArray params, jint rate, jint tail) {
    jsize n = env->GetArrayLength(input);
    std::vector<float> in(static_cast<size_t>(n)), p(static_cast<size_t>(dsp::P_COUNT));
    for (int i = 0; i < dsp::P_COUNT; ++i) p[size_t(i)] = dsp::defaultParams()[i];
    env->GetFloatArrayRegion(input, 0, n, in.data());
    jsize np = std::min<jsize>(env->GetArrayLength(params), dsp::P_COUNT);
    env->GetFloatArrayRegion(params, 0, np, p.data());
    std::vector<float> out = dsp::processOffline(in.data(), in.size(), p.data(), float(rate), size_t(std::max(0, tail)));
    jfloatArray res = env->NewFloatArray(jsize(out.size()));
    if (res) env->SetFloatArrayRegion(res, 0, jsize(out.size()), out.data());
    return res;
}
FN(jboolean, takeOverflow)(JNIEnv*, jobject) { return engine().takeOverflow(); }
FN(jint, latencyFrames)(JNIEnv*, jobject) { return engine().latencyFrames(); }

FN(void, setParam)(JNIEnv*, jobject, jint p, jfloat v) { engine().setParam(p, v); }
FN(jfloat, inputPeak)(JNIEnv*, jobject) { return engine().peak(); }
FN(jfloat, pitchHz)(JNIEnv*, jobject) { return engine().pitchHz(); }
FN(jfloat, correction)(JNIEnv*, jobject) { return engine().correction(); }
