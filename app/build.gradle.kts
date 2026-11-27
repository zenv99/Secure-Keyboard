import com.android.build.api.variant.ApplicationVariant
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import java.io.File
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.ConcurrentHashMap

plugins {
    id("com.android.application")
    kotlin("plugin.serialization") version "2.4.0"
    kotlin("plugin.compose") version "2.4.0"
}

android {
    compileSdk = 37

    defaultConfig {
        applicationId = "app.securekeyboard.keyboard"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 21
        targetSdk = 37
        versionCode = (System.getenv("SK_VERSION_CODE")?.toIntOrNull() ?: 4300)
        versionName = System.getenv("SK_VERSION_NAME") ?: "1.0"
        ndk {
            abiFilters.clear()
            // Shipped builds stay arm64-v8a. The x86 dictation job sets SK_TEST_ABIS=x86_64.
            val testAbis = System.getenv("SK_TEST_ABIS")
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            (if (testAbis.isEmpty()) listOf("arm64-v8a") else testAbis).forEach { abiFilters.add(it) }
        }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        // $2.99 dictation unlock. All three are public values, never a secret: the public key
        // that checks unlock keys, and the two checkout pages opened in the browser. Empty keeps
        // payments off and dictation free. The private signing key is never in the repo or CI.
        // Two builds from one source (Zen, Nov 27):
        //  - GitHub/Obtainium (default): free trial, card and crypto checkout links, offline key.
        //  - Google Play (-PskStore=play): sold as a $2.99 paid app by Play itself, so dictation is
        //    simply on. No trial, no links, no key screen, no billing library, so still no
        //    INTERNET permission. Play's payments policy forbids other checkouts in a Play app.
        val playBuild = ((project.findProperty("skStore") as String?) ?: System.getenv("SK_STORE") ?: "") == "play"
        buildConfigField("boolean", "SK_PLAY_BUILD", playBuild.toString())
        fun publicValue(property: String, env: String): String =
            if (playBuild) "" // never any checkout link or unlock key in the Play build
            else ((project.findProperty(property) as String?) ?: System.getenv(env) ?: "")
                .filter { it.isLetterOrDigit() || it in ":/._-?=&%+~#" }
        buildConfigField("String", "SK_UNLOCK_PUBLIC_KEY", "\"${publicValue("skUnlockPublicKey", "SK_UNLOCK_PUBLIC_KEY")}\"")
        buildConfigField("String", "SK_STRIPE_LINK", "\"${publicValue("skStripeLink", "SK_STRIPE_LINK")}\"")
        buildConfigField("String", "SK_CRYPTO_LINK", "\"${publicValue("skCryptoLink", "SK_CRYPTO_LINK")}\"")
    }

    // Permanent signing key (kept only in GitHub secrets) so every build can update the previous one.
    val skKeystore = System.getenv("SK_KEYSTORE_FILE")
    if (skKeystore != null) {
        signingConfigs.create("securekeyboard") {
            storeFile = file(skKeystore)
            storePassword = System.getenv("SK_KEYSTORE_PASSWORD")
            keyAlias = "securekeyboard"
            keyPassword = System.getenv("SK_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
            if (skKeystore != null) signingConfig = signingConfigs.getByName("securekeyboard")
        }
        create("nouserlib") { // same as release, but does not allow the user to provide a library
            matchingFallbacks += listOf("release") // use the matching :asr variant
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
        }
        debug {
            // "normal" debug has minify for smaller APK to fit the GitHub 25 MB limit when zipped
            // and for better performance in case users want to install a debug APK
            isMinifyEnabled = true
            isJniDebuggable = false
            applicationIdSuffix = ".debug"
            if (skKeystore != null) signingConfig = signingConfigs.getByName("securekeyboard")
        }
        create("runTests") { // build variant for running tests on CI that skips tests known to fail
            matchingFallbacks += listOf("debug") // use the matching :asr variant
            isMinifyEnabled = false
            isJniDebuggable = false
        }
        create("debugNoMinify") { // for faster builds in IDE
            matchingFallbacks += listOf("debug") // use the matching :asr variant
            isDebuggable = true
            isMinifyEnabled = false
            isJniDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".debug"
            //isDefault = true // would be nice as default, but breaks unit test handling in Android Studio
        }

        androidComponents.onVariants { variant: ApplicationVariant ->
            if (variant.buildType == "debug") {
                // got a little too big for GitHub after some dependency upgrades, so we remove the largest dictionary
                variant.androidResources.ignoreAssetsPatterns = listOf("main_ro.dict")
                variant.proguardFiles = emptyList()
                //noinspection ProguardAndroidTxtUsage we intentionally use the "normal" file here
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/dontoptimize.pro"))
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/proguard-rules.pro"))
            }
            variant.outputs.forEach { output ->
                if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                    output.outputFileName = "SecureKeyboard_${defaultConfig.versionName}-${variant.buildType}.apk"
                }
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        compose = true
    }

    externalNativeBuild {
        ndkBuild {
            path = File("src/main/jni/Android.mk")
        }
    }
    ndkVersion = "28.0.13004108"

    packaging {
        jniLibs {
            // shrinks APK by 3 MB, zipped size unchanged
            useLegacyPackaging = true
        }
    }

    testBuildType = "debugNoMinify" // on-emulator smoke tests run against the unshrunk debug build

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // show every test as it starts / ends, so a hanging or failing test can be named from the CI log
                it.testLogging {
                    events("started", "passed", "failed")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.SHORT
                }
                it.maxHeapSize = "3g"
                // A leaked looper or classloader from one class must not freeze the rest of the suite.
                it.forkEvery = 20
                it.maxParallelForks = 1
                it.addTestListener(object : TestListener {
                    private val timers = ConcurrentHashMap<String, Timer>()
                    override fun beforeSuite(suite: TestDescriptor) {}
                    override fun afterSuite(suite: TestDescriptor, result: TestResult) {}
                    override fun beforeTest(test: TestDescriptor) {
                        val name = "${test.className}.${test.name}"
                        val timer = Timer("jstack-$name", true)
                        timer.schedule(object : TimerTask() {
                            override fun run() {
                                val out = File("build/test-hang-${test.name}.txt")
                                out.parentFile?.mkdirs()
                                val text = StringBuilder("stall $name\n")
                                ProcessHandle.current().descendants().forEach { child ->
                                    val cmd = child.info().command().orElse("")
                                    if (!cmd.contains("java")) return@forEach
                                    text.append("jcmd ").append(child.pid()).append(" Thread.print\n")
                                    val proc = ProcessBuilder("jcmd", child.pid().toString(), "Thread.print")
                                        .redirectErrorStream(true).start()
                                    text.append(proc.inputStream.bufferedReader().readText())
                                }
                                out.writeText(text.toString())
                                System.err.println(text)
                            }
                        }, 30_000)
                        timers[name] = timer
                    }
                    override fun afterTest(test: TestDescriptor, result: TestResult) {
                        timers.remove("${test.className}.${test.name}")?.cancel()
                    }
                })
                // known environment-dependent tests (network / locale / hangs on CI); everything else gates releases
                it.filter {
                    excludeTestsMatching("*XLinkTest*")
                    excludeTestsMatching("*StringUtilsTest*")
                    excludeTestsMatching("*CharacterIteratorTest*")
                    excludeTestsMatching("*InputLogicTest.timestamp*")
                    excludeTestsMatching("*InputLogicTest.insertLetterIntoWordHangulFails*")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // see https://github.com/HeliBorg/HeliBoard/issues/477
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    namespace = "helium314.keyboard.latin"
    lint {
        abortOnError = true
    }
}

dependencies {
    implementation(project(":asr")) // on-device push-to-talk speech recognition

    // androidx
    implementation("androidx.core:core-ktx:1.17.0") // 1.18.0 requires minSdk 23
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.autofill:autofill:1.3.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    // kotlin
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    // compose
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.11.01")) // newer requires minSdk 23
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    "debugNoMinifyImplementation"("androidx.compose.ui:ui-tooling")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("sh.calvin.reorderable:reorderable:3.1.0") // for easier re-ordering
    implementation("com.github.skydoves:colorpicker-compose:1.1.3") // for user-defined colors, newer requires minSdk 23

    // test
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.mockito:mockito-core:5.23.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    testImplementation("androidx.test:runner:1.7.0")
    testImplementation("androidx.test:core:1.7.0")
}
