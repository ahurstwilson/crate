// Crate audio engine. First version: a stub.
//  - probe(): opens a low-latency Oboe output stream playing silence, to read
//    the sample rate, buffer size and estimated output delay for the gear panel.
//  - A 30-second ring buffer that always holds the most recent audio, for bug
//    reports. Nothing writes to it yet (no input runs), so it holds silence.
//    Later, the recording/playback callbacks call ringWrite() from the audio thread.

#include <jni.h>
#include <oboe/Oboe.h>
#include <android/log.h>

#include <atomic>
#include <chrono>
#include <cstring>
#include <mutex>
#include <thread>
#include <vector>

#define LOG_TAG "CrateAudio"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace crate {

// One writer (the audio thread), occasional readers (bug reports).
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
    int sampleRate_ = 48000;
    int channels_ = 2;
};

RingBuffer gRing;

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

}  // namespace crate

extern "C" {

JNIEXPORT void JNICALL
Java_app_crate_core_audio_AudioEngine_nativeInit(JNIEnv *, jobject, jint sampleRate, jint channels,
                                                 jint seconds) {
    crate::gRing.init(sampleRate, channels, seconds);
}

JNIEXPORT jdoubleArray JNICALL
Java_app_crate_core_audio_AudioEngine_nativeProbe(JNIEnv *env, jobject) {
    std::vector<double> r = crate::probe();
    jdoubleArray out = env->NewDoubleArray(static_cast<jsize>(r.size()));
    env->SetDoubleArrayRegion(out, 0, static_cast<jsize>(r.size()), r.data());
    return out;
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

}  // extern "C"
