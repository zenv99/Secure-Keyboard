# Third-party notices and provenance

## HeliBoard
- Upstream: https://github.com/HeliBorg/HeliBoard
- License: GPL-3.0 (preserve exact upstream license and notices).
- Distributed derivatives must comply with GPL-3.0 source and notice obligations.

## whisper.cpp
- Upstream: https://github.com/ggml-org/whisper.cpp
- License: MIT; copyright and permission notice retained in third_party/whisper.cpp/LICENSE.
- Vendored as a git submodule pinned to release tag v1.9.5 (commit d1be6fde11ac6e0407606b4e42fe72d34add8037), built from source in the `:asr` module, CPU only.
- Any bump of this pin needs a review of the upstream diff, including ggml and its transitive code.

## Models and datasets
Model weights and evaluation corpora have independent terms. Record provenance, license, version and SHA-256 for every shipped artifact. Do not assume software licenses cover model weights or datasets.

This is an initial inventory, not legal advice or a completed software bill of materials.

## Voice model
- File: ggml-base.en-q5_1.bin (OpenAI Whisper base.en, quantized by whisper.cpp), downloaded at build time from https://huggingface.co/ggerganov/whisper.cpp
- Weights are published under the MIT license by OpenAI (Whisper); confirm the current terms before release.
- SHA-256 pin: securekeyboard-project/asr/MODEL_SHA256 = 4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f, recorded from the first CI download of ggml-base.en-q5_1.bin (trust on first use: cross-check it against an independent source before release).

## Multilingual voice pack (optional download, not in the APK)
- File: ggml-base-q5_1.bin (OpenAI Whisper base, multilingual, quantized by whisper.cpp), from https://huggingface.co/ggerganov/whisper.cpp, 59,707,625 bytes.
- Published as multilingual-base.skvoice on the voice-packs-test-1 release; the keyboard imports it only if it matches the pin below.
- Weights are published under the MIT license by OpenAI (Whisper); confirm the current terms before release.
- SHA-256 pin: 422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898 (in asr/.../VoicePacks.kt), equal to the Hugging Face LFS sha256 of ggml-base-q5_1.bin, checked on 2026-11-30.
