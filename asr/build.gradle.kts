plugins {
    id("com.android.library")
}

android {
    namespace = "app.securekeyboard.asr"
    compileSdk = 37
    ndkVersion = "28.0.13004108"

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters.clear()
            // The shipped APK is arm64-v8a. SK_TEST_ABIS=x86_64 builds a test APK whose
            // Whisper library runs natively on the x86_64 emulator instead of under translation.
            val testAbis = System.getenv("SK_TEST_ABIS")
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            (if (testAbis.isEmpty()) listOf("arm64-v8a") else testAbis).forEach { abiFilters.add(it) }
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DBUILD_SHARED_LIBS=OFF",
                    "-DWHISPER_BUILD_TESTS=OFF",
                    "-DWHISPER_BUILD_EXAMPLES=OFF",
                    "-DWHISPER_BUILD_SERVER=OFF",
                )
                // CI only: the arm64 translator on the x86_64 emulator has no dot-product or fp16
                // instructions. SK_ARM64_BASELINE=1 builds a test APK with a plain armv8-a library so
                // the arm64 code path can run there. Shipped builds never set it.
                if (System.getenv("SK_ARM64_BASELINE") == "1") arguments += "-DSK_ARM64_BASELINE=ON"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
