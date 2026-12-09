plugins {
    id("com.android.application")
}

val releaseStore = providers.gradleProperty("storeFile")
android {
    signingConfigs {
        create("release") {
            if (releaseStore.isPresent) {
                storeFile = file(releaseStore.get())
                storePassword = providers.gradleProperty("storePassword").get()
                keyAlias = providers.gradleProperty("keyAlias").get()
                keyPassword = providers.gradleProperty("keyPassword").get()
            }
        }
    }
    buildTypes {
        release {
            if (releaseStore.isPresent) signingConfig = signingConfigs.getByName("release")
        }
    }
    androidResources { noCompress += listOf("onnx", "txt", "png") }

    namespace = "cn.shiyi.memory"
    compileSdk = 36

    defaultConfig {
        applicationId = "cn.shiyi.memory"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        viewBinding = false
        compose = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    testImplementation("junit:junit:4.13.2")
}
