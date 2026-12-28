import java.util.Properties

plugins { id("com.android.application") }

// Tu clave de firma va en ../firma.properties (archivo, clave, alias), que nunca se sube. Sin ella se firma con la clave de pruebas de Android.
val firma = Properties().apply { rootProject.file("../firma.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    signingConfigs { if (!firma.isEmpty) create("propia") { storeFile = file(firma.getProperty("archivo")); storePassword = firma.getProperty("clave"); keyAlias = firma.getProperty("alias"); keyPassword = firma.getProperty("clave") } }
    namespace = "com.tiosistemas.launchermatrix"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.tiosistemas.launchermatrix"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "1.1.3"
    }
    // Sin depuración: Play Protect desconfía mucho más de las apps depurables
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName(if (firma.isEmpty) "debug" else "propia") } }
    testBuildType = "release"
}

dependencies { testImplementation("junit:junit:4.13.2") }
