import java.util.Properties

plugins { id("com.android.application") }

// Tu clave de firma va en ../firma.properties (archivo, clave, alias), que nunca se sube. Sin ella se firma con la clave de pruebas de Android.
val firma = Properties().apply { rootProject.file("../firma.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    signingConfigs { if (!firma.isEmpty) create("propia") { storeFile = file(firma.getProperty("archivo")); storePassword = firma.getProperty("clave"); keyAlias = firma.getProperty("alias"); keyPassword = firma.getProperty("clave") } }
    namespace = "com.tiosistemas.explorador"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.tiosistemas.explorador"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "2.0.1"
        testInstrumentationRunner = "com.tiosistemas.explorador.Comprobar"
        // Solo móviles de 64 bits: cada arquitectura más suma 24 MB de VLC
        ndk { abiFilters += "arm64-v8a" }
    }
    // Sin modo depuración: así Android compila la app al instalarla (depurable va hasta 20 veces más lenta).
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName(if (firma.isEmpty) "debug" else "propia") } }
    testBuildType = "release"
    packaging { jniLibs.useLegacyPackaging = true }
    testOptions { unitTests.all { it.maxParallelForks = 2 } }
}

dependencies {
    implementation("org.videolan.android:libvlc-all:3.7.8")                 // motor de VLC (LGPL 2.1)
    implementation("me.zhanghai.android.libarchive:library:1.1.7")          // 7z, RAR, TAR, ISO... (Apache 2.0 / BSD)
    testImplementation("junit:junit:4.13.2")
}
