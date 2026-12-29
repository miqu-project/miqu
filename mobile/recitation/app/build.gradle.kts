plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.miqu.android.recitation"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.miqu.android.recitation"
        minSdk = 31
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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        viewBinding = true
        aidl = true
    }

    sourceSets {
        getByName("main") {
            aidl.srcDirs("../../services/app/src/main/aidl")
            java.srcDirs("../../services/client")
        }
    }

    androidResources {
        noCompress.addAll(listOf("db", "onnx", "bin", "txt", "md", "json"))
    }
}

val generatedIslamicTermsRes = layout.buildDirectory.dir("generated/res/islamicTerms")
val syncIslamicTerms = tasks.register<Copy>("syncIslamicTerms") {
    from(rootProject.file("../ml/semantic_search/islamic_terms.json"))
    into(generatedIslamicTermsRes.map { it.dir("raw") })
}

android.sourceSets.getByName("main").res.directories.add(
    generatedIslamicTermsRes.get().asFile.absolutePath
)

tasks.named("preBuild") {
    dependsOn(syncIslamicTerms)
}

dependencies {
    implementation(libs.androidx.activity)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core)
    implementation(libs.material)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    implementation(libs.markwon.core)
    implementation(libs.markwon.ext.tables)
    implementation(libs.markwon.ext.strikethrough)
    implementation(libs.lottie)
    implementation(libs.androidx.media)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.youtube.player)
    implementation(libs.glide)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
