// Host twin of WhisperBridge.nativeTranscribe. Reads a little-endian float32 file
// (already scaled to [-1, 1] by DictationPipeline) and prints the transcript.
#include "whisper_decode.h"

#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>

int main(int argc, char **argv) {
    if (argc != 3) {
        std::fprintf(stderr, "usage: sk-whisper-decode model.bin samples.f32\n");
        return 2;
    }
    setenv("GGML_NO_BACKTRACE", "1", 1);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(argv[1], cp);
    if (ctx == nullptr) {
        std::fprintf(stderr, "model load failed\n");
        return 1;
    }
    FILE *in = std::fopen(argv[2], "rb");
    if (in == nullptr) {
        std::fprintf(stderr, "cannot read samples\n");
        whisper_free(ctx);
        return 1;
    }
    std::fseek(in, 0, SEEK_END);
    const long bytes = std::ftell(in);
    std::fseek(in, 0, SEEK_SET);
    if (bytes < 4 || bytes % 4 != 0) {
        std::fprintf(stderr, "sample file length %ld\n", bytes);
        std::fclose(in);
        whisper_free(ctx);
        return 1;
    }
    std::vector<float> samples(bytes / 4);
    if (std::fread(samples.data(), 4, samples.size(), in) != samples.size()) {
        std::fprintf(stderr, "short read\n");
        std::fclose(in);
        whisper_free(ctx);
        return 1;
    }
    std::fclose(in);
    const std::string text = sk_whisper_transcribe(ctx, samples.data(), (int) samples.size(), "en", 4, "");
    whisper_free(ctx);
    std::fputs(text.c_str(), stdout);
    std::fputc('\n', stdout);
    return 0;
}
