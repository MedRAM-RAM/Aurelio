import java.util.Properties

plugins {
    id("com.android.application")
}

dependencies {
    // The torrent engine (libtorrent, BSD) with its ARM64 library; see Downloader.kt.
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    // The same library for the computer the tests run on.
    testImplementation("org.libtorrent4j:libtorrent4j-linux:2.1.0-39")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

/**
 * Release signing key: from keystore.properties (see keystore.properties.example; never
 * committed) or from AUREL_KEYSTORE* environment variables. Without either, as in CI, release
 * builds use app/debug.keystore: the key every published version has, by the owner's decision.
 */
val releaseKey: Map<String, String>? = run {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        val p = Properties().apply { file.inputStream().use(::load) }
        p.stringPropertyNames().associateWith { p.getProperty(it) }
    } else {
        System.getenv("AUREL_KEYSTORE")?.let { path ->
            mapOf(
                "storeFile" to path,
                "storePassword" to System.getenv("AUREL_KEYSTORE_PASSWORD").orEmpty(),
                "keyAlias" to System.getenv("AUREL_KEY_ALIAS").orEmpty(),
                "keyPassword" to System.getenv("AUREL_KEY_PASSWORD").orEmpty(),
            )
        }
    }
}

android {
    namespace = "com.aurel.home"
    buildFeatures { buildConfig = true }
    compileSdk = 36

    defaultConfig {
        applicationId = "com.medram.aurelio"
        minSdk = 28
        targetSdk = 36
        // Bump both for every build: the updater compares versionName, Android needs a higher versionCode.
        versionCode = 160
        versionName = "1.1.85"
        // The app's own OpenSubtitles.com key (CI secret OSCOM_API_KEY), so that users only sign in. Empty without it.
        buildConfigField("String", "OSCOM_API_KEY", "\"${System.getenv("OSCOM_API_KEY").orEmpty().filter(Char::isLetterOrDigit)}\"")
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        releaseKey?.let { key ->
            create("release") {
                storeFile = file(key.getValue("storeFile"))
                storePassword = key.getValue("storePassword")
                keyAlias = key.getValue("keyAlias")
                keyPassword = key.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // ARM64 phones only: one APK, with libtorrent's ARM64 library.
    splits {
        abi {
            isEnable = !project.hasProperty("screenCheck")
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    // Compressed in the APK: a smaller download.
    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/** RELEASE_NOTES.md inside the app, for "What's new" after an update. */
abstract class NotesAsset : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val notes: RegularFileProperty
    @get:OutputDirectory abstract val out: DirectoryProperty
    @TaskAction fun copy() { notes.get().asFile.copyTo(out.file("release_notes.txt").get().asFile, overwrite = true) }
}
val notesAsset by tasks.registering(NotesAsset::class) { notes.set(rootProject.file("RELEASE_NOTES.md")) }
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(notesAsset, NotesAsset::out) }

// libtorrent4j loads its desktop library from a path: unpack it from the test dependency.
val torrentNative by tasks.registering(Copy::class) {
    from({ configurations["debugUnitTestRuntimeClasspath"].filter { it.name.startsWith("libtorrent4j-linux") }.map(::zipTree) })
    include("lib/x86_64/*.so")
    into(layout.buildDirectory.dir("torrent-native"))
}
tasks.withType<Test>().configureEach {
    dependsOn(torrentNative)
    // libtorrent4j installs its own SIGSEGV handler; a desktop JVM needs libjsig to keep its own working
    // (Android chains signal handlers by itself).
    val java = javaLauncher.get().metadata.installationPath.file("lib/libjsig.so").asFile
    if (java.exists()) environment("LD_PRELOAD", java.path)
    systemProperty("libtorrent4j.jni.path", layout.buildDirectory.file("torrent-native/lib/x86_64/libtorrent4j.so").get().asFile.path)
}
