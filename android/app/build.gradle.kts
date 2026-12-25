plugins {
    id("com.android.application") version "9.5.1"
    id("com.chaquo.python") version "17.2.0"
}

android {
    namespace = "io.github.scrimas.macoslike"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.scrimas.macoslike"
        minSdk = 33
        targetSdk = 37
        versionCode = 2
        versionName = "0.2"
        ndk { abiFilters += "arm64-v8a" }
    }
    // ~/.gradle/gradle.properties names the release key; without one the debug key signs
    val keyStore = providers.gradleProperty("macosLikeKeyStore").orNull
    if (keyStore != null) signingConfigs.create("release") {
        storeFile = file(keyStore)
        storePassword = providers.gradleProperty("macosLikeKeyPassword").get()
        keyAlias = "macos-like"
        keyPassword = storePassword
    }
    buildTypes.getByName("release") {
        signingConfig = signingConfigs.getByName(if (keyStore != null) "release" else "debug")
    }
    // build.sh writes the pack and the drawing code there
    sourceSets["main"].assets.srcDir("../build/app/assets")
}

chaquopy {
    defaultConfig {
        // the newest Python with both libraries built for Android; build.sh
        // draws the same pixels with them as with the desktop's versions
        version = "3.12"
        buildPython("uv", "run", "--no-project", "--python", "3.12", "python")
        pip {
            install("pillow==11.0.0")
            install("numpy==1.26.2")
        }
    }
    sourceSets.getByName("main").srcDir("../build/app/python")
}

dependencies {
    implementation("com.android.tools.build:apksig:9.5.1")
    implementation("io.github.reandroid:ARSCLib:1.4.0")
}
