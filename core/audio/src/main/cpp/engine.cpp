// Crate audio engine.
//  - probe(): opens a short silent output stream to read the audio settings for the gear panel.
//  - Engine: a low-latency output stream with an input stream read inside the output callback
//    (full duplex). Used by the gear tests in Session 2:
//      * input meters, and the 30-second audio memory for bug reports (fed from the input)
//      * recording: the callback pushes input into a lock-free FIFO that a Kotlin thread drains
//      * round-trip delay test: plays noise bursts out, finds them in the input afterwards
//      * pads: four built-in drum sounds with velocity, played from the screen or Push 2,
//        with hit-to-sound timing kept separately for each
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
            o = std::clamp(o, -1.f, 1.f);
            for (int c = 0; c < outCh; ++c) out[i * outCh + c] = o;
        }
        if (inCh > 0) {
            gRing.write(ringTmp_.data(), static_cast<size_t>(n) * 2);
            if (rec && !fifo_.push(recTmp_.data(), static_cast<size_t>(n) * 2)) recDropped_.fetch_add(n * 2);
        }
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
