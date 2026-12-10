plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

android {
    namespace = "app.pwhs.universalantisplit"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        applicationId = "app.pwhs.universalantisplit"
        minSdk = 24
        targetSdk = 36
        versionCode = 6
        versionName = "1.1.3"
    }

    ndkVersion = "27.2.12479018"

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            vcsInfo.include = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = false
      shaders = false
    }

    packaging {
      jniLibs {
        excludes += "lib/x86/*.so"
      }
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1,LICENSE.md,LICENSE-notice.md,NOTICE.md}"
      }
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add("../rust-antisplit/jniLibs")
        }
    }
}

abstract class CompilePmsHookDexTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val srcDir: DirectoryProperty

    @get:Input
    abstract val compileSdkVersion: Property<Int>

    @get:Input
    abstract val buildToolsVersion: Property<String>

    @get:Internal
    abstract val sdkDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun compile() {
        val sdkDir = sdkDirectory.get().asFile
        val sdkVer = compileSdkVersion.get()
        val androidJar = listOf(
            File(sdkDir, "platforms/android-$sdkVer.1/android.jar"),
            File(sdkDir, "platforms/android-$sdkVer.0/android.jar"),
            File(sdkDir, "platforms/android-$sdkVer/android.jar"),
        ).firstOrNull { it.exists() }
            ?: File(sdkDir, "platforms").listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("android-$sdkVer") }
                ?.map { File(it, "android.jar") }
                ?.firstOrNull { it.exists() }
            ?: File(sdkDir, "platforms/android-$sdkVer/android.jar")
        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        val d8Bin = File(sdkDir, "build-tools/${buildToolsVersion.get()}/${if (isWindows) "d8.bat" else "d8"}")

        require(androidJar.exists()) { "android.jar not found at ${androidJar.absolutePath}" }
        require(d8Bin.exists()) { "d8 not found at ${d8Bin.absolutePath}" }

        val classesOut = temporaryDir.resolve("classes").apply {
            deleteRecursively()
            mkdirs()
        }
        val dexTmp = temporaryDir.resolve("dex").apply {
            deleteRecursively()
            mkdirs()
        }
        val rawOut = outputDir.get().asFile.resolve("raw").apply {
            mkdirs()
        }

        val javaFiles = srcDir.get().asFile.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .map { it.absolutePath }
            .sorted()
            .toList()
        require(javaFiles.isNotEmpty()) { "No Java sources found in ${srcDir.get().asFile.absolutePath}" }

        val javacCmd = listOf(
            "javac",
            "-source", "8",
            "-target", "8",
            "-cp", androidJar.absolutePath,
            "-d", classesOut.absolutePath,
        ) + javaFiles

        val javacProc = ProcessBuilder(javacCmd).inheritIO().start()
        check(javacProc.waitFor() == 0) { "javac failed compiling PMS hook sources" }

        val classFiles = classesOut.walkTopDown()
            .filter { it.isFile && it.extension == "class" }
            .map { it.absolutePath }
            .sorted()
            .toList()

        val d8Cmd = listOf(
            d8Bin.absolutePath,
            "--release",
            "--min-api", "24",
            "--lib", androidJar.absolutePath,
            "--output", dexTmp.absolutePath,
        ) + classFiles

        val d8Proc = ProcessBuilder(d8Cmd).inheritIO().start()
        check(d8Proc.waitFor() == 0) { "d8 failed building antisplit_pms_hook.dex" }

        val classesDex = File(dexTmp, "classes.dex")
        require(classesDex.exists()) { "d8 did not produce classes.dex" }
        classesDex.copyTo(File(rawOut, "antisplit_pms_hook.dex"), overwrite = true)
    }
}

val compilePmsHookDex = tasks.register<CompilePmsHookDexTask>("compilePmsHookDex") {
    srcDir.set(rootProject.layout.projectDirectory.dir("pms-hook/src/main/java"))
    sdkDirectory.set(androidComponents.sdkComponents.sdkDirectory)
    compileSdkVersion.set(android.compileSdk ?: 36)
    buildToolsVersion.set(android.buildToolsVersion)
    outputDir.set(layout.buildDirectory.dir("generated/pmsHookRes"))
}

androidComponents.onVariants { variant ->
    variant.sources.res?.addGeneratedSourceDirectory(
        compilePmsHookDex,
        CompilePmsHookDexTask::outputDir,
    )
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation("io.mockk:mockk:1.13.10")

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // Material Icons Extended
  implementation(libs.androidx.compose.material.icons.extended)

  // DataStore Preferences
  implementation(libs.androidx.datastore.preferences)

  // Koin Dependency Injection
  val koinBom = platform(libs.koin.bom)
  implementation(koinBom)
  implementation(libs.koin.core)
  implementation(libs.koin.android)
  implementation(libs.koin.compose)

  // Timber Logging
  implementation(libs.timber)

  // Official Google apksig & BouncyCastle for on-device APK signing
  implementation(libs.apksig)
  implementation(libs.bouncycastle.bcpkix)
  implementation(libs.bouncycastle.bcprov)

  // Coil Image Loading
  implementation(libs.coil.compose)

  // Room Database
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)

  // WorkManager
  implementation(libs.androidx.work.runtime.ktx)

  // ARSCLib for resources.arsc merging
  implementation(libs.arsclib)
}
