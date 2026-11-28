#include "whisper_decode.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <string>

namespace {

// Whisper invents a short filler ("Okay.", "Thank you.") from the start-up noise before speech.
// Only a whole leading sentence from this list, with more speech after it and low confidence,
// is dropped. A real "Okay, ..." keeps its comma and stays; a confident "Okay." stays too.
bool sk_is_filler_sentence(const std::string &sentence) {
    std::string letters;
    for (char c : sentence) {
        if (std::isalpha((unsigned char) c)) letters += (char) std::tolower((unsigned char) c);
        else if (c == ' ' && !letters.empty() && letters.back() != ' ') letters += ' ';
    }
    while (!letters.empty() && letters.back() == ' ') letters.pop_back();
    static const char *kFillers[] = {"okay", "ok", "thank you", "thanks", "thanks for watching", "bye",
                                     "yeah", "you", "hmm", "so"};
    for (const char *f : kFillers) if (letters == f) return true;
    return false;
}

std::string sk_without_invented_lead(whisper_context *ctx, int segment, const char *whole) {
    const int tokens = whisper_full_n_tokens(ctx, segment);
    const whisper_token eot = whisper_token_eot(ctx);
    std::string lead;
    float sum = 0.0f;
    int count = 0;
    int end = -1; // index of the token that ends the first sentence
    for (int j = 0; j < tokens; j++) {
        const whisper_token_data data = whisper_full_get_token_data(ctx, segment, j);
        if (data.id >= eot) continue; // special tokens
        const char *piece = whisper_full_get_token_text(ctx, segment, j);
        if (piece == nullptr) continue;
        lead += piece;
        sum += data.p;
        count++;
        const size_t last = lead.find_last_not_of(" \t");
        if (last != std::string::npos && (lead[last] == '.' || lead[last] == '?' || lead[last] == '!')) {
            end = j;
            break;
        }
    }
    if (end < 0 || count == 0 || end + 1 >= tokens) return whole;
    if (lead.find(',') != std::string::npos || !sk_is_filler_sentence(lead)) return whole;
    const float meanP = sum / (float) count;
    const float noSpeech = whisper_full_get_segment_no_speech_prob(ctx, segment);
    if (meanP >= 0.6f && noSpeech <= 0.2f) return whole;
    std::string rest;
    for (int j = end + 1; j < tokens; j++) {
        const whisper_token_data data = whisper_full_get_token_data(ctx, segment, j);
        if (data.id >= eot) continue;
        const char *piece = whisper_full_get_token_text(ctx, segment, j);
        if (piece != nullptr) rest += piece;
    }
    return rest.find_first_not_of(" \t\n") == std::string::npos ? std::string(whole) : rest;
}

}  // namespace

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
            if (text == nullptr) continue;
            if (i == 0) {
                out += sk_without_invented_lead(ctx, i, text);
            } else {
                out += text;
            }
        }
    }
    return out;
}
