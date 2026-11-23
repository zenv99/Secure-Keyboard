#include "whisper_decode.h"

#include <algorithm>
#include <cmath>
#include <string>

std::string sk_whisper_transcribe(whisper_context *ctx, const float *samples, int n,
                                  const char *language, int threads, const char *prompt) {
    if (ctx == nullptr || samples == nullptr || n <= 0) return "";
    // One Whisper window is 30 s. Reject anything larger instead of allocating without a bound.
    constexpr int kMaxSamples = 16000 * 32;
    if (n > kMaxSamples) return "";

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = std::max(1, threads);
    params.language = language;
    params.translate = false;
    // The context object is reused across holds. Do not feed it the previous hold's tokens.
    // A short initial_prompt carries the previous window of THIS hold only.
    params.no_context = true;
    params.initial_prompt = (prompt != nullptr && prompt[0] != '\0') ? prompt : nullptr;
    params.carry_initial_prompt = false;
    params.single_segment = false;
    // Timestamps off: turning them on duplicated text. Every segment is still concatenated below.
    params.no_timestamps = true;
    const double seconds = (double) n / 16000.0;
    // Cover the whole clip. A shorter audio_ctx drops the end of the audio.
    // 50 encoder frames per second, plus 1 s, rounded up, and never under 12.8 s.
    // 0 means the full 30 s window. Keep this in sync with DictationPipeline.audioContextFrames.
    {
        const int frames = (int) std::ceil(seconds * 50.0) + 50;
        const int ctxFrames = ((frames + 63) / 64) * 64;
        const int covered = std::max(640, ctxFrames);
        params.audio_ctx = covered >= 1500 ? 0 : covered;
    }
    // 0 = no per-segment cap. With no_timestamps, a positive cap ends the segment and
    // whisper.cpp then skips the rest of the window, which cut off the rest of the sentence.
    params.max_tokens = 0;
    params.temperature = 0.0f;
    params.temperature_inc = 0.2f;
    params.entropy_thold = 2.4f;
    params.logprob_thold = -1.0f;
    params.no_speech_thold = 0.6f;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.greedy.best_of = 1;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;

    std::string out;
    if (whisper_full(ctx, params, samples, n) == 0) {
        const int segments = whisper_full_n_segments(ctx);
        for (int i = 0; i < segments; i++) {
            const char *text = whisper_full_get_segment_text(ctx, i);
            if (text != nullptr) out += text;
        }
    }
    return out;
}
