plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.miqu.android.gallery"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.miqu.android.gallery"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }

    buildFeatures {
        aidl = true
    }

    sourceSets {
        getByName("main") {
            aidl.srcDirs("../../services/app/src/main/aidl")
            java.srcDirs("../../services/client")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.constraintlayout)
    implementation(libs.swiperefreshlayout)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.glide)
    annotationProcessor(libs.compiler)
    implementation(libs.shimmer)
    implementation(libs.photoview)
    implementation(libs.preference)
    implementation(libs.gesture.views)
    implementation(libs.android.image.cropper)
    implementation(libs.subsampling.scale.image.view)
    implementation(libs.biometric)
    implementation(libs.gpuimage)
    implementation(libs.print)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
