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
#include "howl.h"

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

        // Con l'altoparlante del telefono la base rientra nel microfono: si usa il percorso "chiamata"
        // di Android, che ha la cancellazione d'eco. Con cuffie/USB la voce resta pulita (VoicePerformance).
        const bool speaker = speaker_.load();
        const oboe::InputPreset presets[] = {
            speaker ? oboe::InputPreset::VoiceCommunication : oboe::InputPreset::VoicePerformance,
            oboe::InputPreset::Unprocessed, oboe::InputPreset::VoiceRecognition,
        };
        r = oboe::Result::ErrorInternal;
        for (auto preset : presets) {
            for (auto sharing : {oboe::SharingMode::Exclusive, oboe::SharingMode::Shared}) {
                oboe::AudioStreamBuilder in;
                in.setDirection(oboe::Direction::Input)
                    ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                    ->setSharingMode(sharing)
                    ->setFormat(oboe::AudioFormat::Float)
                    ->setChannelCount(oboe::ChannelCount::Mono)
                    ->setSampleRate(rate_)
                    ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
                    ->setInputPreset(preset);
                r = in.openStream(input_);
                if (r == oboe::Result::OK) break;
                LOGE("microfono (preset %d): %s", int(preset), oboe::convertToText(r));
            }
            if (r == oboe::Result::OK) break;
        }
        if (r != oboe::Result::OK) { closeLocked(); return -2; }
        inBurst_ = std::max(32, input_->getFramesPerBurst());
        inBuf_.assign(size_t(std::max(4096, output_->getBufferCapacityInFrames() * 2)), 0.f);
        fifo_.assign(1 << 15, 0.f);
        fifoR_ = fifoW_ = 0;
        primed_ = false;
        lastMic_ = 0.f;
        // riserva iniziale: due blocchi del più grande tra microfono e uscita; cresce se ci sono buchi
        target_ = 2 * std::max(inBurst_, output_->getFramesPerBurst());
        chain_.init(float(rate_));
        howl_.init(float(rate_));
        // Buffer di uscita: si parte da 2 blocchi e il LatencyTuner lo allarga da solo se il telefono scricchiola.
        const int burst = output_->getFramesPerBurst();
        output_->setBufferSizeInFrames(burst * 2);
        tuner_ = std::make_unique<oboe::LatencyTuner>(*output_);
        tuner_->setMinimumBufferSize(burst * 2);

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
        if (tuner_) tuner_->tune();
        fillMic(numFrames);
        if (calibOn_.load()) { calibrate(out, numFrames); return oboe::DataCallbackResult::Continue; }

        if (recordPending_.exchange(false)) {
            recStartBeatPos_.store(beatPos_.load());
            recording_.store(true);
        }
        const bool rec = recording_.load();
        const bool monitor = chain_.get(dsp::P_MONITOR) > 0.5f;
        const float voiceGain = chain_.get(dsp::P_VOICE_GAIN);
        const float beatGain = chain_.get(dsp::P_BEAT_GAIN);

        std::unique_lock<std::mutex> beatLock(beatLock_, std::try_to_lock);
        const bool locked = beatLock.owns_lock();
        // Riascolto (come Voloco): la voce registrata (pulita) ripassa negli effetti in diretta insieme alla base,
        // così si cambia stile mentre si ascolta, senza fare il mix.
        const int review = locked && !rec ? review_.load() : 0;  // 0 no, 1 voce pulita negli effetti, 2 voce già con effetti
        const bool hasBed = !bed_.empty();
        const bool beatOk = locked && beatPlaying_.load() && (!beat_.empty() || review || hasBed);
        int64_t pos = beatPos_.load();
        const int64_t beatFrames = int64_t(beat_.size() / 2);
        int64_t frames = review ? std::max(beatFrames, vocalStart_ + int64_t(vocal_.size()) + rate_ / 2) : beatFrames;
        // layer a cappella: si registra finché vuoi; con la base ci si ferma alla sua fine come sempre
        if (hasBed) frames = std::max(frames, bedStart_ + int64_t(bed_.size()) + (rec && beat_.empty() ? int64_t(rate_) * 600 : rate_ / 2));
        const int64_t chainLat = review == 1 ? chainLatency_.load() : 0;
        // in altoparlante la voce in cassa si abbassa un po' (meno rischio di fischio)
        const float liveGain = monitor && !review ? voiceGain * (speaker_.load() ? 0.7f : 1.f) * fbGain_ : 0.f;

        float peak = 0, voicePeak = 0;
        for (int i = 0; i < numFrames; ++i) {
            float mic = i < int(inBuf_.size()) ? inBuf_[i] : 0.f;
            float src = mic;
            if (review) {
                src = 0.f;
                if (beatOk) {
                    const int64_t k = pos - vocalStart_ + chainLat;
                    if (k >= 0 && k < int64_t(vocal_.size())) src = vocal_[size_t(k)];
                }
            }
            peak = std::max(peak, std::fabs(src));  // nel riascolto il visualizzatore segue la voce registrata
            float voice = review == 2 ? src : chain_.process(src);
            if (i == 0) chainLatency_.store(chain_.latency());
            if (rec) { ring_.push(voice); dryRing_.push(mic); }
            float b = 0, bedv = 0;
            if (beatOk && pos < frames) {
                if (pos < beatFrames) b = (beat_[size_t(pos) * 2] + beat_[size_t(pos) * 2 + 1]) * (0.5f / 32768.f);  // somma mono
                if (hasBed) {  // le altre voci già registrate (layer): si sentono mentre registri o riascolti
                    const int64_t k = pos - bedStart_;
                    if (k >= 0 && k < int64_t(bed_.size())) bedv = bed_[size_t(k)];
                }
                ++pos;
            }
            // in cassa la voce passa dall'anti-fischio (la registrazione no: resta pulita)
            const float v = review ? (beatOk ? voice * reviewGain_ : 0.f) : liveGain > 0.f ? howl_.process(voice) * liveGain : 0.f;
            voicePeak = std::max(voicePeak, std::fabs(v));
            float y = b * beatGain + v + bedv;
            y = y > 1.f || y < -1.f ? std::tanh(y) : y;  // limitatore morbido: niente distorsione digitale dura
            for (int c = 0; c < outChannels_; ++c) out[i * outChannels_ + c] = y;
        }
        // Anti-fischio: se la voce in cassa resta fortissima a lungo (ritorno microfono-cassa) si abbassa da sola.
        if (liveGain > 0.f) {
            // fischio trovato e tolto: per sicurezza si abbassa un attimo anche la voce in cassa, poi risale
            if (howl_.takeFound() > 0) { fbGain_ = std::max(0.35f, fbGain_ * 0.7f); feedback_.store(true); }
            if (voicePeak > 0.85f) { if (++hot_ > 12) { fbGain_ = std::max(0.25f, fbGain_ * 0.8f); hot_ = 0; feedback_.store(true); } }
            else { hot_ = 0; fbGain_ = std::min(1.f, fbGain_ * 1.0015f); }
        }
        if (beatOk) {
            beatPos_.store(pos);
            if (pos >= frames) { beatPlaying_.store(false); beatEnded_.store(true); }
        }
        peak_.store(std::max(peak, peak_.load() * 0.9f));
        return oboe::DataCallbackResult::Continue;
    }

    /**
     * Microfono -> inBuf_ senza buchi. Il microfono consegna blocchi di misura diversa dall'uscita:
     * tutto quello che arriva va in un serbatoio (fifo_) e se ne prende sempre esattamente numFrames.
     * Prima si riempivano i buchi con zeri: decine di micro-scatti al secondo, il "gracchiare".
     */
    void fillMic(int numFrames) {
        if ((int)inBuf_.size() < numFrames) numFrames = int(inBuf_.size());
        const size_t cap = fifo_.size(), mask = cap - 1;
        if (input_) {
            for (int k = 0; k < 8; ++k) {  // svuota il microfono (non bloccante)
                size_t space = cap - (fifoW_ - fifoR_);
                int want = int(std::min<size_t>(space, tmp_.size()));
                if (want <= 0) break;
                auto res = input_->read(tmp_.data(), want, 0);
                if (!res || res.value() <= 0) break;
                for (int i = 0; i < res.value(); ++i) fifo_[(fifoW_++) & mask] = tmp_[i];
                if (res.value() < want) break;
            }
        }
        size_t fill = fifoW_ - fifoR_;
        if (!primed_) {
            // si parte solo con una riserva piena: da lì in poi niente buchi
            if ((int)fill >= target_ + numFrames) primed_ = true;
            else { for (int i = 0; i < numFrames; ++i) inBuf_[i] = 0.f; fifoDelay_.store(target_); return; }
        }
        // troppa riserva (il microfono era fermo e poi ha consegnato tutto insieme): si torna al livello giusto
        if ((int)fill > target_ * 4 + numFrames) { fifoR_ = fifoW_ - size_t(target_ + numFrames); fill = fifoW_ - fifoR_; }
        bool under = false;
        for (int i = 0; i < numFrames; ++i) {
            if (fifoW_ > fifoR_) { lastMic_ = fifo_[(fifoR_++) & mask]; inBuf_[i] = lastMic_; }
            else { under = true; lastMic_ *= 0.97f; inBuf_[i] = lastMic_; }  // buco: sfuma invece di uno scatto
        }
        if (under) {
            // buco: riserva più grande (fino a ~8 blocchi) e si riparte pieni
            target_ = std::min(target_ + inBurst_, 8 * std::max(inBurst_, numFrames));
            primed_ = false;
            underruns_.fetch_add(1);
        }
        // piccole derive di orologio: 1 campione in più o in meno per blocco, inudibile
        fill = fifoW_ - fifoR_;
        if ((int)fill > target_ * 2 && fill > 0) ++fifoR_;
        fifoDelay_.store(int(fifoW_ - fifoR_));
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
    /** Voce per il riascolto: [wet]=true già con effetti, altrimenti pulita (ripassa negli effetti). */
    void loadVocal(const float* data, size_t n, int64_t start, bool wet) {
        std::lock_guard<std::mutex> g(beatLock_);
        vocal_.assign(data, data + n);
        vocalStart_ = start;
        review_.store(wet ? 2 : 1);
    }
    void clearVocal() {
        std::lock_guard<std::mutex> g(beatLock_);
        review_.store(0);
        vocal_.clear(); vocal_.shrink_to_fit();
    }
    /** Voci già registrate (layer, con effetti) che suonano insieme alla base. */
    void loadBed(const float* data, size_t n, int64_t start) {
        std::lock_guard<std::mutex> g(beatLock_);
        bed_.assign(data, data + n);
        bedStart_ = start;
    }
    void clearBed() {
        std::lock_guard<std::mutex> g(beatLock_);
        bed_.clear(); bed_.shrink_to_fit();
    }
    void setReviewGain(float g) { reviewGain_ = g; }
    bool takeFeedback() { return feedback_.exchange(false); }

    // Calibrazione cassa/microfono: suona [signal] e registra il microfono (pulito e dopo gli effetti)
    // negli stessi anelli della registrazione. Niente base né voce in cassa nel frattempo.
    void calibStart(const float* p, size_t n) {
        {
            std::lock_guard<std::mutex> g(calibLock_);
            calib_.assign(p, p + n);
        }
        calibPos_ = 0;
        recording_.store(false); recordPending_.store(false);
        ring_.reset(); dryRing_.reset();
        calibOn_.store(true);
    }
    void calibStop() { calibOn_.store(false); }
    bool calibRunning() const { return calibOn_.load(); }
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
        // + la riserva del microfono (la voce arriva in ritardo di quel tanto)
        return int(ms * rate_ / 1000.0) + fifoDelay_.load();
    }

    void setParam(int p, float v) { chain_.set(p, v); }
    void setSpeaker(bool on) { speaker_.store(on); }
    bool speaker() const { return speaker_.load(); }
    int takeUnderruns() { return underruns_.exchange(0); }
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
        tuner_.reset();
        if (output_) { output_->stop(); output_->close(); output_.reset(); }
        if (input_) { input_->stop(); input_->close(); input_.reset(); }
    }

    void calibrate(float* out, int numFrames) {
        std::unique_lock<std::mutex> g(calibLock_, std::try_to_lock);
        float peak = 0;
        for (int i = 0; i < numFrames; ++i) {
            const float mic = i < int(inBuf_.size()) ? inBuf_[i] : 0.f;
            peak = std::max(peak, std::fabs(mic));
            const float wet = chain_.process(mic);
            float y = 0.f;
            if (g.owns_lock() && calibPos_ < calib_.size()) y = calib_[calibPos_];
            ++calibPos_;
            dryRing_.push(mic); ring_.push(wet);
            for (int c = 0; c < outChannels_; ++c) out[i * outChannels_ + c] = y;
        }
        // un attimo di coda dopo il segnale: l'ultimo pezzo arriva al microfono in ritardo
        if (calibPos_ >= calib_.size() + size_t(rate_ / 3)) calibOn_.store(false);
        peak_.store(std::max(peak, peak_.load() * 0.9f));
    }

    std::mutex streamLock_;
    std::shared_ptr<oboe::AudioStream> output_, input_;
    std::vector<float> inBuf_;
    std::vector<float> tmp_ = std::vector<float>(4096);
    std::vector<float> fifo_;
    size_t fifoR_ = 0, fifoW_ = 0;
    int target_ = 512, inBurst_ = 192;
    bool primed_ = false;
    float lastMic_ = 0.f;
    std::atomic<int> fifoDelay_{0}, underruns_{0};
    std::atomic<bool> speaker_{false};
    std::unique_ptr<oboe::LatencyTuner> tuner_;
    int rate_ = 48000, outChannels_ = 2;
    dsp::VoiceChain chain_;
    Ring ring_, dryRing_;
    std::atomic<int> chainLatency_{0};

    std::mutex beatLock_;
    std::vector<int16_t> beat_;  // stereo interleaved, già al sample rate del motore
    std::vector<float> vocal_;   // voce del riascolto
    std::vector<float> bed_;     // layer già registrati
    int64_t bedStart_ = 0;
    int64_t vocalStart_ = 0;     // frame della base in cui suona il campione 0 della voce
    std::atomic<int> review_{0};
    float reviewGain_ = 1.f;
    howl::Guard howl_;
    std::mutex calibLock_;
    std::vector<float> calib_;
    size_t calibPos_ = 0;
    std::atomic<bool> calibOn_{false};
    float fbGain_ = 1.f;
    int hot_ = 0;
    std::atomic<bool> feedback_{false};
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
FN(void, setSpeakerMode)(JNIEnv*, jobject, jboolean on) { engine().setSpeaker(on); }
FN(jboolean, speakerMode)(JNIEnv*, jobject) { return engine().speaker(); }
FN(jint, takeUnderruns)(JNIEnv*, jobject) { return engine().takeUnderruns(); }

FN(void, loadBeat)(JNIEnv* env, jobject, jshortArray data) {
    jsize n = env->GetArrayLength(data);
    jshort* p = env->GetShortArrayElements(data, nullptr);
    engine().loadBeat(reinterpret_cast<int16_t*>(p), size_t(n));
    env->ReleaseShortArrayElements(data, p, JNI_ABORT);
}
FN(void, clearBeat)(JNIEnv*, jobject) { engine().clearBeat(); }
FN(void, loadVocal)(JNIEnv* env, jobject, jfloatArray data, jlong start, jboolean wet) {
    jsize n = env->GetArrayLength(data);
    jfloat* p = env->GetFloatArrayElements(data, nullptr);
    engine().loadVocal(p, size_t(n), start, wet);
    env->ReleaseFloatArrayElements(data, p, JNI_ABORT);
}
FN(void, clearVocal)(JNIEnv*, jobject) { engine().clearVocal(); }
FN(void, loadBed)(JNIEnv* env, jobject, jfloatArray data, jlong start) {
    jsize n = env->GetArrayLength(data);
    jfloat* p = env->GetFloatArrayElements(data, nullptr);
    engine().loadBed(p, size_t(n), start);
    env->ReleaseFloatArrayElements(data, p, JNI_ABORT);
}
FN(void, clearBed)(JNIEnv*, jobject) { engine().clearBed(); }
FN(void, setReviewGain)(JNIEnv*, jobject, jfloat g) { engine().setReviewGain(g); }
FN(jboolean, takeFeedback)(JNIEnv*, jobject) { return engine().takeFeedback(); }
FN(void, calibStart)(JNIEnv* env, jobject, jfloatArray data) {
    jsize n = env->GetArrayLength(data);
    jfloat* p = env->GetFloatArrayElements(data, nullptr);
    engine().calibStart(p, size_t(n));
    env->ReleaseFloatArrayElements(data, p, JNI_ABORT);
}
FN(void, calibStop)(JNIEnv*, jobject) { engine().calibStop(); }
FN(jboolean, calibRunning)(JNIEnv*, jobject) { return engine().calibRunning(); }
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
