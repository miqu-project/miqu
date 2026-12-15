plugins {
    id("com.android.application")
}

android {
    namespace = "com.miqu.youcar"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.miqu.youcar"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(files("libs/aauto-sdk-v4.5.aar"))
    implementation("com.android.support:support-v4:28.0.0")
}
