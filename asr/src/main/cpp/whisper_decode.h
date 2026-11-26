#pragma once
// The decode settings used by the keyboard. The JNI bridge and the host unit-test
// binary both call this, so a JVM test runs the same whisper pass as the phone.
#include "whisper.h"
#include <string>

std::string sk_whisper_transcribe(whisper_context *ctx, const float *samples, int n,
                                  const char *language, int threads, const char *prompt);
