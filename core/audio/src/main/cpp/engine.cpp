// Crate audio engine.
//  - probe(): opens a short silent output stream to read the audio settings for the gear panel.
//  - Engine: a low-latency output stream with an input stream read inside the output callback
//    (full duplex). Used by the gear tests in Session 2:
//      * input meters, and the 30-second audio memory for bug reports (fed from the input)
//      * recording: the callback pushes input into a lock-free FIFO that a Kotlin thread drains
//      * round-trip delay test: plays noise bursts out, finds them in the input afterwards
//      * pads: four built-in drum sounds with velocity, played from the screen or Push 2,
//        with hit-to-sound timing kept separately for each
//  - Sampler (Session 6): one stereo sample cut into up to 64 slices, one per pad, each with
//    pitch, volume, pan, filter, attack, release, reverse, one-shot/hold/loop and a choke group.
//  When no input runs, what the engine plays goes into the 30-second memory instead.
//  The audio callback never locks, allocates or logs.

#include <jni.h>
#include <oboe/Oboe.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "synth.h"

#define LOG_TAG "CrateAudio"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace crate {

constexpr int kRate = 48000;

static int64_t nowNanos() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}

// ---------------------------------------------------------------------------------------------
// 30-second memory for bug reports. One writer (the audio thread), occasional readers.
class RingBuffer {
public:
    void init(int sampleRate, int channels, int seconds) {
        std::lock_guard<std::mutex> lock(mutex_);
        sampleRate_ = sampleRate;
        channels_ = channels;
        data_.assign(static_cast<size_t>(sampleRate) * channels * seconds, 0);
        written_.store(0);
    }

    // Called from the audio thread. Interleaved 16-bit samples.
    void write(const int16_t *samples, size_t count) {
        const size_t size = data_.size();
        if (size == 0) return;
        const uint64_t start = written_.load(std::memory_order_relaxed);
        for (size_t i = 0; i < count; ++i) data_[(start + i) % size] = samples[i];
        written_.store(start + count, std::memory_order_release);
    }

    // Oldest sample first.
    std::vector<int16_t> snapshot() {
        std::lock_guard<std::mutex> lock(mutex_);
        const size_t size = data_.size();
        std::vector<int16_t> out(size);
        if (size == 0) return out;
        const size_t pos = written_.load(std::memory_order_acquire) % size;
        std::copy(data_.begin() + pos, data_.end(), out.begin());
        std::copy(data_.begin(), data_.begin() + pos, out.begin() + (size - pos));
        return out;
    }

    int sampleRate() const { return sampleRate_; }
    int channels() const { return channels_; }

private:
    std::mutex mutex_;
    std::vector<int16_t> data_;
    std::atomic<uint64_t> written_{0};
    int sampleRate_ = kRate;
    int channels_ = 2;
};

RingBuffer gRing;

// ---------------------------------------------------------------------------------------------
// Single-producer single-consumer float FIFO (audio thread -> recording thread).
class Fifo {
public:
    void init(size_t capacity) { buf_.assign(capacity, 0.f); w_.store(0); r_.store(0); }

    // Returns false if full (the samples are dropped and counted).
    bool push(const float *data, size_t count) {
        const size_t cap = buf_.size();
        const size_t w = w_.load(std::memory_order_relaxed);
        const size_t r = r_.load(std::memory_order_acquire);
        if (cap == 0 || cap - (w - r) < count) return false;
        for (size_t i = 0; i < count; ++i) buf_[(w + i) % cap] = data[i];
        w_.store(w + count, std::memory_order_release);
        return true;
    }

    size_t pop(float *out, size_t max) {
        const size_t cap = buf_.size();
        const size_t r = r_.load(std::memory_order_relaxed);
        const size_t w = w_.load(std::memory_order_acquire);
        const size_t n = std::min(max, w - r);
        for (size_t i = 0; i < n; ++i) out[i] = buf_[(r + i) % cap];
        r_.store(r + n, std::memory_order_release);
        return n;
    }

    void clear() { r_.store(w_.load()); }

private:
    std::vector<float> buf_;
    std::atomic<size_t> w_{0};
    std::atomic<size_t> r_{0};
};

// ---------------------------------------------------------------------------------------------
class SilenceCallback : public oboe::AudioStreamDataCallback {
public:
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData,
                                          int32_t numFrames) override {
        std::memset(audioData, 0, static_cast<size_t>(numFrames) * stream->getBytesPerFrame());
        return oboe::DataCallbackResult::Continue;
    }
};

// Result layout, shared with AudioEngine.kt:
// 0 ok(1/0), 1 sampleRate, 2 framesPerBurst, 3 bufferSize, 4 bufferCapacity,
// 5 latencyMs (-1 if unknown), 6 api (2 AAudio, 1 OpenSL ES), 7 exclusive(1/0),
// 8 lowLatency(1/0), 9 deviceId, 10 error code
std::vector<double> probe() {
    std::vector<double> r(11, 0.0);
    r[5] = -1;
    SilenceCallback callback;
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(2)
        ->setDataCallback(&callback);
    std::shared_ptr<oboe::AudioStream> stream;
    oboe::Result result = builder.openStream(stream);
    if (result != oboe::Result::OK || !stream) {
        LOGW("probe: openStream failed: %s", oboe::convertToText(result));
        r[10] = static_cast<double>(result);
        return r;
    }
    if (stream->requestStart() == oboe::Result::OK) {
        std::this_thread::sleep_for(std::chrono::milliseconds(300));
        auto latency = stream->calculateLatencyMillis();
        if (latency) r[5] = latency.value();
        stream->requestStop();
    }
    r[0] = 1;
    r[1] = stream->getSampleRate();
    r[2] = stream->getFramesPerBurst();
    r[3] = stream->getBufferSizeInFrames();
    r[4] = stream->getBufferCapacityInFrames();
    r[6] = stream->getAudioApi() == oboe::AudioApi::AAudio ? 2 : 1;
    r[7] = stream->getSharingMode() == oboe::SharingMode::Exclusive ? 1 : 0;
    r[8] = stream->getPerformanceMode() == oboe::PerformanceMode::LowLatency ? 1 : 0;
    r[9] = stream->getDeviceId();
    stream->close();
    LOGI("probe: %d Hz, burst %d, buffer %d, delay %.1f ms", (int) r[1], (int) r[2], (int) r[3], r[5]);
    return r;
}

// ---------------------------------------------------------------------------------------------
// Sampler voices. Owned by the audio thread; the control side only writes atomics.
namespace sampler {
constexpr int kPads = 64;
constexpr int kVoices = 32;
// Pad settings, shared with AudioEngine.kt (Sampler.PARAMS):
// 0 pitch (semitones), 1 volume (0..2, 1 = as recorded), 2 pan (-1..1), 3 reverse (0/1),
// 4 attack ms, 5 release ms, 6 filter (-1 low-pass .. 0 off .. 1 high-pass),
// 7 mode (0 one-shot, 1 hold, 2 loop), 8 choke group (0 none, 1..4),
// 9 synth (0 the slice, 1 bass, 2 keys, 3 pad, 4 pluck, 5 808, 6 organ, 7 brass, 8 strings, 9 lead, 10 bell), 10 synth tone (-1..1), 11 synth character (0..1)
constexpr int kParams = 12;
enum { kPitch, kVolume, kPan, kReverse, kAttack, kRelease, kFilter, kMode, kChoke, kSynth, kTone, kCharacter };
constexpr float kSynthOneShotFrames = kRate * 0.5f;  // a synth pad set to one-shot plays a half-second note
enum { kOneShot = 0, kHold = 1, kLoop = 2 };
constexpr float kQuickFadeFrames = kRate * 0.005f;  // choke and retrigger: 5 ms
constexpr float kMinFadeFrames = kRate * 0.002f;    // 2 ms so nothing clicks

struct Voice {
    bool active = false;
    int pad = 0;
    int64_t start = 0, end = 0;  // frames in the sample, end exclusive
    double pos = 0;              // frame position (fractional)
    bool reverse = false;
    int mode = kOneShot;
    int choke = 0;
    float velocity = 1;
    float env = 0;
    float attackInc = 1;
    bool releasing = false;
    float releaseDec = 0;
    float s1[2] = {0, 0}, s2[2] = {0, 0};  // filter state, per channel
    uint32_t age = 0;
    int note = -1;     // note mode: which note started it (-1 for a pad hit)
    float semis = 0;   // note mode: pitch on top of the pad's own
    int synth = 0;     // 0: plays the slice; else the synth sound it plays (synth.h)
    crate::synth::State syn;
};
constexpr int kNotes = 336;  // note ids: 84 cells (Push 2, the phone, a preview), four each for chords

static inline float hermite(float xm1, float x0, float x1, float x2, float t) {
    const float c = (x1 - xm1) * 0.5f;
    const float v = x0 - x1;
    const float w = c + v;
    const float a = w + v + (x2 - x0) * 0.5f;
    const float b = w + a;
    return ((((a * t) - b) * t + c) * t + x0);
}
}  // namespace sampler

// ---------------------------------------------------------------------------------------------
class Engine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    static constexpr int kMaxFrames = 8192;
    static constexpr int kPads = 4;

    // Delay test: 8 noise bursts, 0.6 s apart, starting 0.5 s in. 5.8 s of input is kept.
    static constexpr int kPulseLen = 512;
    static constexpr int kPulses = 8;
    static constexpr int kPulseGap = kRate * 6 / 10;
    static constexpr int kPulseStart = kRate / 2;
    static constexpr int kLatFrames = kPulseStart + kPulses * kPulseGap + kRate / 2;
    static constexpr int kMaxLag = kRate * 4 / 10;  // look up to 400 ms after each burst

    Engine() {
        inBuf_.assign(kMaxFrames * 2, 0.f);
        ringTmp_.assign(kMaxFrames * 2, 0);
        recTmp_.assign(kMaxFrames * 2, 0.f);
        latIn_.assign(kLatFrames, 0.f);
        // Deterministic noise burst with a smooth window.
        uint32_t s = 12345;
        pulse_.resize(kPulseLen);
        for (int i = 0; i < kPulseLen; ++i) {
            s = s * 1664525u + 1013904223u;
            float noise = ((s >> 8) & 0xFFFF) / 32768.f - 1.f;
            float win = 0.5f - 0.5f * std::cos(2.f * float(M_PI) * i / (kPulseLen - 1));
            pulse_[i] = 0.5f * noise * win;
        }
        makePadSounds();
        fifo_.init(static_cast<size_t>(kRate) * 2 * 6);  // 6 s of stereo
        for (int p = 0; p < kPads; ++p) { padTrigger_[p].store(0); padVelocity_[p].store(1.f); padSource_[p].store(0); }
        resetPadStats();
        for (int p = 0; p < sampler::kPads; ++p) {
            smpStart_[p].store(0); smpEnd_[p].store(0);
            smpHit_[p].store(0); smpVel_[p].store(1.f); smpSource_[p].store(0); smpRelease_[p].store(0);
            for (int k = 0; k < sampler::kParams; ++k) smpParam_[p][k].store(0.f);
            smpParam_[p][sampler::kVolume].store(1.f);
        }
        for (int id = 0; id < sampler::kNotes; ++id) {
            noteHit_[id].store(0); noteVoicePad_[id].store(-1); noteSemis_[id].store(0.f);
            noteVel_[id].store(1.f); noteSource_[id].store(0); noteOff_[id].store(0);
        }
        smpBuf_.assign(kMaxFrames * 2, 0.f);
        outTmp_.assign(kMaxFrames * 2, 0);
    }

    // Returns an empty string when started, else a reason.
    std::string start(int inputDevice, int outputDevice, bool withInput) {
        std::lock_guard<std::mutex> lock(control_);
        closeLocked();
        disconnected_.store(false);
        xruns_ = 0;
        underflowFrames_.store(0);

        if (withInput) {
            oboe::AudioStreamBuilder in;
            in.setDirection(oboe::Direction::Input)
                ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
                ->setSharingMode(oboe::SharingMode::Exclusive)
                ->setFormat(oboe::AudioFormat::Float)
                ->setFormatConversionAllowed(true)
                ->setChannelCount(2)
                ->setChannelConversionAllowed(true)
                ->setSampleRate(kRate)
                ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
                ->setInputPreset(oboe::InputPreset::Unprocessed)
                ->setDeviceId(inputDevice);
            oboe::Result r = in.openStream(input_);
            if (r != oboe::Result::OK || !input_) {
                input_.reset();
                return std::string("Couldn't open the input: ") + oboe::convertToText(r);
            }
        }

        oboe::AudioStreamBuilder out;
        out.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setFormat(oboe::AudioFormat::Float)
            ->setFormatConversionAllowed(true)
            ->setChannelCount(2)
            ->setChannelConversionAllowed(true)
            ->setSampleRate(kRate)
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            ->setDeviceId(outputDevice)
            ->setDataCallback(this)
            ->setErrorCallback(this);
        oboe::Result r = out.openStream(output_);
        if (r != oboe::Result::OK || !output_) {
            output_.reset();
            closeLocked();
            return std::string("Couldn't open the output: ") + oboe::convertToText(r);
        }
        // Two bursts of buffer: low delay, few glitches.
        output_->setBufferSizeInFrames(output_->getFramesPerBurst() * 2);

        inChannels_ = input_ ? input_->getChannelCount() : 0;
        outChannels_ = output_->getChannelCount();
        drainInput_.store(true);

        if (input_) {
            r = input_->requestStart();
            if (r != oboe::Result::OK) {
                closeLocked();
                return std::string("Couldn't start the input: ") + oboe::convertToText(r);
            }
        }
        r = output_->requestStart();
        if (r != oboe::Result::OK) {
            closeLocked();
            return std::string("Couldn't start the output: ") + oboe::convertToText(r);
        }
        running_.store(true);
        LOGI("engine: started. out dev %d (%d ch, burst %d, buffer %d, %s), in dev %d (%d ch)",
             output_->getDeviceId(), outChannels_, output_->getFramesPerBurst(),
             output_->getBufferSizeInFrames(),
             output_->getSharingMode() == oboe::SharingMode::Exclusive ? "exclusive" : "shared",
             input_ ? input_->getDeviceId() : -1, inChannels_);
        return "";
    }

    void stop() {
        std::lock_guard<std::mutex> lock(control_);
        closeLocked();
    }

    // Status layout, shared with AudioEngine.kt:
    // 0 running, 1 inputRunning, 2 sampleRate, 3 outBurst, 4 outBufferSize, 5 peakL (0..1),
    // 6 peakR (0..1), 7 outLatencyMs (-1), 8 inLatencyMs (-1), 9 xruns, 10 latency test state
    // (0 idle, 1 running, 2 ready to analyse), 11 screen pad hits, 12 screen avg ms (touch to
    // buffer), 13 screen max ms, 14 disconnected, 15 inChannels, 16 outDeviceId, 17 inDeviceId,
    // 18 exclusive out, 19 recording dropped samples, 20 input underflow frames,
    // 21 Push 2 pad hits, 22 Push 2 avg ms (MIDI arrival to buffer), 23 Push 2 max ms,
    // 24 pad hits not counted (waited over 0.5 s: the sound was starting)
    std::vector<double> status() {
        std::lock_guard<std::mutex> lock(control_);
        std::vector<double> s(25, 0.0);
        s[0] = running_.load() && output_ ? 1 : 0;
        s[1] = input_ ? 1 : 0;
        s[7] = -1;
        s[8] = -1;
        if (output_) {
            s[2] = output_->getSampleRate();
            s[3] = output_->getFramesPerBurst();
            s[4] = output_->getBufferSizeInFrames();
            auto l = output_->calculateLatencyMillis();
            if (l) s[7] = l.value();
            auto x = output_->getXRunCount();
            if (x) s[9] = x.value();
            s[16] = output_->getDeviceId();
            s[18] = output_->getSharingMode() == oboe::SharingMode::Exclusive ? 1 : 0;
        }
        if (input_) {
            auto l = input_->calculateLatencyMillis();
            if (l) s[8] = l.value();
            s[17] = input_->getDeviceId();
        }
        s[5] = peakL_.exchange(0.f);
        s[6] = peakR_.exchange(0.f);
        s[10] = latState_.load();
        for (int src = 0; src < 2; ++src) {
            const int hits = padHits_[src].load();
            const int at = src == 0 ? 11 : 21;
            s[at] = hits;
            s[at + 1] = hits > 0 ? (padSumNs_[src].load() / 1e6) / hits : 0;
            s[at + 2] = padMaxNs_[src].load() / 1e6;
        }
        s[14] = disconnected_.load() ? 1 : 0;
        s[15] = inChannels_;
        s[19] = recDropped_.load();
        s[24] = padSkipped_.load();
        s[20] = underflowFrames_.load();
        return s;
    }

    bool startLatencyTest() {
        if (!running_.load() || !input_) return false;
        if (latState_.load() == 1) return false;
        latFrame_ = 0;
        latState_.store(1);
        return true;
    }

    // Runs on a background thread once the test has finished.
    // Result: 0 found bursts, 1 median ms, 2 min ms, 3 max ms, 4 input peak (0..1),
    // 5 average match strength (0..1), 6 polarity flipped (1/0)
    std::vector<double> analyseLatency() {
        std::vector<double> res(7, 0.0);
        if (latState_.load() != 2) return res;
        const std::vector<float> &x = latIn_;
        float inPeak = 0;
        for (float v : x) inPeak = std::max(inPeak, std::fabs(v));
        double pulseEnergy = 0;
        for (float v : pulse_) pulseEnergy += double(v) * v;

        std::vector<double> lagsMs;
        double strengthSum = 0;
        int flipped = 0;
        for (int p = 0; p < kPulses; ++p) {
            const int base = kPulseStart + p * kPulseGap;
            double best = 0;
            int bestLag = -1;
            double bestSigned = 0;
            // Sliding energy of the input window.
            double energy = 0;
            for (int j = 0; j < kPulseLen && base + j < kLatFrames; ++j) energy += double(x[base + j]) * x[base + j];
            for (int lag = 0; lag < kMaxLag; ++lag) {
                const int at = base + lag;
                if (at + kPulseLen >= kLatFrames) break;
                if (lag > 0) {
                    const double outV = x[at - 1], inV = x[at + kPulseLen - 1];
                    energy += inV * inV - outV * outV;
                }
                if (energy < 1e-9) continue;
                double c = 0;
                for (int j = 0; j < kPulseLen; ++j) c += double(pulse_[j]) * x[at + j];
                const double norm = std::fabs(c) / std::sqrt(energy * pulseEnergy);
                if (norm > best) { best = norm; bestLag = lag; bestSigned = c; }
            }
            if (bestLag >= 0 && best > 0.35) {
                lagsMs.push_back(bestLag * 1000.0 / kRate);
                strengthSum += best;
                if (bestSigned < 0) ++flipped;
            }
        }
        latState_.store(0);
        res[4] = inPeak;
        if (lagsMs.empty()) return res;
        std::sort(lagsMs.begin(), lagsMs.end());
        res[0] = lagsMs.size();
        res[1] = lagsMs[lagsMs.size() / 2];
        res[2] = lagsMs.front();
        res[3] = lagsMs.back();
        res[5] = strengthSum / lagsMs.size();
        res[6] = flipped * 2 > (int) lagsMs.size() ? 1 : 0;
        LOGI("latency: %d/%d bursts, median %.2f ms (%.2f-%.2f), strength %.2f",
             (int) lagsMs.size(), kPulses, res[1], res[2], res[3], res[5]);
        return res;
    }

    // source: 0 screen, 1 Push 2. velocity 0..1.
    void padHit(int pad, int64_t eventNanos, float velocity, int source) {
        if (pad < 0 || pad >= kPads) return;
        padVelocity_[pad].store(std::clamp(velocity, 0.05f, 1.f));
        padSource_[pad].store(source == 1 ? 1 : 0);
        padTrigger_[pad].store(eventNanos > 0 ? eventNanos : nowNanos());
    }

    void resetPadStats() {
        for (int src = 0; src < 2; ++src) { padHits_[src].store(0); padSumNs_[src].store(0); padMaxNs_[src].store(0); }
        padSkipped_.store(0);
    }

    // ------------------------------------------------------------------- sampler (control side)

    // Replaces the sample. Voices stop. Safe while the sound runs: waits for the audio thread
    // to finish the buffer it's on before touching the data.
    void samplerLoad(const float *stereo, int64_t frames) {
        std::lock_guard<std::mutex> lock(samplerMutex_);
        smpReady_.store(false, std::memory_order_release);
        waitForCallbacks();
        smpData_.assign(stereo, stereo + frames * 2);
        smpFrames_ = frames;
        smpKill_.store(true);
        smpReady_.store(frames > 0, std::memory_order_release);
        LOGI("sampler: loaded %lld frames (%.1f s)", (long long) frames, double(frames) / kRate);
    }

    // Slice [start, end) frames for each pad; pads past count are emptied.
    void samplerSlices(const int *starts, const int *ends, int count) {
        for (int p = 0; p < sampler::kPads; ++p) {
            int64_t a = 0, b = 0;
            if (p < count) { a = std::max(0, starts[p]); b = std::max<int64_t>(a, ends[p]); }
            smpStart_[p].store(a);
            smpEnd_[p].store(b);
        }
    }

    void samplerPad(int pad, const float *params, int count) {
        if (pad < 0 || pad >= sampler::kPads) return;
        for (int k = 0; k < std::min(count, sampler::kParams); ++k) smpParam_[pad][k].store(params[k]);
    }

    void samplerHit(int pad, int64_t eventNanos, float velocity, int source) {
        if (pad < 0 || pad >= sampler::kPads) return;
        smpVel_[pad].store(std::clamp(velocity, 0.05f, 1.f));
        smpSource_[pad].store(source == 1 ? 1 : 0);
        smpHit_[pad].store(eventNanos > 0 ? eventNanos : nowNanos());
    }

    void samplerRelease(int pad) {
        if (pad < 0 || pad >= sampler::kPads) return;
        smpRelease_[pad].store(1);
    }

    void samplerStopAll() { smpStopAll_.store(true); }

    // Note mode: note [id] (0..335) plays pad [pad]'s slice [semis] semitones up (or down).
    void samplerNote(int id, int pad, float semis, float velocity, int64_t eventNanos, int source) {
        if (id < 0 || id >= sampler::kNotes || pad < 0 || pad >= sampler::kPads) return;
        noteVoicePad_[id].store(pad);
        noteSemis_[id].store(std::clamp(semis, -48.f, 48.f));
        noteVel_[id].store(std::clamp(velocity, 0.05f, 1.f));
        noteSource_[id].store(source == 1 ? 1 : 0);
        noteHit_[id].store(eventNanos > 0 ? eventNanos : nowNanos());
    }

    void samplerNoteOff(int id) {
        if (id < 0 || id >= sampler::kNotes) return;
        noteOff_[id].store(1);
    }

    // 0 playing pads 0-31 (bits), 1 playing pads 32-63, 2 last pad started (-1), 3 its position
    // in frames, 4 voices playing
    std::vector<double> samplerStatus() {
        std::vector<double> s(5, 0.0);
        const uint64_t m = smpPlaying_.load();
        s[0] = double(m & 0xFFFFFFFFull);
        s[1] = double(m >> 32);
        s[2] = smpLastPad_.load();
        s[3] = double(smpLastPos_.load());
        s[4] = smpVoiceCount_.load();
        return s;
    }

    void recordStart() { fifo_.clear(); recDropped_.store(0); recording_.store(true); }
    void recordStop() { recording_.store(false); }
    size_t recordRead(float *out, size_t max) { return fifo_.pop(out, max); }

    // ------------------------------------------------------------------- audio thread
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData,
                                          int32_t numFrames) override {
        auto *out = static_cast<float *>(audioData);
        const int outCh = outChannels_;
        std::memset(out, 0, static_cast<size_t>(numFrames) * outCh * sizeof(float));
        const int n = std::min(numFrames, kMaxFrames);
        const int64_t callbackNs = nowNanos();

        // Input
        const int inCh = inChannels_;
        int got = 0;
        if (input_ && inCh > 0) {
            if (drainInput_.exchange(false)) {
                // Throw away what piled up while starting, so the delay stays small.
                for (int i = 0; i < 20; ++i) {
                    auto r = input_->read(inBuf_.data(), std::min(n, kMaxFrames * 2 / inCh), 0);
                    if (!r || r.value() == 0) break;
                }
            }
            auto r = input_->read(inBuf_.data(), std::min(n, kMaxFrames * 2 / inCh), 0);
            if (r) got = r.value();
            if (got < n) underflowFrames_.fetch_add(n - got);
        }

        // Pads: start any voices that were hit since the last buffer.
        for (int p = 0; p < kPads; ++p) {
            const int64_t t = padTrigger_[p].exchange(0);
            if (t != 0) {
                voicePos_[p] = 0;
                voiceGain_[p] = padVelocity_[p].load();
                const int src = padSource_[p].load();
                const int64_t d = std::max<int64_t>(0, callbackNs - t);
                // A hit that waited over half a second landed while the sound was starting or
                // switching device: it still plays, but would distort the timing, so it isn't counted.
                if (d > 500000000LL) { padSkipped_.fetch_add(1); continue; }
                padHits_[src].fetch_add(1);
                padSumNs_[src].fetch_add(d);
                if (d > padMaxNs_[src].load()) padMaxNs_[src].store(d);
            }
        }

        renderSampler(n, callbackNs);

        float pl = 0, pr = 0;
        const bool rec = recording_.load(std::memory_order_relaxed);
        const bool lat = latState_.load(std::memory_order_relaxed) == 1;
        for (int i = 0; i < n; ++i) {
            float l = 0, r = 0;
            if (i < got) {
                l = inBuf_[i * inCh];
                r = inCh > 1 ? inBuf_[i * inCh + 1] : l;
            }
            pl = std::max(pl, std::fabs(l));
            pr = std::max(pr, std::fabs(r));
            ringTmp_[i * 2] = toInt16(l);
            ringTmp_[i * 2 + 1] = toInt16(r);
            recTmp_[i * 2] = l;
            recTmp_[i * 2 + 1] = r;

            float o = 0;
            for (int p = 0; p < kPads; ++p) {
                if (voicePos_[p] >= 0) {
                    o += voiceGain_[p] * padSound_[p][voicePos_[p]];
                    if (++voicePos_[p] >= (int) padSound_[p].size()) voicePos_[p] = -1;
                }
            }
            if (lat) {
                if (latFrame_ < kLatFrames) {
                    latIn_[latFrame_] = 0.5f * (l + r);
                    const int sinceStart = latFrame_ - kPulseStart;
                    if (sinceStart >= 0) {
                        const int k = sinceStart / kPulseGap, j = sinceStart % kPulseGap;
                        if (k < kPulses && j < kPulseLen) o += pulse_[j];
                    }
                    ++latFrame_;
                    if (latFrame_ == kLatFrames) latState_.store(2);
                }
            }
            const float oL = softClip(o + smpBuf_[i * 2]);
            const float oR = softClip(o + smpBuf_[i * 2 + 1]);
            if (outCh == 1) out[i] = 0.5f * (oL + oR);
            else { out[i * outCh] = oL; out[i * outCh + 1] = oR; }
            outTmp_[i * 2] = toInt16(oL);
            outTmp_[i * 2 + 1] = toInt16(oR);
        }
        if (inCh > 0) {
            gRing.write(ringTmp_.data(), static_cast<size_t>(n) * 2);
            if (rec && !fifo_.push(recTmp_.data(), static_cast<size_t>(n) * 2)) recDropped_.fetch_add(n * 2);
        } else {
            // Nothing coming in: keep what's played, so a bug report from the Sampler has sound.
            gRing.write(outTmp_.data(), static_cast<size_t>(n) * 2);
        }
        callbacks_.fetch_add(1, std::memory_order_release);
        peakMax(peakL_, pl);
        peakMax(peakR_, pr);
        (void) stream;
        return oboe::DataCallbackResult::Continue;
    }

    void onErrorAfterClose(oboe::AudioStream *, oboe::Result error) override {
        LOGW("engine: stream closed after error %s (device unplugged?)", oboe::convertToText(error));
        disconnected_.store(true);
        running_.store(false);
    }

private:
    // Leaves everything below 0.9 alone and rounds off the rest, so many pads at once don't crackle.
    static float softClip(float x) {
        const float a = std::fabs(x);
        if (a <= 0.9f) return x;
        const float y = 0.9f + 0.1f * std::tanh((a - 0.9f) / 0.1f);
        return x < 0 ? -y : y;
    }

    void waitForCallbacks() {
        // Two callbacks later, the one that might have been reading has finished. If none come
        // (sound stopped), nothing is reading.
        const uint64_t c = callbacks_.load(std::memory_order_acquire);
        for (int i = 0; i < 100; ++i) {
            if (callbacks_.load(std::memory_order_acquire) >= c + 2) return;
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
    }

    static void startRelease(sampler::Voice &v, float frames) {
        if (v.releasing && v.releaseDec * frames >= v.env) return;  // already fading at least as fast
        v.releasing = true;
        v.releaseDec = v.env / std::max(1.f, frames);
    }

    // Audio thread: starts a voice for pad [p] on slice [a, b), taking a free voice or the oldest.
    void startVoice(int p, int64_t a, int64_t b, float velocity, int note, float semis, int mode) {
        using namespace sampler;
        Voice *slot = nullptr;
        for (auto &v : voices_) if (!v.active) { slot = &v; break; }
        if (!slot) {
            slot = &voices_[0];
            for (auto &v : voices_) if (v.age < slot->age) slot = &v;
        }
        Voice &v = *slot;
        v = Voice();
        v.active = true;
        v.pad = p;
        v.start = a;
        v.end = b;
        v.reverse = smpParam_[p][kReverse].load() > 0.5f;
        v.pos = v.reverse ? double(b - 1) : double(a);
        v.mode = mode;
        v.choke = int(smpParam_[p][kChoke].load());
        v.velocity = velocity;
        v.attackInc = 1.f / std::max(kMinFadeFrames, smpParam_[p][kAttack].load() * kRate / 1000.f);
        v.age = ++voiceAge_;
        v.note = note;
        v.semis = semis;
        v.synth = std::clamp(int(smpParam_[p][kSynth].load() + 0.5f), 0, crate::synth::kPresets - 1);
        if (v.synth > 0) {
            crate::synth::start(v.syn, v.age);
            v.pos = 0;  // for a synth: frames since the note started
            v.reverse = false;
        }
    }

    // Audio thread: mixes the sampler's voices into smpBuf_ (stereo).
    void renderSampler(int n, int64_t callbackNs) {
        using namespace sampler;
        std::fill(smpBuf_.begin(), smpBuf_.begin() + n * 2, 0.f);
        const bool ready = smpReady_.load(std::memory_order_acquire);
        if (!ready || smpKill_.exchange(false) || smpStopAll_.exchange(false)) {
            for (auto &v : voices_) v.active = false;
            if (!ready) { for (auto &h : smpHit_) h.store(0); for (auto &h : noteHit_) h.store(0); smpPlaying_.store(0); smpVoiceCount_.store(0); return; }
        }
        const float *data = smpData_.data();
        const int64_t total = smpFrames_;

        // New hits, then releases.
        for (int p = 0; p < sampler::kPads; ++p) {
            const int64_t t = smpHit_[p].exchange(0);
            if (t == 0) continue;
            const int64_t a = smpStart_[p].load(), b = std::min<int64_t>(smpEnd_[p].load(), total);
            if (b - a < 2 && smpParam_[p][kSynth].load() < 0.5f) continue;
            const int choke = int(smpParam_[p][kChoke].load());
            for (auto &v : voices_) {
                // A pad cuts itself off, and its choke group.
                if (v.active && ((v.pad == p && v.note < 0) || (choke > 0 && v.choke == choke && v.note < 0))) startRelease(v, kQuickFadeFrames);
            }
            startVoice(p, a, b, smpVel_[p].load(), -1, 0.f, int(smpParam_[p][kMode].load()));
            smpLastPad_.store(p);
            smpRelease_[p].store(0);
            const int src = smpSource_[p].load();
            const int64_t d = std::max<int64_t>(0, callbackNs - t);
            if (d > 500000000LL) { padSkipped_.fetch_add(1); continue; }
            padHits_[src].fetch_add(1);
            padSumNs_[src].fetch_add(d);
            if (d > padMaxNs_[src].load()) padMaxNs_[src].store(d);
        }
        for (int p = 0; p < sampler::kPads; ++p) {
            if (!smpRelease_[p].exchange(0)) continue;
            const float rel = std::max(kMinFadeFrames, smpParam_[p][kRelease].load() * kRate / 1000.f);
            for (auto &v : voices_) if (v.active && v.pad == p && v.note < 0 && v.mode != kOneShot) startRelease(v, rel);
        }
        // Note mode: a slice played at a pitch. Notes stop when let go (or loop, on a Loop pad);
        // several can sound at once, so chords work.
        for (int id = 0; id < kNotes; ++id) {
            const int64_t t = noteHit_[id].exchange(0);
            if (t == 0) continue;
            const int p = noteVoicePad_[id].load();
            if (p < 0 || p >= sampler::kPads) continue;
            const int64_t a = smpStart_[p].load(), b = std::min<int64_t>(smpEnd_[p].load(), total);
            if (b - a < 2 && smpParam_[p][kSynth].load() < 0.5f) continue;
            for (auto &v : voices_) if (v.active && v.note == id) startRelease(v, kQuickFadeFrames);
            const int mode = int(smpParam_[p][kMode].load()) == kLoop ? kLoop : kHold;
            startVoice(p, a, b, noteVel_[id].load(), id, noteSemis_[id].load(), mode);
            noteOff_[id].store(0);
            smpLastPad_.store(p);
            const int src = noteSource_[id].load();
            const int64_t d = std::max<int64_t>(0, callbackNs - t);
            if (d > 500000000LL) { padSkipped_.fetch_add(1); continue; }
            padHits_[src].fetch_add(1);
            padSumNs_[src].fetch_add(d);
            if (d > padMaxNs_[src].load()) padMaxNs_[src].store(d);
        }
        for (int id = 0; id < kNotes; ++id) {
            if (!noteOff_[id].exchange(0)) continue;
            for (auto &v : voices_) {
                if (!v.active || v.note != id) continue;
                startRelease(v, std::max(kMinFadeFrames, smpParam_[v.pad][kRelease].load() * kRate / 1000.f));
            }
        }

        uint64_t playing = 0;
        int count = 0;
        int64_t lastPos = -1;
        uint32_t newest = 0;
        for (auto &v : voices_) {
            if (!v.active) continue;
            const auto &P = smpParam_[v.pad];
            const double step = std::pow(2.0, std::clamp(P[kPitch].load() + v.semis, -60.f, 60.f) / 12.0);
            const float vol = std::clamp(P[kVolume].load(), 0.f, 2.f) * v.velocity;
            const float angle = (std::clamp(P[kPan].load(), -1.f, 1.f) + 1.f) * float(M_PI) / 4.f;
            const float gl = vol * std::cos(angle) * float(M_SQRT2), gr = vol * std::sin(angle) * float(M_SQRT2);
            const float release = std::max(kMinFadeFrames, P[kRelease].load() * kRate / 1000.f);
            // Filter: Simper's state-variable filter, cutoff from the one-knob setting.
            const float f = std::clamp(P[kFilter].load(), -1.f, 1.f);
            const int ftype = f < -0.02f ? 1 : (f > 0.02f ? 2 : 0);
            float a1 = 0, a2 = 0, a3 = 0;
            const float k = 1.2f;
            if (ftype != 0) {
                const float fc = ftype == 1 ? 20000.f * std::pow(100.f / 20000.f, -f) : 20.f * std::pow(5000.f / 20.f, f);
                const float g = std::tan(float(M_PI) * std::min(fc, kRate * 0.45f) / kRate);
                a1 = 1.f / (1.f + g * (g + k));
                a2 = g * a1;
                a3 = g * a2;
            }
            const int64_t a = v.start, b = v.end;
            crate::synth::Coefs sc;
            if (v.synth > 0) {
                const float note = crate::synth::baseNote(v.synth) + std::clamp(P[kPitch].load() + v.semis, -60.f, 60.f);
                sc = crate::synth::prepare(v.synth, crate::synth::noteHz(note), P[kTone].load(), P[kCharacter].load(), float(kRate));
            }
            for (int i = 0; i < n && v.active; ++i) {
                // Envelope
                if (v.releasing) {
                    v.env -= v.releaseDec;
                    if (v.env <= 0) { v.active = false; break; }
                } else if (v.env < 1) {
                    v.env = std::min(1.f, v.env + v.attackInc);
                }
                float s[2];
                if (v.synth > 0) {
                    crate::synth::tick(v.syn, sc, s[0], s[1]);
                } else {
                    // Read the sample with 4-point interpolation, clamped to the slice.
                    const int64_t i0 = int64_t(v.pos);
                    const float t = float(v.pos - double(i0));
                    auto at = [&](int64_t idx, int c) { return data[std::clamp(idx, a, b - 1) * 2 + c]; };
                    for (int c = 0; c < 2; ++c) s[c] = hermite(at(i0 - 1, c), at(i0, c), at(i0 + 1, c), at(i0 + 2, c), t);
                }
                if (ftype != 0) {
                    for (int c = 0; c < 2; ++c) {
                        const float v3 = s[c] - v.s2[c];
                        const float v1 = a1 * v.s1[c] + a2 * v3;
                        const float v2 = v.s2[c] + a2 * v.s1[c] + a3 * v3;
                        v.s1[c] = 2 * v1 - v.s1[c];
                        v.s2[c] = 2 * v2 - v.s2[c];
                        s[c] = ftype == 1 ? v2 : s[c] - k * v1 - v2;
                    }
                }
                smpBuf_[i * 2] += s[0] * gl * v.env;
                smpBuf_[i * 2 + 1] += s[1] * gr * v.env;
                if (v.synth > 0) {
                    // A synth note plays until let go (one-shot: for half a second), or until it dies away.
                    v.pos += 1;
                    if (crate::synth::finished(v.syn, sc)) { v.active = false; break; }
                    if (v.mode == kOneShot && !v.releasing && v.pos >= kSynthOneShotFrames) startRelease(v, release);
                    continue;
                }
                // Move on; loop, or fade out before the end so it never clicks.
                v.pos += v.reverse ? -step : step;
                if (v.mode == kLoop) {
                    if (!v.reverse && v.pos >= double(b)) v.pos -= double(b - a);
                    if (v.reverse && v.pos < double(a)) v.pos += double(b - a);
                } else {
                    const double left = (v.reverse ? v.pos - double(a) : double(b) - v.pos) / step;
                    if (left <= 0) { v.active = false; break; }
                    // One-shot: the release is a fade-out at the end of the slice.
                    const float fade = v.mode == kOneShot ? std::min(release, float(double(b - a) / step * 0.5)) : kMinFadeFrames;
                    if (left <= fade) startRelease(v, float(left));
                }
            }
            if (v.active) {
                playing |= (1ull << v.pad);
                ++count;
                if (v.age >= newest) { newest = v.age; lastPos = v.synth > 0 ? -1 : int64_t(v.pos); }
            }
        }
        smpPlaying_.store(playing);
        smpVoiceCount_.store(count);
        smpLastPos_.store(lastPos);
    }

    static int16_t toInt16(float v) {
        v = std::clamp(v, -1.f, 1.f);
        return static_cast<int16_t>(std::lrint(v * 32767.f));
    }

    static void peakMax(std::atomic<float> &a, float v) {
        float cur = a.load(std::memory_order_relaxed);
        while (v > cur && !a.compare_exchange_weak(cur, v)) {}
    }

    void closeLocked() {
        running_.store(false);
        recording_.store(false);
        if (output_) { output_->stop(); output_->close(); output_.reset(); }
        if (input_) { input_->stop(); input_->close(); input_.reset(); }
        latState_.store(0);
        for (auto &v : voicePos_) v = -1;
        for (auto &v : voices_) v.active = false;
        smpPlaying_.store(0);
        smpVoiceCount_.store(0);
    }

    void makePadSounds() {
        // 1 kick, 2 snare, 3 closed hat, 4 rim click. Simple, but enough to judge timing.
        uint32_t s = 777;
        auto noise = [&s]() { s = s * 1664525u + 1013904223u; return ((s >> 8) & 0xFFFF) / 32768.f - 1.f; };
        const int kickLen = kRate * 35 / 100;
        padSound_[0].resize(kickLen);
        double phase = 0;
        for (int i = 0; i < kickLen; ++i) {
            const double t = double(i) / kRate;
            const double f = 45 + 110 * std::exp(-t * 30);
            phase += 2 * M_PI * f / kRate;
            padSound_[0][i] = float(0.9 * std::sin(phase) * std::exp(-t * 9));
        }
        const int snLen = kRate * 18 / 100;
        padSound_[1].resize(snLen);
        for (int i = 0; i < snLen; ++i) {
            const double t = double(i) / kRate;
            padSound_[1][i] = float((0.5 * noise() * std::exp(-t * 22)) + 0.3 * std::sin(2 * M_PI * 190 * t) * std::exp(-t * 30));
        }
        const int hatLen = kRate * 6 / 100;
        padSound_[2].resize(hatLen);
        float prev = 0;
        for (int i = 0; i < hatLen; ++i) {
            const double t = double(i) / kRate;
            const float nz = noise();
            padSound_[2][i] = float(0.45 * (nz - prev) * std::exp(-t * 70));  // crude high-pass
            prev = nz;
        }
        const int rimLen = kRate * 3 / 100;
        padSound_[3].resize(rimLen);
        for (int i = 0; i < rimLen; ++i) {
            const double t = double(i) / kRate;
            padSound_[3][i] = float(0.7 * std::sin(2 * M_PI * 1700 * t) * std::exp(-t * 160));
        }
        for (auto &v : voicePos_) v = -1;
    }

    std::mutex control_;
    std::shared_ptr<oboe::AudioStream> output_;
    std::shared_ptr<oboe::AudioStream> input_;
    std::atomic<bool> running_{false};
    std::atomic<bool> disconnected_{false};
    std::atomic<bool> drainInput_{false};
    std::atomic<bool> recording_{false};
    int inChannels_ = 0;
    int outChannels_ = 2;
    int xruns_ = 0;

    std::vector<float> inBuf_;
    std::vector<int16_t> ringTmp_;
    std::vector<float> recTmp_;
    Fifo fifo_;
    std::atomic<int64_t> recDropped_{0};
    std::atomic<int64_t> underflowFrames_{0};

    std::atomic<float> peakL_{0.f};
    std::atomic<float> peakR_{0.f};

    std::vector<float> pulse_;
    std::vector<float> latIn_;
    std::atomic<int> latState_{0};
    int latFrame_ = 0;

    std::vector<float> padSound_[kPads];
    int voicePos_[kPads] = {-1, -1, -1, -1};
    float voiceGain_[kPads] = {1, 1, 1, 1};
    std::atomic<int64_t> padTrigger_[kPads];
    std::atomic<float> padVelocity_[kPads];
    std::atomic<int> padSource_[kPads];
    std::atomic<int> padHits_[2];
    std::atomic<int64_t> padSumNs_[2];
    std::atomic<int64_t> padMaxNs_[2];
    std::atomic<int> padSkipped_{0};

    // Sampler
    std::mutex samplerMutex_;
    std::vector<float> smpData_;
    int64_t smpFrames_ = 0;
    std::atomic<bool> smpReady_{false};
    std::atomic<bool> smpKill_{false};
    std::atomic<bool> smpStopAll_{false};
    std::atomic<int64_t> smpStart_[sampler::kPads];
    std::atomic<int64_t> smpEnd_[sampler::kPads];
    std::atomic<float> smpParam_[sampler::kPads][sampler::kParams];
    std::atomic<int64_t> smpHit_[sampler::kPads];
    std::atomic<float> smpVel_[sampler::kPads];
    std::atomic<int> smpSource_[sampler::kPads];
    std::atomic<int> smpRelease_[sampler::kPads];
    std::atomic<int64_t> noteHit_[sampler::kNotes];
    std::atomic<int> noteVoicePad_[sampler::kNotes];
    std::atomic<float> noteSemis_[sampler::kNotes];
    std::atomic<float> noteVel_[sampler::kNotes];
    std::atomic<int> noteSource_[sampler::kNotes];
    std::atomic<int> noteOff_[sampler::kNotes];
    std::atomic<uint64_t> smpPlaying_{0};
    std::atomic<int> smpVoiceCount_{0};
    std::atomic<int> smpLastPad_{-1};
    std::atomic<int64_t> smpLastPos_{-1};
    std::atomic<uint64_t> callbacks_{0};
    sampler::Voice voices_[sampler::kVoices];
    uint32_t voiceAge_ = 0;
    std::vector<float> smpBuf_;
    std::vector<int16_t> outTmp_;
};

Engine &engine() {
    static Engine e;
    return e;
}

}  // namespace crate

// ---------------------------------------------------------------------------------------------
static jdoubleArray toJava(JNIEnv *env, const std::vector<double> &v) {
    jdoubleArray out = env->NewDoubleArray(static_cast<jsize>(v.size()));
    env->SetDoubleArrayRegion(out, 0, static_cast<jsize>(v.size()), v.data());
    return out;
}

extern "C" {

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeInit(JNIEnv *, jobject, jint sampleRate, jint channels,
                                                 jint seconds) {
    crate::gRing.init(sampleRate, channels, seconds);
}

JNIEXPORT jdoubleArray JNICALL
Java_app_crate_core_audio_AudioEngine_nativeProbe(JNIEnv *env, jobject) {
    return toJava(env, crate::probe());
}

JNIEXPORT jintArray JNICALL
Java_app_crate_core_audio_AudioEngine_nativeRingFormat(JNIEnv *env, jobject) {
    jint format[2] = {crate::gRing.sampleRate(), crate::gRing.channels()};
    jintArray out = env->NewIntArray(2);
    env->SetIntArrayRegion(out, 0, 2, format);
    return out;
}

JNIEXPORT jshortArray JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSnapshot(JNIEnv *env, jobject) {
    std::vector<int16_t> samples = crate::gRing.snapshot();
    jshortArray out = env->NewShortArray(static_cast<jsize>(samples.size()));
    env->SetShortArrayRegion(out, 0, static_cast<jsize>(samples.size()),
                             reinterpret_cast<const jshort *>(samples.data()));
    return out;
}

JNIEXPORT jstring JNICALL
Java_app_crate_core_audio_AudioEngine_nativeStart(JNIEnv *env, jobject, jint inputDevice,
                                                  jint outputDevice, jboolean withInput) {
    std::string error = crate::engine().start(inputDevice, outputDevice, withInput == JNI_TRUE);
    return env->NewStringUTF(error.c_str());
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeStop(JNIEnv *, jobject) {
    crate::engine().stop();
}

JNIEXPORT jdoubleArray JNICALL
Java_app_crate_core_audio_AudioEngine_nativeStatus(JNIEnv *env, jobject) {
    return toJava(env, crate::engine().status());
}

JNIEXPORT jboolean JNICALL
Java_app_crate_core_audio_AudioEngine_nativeStartLatencyTest(JNIEnv *, jobject) {
    return crate::engine().startLatencyTest() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jdoubleArray JNICALL
Java_app_crate_core_audio_AudioEngine_nativeAnalyseLatency(JNIEnv *env, jobject) {
    return toJava(env, crate::engine().analyseLatency());
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativePadHit(JNIEnv *, jobject, jint pad, jlong eventNanos,
                                                    jfloat velocity, jint source) {
    crate::engine().padHit(pad, eventNanos, velocity, source);
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeResetPadStats(JNIEnv *, jobject) {
    crate::engine().resetPadStats();
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerLoad(JNIEnv *env, jobject, jfloatArray stereo, jint frames) {
    const jsize len = env->GetArrayLength(stereo);
    const int64_t usable = std::min<int64_t>(frames, len / 2);
    jfloat *data = env->GetFloatArrayElements(stereo, nullptr);
    if (!data) return;
    crate::engine().samplerLoad(data, usable);
    env->ReleaseFloatArrayElements(stereo, data, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerSlices(JNIEnv *env, jobject, jintArray starts, jintArray ends) {
    const jsize n = std::min(env->GetArrayLength(starts), env->GetArrayLength(ends));
    std::vector<jint> a(static_cast<size_t>(n)), b(static_cast<size_t>(n));
    env->GetIntArrayRegion(starts, 0, n, a.data());
    env->GetIntArrayRegion(ends, 0, n, b.data());
    crate::engine().samplerSlices(a.data(), b.data(), n);
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerPad(JNIEnv *env, jobject, jint pad, jfloatArray params) {
    const jsize n = env->GetArrayLength(params);
    std::vector<jfloat> p(static_cast<size_t>(n));
    env->GetFloatArrayRegion(params, 0, n, p.data());
    crate::engine().samplerPad(pad, p.data(), n);
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerHit(JNIEnv *, jobject, jint pad, jlong eventNanos,
                                                       jfloat velocity, jint source) {
    crate::engine().samplerHit(pad, eventNanos, velocity, source);
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerRelease(JNIEnv *, jobject, jint pad) {
    crate::engine().samplerRelease(pad);
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerStopAll(JNIEnv *, jobject) {
    crate::engine().samplerStopAll();
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerNote(JNIEnv *, jobject, jint id, jint pad, jfloat semis,
                                                        jfloat velocity, jlong eventNanos, jint source) {
    crate::engine().samplerNote(id, pad, semis, velocity, eventNanos, source);
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerNoteOff(JNIEnv *, jobject, jint id) {
    crate::engine().samplerNoteOff(id);
}

JNIEXPORT jdoubleArray JNICALL
Java_app_crate_core_audio_AudioEngine_nativeSamplerStatus(JNIEnv *env, jobject) {
    return toJava(env, crate::engine().samplerStatus());
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeRecordStart(JNIEnv *, jobject) {
    crate::engine().recordStart();
}

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeRecordStop(JNIEnv *, jobject) {
    crate::engine().recordStop();
}

JNIEXPORT jint JNICALL
Java_app_crate_core_audio_AudioEngine_nativeRecordRead(JNIEnv *env, jobject, jfloatArray buffer) {
    const jsize len = env->GetArrayLength(buffer);
    std::vector<float> tmp(static_cast<size_t>(len));
    const size_t n = crate::engine().recordRead(tmp.data(), tmp.size());
    env->SetFloatArrayRegion(buffer, 0, static_cast<jsize>(n), tmp.data());
    return static_cast<jint>(n);
}

}  // extern "C"
